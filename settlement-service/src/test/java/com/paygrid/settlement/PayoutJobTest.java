package com.paygrid.settlement;

import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class PayoutJobTest extends SettlementTestBase {

    @Test
    void everyOwedMerchantIsPaidOnceAndTheBankFileListsThem() throws Exception {
        LocalDate day = nextDate();
        UUID m1 = UUID.randomUUID(), m2 = UUID.randomUUID(), tiny = UUID.randomUUID();
        LEDGER.owes(new StubLedger.Owed(m1, 50_000), new StubLedger.Owed(m2, 120_000), new StubLedger.Owed(tiny, 50));

        var summary = service.runPayouts(day, "INR");

        assertEquals("COMPLETED", summary.status());
        assertEquals(2, summary.created(), "the merchant owed 50 is below the minimum payout of 100");
        assertEquals(2L, summary.payoutsByStatus().get("SENT"));
        assertEquals(0L, summary.payoutsByStatus().get("PENDING"));

        List<Payout> all = service.payouts(day, "INR", null);
        assertEquals(2, all.size());
        Payout p1 = all.stream().filter(p -> p.getMerchantId().equals(m1)).findFirst().orElseThrow();
        Payout p2 = all.stream().filter(p -> p.getMerchantId().equals(m2)).findFirst().orElseThrow();
        assertEquals(50_000, p1.getAmount());
        assertEquals(120_000, p2.getAmount());
        assertEquals(PayoutStatus.SENT, p1.getStatus());
        assertNotNull(p1.getLedgerTransactionId());
        assertNotNull(p1.getSentAt());

        assertEquals(1, LEDGER.callsFor(m1));
        assertTrue(LEDGER.bodiesFor(m1).get(0).contains(p1.getId().toString()),
                "the ledger booking carries the payout id, which is what makes it idempotent there");
        assertEquals(0, LEDGER.callsFor(tiny));

        Path file = Path.of(summary.payoutFile());
        assertTrue(Files.isRegularFile(file));
        assertEquals(file.getParent(), DATA_DIR.resolve("payouts"));
        List<String> lines = Files.readAllLines(file);
        assertEquals("reference,merchantId,amount,currency", lines.get(0));
        assertEquals(3, lines.size());
        assertTrue(lines.stream().anyMatch(l -> l.startsWith(p1.getId() + "," + m1 + ",50000,INR")));
        assertTrue(lines.stream().anyMatch(l -> l.startsWith(p2.getId() + "," + m2 + ",120000,INR")));
    }

    @Test
    void runningTwiceTheSameDayPaysNobodyTwice() {
        LocalDate day = nextDate();
        UUID m = UUID.randomUUID();
        LEDGER.owes(new StubLedger.Owed(m, 70_000));

        service.runPayouts(day, "INR");
        var second = service.runPayouts(day, "INR");

        assertEquals("COMPLETED", second.status());
        assertEquals(0, second.created());
        assertNull(second.payoutFile(), "nothing new to send");
        assertEquals(1, service.payouts(day, "INR", null).size());
        assertEquals(1, LEDGER.callsFor(m), "the ledger was asked to pay exactly once");
    }

    @Test
    void aTemporaryLedgerOutageLeavesThePayoutPendingAndTheNextRunFinishesIt() {
        LocalDate day = nextDate();
        UUID m = UUID.randomUUID();
        LEDGER.owes(new StubLedger.Owed(m, 80_000));
        LEDGER.script(m, 503, 503, 503);

        var first = service.runPayouts(day, "INR");

        assertEquals("COMPLETED", first.status(), "an unavailable ledger does not fail the whole job");
        assertEquals(3, LEDGER.callsFor(m), "three attempts, then give up for now");
        assertEquals(1L, first.payoutsByStatus().get("PENDING"));
        assertEquals(0L, first.payoutsByStatus().get("SENT"));
        assertNull(first.payoutFile());

        var second = service.runPayouts(day, "INR");

        assertEquals(0, second.created(), "the payout already exists; it is only finished");
        assertEquals(1L, second.payoutsByStatus().get("SENT"));
        assertEquals(0L, second.payoutsByStatus().get("PENDING"));
        assertEquals(4, LEDGER.callsFor(m));
        List<String> bodies = LEDGER.bodiesFor(m);
        assertEquals(1, bodies.stream().distinct().count(),
                "every attempt carried the same payout id and amount, so the ledger can never pay it twice");
    }

    @Test
    void aPermanentRefusalMarksThePayoutFailedWithoutRetrying() {
        LocalDate day = nextDate();
        UUID m = UUID.randomUUID();
        LEDGER.owes(new StubLedger.Owed(m, 90_000));
        LEDGER.script(m, 422);

        var summary = service.runPayouts(day, "INR");

        assertEquals("COMPLETED", summary.status());
        assertEquals(1, LEDGER.callsFor(m), "a refusal is final, so no retries");
        Payout p = service.payouts(day, "INR", null).get(0);
        assertEquals(PayoutStatus.FAILED, p.getStatus());
        assertTrue(p.getFailureReason().contains("INSUFFICIENT_FUNDS"), p.getFailureReason());
        assertNull(summary.payoutFile());
    }

    @Test
    void laterCapturesGoIntoANewDaysPayout() {
        LocalDate day1 = nextDate();
        LocalDate day2 = nextDate();
        UUID m = UUID.randomUUID();

        LEDGER.owes(new StubLedger.Owed(m, 50_000));
        service.runPayouts(day1, "INR");
        LEDGER.owes(new StubLedger.Owed(m, 30_000));
        service.runPayouts(day2, "INR");

        assertEquals(50_000, service.payouts(day1, "INR", null).get(0).getAmount());
        assertEquals(30_000, service.payouts(day2, "INR", null).get(0).getAmount());
        assertEquals(2, LEDGER.callsFor(m));
    }
}
