package com.paygrid.settlement;

import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.UUID;

import static org.hamcrest.Matchers.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** The merchant-facing payouts API: scoped to one merchant, and never shows internal ids. */
class MerchantPayoutApiTest extends SettlementTestBase {

    @Test
    void aMerchantSeesOnlyItsOwnPayouts() throws Exception {
        LocalDate day = nextDate();
        UUID a = UUID.randomUUID();
        UUID b = UUID.randomUUID();
        LEDGER.owes(new StubLedger.Owed(a, 64_000), new StubLedger.Owed(b, 12_500));
        service.runPayouts(day, "INR");

        mvc.perform(get("/api/v1/payouts").header("X-Merchant-Id", a))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(1)))
                .andExpect(jsonPath("$[0].amount", is(64000)))
                .andExpect(jsonPath("$[0].status", is("SENT")))
                .andExpect(jsonPath("$[0].merchantId").doesNotExist())
                .andExpect(jsonPath("$[0].ledgerTransactionId").doesNotExist());
        mvc.perform(get("/api/v1/payouts").header("X-Merchant-Id", b))
                .andExpect(jsonPath("$", hasSize(1)))
                .andExpect(jsonPath("$[0].amount", is(12500)));
        mvc.perform(get("/api/v1/payouts").header("X-Merchant-Id", UUID.randomUUID()))
                .andExpect(jsonPath("$", hasSize(0)));
    }

    @Test
    void theListCanBeFilteredByStatusAndLimited() throws Exception {
        UUID m = UUID.randomUUID();
        LEDGER.owes(new StubLedger.Owed(m, 5_000));
        service.runPayouts(nextDate(), "INR");
        LEDGER.owes(new StubLedger.Owed(m, 7_000));
        service.runPayouts(nextDate(), "INR");

        mvc.perform(get("/api/v1/payouts").header("X-Merchant-Id", m))
                .andExpect(jsonPath("$", hasSize(2)))
                .andExpect(jsonPath("$[0].amount", is(7000)));   // newest first
        mvc.perform(get("/api/v1/payouts").header("X-Merchant-Id", m).param("size", "1"))
                .andExpect(jsonPath("$", hasSize(1)));
        mvc.perform(get("/api/v1/payouts").header("X-Merchant-Id", m).param("status", "FAILED"))
                .andExpect(jsonPath("$", hasSize(0)));
        mvc.perform(get("/api/v1/payouts").header("X-Merchant-Id", m).param("status", "SENT"))
                .andExpect(jsonPath("$", hasSize(2)));
    }

    @Test
    void theSummaryShowsWhatIsOwedWhatIsOnItsWayAndWhatWasPaid() throws Exception {
        UUID m = UUID.randomUUID();
        LEDGER.owes(new StubLedger.Owed(m, 64_000));

        mvc.perform(get("/api/v1/payouts/summary").header("X-Merchant-Id", m))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.currency", is("INR")))
                .andExpect(jsonPath("$.payableBalance", is(64000)))
                .andExpect(jsonPath("$.inTransit", is(0)))
                .andExpect(jsonPath("$.paidOut", is(0)))
                .andExpect(jsonPath("$.minimumPayout", is(100)));

        service.runPayouts(nextDate(), "INR");   // 64,000 is now in a payout file sent to the bank

        mvc.perform(get("/api/v1/payouts/summary").header("X-Merchant-Id", m))
                .andExpect(jsonPath("$.inTransit", is(64000)))
                .andExpect(jsonPath("$.paidOut", is(0)));
    }

    @Test
    void aMerchantWithNoLedgerAccountIsOwedNothing() throws Exception {
        mvc.perform(get("/api/v1/payouts/summary").header("X-Merchant-Id", UUID.randomUUID()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.payableBalance", is(0)))
                .andExpect(jsonPath("$.inTransit", is(0)));
    }

    @Test
    void badInputIsRejected() throws Exception {
        UUID m = UUID.randomUUID();
        mvc.perform(get("/api/v1/payouts").header("X-Merchant-Id", m).param("size", "0"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code", is("INVALID_SIZE")));
        mvc.perform(get("/api/v1/payouts/summary").header("X-Merchant-Id", m).param("currency", "XYZ"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code", is("INVALID_CURRENCY")));
    }
}
