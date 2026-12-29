package com.paygrid.merchant;

import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.time.Instant;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** Signing in to the dashboard: passwords, the session cookie, and what happens after wrong guesses. */
@SpringBootTest
@AutoConfigureMockMvc
class AuthApiTest {

    @Autowired MockMvc mvc;
    @Autowired LoginSessionRepository sessions;
    @Autowired MerchantUserRepository users;

    private static final String JSON = MediaType.APPLICATION_JSON_VALUE;
    private static final String PASSWORD = "correct horse battery";

    private String email() { return "user-" + UUID.randomUUID() + "@example.com"; }

    private String signUp(String email) throws Exception {
        return mvc.perform(post("/api/v1/merchants").contentType(JSON)
                        .content("{\"name\":\"Acme\",\"email\":\"" + email + "\",\"password\":\"" + PASSWORD + "\"}"))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
    }

    private MvcResult login(String email, String password) throws Exception {
        return mvc.perform(post("/api/v1/auth/login").contentType(JSON)
                .content("{\"email\":\"" + email + "\",\"password\":\"" + password + "\"}")).andReturn();
    }

    private static String tokenOf(MvcResult login) {
        String setCookie = login.getResponse().getHeader("Set-Cookie");
        return setCookie.substring(setCookie.indexOf('=') + 1, setCookie.indexOf(';'));
    }

    private int sessionStatus(String token) throws Exception {
        return mvc.perform(post("/api/v1/merchants/internal/session").contentType(JSON)
                .content("{\"token\":\"" + token + "\"}")).andReturn().getResponse().getStatus();
    }

    @Test
    void signUpThenSignInGivesAnHttpOnlySameSiteCookie() throws Exception {
        String email = email();
        signUp(email);

        MvcResult res = login(email, PASSWORD);

        assertThat(res.getResponse().getStatus()).isEqualTo(200);
        String cookie = res.getResponse().getHeader("Set-Cookie");
        assertThat(cookie).startsWith("paygrid_session=")
                .contains("HttpOnly").contains("SameSite=Strict").contains("Path=/").contains("Max-Age=");
        String body = res.getResponse().getContentAsString();
        // the sign-in answer never reveals the API key (only its harmless display prefix) or anything about the password
        assertThat((Object) JsonPath.read(body, "$.apiKeyPrefix")).isNotNull();
        assertThat(body).doesNotContain("\"apiKey\"").doesNotContain("password");
        assertThat(sessionStatus(tokenOf(res))).isEqualTo(200);
    }

    @Test
    void theEmailIsNotCaseSensitive() throws Exception {
        String email = email();
        signUp(email);
        assertThat(login(email.toUpperCase(), PASSWORD).getResponse().getStatus()).isEqualTo(200);
    }

    @Test
    void wrongPasswordAndUnknownEmailGetTheSameAnswer() throws Exception {
        String email = email();
        signUp(email);

        MvcResult wrong = login(email, "not the password");
        MvcResult unknown = login(email(), PASSWORD);

        assertThat(wrong.getResponse().getStatus()).isEqualTo(401);
        assertThat(unknown.getResponse().getStatus()).isEqualTo(401);
        assertThat(JsonPath.<String>read(wrong.getResponse().getContentAsString(), "$.code")).isEqualTo("INVALID_CREDENTIALS");
        assertThat(JsonPath.<String>read(unknown.getResponse().getContentAsString(), "$.message"))
                .isEqualTo(JsonPath.<String>read(wrong.getResponse().getContentAsString(), "$.message"));
        assertThat(wrong.getResponse().getHeader("Set-Cookie")).isNull();
    }

    @Test
    void fiveWrongPasswordsLockTheAccountEvenForTheRightPassword() throws Exception {
        String email = email();
        signUp(email);
        for (int i = 0; i < 5; i++) {
            assertThat(login(email, "wrong-" + i).getResponse().getStatus()).isEqualTo(401);
        }

        MvcResult locked = login(email, PASSWORD);

        assertThat(locked.getResponse().getStatus()).isEqualTo(429);
        assertThat(JsonPath.<String>read(locked.getResponse().getContentAsString(), "$.code")).isEqualTo("TOO_MANY_ATTEMPTS");
        assertThat(locked.getResponse().getHeader("Set-Cookie")).isNull();
    }

