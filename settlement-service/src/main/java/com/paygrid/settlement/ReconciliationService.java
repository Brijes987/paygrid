package com.paygrid.settlement;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.*;
import java.util.stream.Collectors;

/**
 * Compares a loaded bank statement with the payouts we sent. This is the "does the bank agree with us?" check that
 * every payments company runs, because a ledger that says "paid" proves nothing until the bank says so too.
 *
 * Rules, per statement reference:
 *  - no payout with that id                       -> UNKNOWN_IN_BANK   (also: a payout that was never sent)
 *  - listed more than once, or payout already SETTLED -> DUPLICATE_IN_BANK
 *  - same amount and currency                     -> MATCHED, and the payout becomes SETTLED
 *  - anything else                                -> AMOUNT_MISMATCH
 * Then every payout still SENT that the statement did not mention is MISSING_IN_BANK.
 * Only a clean MATCHED changes a payout. Everything else is reported for a human to look at.
 */
@Service
public class ReconciliationService {

    private final BankStatementLineRepository lines;
    private final PayoutRepository payouts;
    private final ReconciliationRunRepository runs;
    private final ReconciliationItemRepository items;

    public ReconciliationService(BankStatementLineRepository lines, PayoutRepository payouts,
                                 ReconciliationRunRepository runs, ReconciliationItemRepository items) {
        this.lines = lines;
        this.payouts = payouts;
        this.runs = runs;
        this.items = items;
    }

    @Transactional
    public void compare(UUID runId) {
        ReconciliationRun run = runs.findById(runId).orElseThrow();
        List<BankStatementLine> statement = lines.findByRunIdOrderByLineNoAsc(runId);
        Map<String, List<BankStatementLine>> byReference = statement.stream()
                .collect(Collectors.groupingBy(BankStatementLine::getReference, LinkedHashMap::new, Collectors.toList()));

        Set<UUID> mentioned = new HashSet<>();
        List<ReconciliationItem> found = new ArrayList<>();

        for (var entry : byReference.entrySet()) {
            String reference = entry.getKey();
            List<BankStatementLine> group = entry.getValue();
            long total = group.stream().mapToLong(BankStatementLine::getAmount).sum();
            String currency = group.get(0).getCurrency();
            Payout payout = findPayout(reference);

            if (payout == null) {
                found.add(item(run, ItemType.UNKNOWN_IN_BANK, reference, null, null, total, currency,
                        "the bank paid a transfer that matches none of our payouts"));
                continue;
            }
            mentioned.add(payout.getId());

            if (group.size() > 1) {
                found.add(item(run, ItemType.DUPLICATE_IN_BANK, reference, payout, payout.getAmount(), total,
                        currency, "listed " + group.size() + " times on the statement"));
            } else if (payout.getStatus() == PayoutStatus.SETTLED) {
                found.add(item(run, ItemType.DUPLICATE_IN_BANK, reference, payout, payout.getAmount(), total,
                        currency, "already settled by an earlier statement"));
            } else if (payout.getStatus() != PayoutStatus.SENT) {
                found.add(item(run, ItemType.UNKNOWN_IN_BANK, reference, payout, payout.getAmount(), total, currency,
                        "the bank paid it, but our payout is " + payout.getStatus() + ", not SENT"));
            } else if (payout.getAmount() == total && payout.getCurrency().equals(currency)) {
                payout.markSettled();
                payouts.save(payout);
                found.add(item(run, ItemType.MATCHED, reference, payout, payout.getAmount(), total, currency, null));
            } else {
                found.add(item(run, ItemType.AMOUNT_MISMATCH, reference, payout, payout.getAmount(), total, currency,
                        "we sent " + payout.getAmount() + " " + payout.getCurrency() + ", the bank paid " + total + " " + currency));
            }
        }

        for (Payout sent : payouts.findByStatus(PayoutStatus.SENT)) {
            if (!mentioned.contains(sent.getId())) {
                found.add(item(run, ItemType.MISSING_IN_BANK, sent.getId().toString(), sent, sent.getAmount(), null,
                        sent.getCurrency(), "sent for " + sent.getSettlementDate() + ", not on this statement"));
            }
        }

        found.forEach(i -> run.count(i.getType()));
        items.saveAll(found);
        runs.save(run);
    }

    private Payout findPayout(String reference) {
        try {
            return payouts.findById(UUID.fromString(reference.trim())).orElse(null);
        } catch (IllegalArgumentException notAUuid) {
            return null;
        }
    }

    private static ReconciliationItem item(ReconciliationRun run, ItemType type, String reference, Payout payout,
                                           Long expected, Long actual, String currency, String detail) {
        return new ReconciliationItem(run.getId(), type, reference, payout == null ? null : payout.getId(),
                expected, actual, currency, detail);
    }
}
