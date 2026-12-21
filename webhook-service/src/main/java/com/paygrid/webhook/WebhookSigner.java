package com.paygrid.webhook;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.HexFormat;

/**
 * Signs webhook bodies so a merchant can prove a call really came from PayGrid and was not altered.
 *
 * Header format: {@code X-PayGrid-Signature: t=<unix seconds>,v1=<hex HMAC-SHA256>}, where the HMAC is over
 * {@code "<t>.<raw body>"} with the endpoint's secret. The timestamp is part of what is signed, and receivers
 * reject old timestamps, so a captured request cannot be replayed later.
 */
public final class WebhookSigner {

    private WebhookSigner() {}

    public static String sign(String secret, long timestamp, String body) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            byte[] digest = mac.doFinal((timestamp + "." + body).getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    public static String header(String secret, long timestamp, String body) {
        return "t=" + timestamp + ",v1=" + sign(secret, timestamp, body);
    }

    /** What a merchant's receiver should do. The comparison is constant-time. */
    public static boolean verify(String secret, String headerValue, String body,
                                 long toleranceSeconds, long nowEpochSeconds) {
        if (headerValue == null) {
            return false;
        }
        Long timestamp = null;
        String signature = null;
        for (String part : headerValue.split(",")) {
            String[] kv = part.trim().split("=", 2);
            if (kv.length != 2) {
                continue;
            }
            if (kv[0].equals("t")) {
                try {
                    timestamp = Long.parseLong(kv[1]);
                } catch (NumberFormatException e) {
                    return false;
                }
            } else if (kv[0].equals("v1")) {
                signature = kv[1];
            }
        }
        if (timestamp == null || signature == null) {
            return false;
        }
        if (Math.abs(nowEpochSeconds - timestamp) > toleranceSeconds) {
            return false;
        }
        String expected = sign(secret, timestamp, body);
        return MessageDigest.isEqual(expected.getBytes(StandardCharsets.UTF_8), signature.getBytes(StandardCharsets.UTF_8));
    }
}
