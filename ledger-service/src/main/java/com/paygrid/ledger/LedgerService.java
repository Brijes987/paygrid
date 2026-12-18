package com.paygrid.ledger;

import com.paygrid.common.PayGridException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.*;
import java.util.function.Consumer;

@Service
public class LedgerService {

    public record EntryCommand(UUID accountId, Direction direction, long amount, String currency) {}

    public record Result(LedgerTransaction transaction, List<LedgerEntry> entries, boolean replayed) {}

    public record TrialBalanceRow(String currency, long totalDebits, long totalCredits, boolean balanced) {}

    private static final int MAX_ATTEMPTS = 5;

    private final AccountRepository accounts;
    private final LedgerTransactionRepository transactions;
    private final LedgerEntryRepository entryRepo;
    private final TransactionTemplate tx;

    public LedgerService(AccountRepository accounts, LedgerTransactionRepository transactions,
                         LedgerEntryRepository entryRepo, PlatformTransactionManager txManager) {
        this.accounts = accounts;
        this.transactions = transactions;
        this.entryRepo = entryRepo;
        this.tx = new TransactionTemplate(txManager);
    }

    /**
     * Posts a balanced set of entries atomically and idempotently (by reference).
     * Not @Transactional itself: the unique-reference race is resolved outside the failed transaction.
     */
    public Result post(String reference, String description, List<EntryCommand> commands) {
        return post(reference, description, commands, created -> { });
    }

    /**
     * Same as above, plus a hook that runs INSIDE the posting transaction, right after the entries are written.
     * Used to add an outbox event, so "money booked" and "event announcing it" commit atomically.
     * The hook is NOT called when the reference was already posted (a replay): the first posting already did it.
     */
    public Result post(String reference, String description, List<EntryCommand> commands,
                       Consumer<LedgerTransaction> inTransaction) {
        validateBalanced(reference, commands);
        String hash = fingerprint(reference, commands);

        var existing = transactions.findByReference(reference);
        if (existing.isPresent()) {
            return replay(existing.get(), hash);
        }

        for (int attempt = 1; ; attempt++) {
            try {
                LedgerTransaction created = tx.execute(status -> {
                    LedgerTransaction posted = apply(reference, description, hash, commands);
                    inTransaction.accept(posted);
                    return posted;
                });
                return new Result(created, entryRepo.findByTransactionIdOrderByIdAsc(created.getId()), false);
            } catch (DataIntegrityViolationException raced) {
                // another request with the same reference won; our transaction was rolled back untouched
                LedgerTransaction winner = transactions.findByReference(reference).orElseThrow(() -> raced);
                return replay(winner, hash);
            } catch (OptimisticLockingFailureException | PessimisticLockingFailureException contention) {
                if (attempt >= MAX_ATTEMPTS) {
                    throw contention;
                }
            }
        }
    }

    private LedgerTransaction apply(String reference, String description, String hash, List<EntryCommand> commands) {
        // 1) claim the reference first: a duplicate fails fast here, before any account is locked
        LedgerTransaction t = transactions.saveAndFlush(new LedgerTransaction(reference, description, hash));

        // 2) lock every touched account in a fixed order (deadlock-free)
        Set<UUID> ids = new TreeSet<>();
        for (EntryCommand c : commands) {
            ids.add(c.accountId());
        }
        List<Account> locked = accounts.lockAllById(ids);
        if (locked.size() != ids.size()) {
            throw PayGridException.notFound("Account");
        }
        Map<UUID, Account> byId = new HashMap<>();
        for (Account a : locked) {
            byId.put(a.getId(), a);
        }

        // 3) build entries and net change per account
        List<LedgerEntry> toSave = new ArrayList<>();
        Map<UUID, Long> netChange = new HashMap<>();
        for (EntryCommand c : commands) {
            Account a = byId.get(c.accountId());
            if (!a.getCurrency().equals(c.currency())) {
                throw PayGridException.badRequest("CURRENCY_MISMATCH",
                        "Account " + a.getCode() + " is in " + a.getCurrency() + " but entry is in " + c.currency());
            }
            netChange.merge(a.getId(), a.signedDelta(c.direction(), c.amount()), Long::sum);
            toSave.add(new LedgerEntry(t.getId(), a.getId(), c.direction(), c.amount(), c.currency()));
        }

        // 4) apply the net change once per account (overdraft rule checks the final balance)
        for (Map.Entry<UUID, Long> e : netChange.entrySet()) {
            byId.get(e.getKey()).applyDelta(e.getValue());
        }
        entryRepo.saveAll(toSave);
        return t;
    }

