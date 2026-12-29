package com.paygrid.ledger;

import com.jayway.jsonpath.JsonPath;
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

/** Chargebacks: the money is held while the dispute is open, then goes back to the merchant or to the cardholder. */
@SpringBootTest
@AutoConfigureMockMvc
class DisputeApiTest {

    @Autowired MockMvc mvc;

    private static final String JSON = MediaType.APPLICATION_JSON_VALUE;

    /** A capture of 100000 leaves the merchant owed 98000 (2% fee). */
    private record Sale(UUID paymentId, UUID merchantId) {}

    private Sale sale() throws Exception {
        Sale s = new Sale(UUID.randomUUID(), UUID.randomUUID());
        mvc.perform(post("/api/v1/ledger/payments/capture").contentType(JSON)
                        .content("{\"paymentId\":\"" + s.paymentId + "\",\"merchantId\":\"" + s.merchantId
                                + "\",\"amount\":100000,\"currency\":\"INR\"}"))
                .andExpect(status().isCreated());
        return s;
    }

    private String openJson(Sale s, long amount) {
        return "{\"paymentId\":\"" + s.paymentId + "\",\"merchantId\":\"" + s.merchantId + "\",\"amount\":" + amount
                + ",\"currency\":\"INR\",\"reason\":\"FRAUDULENT\"}";
    }

