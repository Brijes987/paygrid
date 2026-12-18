package com.paygrid.ledger;

import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;

import java.util.UUID;

import static org.hamcrest.Matchers.*;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
class LedgerApiTest {

    @Autowired MockMvc mvc;

    private String createAccount(String code, String type, boolean allowNegative) throws Exception {
        String json = "{\"code\":\"" + code + "\",\"name\":\"test\",\"type\":\"" + type
                + "\",\"currency\":\"INR\",\"allowNegative\":" + allowNegative + "}";
        String res = mvc.perform(post("/api/v1/ledger/accounts").contentType(MediaType.APPLICATION_JSON).content(json))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        return JsonPath.read(res, "$.id");
    }

    private static String entry(String accountId, String direction, long amount) {
        return "{\"accountId\":\"" + accountId + "\",\"direction\":\"" + direction
                + "\",\"amount\":" + amount + ",\"currency\":\"INR\"}";
    }

    private ResultActions postTx(String reference, String... entries) throws Exception {
        String json = "{\"reference\":\"" + reference + "\",\"description\":\"test\",\"entries\":["
                + String.join(",", entries) + "]}";
        return mvc.perform(post("/api/v1/ledger/transactions").contentType(MediaType.APPLICATION_JSON).content(json));
    }

    private long balance(String accountId) throws Exception {
        String res = mvc.perform(get("/api/v1/ledger/accounts/" + accountId))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        return ((Number) JsonPath.read(res, "$.balance")).longValue();
    }

    private static String uid() { return UUID.randomUUID().toString(); }

    @Test
    void createAccountThenFetchIt() throws Exception {
        String code = "ACC-" + uid();
        String id = createAccount(code, "LIABILITY", false);
        mvc.perform(get("/api/v1/ledger/accounts/" + id))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code", is(code)))
                .andExpect(jsonPath("$.balance", is(0)));
        mvc.perform(get("/api/v1/ledger/accounts").param("code", code))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id", is(id)));
    }