    private Result replay(LedgerTransaction existing, String newHash) {
        if (!existing.getRequestHash().equals(newHash)) {
            throw new PayGridException(HttpStatus.UNPROCESSABLE_ENTITY, "REFERENCE_REUSED",
                    "This reference was already used with different entries");
        }
        return new Result(existing, entryRepo.findByTransactionIdOrderByIdAsc(existing.getId()), true);
    }

    @Transactional(readOnly = true)
    public Result getTransaction(UUID id) {
        LedgerTransaction t = transactions.findById(id).orElseThrow(() -> PayGridException.notFound("Transaction"));
        return new Result(t, entryRepo.findByTransactionIdOrderByIdAsc(id), false);
    }

    /** System-wide invariant: for every currency, total debits must equal total credits. */
    @Transactional(readOnly = true)
    public List<TrialBalanceRow> trialBalance() {
        Map<String, long[]> sums = new TreeMap<>();
        for (Object[] row : entryRepo.totalsByCurrencyAndDirection()) {
            String currency = (String) row[0];
            Direction direction = (Direction) row[1];
            long total = ((Number) row[2]).longValue();
            long[] pair = sums.computeIfAbsent(currency, k -> new long[2]);
            pair[direction == Direction.DEBIT ? 0 : 1] += total;
        }
        List<TrialBalanceRow> rows = new ArrayList<>();
        sums.forEach((cur, p) -> rows.add(new TrialBalanceRow(cur, p[0], p[1], p[0] == p[1])));
        return rows;
    }

    /** Pure validation, no database needed. Public so it can be unit-tested. */
    public static void validateBalanced(String reference, List<EntryCommand> commands) {
        if (reference == null || reference.isBlank() || reference.length() > 100) {
            throw PayGridException.badRequest("INVALID_REFERENCE", "reference must be 1-100 characters");
        }
        if (commands == null || commands.size() < 2 || commands.size() > 50) {
            throw PayGridException.badRequest("INVALID_ENTRIES", "A transaction needs between 2 and 50 entries");
        }
        Map<String, Long> netByCurrency = new HashMap<>();
        for (EntryCommand c : commands) {
            if (c.amount() <= 0) {
                throw PayGridException.badRequest("INVALID_AMOUNT", "Entry amounts must be positive");
            }
            if (c.currency() == null || c.currency().isBlank() || c.accountId() == null || c.direction() == null) {
                throw PayGridException.badRequest("INVALID_ENTRIES", "Each entry needs account, direction and currency");
            }
            long signed = c.direction() == Direction.DEBIT ? c.amount() : -c.amount();
            netByCurrency.merge(c.currency(), signed, Math::addExact);
        }
        for (Map.Entry<String, Long> e : netByCurrency.entrySet()) {
            if (e.getValue() != 0L) {
                throw new PayGridException(HttpStatus.UNPROCESSABLE_ENTITY, "UNBALANCED_TRANSACTION",
                        "Debits and credits differ by " + e.getValue() + " in " + e.getKey());
            }
        }
    }

    private static String fingerprint(String reference, List<EntryCommand> commands) {
        StringBuilder sb = new StringBuilder(reference);
        for (EntryCommand c : commands) {
            sb.append('|').append(c.accountId()).append(':').append(c.direction())
              .append(':').append(c.amount()).append(':').append(c.currency());
        }
        try {
            byte[] d = MessageDigest.getInstance("SHA-256").digest(sb.toString().getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(d);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