    private UUID open(Sale s, long amount) throws Exception {
        String body = mvc.perform(post("/api/v1/ledger/disputes").contentType(JSON).content(openJson(s, amount)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("NEEDS_RESPONSE"))
                .andReturn().getResponse().getContentAsString();
        return UUID.fromString(JsonPath.read(body, "$.id"));
    }

    private void resolve(UUID id, String outcome, int expected) throws Exception {
        mvc.perform(post("/api/v1/ledger/disputes/" + id + "/resolve").contentType(JSON)
                        .content("{\"outcome\":\"" + outcome + "\"}"))
                .andExpect(status().is(expected));
    }

    private int balance(String code) throws Exception {
        String body = mvc.perform(get("/api/v1/ledger/accounts").param("code", code))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        return JsonPath.read(body, "$.balance");
    }

    private int payable(UUID merchant) throws Exception {
        return balance("MERCHANT:" + merchant + ":PAYABLE:INR");
    }

    private void booksBalance() throws Exception {
        mvc.perform(get("/api/v1/ledger/trial-balance"))
                .andExpect(jsonPath("$[*].balanced", everyItem(is(true))));
    }

    @Test
    void openingADisputeHoldsTheMoneySoItCannotBePaidOut() throws Exception {
        Sale s = sale();
        open(s, 30000);

        org.junit.jupiter.api.Assertions.assertEquals(68000, payable(s.merchantId));
        booksBalance();
    }

    @Test
    void winningGivesTheMoneyBackToTheMerchant() throws Exception {
        Sale s = sale();
        UUID id = open(s, 30000);

        resolve(id, "WON", 200);

        org.junit.jupiter.api.Assertions.assertEquals(98000, payable(s.merchantId));
        mvc.perform(get("/api/v1/ledger/disputes/" + id))
                .andExpect(jsonPath("$.status").value("WON"))
                .andExpect(jsonPath("$.closedAt").exists());
        booksBalance();
    }

    @Test
    void losingSendsTheMoneyToTheCardholderAndTheMerchantStaysShort() throws Exception {
        Sale s = sale();
        UUID id = open(s, 30000);

        resolve(id, "LOST", 200);

        org.junit.jupiter.api.Assertions.assertEquals(68000, payable(s.merchantId));
        booksBalance();
    }

    @Test
    void theDecisionCanBeRepeatedButNotReversed() throws Exception {
        Sale s = sale();
        UUID id = open(s, 30000);
        resolve(id, "LOST", 200);

        resolve(id, "LOST", 200);   // same decision again: nothing new is booked
        resolve(id, "WON", 409);    // the opposite one is refused
        org.junit.jupiter.api.Assertions.assertEquals(68000, payable(s.merchantId));
    }

    @Test
    void aDecisionMustBeWonOrLost() throws Exception {
        Sale s = sale();
        UUID id = open(s, 30000);
        resolve(id, "UNDER_REVIEW", 400);
    }

    @Test
    void whenTheMerchantWasAlreadyPaidTheShortfallBecomesAReceivable() throws Exception {
        Sale s = sale();
        mvc.perform(post("/api/v1/ledger/payouts").contentType(JSON)
                        .content("{\"payoutId\":\"" + UUID.randomUUID() + "\",\"merchantId\":\"" + s.merchantId
                                + "\",\"amount\":98000,\"currency\":\"INR\"}"))
                .andExpect(status().isCreated());
        org.junit.jupiter.api.Assertions.assertEquals(0, payable(s.merchantId));

        UUID id = open(s, 20000);

        mvc.perform(get("/api/v1/ledger/disputes/" + id))
                .andExpect(jsonPath("$.heldFromPayable").value(0))
                .andExpect(jsonPath("$.heldFromReceivable").value(20000));
        org.junit.jupiter.api.Assertions.assertEquals(20000, balance("MERCHANT:" + s.merchantId + ":RECEIVABLE:INR"));
        org.junit.jupiter.api.Assertions.assertEquals(0, payable(s.merchantId));

        resolve(id, "WON", 200);
        org.junit.jupiter.api.Assertions.assertEquals(0, balance("MERCHANT:" + s.merchantId + ":RECEIVABLE:INR"));
        booksBalance();
    }

    @Test
    void aSplitHoldTakesWhatTheMerchantHasAndOwesTheRest() throws Exception {
        Sale s = sale();
        mvc.perform(post("/api/v1/ledger/payouts").contentType(JSON)
                        .content("{\"payoutId\":\"" + UUID.randomUUID() + "\",\"merchantId\":\"" + s.merchantId
                                + "\",\"amount\":90000,\"currency\":\"INR\"}"))
                .andExpect(status().isCreated());   // 8000 still owed to the merchant

        UUID id = open(s, 20000);

        mvc.perform(get("/api/v1/ledger/disputes/" + id))
                .andExpect(jsonPath("$.heldFromPayable").value(8000))
                .andExpect(jsonPath("$.heldFromReceivable").value(12000));
        resolve(id, "WON", 200);
        org.junit.jupiter.api.Assertions.assertEquals(8000, payable(s.merchantId));
        org.junit.jupiter.api.Assertions.assertEquals(0, balance("MERCHANT:" + s.merchantId + ":RECEIVABLE:INR"));
        booksBalance();
    }

    @Test
    void onlyOneOpenDisputePerPayment() throws Exception {
        Sale s = sale();
        open(s, 10000);

        mvc.perform(post("/api/v1/ledger/disputes").contentType(JSON).content(openJson(s, 5000)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("DISPUTE_ALREADY_OPEN"));
    }

    @Test
    void youCannotDisputeMoreThanWasPaidAndLostDisputesUseItUp() throws Exception {
        Sale s = sale();
        mvc.perform(post("/api/v1/ledger/disputes").contentType(JSON).content(openJson(s, 100001)))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("DISPUTE_EXCEEDS_PAYMENT"));

        UUID id = open(s, 30000);
        resolve(id, "LOST", 200);

        mvc.perform(post("/api/v1/ledger/disputes").contentType(JSON).content(openJson(s, 80000)))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("DISPUTE_EXCEEDS_PAYMENT"));
        open(s, 70000);
    }

    @Test
    void aWonDisputeFreesThePaymentForANewOne() throws Exception {
        Sale s = sale();
        resolve(open(s, 30000), "WON", 200);
        open(s, 30000);
    }

