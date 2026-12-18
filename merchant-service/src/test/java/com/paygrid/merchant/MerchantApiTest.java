package com.paygrid.merchant;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

import static org.hamcrest.Matchers.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
class MerchantApiTest {

    @Autowired MockMvc mvc;

    @Test
    void registerThenAuthenticateWithReturnedKey() throws Exception {
        String res = mvc.perform(post("/api/v1/merchants").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Acme\",\"email\":\"acme@example.com\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.apiKey", startsWith("pg_live_")))
                .andReturn().getResponse().getContentAsString();

        String key = res.replaceAll(".*\"apiKey\":\"([^\"]+)\".*", "$1");

        mvc.perform(post("/api/v1/merchants/internal/authenticate").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"apiKey\":\"" + key + "\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.name", is("Acme")));
    }

    @Test
    void duplicateEmailIsRejected() throws Exception {
        String body = "{\"name\":\"Dup\",\"email\":\"dup@example.com\"}";
        mvc.perform(post("/api/v1/merchants").contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isCreated());
        mvc.perform(post("/api/v1/merchants").contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code", is("EMAIL_TAKEN")));
    }

    @Test
    void wrongKeyIsUnauthorized() throws Exception {
        mvc.perform(post("/api/v1/merchants/internal/authenticate").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"apiKey\":\"pg_live_nope\"}"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void validationFailsOnBadEmail() throws Exception {
        mvc.perform(post("/api/v1/merchants").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"X\",\"email\":\"not-an-email\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code", is("VALIDATION_FAILED")));
    }
}
