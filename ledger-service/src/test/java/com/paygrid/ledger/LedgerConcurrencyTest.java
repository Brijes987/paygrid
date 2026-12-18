package com.paygrid.ledger;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import com.paygrid.common.PayGridException;

import java.util.*;
import java.util.concurrent.*;

import static com.paygrid.ledger.Direction.CREDIT;
import static com.paygrid.ledger.Direction.DEBIT;
import static org.junit.jupiter.api.Assertions.*;

/**
 * What happens to money when many requests hit the same accounts at the same time.
 */
@SpringBootTest
class LedgerConcurrencyTest {

    @Autowired AccountService accounts;
    @Autowired LedgerService ledger;

    private Account account(String prefix, AccountType type, boolean allowNegative) {
        return accounts.create(prefix + "-" + UUID.randomUUID(), prefix, type, "INR", allowNegative);
    }

    private void fund(Account target, long amount) {
        Account clearing = account("CLR", AccountType.ASSET, true);
        ledger.post("fund-" + UUID.randomUUID(), "fund",
                List.of(new LedgerService.EntryCommand(clearing.getId(), DEBIT, amount, "INR"),
                        new LedgerService.EntryCommand(target.getId(), CREDIT, amount, "INR")));
    }

    private LedgerService.Result move(Account from, Account to, long amount, String reference) {
        return ledger.post(reference, "move",
                List.of(new LedgerService.EntryCommand(from.getId(), DEBIT, amount, "INR"),
                        new LedgerService.EntryCommand(to.getId(), CREDIT, amount, "INR")));
    }

    /** Runs all tasks at the same instant; each returns "OK" or the failure code. */
    private List<String> race(List<Callable<String>> tasks) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(tasks.size());
        CyclicBarrier startTogether = new CyclicBarrier(tasks.size());
        List<Future<String>> futures = new ArrayList<>();
        for (Callable<String> task : tasks) {
            futures.add(pool.submit(() -> {
                startTogether.await();
                try {
                    return task.call();
                } catch (PayGridException e) {
                    return e.code();
                } catch (Exception e) {
                    return e.getClass().getSimpleName() + ": " + e.getMessage();
                }
            }));
        }
        List<String> results = new ArrayList<>();
        for (Future<String> f : futures) {
            results.add(f.get(60, TimeUnit.SECONDS));
        }
        pool.shutdown();
        return results;
    }

    @Test
    void opposingTransfersOnTheSameAccountsNeitherDeadlockNorLoseMoney() throws Exception {
        Account w1 = account("W1", AccountType.LIABILITY, false);
        Account w2 = account("W2", AccountType.LIABILITY, false);
        fund(w1, 1000);
        fund(w2, 1000);

        List<Callable<String>> tasks = new ArrayList<>();
        for (int i = 0; i < 16; i++) {
            final boolean forward = i % 2 == 0;
            final String ref = "move-" + UUID.randomUUID();
            tasks.add(() -> {
                if (forward) move(w1, w2, 10, ref);   // 8 x  10 from w1 to w2
                else move(w2, w1, 5, ref);            // 8 x   5 from w2 to w1
                return "OK";
            });
        }
        List<String> results = race(tasks);

        assertEquals(16, Collections.frequency(results, "OK"), "all transfers should succeed: " + results);
        assertEquals(1000 - 80 + 40, accounts.get(w1.getId()).getBalance());
        assertEquals(1000 + 80 - 40, accounts.get(w2.getId()).getBalance());
        assertTrue(accounts.verify(w1.getId()).consistent());
        assertTrue(accounts.verify(w2.getId()).consistent());
    }

    @Test
    void concurrentWithdrawalsCannotOverdrawAnAccount() throws Exception {
        Account wallet = account("WALLET", AccountType.LIABILITY, false);
        Account bank = account("BANK", AccountType.ASSET, true);
        fund(wallet, 100);

        List<Callable<String>> tasks = new ArrayList<>();
        for (int i = 0; i < 10; i++) {
            final String ref = "withdraw-" + UUID.randomUUID();
            tasks.add(() -> {
                // paying out 30: DEBIT wallet (liability shrinks), CREDIT bank (asset shrinks)
                ledger.post(ref, "withdraw",
                        List.of(new LedgerService.EntryCommand(wallet.getId(), DEBIT, 30, "INR"),
                                new LedgerService.EntryCommand(bank.getId(), CREDIT, 30, "INR")));
                return "OK";
            });
        }
        List<String> results = race(tasks);

        assertEquals(3, Collections.frequency(results, "OK"), "100 / 30 = exactly 3 withdrawals fit: " + results);
        assertEquals(7, Collections.frequency(results, "INSUFFICIENT_FUNDS"), "the rest must be refused: " + results);
        assertEquals(10, accounts.get(wallet.getId()).getBalance());
        assertEquals(-90, accounts.get(bank.getId()).getBalance());
        assertTrue(accounts.verify(wallet.getId()).consistent());
        assertTrue(accounts.verify(bank.getId()).consistent());
    }

    @Test
    void concurrentPostingsWithTheSameReferenceApplyExactlyOnce() throws Exception {
        Account clearing = account("CLR", AccountType.ASSET, true);
        Account wallet = account("WAL", AccountType.LIABILITY, false);
        String ref = "same-ref-" + UUID.randomUUID();

        List<Callable<String>> tasks = new ArrayList<>();
        List<LedgerService.Result> results = Collections.synchronizedList(new ArrayList<>());
        for (int i = 0; i < 6; i++) {
            tasks.add(() -> {
                results.add(move(clearing, wallet, 500, ref));
                return "OK";
            });
        }
        List<String> outcomes = race(tasks);

        assertEquals(6, Collections.frequency(outcomes, "OK"), "every caller gets an answer: " + outcomes);
        Set<UUID> transactionIds = new HashSet<>();
        long created = 0;
        for (LedgerService.Result r : results) {
            transactionIds.add(r.transaction().getId());
            if (!r.replayed()) created++;
        }
        assertEquals(1, transactionIds.size(), "all callers see the same transaction");
        assertEquals(1, created, "exactly one caller actually posted");
        assertEquals(500, accounts.get(wallet.getId()).getBalance(), "money moved once, not six times");
        assertTrue(accounts.verify(wallet.getId()).consistent());
    }
}
