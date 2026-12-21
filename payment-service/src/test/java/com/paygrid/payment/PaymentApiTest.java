package com.paygrid.payment;

import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.util.UUID;

import static org.hamcrest.Matchers.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
class PaymentApiTest {

    @Autowired MockMvc mvc;

    private static String body(long amount) {
        return "{\"amount\":" + amount + ",\"currency\":\"INR\",\"description\":\"Order 42\"}";
    }

    private MvcResult create(UUID merchant, String key, String json) throws Exception {
        return mvc.perform(post("/api/v1/payments")
                        .header("X-Merchant-Id", merchant.toString())
                        .header("Idempotency-Key", key)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json))
                .andReturn();
    }

    private String idOf(MvcResult r) throws Exception {
        return JsonPath.read(r.getResponse().getContentAsString(), "$.id");
    }

    @Test
    void createReturns201WithStatusCreated() throws Exception {
        UUID m = UUID.randomUUID();
        mvc.perform(post("/api/v1/payments")
                        .header("X-Merchant-Id", m.toString())
                        .header("Idempotency-Key", "k-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body(49900)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status", is("CREATED")))
                .andExpect(jsonPath("$.amount", is(49900)))
                .andExpect(jsonPath("$.merchantId", is(m.toString())));
    }

    @Test
    void sameKeySameBodyReplaysTheOriginalPayment() throws Exception {
        UUID m = UUID.randomUUID();
        MvcResult first = create(m, "dup-key", body(1000));
        MvcResult second = create(m, "dup-key", body(1000));

        org.junit.jupiter.api.Assertions.assertEquals(201, first.getResponse().getStatus());
        org.junit.jupiter.api.Assertions.assertEquals(200, second.getResponse().getStatus());
        org.junit.jupiter.api.Assertions.assertEquals("true", second.getResponse().getHeader("Idempotent-Replayed"));
        org.junit.jupiter.api.Assertions.assertEquals(idOf(first), idOf(second));
    }

    @Test
    void sameKeyDifferentBodyIsRejected() throws Exception {
        UUID m = UUID.randomUUID();
        create(m, "reuse-key", body(1000));
        mvc.perform(post("/api/v1/payments")
                        .header("X-Merchant-Id", m.toString())
                        .header("Idempotency-Key", "reuse-key")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body(2000)))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code", is("IDEMPOTENCY_KEY_REUSED")));
    }

    @Test
    void fullLifecycleIsRecordedInTheAuditTrail() throws Exception {
        UUID m = UUID.randomUUID();
        String id = idOf(create(m, "life-1", body(5000)));

        for (String step : new String[]{"authorize", "capture", "refund"}) {
            mvc.perform(post("/api/v1/payments/" + id + "/" + step).header("X-Merchant-Id", m.toString()))
                    .andExpect(status().isOk());
        }

        mvc.perform(get("/api/v1/payments/" + id).header("X-Merchant-Id", m.toString()))
                .andExpect(jsonPath("$.status", is("REFUNDED")));

        mvc.perform(get("/api/v1/payments/" + id + "/events").header("X-Merchant-Id", m.toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(4)))
                .andExpect(jsonPath("$[0].to", is("CREATED")))
                .andExpect(jsonPath("$[1].to", is("AUTHORIZED")))
                .andExpect(jsonPath("$[2].to", is("CAPTURED")))
                .andExpect(jsonPath("$[3].to", is("REFUNDED")));
    }

    @Test
    void illegalTransitionReturns409() throws Exception {
        UUID m = UUID.randomUUID();
        String id = idOf(create(m, "bad-1", body(5000)));

        mvc.perform(post("/api/v1/payments/" + id + "/capture").header("X-Merchant-Id", m.toString()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code", is("INVALID_TRANSITION")));
    }

    @Test
    void failedPaymentStoresReasonAndIsTerminal() throws Exception {
        UUID m = UUID.randomUUID();
        String id = idOf(create(m, "fail-1", body(5000)));

        mvc.perform(post("/api/v1/payments/" + id + "/fail")
                        .header("X-Merchant-Id", m.toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"insufficient funds\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status", is("FAILED")))
                .andExpect(jsonPath("$.failureReason", is("insufficient funds")));

        mvc.perform(post("/api/v1/payments/" + id + "/authorize").header("X-Merchant-Id", m.toString()))
                .andExpect(status().isConflict());
    }

    @Test
    void anotherMerchantCannotSeeOrChangeThePayment() throws Exception {
        UUID owner = UUID.randomUUID();
        UUID intruder = UUID.randomUUID();
        String id = idOf(create(owner, "tenant-1", body(5000)));

        mvc.perform(get("/api/v1/payments/" + id).header("X-Merchant-Id", intruder.toString()))
                .andExpect(status().isNotFound());
        mvc.perform(post("/api/v1/payments/" + id + "/authorize").header("X-Merchant-Id", intruder.toString()))
                .andExpect(status().isNotFound());
    }

    @Test
    void sameIdempotencyKeyForDifferentMerchantsCreatesSeparatePayments() throws Exception {
        String a = idOf(create(UUID.randomUUID(), "shared-key", body(100)));
        String b = idOf(create(UUID.randomUUID(), "shared-key", body(100)));
        org.junit.jupiter.api.Assertions.assertNotEquals(a, b);
    }

    @Test
    void listFiltersByStatusAndPaginates() throws Exception {
        UUID m = UUID.randomUUID();
        String first = idOf(create(m, "l-1", body(100)));
        create(m, "l-2", body(200));
        create(m, "l-3", body(300));
        mvc.perform(post("/api/v1/payments/" + first + "/authorize").header("X-Merchant-Id", m.toString()));

        mvc.perform(get("/api/v1/payments").header("X-Merchant-Id", m.toString()).param("size", "2"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total", is(3)))
                .andExpect(jsonPath("$.items", hasSize(2)));

        mvc.perform(get("/api/v1/payments").header("X-Merchant-Id", m.toString()).param("status", "AUTHORIZED"))
                .andExpect(jsonPath("$.total", is(1)));
    }

    @Test
    void validationRejectsBadInput() throws Exception {
        UUID m = UUID.randomUUID();
        mvc.perform(post("/api/v1/payments")
                        .header("X-Merchant-Id", m.toString()).header("Idempotency-Key", "v-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"amount\":0,\"currency\":\"INR\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code", is("VALIDATION_FAILED")));

        mvc.perform(post("/api/v1/payments")
                        .header("X-Merchant-Id", m.toString()).header("Idempotency-Key", "v-2")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"amount\":100,\"currency\":\"XYZ\"}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void missingIdempotencyKeyIs400() throws Exception {
        mvc.perform(post("/api/v1/payments")
                        .header("X-Merchant-Id", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body(100)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code", is("MISSING_HEADER")));
    }

    @Test
    void fraudVerdictIsVisibleAfterAuthorizeAndNotBefore() throws Exception {
        UUID m = UUID.randomUUID();
        String id = idOf(create(m, "r-1", body(49900)));

        mvc.perform(get("/api/v1/payments/" + id + "/risk").header("X-Merchant-Id", m.toString()))
                .andExpect(status().isNotFound());

        mvc.perform(post("/api/v1/payments/" + id + "/authorize").header("X-Merchant-Id", m.toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status", is("AUTHORIZED")));

        mvc.perform(get("/api/v1/payments/" + id + "/risk").header("X-Merchant-Id", m.toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.decision", is("ALLOW")))
                .andExpect(jsonPath("$.score", is(0)))
                .andExpect(jsonPath("$.hits", hasSize(0)));
    }
}
