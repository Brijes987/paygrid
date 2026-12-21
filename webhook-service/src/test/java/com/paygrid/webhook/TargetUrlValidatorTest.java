package com.paygrid.webhook;

import com.paygrid.common.PayGridException;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class TargetUrlValidatorTest {

    private final TargetUrlValidator strict = new TargetUrlValidator(
            new WebhookProperties(Duration.ofSeconds(5), List.of(), false));
    private final TargetUrlValidator relaxed = new TargetUrlValidator(
            new WebhookProperties(Duration.ofSeconds(5), List.of(), true));

    private void assertRejected(TargetUrlValidator v, String url) {
        PayGridException e = assertThrows(PayGridException.class, () -> v.validate(url), url);
        assertEquals("INVALID_WEBHOOK_URL", e.code(), url);
    }

    @Test
    void aPublicHttpsAddressIsAccepted() {
        assertDoesNotThrow(() -> strict.validate("https://93.184.216.34/hooks/paygrid"));
    }

    @Test
    void internalAddressesAreRefusedInStrictMode() {
        assertRejected(strict, "https://127.0.0.1/hook");
        assertRejected(strict, "https://localhost/hook");
        assertRejected(strict, "https://10.0.0.5/hook");
        assertRejected(strict, "https://192.168.1.10/hook");
        assertRejected(strict, "https://172.16.0.1/hook");
        assertRejected(strict, "https://169.254.169.254/latest/meta-data");   // cloud metadata service
        assertRejected(strict, "https://100.64.0.1/hook");                    // carrier-grade NAT
        assertRejected(strict, "https://[::1]/hook");
        assertRejected(strict, "https://[fd00::1]/hook");
        assertRejected(strict, "https://0.0.0.0/hook");
    }

    @Test
    void plainHttpAndOddSchemesAreRefusedInStrictMode() {
        assertRejected(strict, "http://93.184.216.34/hook");
        assertRejected(strict, "ftp://93.184.216.34/hook");
        assertRejected(strict, "file:///etc/passwd");
        assertRejected(strict, "not a url");
        assertRejected(strict, "https:///nohost");
        assertRejected(strict, "https://user:pass@93.184.216.34/hook");
    }

    @Test
    void relaxedModeAllowsLocalDevelopmentTargets() {
        assertDoesNotThrow(() -> relaxed.validate("http://127.0.0.1:9000/hook"));
        assertDoesNotThrow(() -> relaxed.validate("http://localhost:9000/hook"));
        assertRejected(relaxed, "ftp://127.0.0.1/hook");
        assertRejected(relaxed, "not a url");
    }
}