    @Test
    void duplicateAccountCodeIs409() throws Exception {
        String code = "DUP-" + uid();
        createAccount(code, "ASSET", true);
        mvc.perform(post("/api/v1/ledger/accounts").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"" + code + "\",\"name\":\"x\",\"type\":\"ASSET\",\"currency\":\"INR\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code", is("ACCOUNT_EXISTS")));
    }

    @Test
    void balancedTransactionMovesBalancesOnTheNormalSide() throws Exception {
        String clearing = createAccount("CLR-" + uid(), "ASSET", true);
        String wallet = createAccount("WAL-" + uid(), "LIABILITY", false);

        postTx("fund-" + uid(), entry(clearing, "DEBIT", 1000), entry(wallet, "CREDIT", 1000))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.entries", hasSize(2)));

        assertEquals(1000, balance(clearing));  // asset grows with a debit
        assertEquals(1000, balance(wallet));    // liability grows with a credit
    }

    @Test
    void unbalancedTransactionIsRejectedAndNothingChanges() throws Exception {
        String a = createAccount("A-" + uid(), "ASSET", true);
        String b = createAccount("B-" + uid(), "LIABILITY", false);

        postTx("bad-" + uid(), entry(a, "DEBIT", 1000), entry(b, "CREDIT", 900))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code", is("UNBALANCED_TRANSACTION")));

        assertEquals(0, balance(a));
        assertEquals(0, balance(b));
    }

    @Test
    void overdraftIsRejectedAndTheWholeTransactionRollsBack() throws Exception {
        String wallet = createAccount("WAL-" + uid(), "LIABILITY", false);
        String bank = createAccount("BANK-" + uid(), "ASSET", true);

        // paying out 500 from an empty wallet must fail, and the bank leg must not be applied either
        postTx("overdraft-" + uid(), entry(wallet, "DEBIT", 500), entry(bank, "CREDIT", 500))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code", is("INSUFFICIENT_FUNDS")));

        assertEquals(0, balance(wallet));
        assertEquals(0, balance(bank));
    }

    @Test
    void sameReferenceReplaysAndADifferentBodyIsRejected() throws Exception {
        String a = createAccount("A-" + uid(), "ASSET", true);
        String b = createAccount("B-" + uid(), "LIABILITY", false);
        String ref = "idem-" + uid();

        MvcResult first = postTx(ref, entry(a, "DEBIT", 300), entry(b, "CREDIT", 300))
                .andExpect(status().isCreated()).andReturn();
        MvcResult second = postTx(ref, entry(a, "DEBIT", 300), entry(b, "CREDIT", 300))
                .andExpect(status().isOk())
                .andExpect(header().string("Idempotent-Replayed", "true")).andReturn();

        assertEquals((String) JsonPath.read(first.getResponse().getContentAsString(), "$.id"),
                (String) JsonPath.read(second.getResponse().getContentAsString(), "$.id"));
        assertEquals(300, balance(b));  // applied once, not twice

        postTx(ref, entry(a, "DEBIT", 999), entry(b, "CREDIT", 999))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code", is("REFERENCE_REUSED")));
    }

    @Test
    void unknownAccountIs404() throws Exception {
        String real = createAccount("A-" + uid(), "ASSET", true);
        postTx("ghost-" + uid(), entry(real, "DEBIT", 10), entry(uid(), "CREDIT", 10))
                .andExpect(status().isNotFound());
        assertEquals(0, balance(real));
    }

    @Test
    void captureBooksThreeLegsAndSplitsTheFee() throws Exception {
        UUID merchant = UUID.randomUUID();
        String json = "{\"paymentId\":\"" + uid() + "\",\"merchantId\":\"" + merchant
                + "\",\"amount\":49900,\"currency\":\"INR\"}";

        MvcResult first = mvc.perform(post("/api/v1/ledger/payments/capture")
                        .contentType(MediaType.APPLICATION_JSON).content(json))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.entries", hasSize(3)))
                .andReturn();

        mvc.perform(get("/api/v1/ledger/accounts").param("code", "MERCHANT:" + merchant + ":PAYABLE:INR"))
                .andExpect(jsonPath("$.balance", is(48902)));   // 49900 - 2% fee (998)

        MvcResult replay = mvc.perform(post("/api/v1/ledger/payments/capture")
                        .contentType(MediaType.APPLICATION_JSON).content(json))
                .andExpect(status().isOk())
                .andExpect(header().string("Idempotent-Replayed", "true")).andReturn();
        assertEquals((String) JsonPath.read(first.getResponse().getContentAsString(), "$.id"),
                (String) JsonPath.read(replay.getResponse().getContentAsString(), "$.id"));

        mvc.perform(get("/api/v1/ledger/accounts").param("code", "MERCHANT:" + merchant + ":PAYABLE:INR"))
                .andExpect(jsonPath("$.balance", is(48902)));   // still once
    }

    @Test
    void balanceRebuiltFromEntriesMatchesTheCachedBalance() throws Exception {
        String clearing = createAccount("CLR-" + uid(), "ASSET", true);
        String wallet = createAccount("WAL-" + uid(), "LIABILITY", false);
        postTx("v1-" + uid(), entry(clearing, "DEBIT", 700), entry(wallet, "CREDIT", 700)).andExpect(status().isCreated());
        postTx("v2-" + uid(), entry(wallet, "DEBIT", 200), entry(clearing, "CREDIT", 200)).andExpect(status().isCreated());

        mvc.perform(get("/api/v1/ledger/accounts/" + wallet + "/verify"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.cachedBalance", is(500)))
                .andExpect(jsonPath("$.recomputedBalance", is(500)))
                .andExpect(jsonPath("$.consistent", is(true)));

        mvc.perform(get("/api/v1/ledger/accounts/" + wallet + "/entries"))
                .andExpect(jsonPath("$.total", is(2)));
    }

    @Test
    void trialBalanceIsAlwaysBalanced() throws Exception {
        String a = createAccount("A-" + uid(), "ASSET", true);
        String b = createAccount("B-" + uid(), "LIABILITY", false);
        postTx("tb-" + uid(), entry(a, "DEBIT", 123), entry(b, "CREDIT", 123)).andExpect(status().isCreated());

        mvc.perform(get("/api/v1/ledger/trial-balance"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[?(@.currency == 'INR')].balanced", everyItem(is(true))));
    }
}
