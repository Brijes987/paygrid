import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Fills a running PayGrid with a realistic-looking merchant and payments, so the dashboard, Grafana and Jaeger have
 * something to show (for screenshots and demos). Needs only a JDK.
 *
 *   java tools/Demo.java [--gateway http://localhost:8080] [--key-file key.txt]
 *
 * It creates one merchant and 24 payments in all states (captured, authorized, created, failed, refunded) and one
 * large payment that the fraud rules flag for review. It paces itself (about 2 seconds per payment) so the velocity
 * rule stays quiet. Prints the API key at the end: sign in to the dashboard with it.
 */
public class Demo {
    static final HttpClient HTTP = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1)
            .connectTimeout(Duration.ofSeconds(5)).build();
    static final Pattern ID = Pattern.compile("\"id\"\\s*:\\s*\"([0-9a-fA-F-]{36})\"");
    static final Pattern MERCHANT = Pattern.compile("\"merchantId\"\\s*:\\s*\"([0-9a-fA-F-]{36})\"");
    static final String PASSWORD = "demo-password-123";   // the demo merchant can also sign in to the dashboard
    static final Pattern KEY = Pattern.compile("\"apiKey\"\\s*:\\s*\"([^\"]+)\"");

    public static void main(String[] args) throws Exception {
        String gateway = "http://localhost:8080", keyFile = null, idsFile = null, loginFile = null;
        for (int i = 0; i + 1 < args.length; i += 2) {
            if (args[i].equals("--gateway")) gateway = args[i + 1];
            if (args[i].equals("--key-file")) keyFile = args[i + 1];
            if (args[i].equals("--ids-file")) idsFile = args[i + 1];
            if (args[i].equals("--login-file")) loginFile = args[i + 1];
        }
        String run = Long.toString(System.currentTimeMillis(), 36);

        HttpResponse<String> reg = call("POST", gateway + "/api/v1/merchants", null, null,
                "{\"name\":\"Demo Store " + run + "\",\"email\":\"demo-" + run + "@example.com\",\"password\":\"" + PASSWORD + "\"}");
        Matcher key = KEY.matcher(reg.body());
        if (reg.statusCode() != 201 || !key.find()) {
            System.out.println("Could not register a merchant (HTTP " + reg.statusCode() + "): " + reg.body());
            System.exit(1);
        }
        String apiKey = key.group(1);
        if (loginFile != null) java.nio.file.Files.writeString(java.nio.file.Path.of(loginFile), "demo-" + run + "@example.com " + PASSWORD);   // for scripts (screenshots)
        if (keyFile != null) java.nio.file.Files.writeString(java.nio.file.Path.of(keyFile), apiKey);   // for scripts (screenshots)

        String[] what = {"Annual plan", "Order #1042", "Workshop seat", "Starter kit", "Invoice 2026-11", "Top-up", "Gift card", "Coffee subscription"};
        String[] cur = {"INR", "INR", "INR", "USD", "EUR", "INR"};
        // fate of each payment: C captured, A authorized only, N new only, F failed, R refunded
        String fates = "CCCCCCCCCCCCAAAANNFFRR" + "CC";
        int n = fates.length();
        StringBuilder captured = new StringBuilder();   // "paymentId merchantId" of the first captured payments, for scripts (dispute screenshot)
        for (int i = 0; i < n; i++) {
            long amount = (i == 7) ? 6_000_000 : 4_900 + (i * 7_919L % 250_000);   // payment 7 trips the high-amount rule
            String body = "{\"amount\":" + amount + ",\"currency\":\"" + cur[i % cur.length] + "\",\"description\":\"" + what[i % what.length] + "\"}";
            HttpResponse<String> c = call("POST", gateway + "/api/v1/payments", apiKey, "demo-" + run + "-" + i, body);
            Matcher id = ID.matcher(c.body());
            if (c.statusCode() != 201 || !id.find()) { System.out.println("create failed: " + c.statusCode() + " " + c.body()); System.exit(1); }
            if (i < 3) {
                Matcher mid = MERCHANT.matcher(c.body());
                if (mid.find()) captured.append(id.group(1)).append(' ').append(mid.group(1)).append('\n');
            }
            String pay = gateway + "/api/v1/payments/" + id.group(1);
            char fate = fates.charAt(i);
            if (fate == 'F') call("POST", pay + "/fail", apiKey, null, "{\"reason\":\"card declined by issuer\"}");
            if (fate == 'A' || fate == 'C' || fate == 'R') call("POST", pay + "/authorize", apiKey, null, null);
            if (fate == 'C' || fate == 'R') call("POST", pay + "/capture", apiKey, null, null);
            if (fate == 'R') { Thread.sleep(4000); call("POST", pay + "/refund", apiKey, null, null); }   // let the ledger book it first
            System.out.printf("%2d/%d  %s  %s%n", i + 1, n, fate, what[i % what.length]);
            Thread.sleep(2000);
        }
        if (idsFile != null) java.nio.file.Files.writeString(java.nio.file.Path.of(idsFile), captured.toString());
        System.out.println("\nDone. Sign in to the dashboard with:\n\n  email     demo-" + run + "@example.com\n  password  " + PASSWORD + "\n\nYour API key for calling the API from code (shown only once):\n\n  " + apiKey + "\n");
    }

    static HttpResponse<String> call(String method, String url, String key, String idem, String body) throws Exception {
        HttpRequest.Builder b = HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(30));
        if (key != null) b.header("Authorization", "Bearer " + key);
        if (idem != null) b.header("Idempotency-Key", idem);
        if (body != null) b.header("Content-Type", "application/json");
        b.method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body));
        return HTTP.send(b.build(), HttpResponse.BodyHandlers.ofString());
    }
}
