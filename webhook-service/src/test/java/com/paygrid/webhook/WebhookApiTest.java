package com.paygrid.webhook;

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
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
class WebhookApiTest {

    @Autowired MockMvc mvc;

    private MvcResult register(UUID merchant, String url) throws Exception {
        return mvc.perform(post("/api/v1/webhooks/endpoints")
                        .header("X-Merchant-Id", merchant.toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"url\":\"" + url + "\"}"))
                .andReturn();
    }

    @Test
    void registeringAnEndpointReturnsTheSecretOnce() throws Exception {
        UUID m = UUID.randomUUID();
        mvc.perform(post("/api/v1/webhooks/endpoints")
                        .header("X-Merchant-Id", m.toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"url\":\"http://127.0.0.1:9000/hook\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.secret", startsWith("whsec_")))
                .andExpect(jsonPath("$.active", is(true)));

        mvc.perform(get("/api/v1/webhooks/endpoints").header("X-Merchant-Id", m.toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(1)))
                .andExpect(jsonPath("$[0].secret").doesNotExist());
    }

    @Test
    void anInvalidUrlIsRejected() throws Exception {
        UUID m = UUID.randomUUID();
        mvc.perform(post("/api/v1/webhooks/endpoints")
                        .header("X-Merchant-Id", m.toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"url\":\"ftp://example.com/hook\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code", is("INVALID_WEBHOOK_URL")));

        mvc.perform(post("/api/v1/webhooks/endpoints")
                        .header("X-Merchant-Id", m.toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"url\":\"\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code", is("VALIDATION_FAILED")));
    }

    @Test
    void aMerchantMayHaveAtMostFiveActiveEndpoints() throws Exception {
        UUID m = UUID.randomUUID();
        for (int i = 0; i < 5; i++) {
            org.junit.jupiter.api.Assertions.assertEquals(201, register(m, "http://127.0.0.1:9000/h" + i)
                    .getResponse().getStatus());
        }
        mvc.perform(post("/api/v1/webhooks/endpoints")
                        .header("X-Merchant-Id", m.toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"url\":\"http://127.0.0.1:9000/h6\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code", is("ENDPOINT_LIMIT_REACHED")));
    }

    @Test
    void deactivatingAnEndpointKeepsItListedButInactive() throws Exception {
        UUID m = UUID.randomUUID();
        String id = JsonPath.read(register(m, "http://127.0.0.1:9000/hook").getResponse().getContentAsString(), "$.id");

        mvc.perform(delete("/api/v1/webhooks/endpoints/" + id).header("X-Merchant-Id", m.toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.active", is(false)));

        mvc.perform(get("/api/v1/webhooks/endpoints").header("X-Merchant-Id", m.toString()))
                .andExpect(jsonPath("$[0].active", is(false)));
    }

    @Test
    void merchantsCannotTouchEachOthersEndpoints() throws Exception {
        UUID owner = UUID.randomUUID();
        UUID intruder = UUID.randomUUID();
        String id = JsonPath.read(register(owner, "http://127.0.0.1:9000/hook").getResponse().getContentAsString(), "$.id");

        mvc.perform(delete("/api/v1/webhooks/endpoints/" + id).header("X-Merchant-Id", intruder.toString()))
                .andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/webhooks/endpoints").header("X-Merchant-Id", intruder.toString()))
                .andExpect(jsonPath("$", hasSize(0)));
    }

    @Test
    void theMerchantHeaderIsRequired() throws Exception {
        mvc.perform(get("/api/v1/webhooks/endpoints"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code", is("MISSING_HEADER")));
    }
}
