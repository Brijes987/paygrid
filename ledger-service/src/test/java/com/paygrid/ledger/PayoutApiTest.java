package com.paygrid.ledger;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

import java.util.UUID;

import static org.hamcrest.Matchers.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** What settlement-service needs from the ledger: list who is owed money, and book a payout idempotently. */
@SpringBootTest
@AutoConfigureMockMvc
class PayoutApiTest {

    @Autowired MockMvc mvc;

    /** A capture of 100000 gives the merchant 98000 (2% fee), so the merchant is owed 98000. */
    private UUID merchantOwed98000() throws Exception {
        UUID merchant = UUID.randomUUID();
        mvc.perform(post("/api/v1/ledger/payments/capture").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"paymentId\":\"" + UUID.randomUUID() + "\",\"merchantId\":\"" + merchant
                                + "\",\"amount\":100000,\"currency\":\"INR\"}"))
                .andExpect(status().isCreated());
        return merchant;
    }

    private String payoutJson(UUID payoutId, UUID merchant, long amount) {
        return "{\"payoutId\":\"" + payoutId + "\",\"merchantId\":\"" + merchant + "\",\"amount\":" + amount
                + ",\"currency\":\"INR\"}";
    }

    private String payable(UUID merchant) throws Exception {
        return mvc.perform(get("/api/v1/ledger/accounts").param("code", "MERCHANT:" + merchant + ":PAYABLE:INR"))
                .andReturn().getResponse().getContentAsString();
    }

    @Test
    void payableListShowsMerchantsOwedAtLeastTheMinimum() throws Exception {
        UUID merchant = merchantOwed98000();

        mvc.perform(get("/api/v1/ledger/accounts/payable").param("currency", "INR").param("minBalance", "98000"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[?(@.merchantId=='" + merchant + "')].balance", contains(98000)));

        mvc.perform(get("/api/v1/ledger/accounts/payable").param("currency", "INR").param("minBalance", "98001"))
                .andExpect(jsonPath("$[?(@.merchantId=='" + merchant + "')]", hasSize(0)));

        mvc.perform(get("/api/v1/ledger/accounts/payable").param("currency", "USD").param("minBalance", "1"))
                .andExpect(jsonPath("$[?(@.merchantId=='" + merchant + "')]", hasSize(0)));
    }

    @Test
    void payableListNeverContainsPlatformAccounts() throws Exception {
        merchantOwed98000();
        mvc.perform(get("/api/v1/ledger/accounts/payable").param("currency", "INR"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[*].merchantId", everyItem(notNullValue())));
    }

    @Test
    void aPayoutMovesMoneyOutOfTheMerchantPayableAndKeepsTheBooksBalanced() throws Exception {
        UUID merchant = merchantOwed98000();
        UUID payoutId = UUID.randomUUID();

        mvc.perform(post("/api/v1/ledger/payouts").contentType(MediaType.APPLICATION_JSON)
                        .content(payoutJson(payoutId, merchant, 98000)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.reference", is("payout:" + payoutId)))
                .andExpect(jsonPath("$.entries", hasSize(2)));

        org.junit.jupiter.api.Assertions.assertTrue(payable(merchant).contains("\"balance\":0"));
        mvc.perform(get("/api/v1/ledger/trial-balance"))
                .andExpect(jsonPath("$[*].balanced", everyItem(is(true))));
    }

    @Test
    void repeatingAPayoutIsAReplayNotASecondPayment() throws Exception {
        UUID merchant = merchantOwed98000();
        UUID payoutId = UUID.randomUUID();
        String body = payoutJson(payoutId, merchant, 40000);

        mvc.perform(post("/api/v1/ledger/payouts").contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isCreated());
        mvc.perform(post("/api/v1/ledger/payouts").contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk())
                .andExpect(header().string("Idempotent-Replayed", "true"));

        org.junit.jupiter.api.Assertions.assertTrue(payable(merchant).contains("\"balance\":58000"),
                "only one payout of 40000 came out of 98000");
    }

    @Test
    void aPayoutLargerThanTheBalanceIsRefused() throws Exception {
        UUID merchant = merchantOwed98000();
        mvc.perform(post("/api/v1/ledger/payouts").contentType(MediaType.APPLICATION_JSON)
                        .content(payoutJson(UUID.randomUUID(), merchant, 98001)))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code", is("INSUFFICIENT_FUNDS")));
    }

    @Test
    void aPayoutForAnUnknownMerchantIs404() throws Exception {
        mvc.perform(post("/api/v1/ledger/payouts").contentType(MediaType.APPLICATION_JSON)
                        .content(payoutJson(UUID.randomUUID(), UUID.randomUUID(), 100)))
                .andExpect(status().isNotFound());
    }
}
