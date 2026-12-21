import com.sun.net.httpserver.HttpServer;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.HexFormat;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * A stand-in for a merchant's server, to try PayGrid webhooks locally. Needs only a JDK, no build:
 *
 *   java tools\WebhookReceiver.java [port] [secret] [failFirst]
 *
 *   port       default 9000
 *   secret     the "whsec_..." value from creating the endpoint; if given, signatures are verified
 *   failFirst  answer 500 to this many requests first, to watch PayGrid retry (default 0)
 *
 * It prints every call it receives and answers 200 (or 500 while failFirst lasts).
 */
public class WebhookReceiver {

    public static void main(String[] args) throws Exception {
        int port = args.length > 0 ? Integer.parseInt(args[0]) : 9000;
        String secret = args.length > 1 ? args[1] : null;
        int failFirst = args.length > 2 ? Integer.parseInt(args[2]) : 0;
        AtomicInteger count = new AtomicInteger();

        HttpServer server = HttpServer.create(new InetSocketAddress(port), 0);
        server.createContext("/", exchange -> {
            String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            String signature = exchange.getRequestHeaders().getFirst("X-PayGrid-Signature");
            int n = count.incrementAndGet();
            System.out.println();
            System.out.println("--- request #" + n + " ---");
            System.out.println("event:   " + exchange.getRequestHeaders().getFirst("X-PayGrid-Event-Type")
                    + "   attempt " + exchange.getRequestHeaders().getFirst("X-PayGrid-Delivery-Attempt"));
            System.out.println("body:    " + body);
            System.out.println("signed:  " + (secret == null ? "(no secret given, not checked)"
                    : verify(secret, signature, body) ? "VALID" : "INVALID"));
            int status = n <= failFirst ? 500 : 200;
            System.out.println("replied: " + status);
            exchange.sendResponseHeaders(status, -1);
            exchange.close();
        });
        server.start();
        System.out.println("Listening on http://localhost:" + port + "/  (Ctrl+C to stop)");
    }

    /** Same check a real merchant would do: HMAC-SHA256 over "<t>.<body>", and a timestamp not older than 5 minutes. */
    static boolean verify(String secret, String header, String body) {
        try {
            if (header == null) return false;
            long t = 0;
            String v1 = null;
            for (String part : header.split(",")) {
                String[] kv = part.trim().split("=", 2);
                if (kv.length == 2 && kv[0].equals("t")) t = Long.parseLong(kv[1]);
                if (kv.length == 2 && kv[0].equals("v1")) v1 = kv[1];
            }
            if (v1 == null || Math.abs(Instant.now().getEpochSecond() - t) > 300) return false;
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            String expected = HexFormat.of().formatHex(mac.doFinal((t + "." + body).getBytes(StandardCharsets.UTF_8)));
            return java.security.MessageDigest.isEqual(expected.getBytes(StandardCharsets.UTF_8),
                    v1.getBytes(StandardCharsets.UTF_8));
        } catch (Exception e) {
            return false;
        }
    }
}
