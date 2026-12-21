package com.paygrid.webhook;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class WebhookSignerTest {

    private static final String SECRET = "whsec_test_secret";
    private static final String BODY = "{\"id\":\"1\",\"type\":\"payment.captured\"}";
    private static final long NOW = 1_800_000_000L;

    @Test
    void aSignatureVerifiesWithTheSameSecretAndBody() {
        String header = WebhookSigner.header(SECRET, NOW, BODY);
        assertTrue(header.startsWith("t=" + NOW + ",v1="));
        assertTrue(WebhookSigner.verify(SECRET, header, BODY, 300, NOW + 10));
    }

    @Test
    void signingIsDeterministic() {
        assertEquals(WebhookSigner.sign(SECRET, NOW, BODY), WebhookSigner.sign(SECRET, NOW, BODY));
        assertNotEquals(WebhookSigner.sign(SECRET, NOW, BODY), WebhookSigner.sign(SECRET, NOW + 1, BODY));
    }

    @Test
    void aTamperedBodyOrWrongSecretFails() {
        String header = WebhookSigner.header(SECRET, NOW, BODY);
        assertFalse(WebhookSigner.verify(SECRET, header, BODY.replace("captured", "refunded"), 300, NOW));
        assertFalse(WebhookSigner.verify("whsec_other", header, BODY, 300, NOW));
    }

    @Test
    void anOldTimestampIsRejectedSoCapturedRequestsCannotBeReplayed() {
        String header = WebhookSigner.header(SECRET, NOW, BODY);
        assertTrue(WebhookSigner.verify(SECRET, header, BODY, 300, NOW + 300));
        assertFalse(WebhookSigner.verify(SECRET, header, BODY, 300, NOW + 301));
    }

    @Test
    void aTimestampCannotBeSwappedWithoutBreakingTheSignature() {
        String header = WebhookSigner.header(SECRET, NOW, BODY);
        String forged = header.replace("t=" + NOW, "t=" + (NOW + 100));
        assertFalse(WebhookSigner.verify(SECRET, forged, BODY, 300, NOW + 100));
    }

    @Test
    void malformedHeadersAreRejectedNotThrown() {
        assertFalse(WebhookSigner.verify(SECRET, null, BODY, 300, NOW));
        assertFalse(WebhookSigner.verify(SECRET, "", BODY, 300, NOW));
        assertFalse(WebhookSigner.verify(SECRET, "garbage", BODY, 300, NOW));
        assertFalse(WebhookSigner.verify(SECRET, "t=abc,v1=00", BODY, 300, NOW));
        assertFalse(WebhookSigner.verify(SECRET, "t=" + NOW, BODY, 300, NOW));
    }
}
