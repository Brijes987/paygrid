package com.paygrid.settlement;

import com.paygrid.common.PayGridException;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class ReconciliationTest extends SettlementTestBase {

    @Autowired ReconciliationItemRepository items;

    private Payout sentPayout(LocalDate day, long amount) {
        Payout p = new Payout(UUID.randomUUID(), "INR", day, amount);
        p.markBooked(UUID.randomUUID());
        p.markSent();
        return payouts.save(p);
    }

    private String statement(String name, String... lines) throws Exception {
        Path dir = DATA_DIR.resolve("statements");
        Files.createDirectories(dir);
        Files.writeString(dir.resolve(name), "reference,amount,currency\n" + String.join("\n", lines) + "\n");
        return name;
    }

    private List<ReconciliationItem> itemsOf(ReconciliationRun run, ItemType type) {
        return items.findByRunIdAndTypeOrderByReferenceAsc(run.getId(), type);
    }

    @Test
    void everyKindOfDiscrepancyIsReported() throws Exception {
        LocalDate day = nextDate();
        Payout exact = sentPayout(day, 10_000);
        Payout wrongAmount = sentPayout(day, 20_000);
        Payout notOnStatement = sentPayout(day, 30_000);
        Payout paidTwice = sentPayout(day, 40_000);
        UUID stranger = UUID.randomUUID();
        String file = statement("mixed-" + UUID.randomUUID() + ".csv",
                exact.getId() + ",10000,INR",
                wrongAmount.getId() + ",19000,INR",
                paidTwice.getId() + ",40000,INR",
                paidTwice.getId() + ",40000,INR",
                stranger + ",5000,INR",
                "this line is garbage");

        ReconciliationRun run = service.reconcile(file);

        assertEquals(RunStatus.COMPLETED, run.getStatus());
        assertEquals(5, run.getLinesRead(), "five good lines");
        assertEquals(1, run.getLinesSkipped(), "the garbage line was skipped, not fatal");
        assertEquals(1, run.getMatched());
        assertEquals(1, run.getAmountMismatch());
        assertEquals(1, run.getMissingInBank());
        assertEquals(1, run.getUnknownInBank());
        assertEquals(1, run.getDuplicateInBank());
        assertEquals(4, run.exceptions());

        ReconciliationItem mismatch = itemsOf(run, ItemType.AMOUNT_MISMATCH).get(0);
        assertEquals(wrongAmount.getId(), mismatch.getPayoutId());
        assertEquals(20_000L, mismatch.getExpectedAmount());
        assertEquals(19_000L, mismatch.getActualAmount());

        ReconciliationItem dup = itemsOf(run, ItemType.DUPLICATE_IN_BANK).get(0);
        assertEquals(40_000L, dup.getExpectedAmount());
        assertEquals(80_000L, dup.getActualAmount(), "the bank moved twice what we asked for");

        assertEquals(notOnStatement.getId(), itemsOf(run, ItemType.MISSING_IN_BANK).get(0).getPayoutId());
        assertEquals(stranger.toString(), itemsOf(run, ItemType.UNKNOWN_IN_BANK).get(0).getReference());

        assertEquals(PayoutStatus.SETTLED, payouts.findById(exact.getId()).orElseThrow().getStatus());
        for (Payout untouched : List.of(wrongAmount, notOnStatement, paidTwice)) {
            assertEquals(PayoutStatus.SENT, payouts.findById(untouched.getId()).orElseThrow().getStatus(),
                    "only a clean match settles a payout");
        }
    }

    @Test
    void aCleanStatementSettlesEverything() {
        LocalDate day = nextDate();
        List<Payout> sent = List.of(sentPayout(day, 11_000), sentPayout(day, 22_000), sentPayout(day, 33_000));

        String file = service.generateStatement(day, "INR");
        ReconciliationRun run = service.reconcile(file);

        assertEquals(3, run.getMatched());
        assertEquals(0, run.exceptions());
        for (Payout p : sent) {
            assertEquals(PayoutStatus.SETTLED, payouts.findById(p.getId()).orElseThrow().getStatus());
        }
    }

    @Test
    void aSettledPayoutOnALaterStatementIsFlaggedAsADuplicate() {
        LocalDate day = nextDate();
        Payout p = sentPayout(day, 15_000);
        String file = service.generateStatement(day, "INR");

        ReconciliationRun first = service.reconcile(file);
        ReconciliationRun again = service.reconcile(file);

        assertEquals(1, first.getMatched());
        assertEquals(0, again.getMatched());
        assertEquals(1, again.getDuplicateInBank());
        ReconciliationItem item = itemsOf(again, ItemType.DUPLICATE_IN_BANK).get(0);
        assertEquals(p.getId(), item.getPayoutId());
        assertTrue(item.getDetail().contains("already settled"));
    }

    @Test
    void aBankPaymentForAPayoutWeNeverSentIsFlagged() throws Exception {
        Payout neverSent = payouts.save(new Payout(UUID.randomUUID(), "INR", nextDate(), 9_000));
        String file = statement("unsent-" + UUID.randomUUID() + ".csv", neverSent.getId() + ",9000,INR");

        ReconciliationRun run = service.reconcile(file);

        assertEquals(1, run.getUnknownInBank());
        assertEquals(0, run.getMatched());
        assertTrue(itemsOf(run, ItemType.UNKNOWN_IN_BANK).get(0).getDetail().contains("PENDING"));
        assertEquals(PayoutStatus.PENDING, payouts.findById(neverSent.getId()).orElseThrow().getStatus());
    }

    @Test
    void theStatementNameMayNotEscapeTheStatementsFolder() {
        for (String bad : List.of("../payouts/anything.csv", DATA_DIR.resolve("payouts").toString(), "..")) {
            PayGridException e = assertThrows(PayGridException.class, () -> service.reconcile(bad), bad);
            assertEquals("INVALID_STATEMENT_FILE", e.code(), bad);
        }
    }

    @Test
    void aMissingStatementFileIs404() {
        PayGridException e = assertThrows(PayGridException.class, () -> service.reconcile("does-not-exist.csv"));
        assertEquals("NOT_FOUND", e.code());
    }
}