    @Test
    void thePaymentMustBeCapturedAndBelongToTheMerchant() throws Exception {
        Sale s = sale();
        Sale stranger = new Sale(UUID.randomUUID(), UUID.randomUUID());
        mvc.perform(post("/api/v1/ledger/disputes").contentType(JSON).content(openJson(stranger, 100)))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("PAYMENT_NOT_CAPTURED"));

        Sale wrongMerchant = new Sale(s.paymentId, UUID.randomUUID());
        mvc.perform(post("/api/v1/ledger/disputes").contentType(JSON).content(openJson(wrongMerchant, 100)))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("PAYMENT_MERCHANT_MISMATCH"));
    }

    @Test
    void aMerchantSeesAndAnswersOnlyItsOwnDisputes() throws Exception {
        Sale mine = sale();
        Sale other = sale();
        UUID myId = open(mine, 30000);
        UUID otherId = open(other, 10000);

        mvc.perform(get("/api/v1/disputes").header("X-Merchant-Id", mine.merchantId.toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(1)))
                .andExpect(jsonPath("$[0].id").value(myId.toString()))
                .andExpect(jsonPath("$[0].amount").value(30000))
                .andExpect(jsonPath("$[0].merchantId").doesNotExist())
                .andExpect(jsonPath("$[0].holdTransactionId").doesNotExist());

        mvc.perform(get("/api/v1/disputes/" + otherId).header("X-Merchant-Id", mine.merchantId.toString()))
                .andExpect(status().isNotFound());
        mvc.perform(post("/api/v1/disputes/" + otherId + "/evidence").header("X-Merchant-Id", mine.merchantId.toString())
                        .contentType(JSON).content("{\"text\":\"not mine\"}"))
                .andExpect(status().isNotFound());
    }

    @Test
    void evidenceMovesTheDisputeToReviewOnce() throws Exception {
        Sale s = sale();
        UUID id = open(s, 30000);
        String merchant = s.merchantId.toString();

        mvc.perform(post("/api/v1/disputes/" + id + "/evidence").header("X-Merchant-Id", merchant)
                        .contentType(JSON).content("{\"text\":\"Delivered on 3 Dec, tracking AB123, signed by customer.\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UNDER_REVIEW"))
                .andExpect(jsonPath("$.evidence").value(startsWith("Delivered")));

        mvc.perform(post("/api/v1/disputes/" + id + "/evidence").header("X-Merchant-Id", merchant)
                        .contentType(JSON).content("{\"text\":\"again\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("EVIDENCE_ALREADY_SUBMITTED"));

        resolve(id, "WON", 200);   // a dispute under review can still be decided

        mvc.perform(get("/api/v1/disputes").header("X-Merchant-Id", merchant).param("status", "WON"))
                .andExpect(jsonPath("$", hasSize(1)));
        mvc.perform(get("/api/v1/disputes").header("X-Merchant-Id", merchant).param("status", "LOST"))
                .andExpect(jsonPath("$", hasSize(0)));
    }

    @Test
    void evidenceIsRefusedOnceTheDisputeIsDecided() throws Exception {
        Sale s = sale();
        UUID id = open(s, 30000);
        resolve(id, "LOST", 200);

        mvc.perform(post("/api/v1/disputes/" + id + "/evidence").header("X-Merchant-Id", s.merchantId.toString())
                        .contentType(JSON).content("{\"text\":\"too late\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("DISPUTE_CLOSED"));
    }

    @Test
    void badInputIsRejected() throws Exception {
        Sale s = sale();
        mvc.perform(get("/api/v1/disputes").header("X-Merchant-Id", s.merchantId.toString()).param("size", "0"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_SIZE"));
        mvc.perform(post("/api/v1/disputes/" + UUID.randomUUID() + "/evidence")
                        .header("X-Merchant-Id", s.merchantId.toString())
                        .contentType(JSON).content("{\"text\":\"   \"}"))
                .andExpect(status().isBadRequest());
    }
}