    @Test
    void aSuccessfulSignInResetsTheCountOfWrongPasswords() throws Exception {
        String email = email();
        signUp(email);
        for (int round = 0; round < 3; round++) {
            for (int i = 0; i < 4; i++) login(email, "wrong");
            assertThat(login(email, PASSWORD).getResponse().getStatus()).isEqualTo(200);   // 4 wrong, then right: never locked
        }
    }

    @Test
    void signingOutEndsTheSession() throws Exception {
        String email = email();
        signUp(email);
        String token = tokenOf(login(email, PASSWORD));
        assertThat(sessionStatus(token)).isEqualTo(200);

        MvcResult out = mvc.perform(post("/api/v1/auth/logout").cookie(new jakarta.servlet.http.Cookie("paygrid_session", token)))
                .andExpect(status().isNoContent()).andReturn();

        assertThat(out.getResponse().getHeader("Set-Cookie")).contains("Max-Age=0");
        assertThat(sessionStatus(token)).isEqualTo(401);
    }

    @Test
    void onlyAHashOfTheTokenIsStored() throws Exception {
        String email = email();
        signUp(email);
        String token = tokenOf(login(email, PASSWORD));

        assertThat(sessions.findById(token)).isEmpty();
        assertThat(sessions.findById(AuthService.hash(token))).isPresent();
        assertThat(token.length()).isGreaterThanOrEqualTo(43);   // 256 random bits
    }

    @Test
    void anExpiredSessionIsRefused() throws Exception {
        String email = email();
        signUp(email);
        MerchantUser user = users.findByEmail(email).orElseThrow();
        sessions.save(new LoginSession(AuthService.hash("expired-token"), user.getId(), user.getMerchantId(),
                Instant.now().minusSeconds(60)));

        assertThat(sessionStatus("expired-token")).isEqualTo(401);
        assertThat(sessionStatus("never-issued")).isEqualTo(401);
    }

    @Test
    void shortPasswordsAndDuplicateEmailsAreRefused() throws Exception {
        mvc.perform(post("/api/v1/merchants").contentType(JSON)
                        .content("{\"name\":\"Acme\",\"email\":\"" + email() + "\",\"password\":\"short\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code", is("VALIDATION_FAILED")));

        String email = email();
        signUp(email);
        mvc.perform(post("/api/v1/merchants").contentType(JSON)
                        .content("{\"name\":\"Again\",\"email\":\"" + email.toUpperCase() + "\",\"password\":\"" + PASSWORD + "\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code", is("EMAIL_TAKEN")));
    }

    @Test
    void aMerchantRegisteredWithoutAPasswordCannotSignIn() throws Exception {
        String email = email();
        mvc.perform(post("/api/v1/merchants").contentType(JSON)
                        .content("{\"name\":\"Api only\",\"email\":\"" + email + "\"}"))
                .andExpect(status().isCreated());
        assertThat(login(email, PASSWORD).getResponse().getStatus()).isEqualTo(401);
    }

    @Test
    void meReturnsTheMerchantTheGatewayVouchesFor() throws Exception {
        String res = signUp(email());
        String id = JsonPath.read(res, "$.merchant.id");
        mvc.perform(get("/api/v1/auth/me").header("X-Merchant-Id", id))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.name", is("Acme")));
    }

    @Test
    void passwordsAreSaltedAndVerified() {
        PasswordHasher hasher = new PasswordHasher(1000);
        String a = hasher.hash("secret-password");
        String b = hasher.hash("secret-password");

        assertThat(a).startsWith("pbkdf2-sha256$1000$").isNotEqualTo(b).doesNotContain("secret-password");
        assertThat(hasher.verify("secret-password", a)).isTrue();
        assertThat(hasher.verify("secret-passwore", a)).isFalse();
        assertThat(hasher.verify("secret-password", "garbage")).isFalse();
    }
}
