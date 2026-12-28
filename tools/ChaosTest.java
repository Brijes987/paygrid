import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Failure test: what happens to payments while the ledger service is down?  Needs only a JDK and the platform running
 * in Docker (docker compose -f infra/docker-compose.full.yml --profile full up -d --build).
 *
 *   java tools/ChaosTest.java [--gateway http://localhost:8080] [--ledger http://localhost:8083]
 *                             [--compose infra/docker-compose.full.yml] [--payments 15] [--manual true]
 *
 * --manual true: for when the services run in their own windows (mvn spring-boot:run) instead of Docker. The script then
 * asks YOU to stop the ledger-service window (Ctrl+C) and to start it again, and waits for you to press Enter.
 *
 * Steps, each printed:
 *   1. register a merchant, create and authorize N payments
 *   2. STOP the ledger-service container
 *   3. capture all N payments  -> the payment API must keep working (the outbox stores the events)
 *   4. confirm nothing is booked in the ledger yet
 *   5. START the ledger-service again and wait for the backlog to drain through Kafka
 *   6. check: the merchant's ledger balance is exactly N * (amount - fee), every payment has exactly ONE
 *      "ledger posted" entry, and every payment is still CAPTURED (none was wrongly refunded by the saga)
 *   7. wait a little longer and check again, to catch late duplicate bookings
 * Exit code 0 = every check passed. The ledger is started again even if a check fails.
 */
public class ChaosTest {
    static final HttpClient HTTP = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1)
            .connectTimeout(Duration.ofSeconds(5)).build();
    static final Pattern ID = Pattern.compile("\"id\"\\s*:\\s*\"([0-9a-fA-F-]{36})\"");
    static final Pattern KEY = Pattern.compile("\"apiKey\"\\s*:\\s*\"([^\"]+)\"");

    public static void main(String[] args) throws Exception {
        Map<String, String> opt = new HashMap<>();
        for (int i = 0; i + 1 < args.length; i += 2) opt.put(args[i].replaceFirst("^--", ""), args[i + 1]);
        String gateway = opt.getOrDefault("gateway", "http://localhost:8080");
        String ledger = opt.getOrDefault("ledger", "http://localhost:8083");
        String compose = opt.getOrDefault("compose", "infra/docker-compose.full.yml");
        int n = Integer.parseInt(opt.getOrDefault("payments", "15"));
        long amount = 10_000, fee = amount * 200 / 10_000;
        String run = Long.toString(System.currentTimeMillis(), 36);
        manual = Boolean.parseBoolean(opt.getOrDefault("manual", "false"));
        boolean ok = true;
        boolean ledgerStopped = false;

        try {
            step("1. Register a merchant, create and authorize " + n + " payments");
            HttpResponse<String> reg = call("POST", gateway + "/api/v1/merchants", null, null,
                    "{\"name\":\"chaos-" + run + "\",\"email\":\"chaos-" + run + "@example.com\"}");
            Matcher id = ID.matcher(reg.body()), key = KEY.matcher(reg.body());
            if (reg.statusCode() != 201 || !id.find() || !key.find()) fail("could not register a merchant: HTTP " + reg.statusCode() + " " + reg.body());
            String merchantId = id.group(1), apiKey = key.group(1);
            List<String> ids = new ArrayList<>();
            for (int i = 0; i < n; i++) {
                HttpResponse<String> c = call("POST", gateway + "/api/v1/payments", apiKey, "chaos-" + run + "-" + i,
                        "{\"amount\":" + amount + ",\"currency\":\"INR\",\"description\":\"chaos " + i + "\"}");
                Matcher pid = ID.matcher(c.body());
                if (c.statusCode() != 201 || !pid.find()) fail("create failed: HTTP " + c.statusCode() + " " + c.body());
                ids.add(pid.group(1));
                if (call("POST", gateway + "/api/v1/payments/" + pid.group(1) + "/authorize", apiKey, null, null).statusCode() != 200)
                    fail("authorize failed for payment " + (i + 1));
                Thread.sleep(150);
            }
            System.out.println("   ok: " + n + " payments authorized");

            step("2. Stop the ledger-service container");
            run(compose, "stop", "ledger-service");
            ledgerStopped = true;
            boolean down = ledgerBalance(ledger, merchantId) == -1;
            System.out.println("   ledger answers requests: " + (!down) + (down ? "  [OK, it is down]" : "  [FAIL, it is still up]"));
            ok &= down;

            step("3. Capture all payments while the ledger is down");
            int accepted = 0;
            for (String p : ids) {
                if (call("POST", gateway + "/api/v1/payments/" + p + "/capture", apiKey, null, null).statusCode() == 200) accepted++;
                Thread.sleep(150);
            }
            boolean allAccepted = accepted == n;
            ok &= allAccepted;
            System.out.printf("   payment API accepted %d of %d captures %s%n", accepted, n, allAccepted ? "[OK]" : "[FAIL]");

            step("4. Confirm nothing is booked yet");
            Thread.sleep(5000);
            int bookedEarly = 0;
            for (String p : ids) bookedEarly += ledgerNotes(gateway, apiKey, p);
            boolean none = bookedEarly == 0;
            ok &= none;
            System.out.printf("   ledger entries so far: %d %s%n", bookedEarly, none ? "[OK]" : "[FAIL]");

            step("5. Start the ledger-service again and wait for the backlog (up to 4 minutes)");
            run(compose, "start", "ledger-service");
            ledgerStopped = false;
            long expected = (long) n * (amount - fee), balance = -1;
            long deadline = System.currentTimeMillis() + 240_000;
            while (System.currentTimeMillis() < deadline) {
                balance = ledgerBalance(ledger, merchantId);
                if (balance == expected || balance > expected) break;   // an overshoot means a double booking: no point waiting
                Thread.sleep(2000);
            }
            System.out.printf("   ledger balance: expected %d, found %d %s%n", expected, balance, balance == expected ? "[OK]" : "[FAIL]");
            ok &= balance == expected;

            step("6. Check every payment: exactly one ledger entry, still CAPTURED");
            // The money is booked at this point, but the "ledger posted" note reaches each payment a moment later
            // (ledger outbox -> Kafka -> payment service). Give those confirmations up to 90 seconds to arrive.
            // A note that shows up TWICE is a real duplicate and is never waited for.
            waitForConfirmations(gateway, apiKey, ids, 90_000);
            ok &= verify(gateway, apiKey, ids);

            step("7. Wait 20 seconds and check again for late duplicates");
            Thread.sleep(20_000);
            long again = ledgerBalance(ledger, merchantId);
            System.out.printf("   ledger balance: %d %s%n", again, again == expected ? "[OK]" : "[FAIL]");
            ok &= again == expected;
            ok &= verify(gateway, apiKey, ids);
        } catch (Exception e) {
            System.out.println("\nStopped: " + e.getMessage());
            ok = false;
        } finally {
            if (ledgerStopped) {
                System.out.println("\n(starting the ledger-service again)");
                try { run(compose, "start", "ledger-service"); } catch (Exception ignored) { }
            }
        }
        System.out.println(ok ? "\nALL CHECKS PASSED: no payment was lost or booked twice." : "\nSOMETHING WENT WRONG (see above)");
        System.exit(ok ? 0 : 1);
    }

    static void waitForConfirmations(String gateway, String apiKey, List<String> ids, long maxMillis) throws Exception {
        long deadline = System.currentTimeMillis() + maxMillis;
        while (System.currentTimeMillis() < deadline) {
            int missing = 0;
            for (String p : ids) {
                int notes = ledgerNotes(gateway, apiKey, p);
                if (notes > 1) return;           // a duplicate: stop waiting, verify() reports it
                if (notes == 0) missing++;
            }
            if (missing == 0) return;
            System.out.printf("   waiting for %d ledger confirmation(s) to reach the payment service...%n", missing);
            Thread.sleep(3000);
        }
    }

    static boolean verify(String gateway, String apiKey, List<String> ids) throws Exception {
        int notOnce = 0, notCaptured = 0;
        for (String p : ids) {
            if (ledgerNotes(gateway, apiKey, p) != 1) notOnce++;
            HttpResponse<String> r = call("GET", gateway + "/api/v1/payments/" + p, apiKey, null, null);
            if (!r.body().contains("\"status\":\"CAPTURED\"")) notCaptured++;
        }
        System.out.printf("   payments without exactly one ledger entry: %d %s%n", notOnce, notOnce == 0 ? "[OK]" : "[FAIL]");
        if (notOnce > 0) {   // show what the history of the first few really contains, so a failure explains itself
            int shown = 0;
            for (String p : ids) {
                if (ledgerNotes(gateway, apiKey, p) != 1 && shown++ < 3) {
                    System.out.println("   history of " + p + ": "
                            + call("GET", gateway + "/api/v1/payments/" + p + "/events", apiKey, null, null).body());
                }
            }
        }
        System.out.printf("   payments no longer CAPTURED: %d %s%n", notCaptured, notCaptured == 0 ? "[OK]" : "[FAIL]");
        return notOnce == 0 && notCaptured == 0;
    }

    /** How many "ledger posted" entries a payment has in its history. */
    static int ledgerNotes(String gateway, String apiKey, String paymentId) throws Exception {
        HttpResponse<String> r = call("GET", gateway + "/api/v1/payments/" + paymentId + "/events", apiKey, null, null);
        int count = 0, from = 0;
        while ((from = r.body().indexOf("ledger posted", from)) >= 0) { count++; from += 13; }
        return count;
    }

    static long ledgerBalance(String ledger, String merchantId) {
        try {
            HttpResponse<String> r = HTTP.send(HttpRequest.newBuilder(URI.create(ledger + "/api/v1/ledger/accounts?code=MERCHANT:"
                    + merchantId + ":PAYABLE:INR")).header("X-Internal-Token", System.getenv().getOrDefault("INTERNAL_TOKEN", "dev-internal-token")).GET().timeout(Duration.ofSeconds(5)).build(), HttpResponse.BodyHandlers.ofString());
            if (r.statusCode() != 200) return -1;
            Matcher m = Pattern.compile("\"balance\"\\s*:\\s*(-?\\d+)").matcher(r.body());
            return m.find() ? Long.parseLong(m.group(1)) : -1;
        } catch (Exception e) {
            return -1;
        }
    }

    static HttpResponse<String> call(String method, String url, String key, String idem, String body) throws Exception {
        HttpRequest.Builder b = HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(60));
        if (key != null) b.header("Authorization", "Bearer " + key);
        if (idem != null) b.header("Idempotency-Key", idem);
        if (body != null) b.header("Content-Type", "application/json");
        b.method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body));
        try {
            return HTTP.send(b.build(), HttpResponse.BodyHandlers.ofString());
        } catch (java.io.IOException e) {
            throw new IllegalStateException(method + " " + url + " failed: " + e + ". Is that service running and healthy?");
        }
    }

    static boolean manual;

    static void run(String compose, String action, String service) throws Exception {
        if (manual) {
            System.out.println(action.equals("stop")
                    ? "   >>> Stop the ledger-service now: click its window and press Ctrl+C, then press Enter here."
                    : "   >>> Start the ledger-service again (mvn -pl ledger-service spring-boot:run), then press Enter here.");
            new java.util.Scanner(System.in).nextLine();
            return;
        }
        Process p = new ProcessBuilder("docker", "compose", "-f", compose, action, service).inheritIO().start();
        if (p.waitFor() != 0) throw new IllegalStateException("'docker compose " + action + " " + service + "' failed. Is the stack running from " + compose + "?");
    }

    static void step(String title) { System.out.println("\n" + title); }

    static void fail(String message) { throw new IllegalStateException(message); }
}
