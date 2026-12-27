import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * A small load test for PayGrid that needs only a JDK (no k6, no JMeter).
 *
 *   java tools/LoadTest.java [--gateway http://localhost:8080] [--ledger http://localhost:8083]
 *                            [--merchants 4] [--payments 200] [--concurrency 16] [--amount 10000]
 *
 * What it does:
 *  1. registers N merchants through the gateway (a new API key each),
 *  2. runs P payments in total (create, authorize, capture) with the given concurrency, spread over the merchants,
 *  3. sends every create twice at the same moment with the same Idempotency-Key and checks both calls return the SAME payment,
 *  4. prints throughput and p50/p95/p99 latency per call type, and counts of each HTTP status,
 *  5. with --ledger: waits for the saga, then checks every merchant's ledger balance equals captured * (amount - 2% fee).
 * Exit code 0 means all checks passed, 1 means something was wrong.
 *
 * Each merchant is rate limited (50 requests per second by default). If you see 429s, use more merchants or less concurrency.
 * The fraud rules flag more than 30 payments per merchant per minute for review (not a decline), which is normal here.
 */
public class LoadTest {

    record Result(String call, int status, long nanos) {}

    static final HttpClient HTTP = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1)
            .connectTimeout(Duration.ofSeconds(5)).executor(Executors.newVirtualThreadPerTaskExecutor()).build();
    static final Queue<Result> RESULTS = new ConcurrentLinkedQueue<>();
    static final Pattern ID = Pattern.compile("\"id\"\\s*:\\s*\"([0-9a-fA-F-]{36})\"");
    static final Pattern KEY = Pattern.compile("\"apiKey\"\\s*:\\s*\"([^\"]+)\"");

    record Merchant(String id, String key) {}

    public static void main(String[] args) throws Exception {
        Map<String, String> opt = new HashMap<>();
        for (int i = 0; i + 1 < args.length; i += 2) opt.put(args[i].replaceFirst("^--", ""), args[i + 1]);
        String gateway = opt.getOrDefault("gateway", "http://localhost:8080");
        String ledger = opt.get("ledger");
        int merchantCount = Integer.parseInt(opt.getOrDefault("merchants", "4"));
        int payments = Integer.parseInt(opt.getOrDefault("payments", "200"));
        int concurrency = Integer.parseInt(opt.getOrDefault("concurrency", "16"));
        long amount = Long.parseLong(opt.getOrDefault("amount", "10000"));
        String run = Long.toString(System.currentTimeMillis(), 36);

        System.out.printf("PayGrid load test: %d payments over %d merchants, concurrency %d, amount %d%n",
                payments, merchantCount, concurrency, amount);

        List<Merchant> merchants = new ArrayList<>();
        for (int i = 0; i < merchantCount; i++) {
            String body = "{\"name\":\"load-" + run + "-" + i + "\",\"email\":\"load-" + run + "-" + i + "@example.com\"}";
            HttpResponse<String> r = send(HttpRequest.newBuilder(URI.create(gateway + "/api/v1/merchants"))
                    .header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofString(body)), "register");
            Matcher id = ID.matcher(r.body()), key = KEY.matcher(r.body());
            if (r.statusCode() != 201 && r.statusCode() != 200 || !id.find() || !key.find()) {
                System.out.println("Could not register a merchant (HTTP " + r.statusCode() + "): " + r.body());
                System.exit(1);
            }
            merchants.add(new Merchant(id.group(1), key.group(1)));
            Thread.sleep(300);   // registration is rate limited per client
        }

        AtomicInteger captured = new AtomicInteger(), failedFlows = new AtomicInteger(), replayMismatch = new AtomicInteger(),
                replaysChecked = new AtomicInteger();
        Map<String, AtomicInteger> capturedBy = new ConcurrentHashMap<>();
        Semaphore gate = new Semaphore(concurrency);
        long started = System.nanoTime();
        try (ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor()) {
            for (int n = 0; n < payments; n++) {
                final int seq = n;
                Merchant m = merchants.get(n % merchants.size());
                gate.acquire();
                pool.submit(() -> {
                    try {
                        String idem = "load-" + run + "-" + seq;
                        String body = "{\"amount\":" + amount + ",\"currency\":\"INR\",\"description\":\"load " + seq + "\"}";
                        // two identical creates at once: the idempotency key must make them one payment
                        CompletableFuture<HttpResponse<String>> a = CompletableFuture.supplyAsync(() -> create(gateway, m, idem, body));
                        CompletableFuture<HttpResponse<String>> b = CompletableFuture.supplyAsync(() -> create(gateway, m, idem, body));
                        HttpResponse<String> ra = a.join(), rb = b.join();
                        String ida = paymentId(ra), idb = paymentId(rb);
                        if (ida == null || idb == null) { failedFlows.incrementAndGet(); return; }
                        replaysChecked.incrementAndGet();
                        if (!ida.equals(idb)) replayMismatch.incrementAndGet();
                        if (post(gateway + "/api/v1/payments/" + ida + "/authorize", m, "authorize") != 200) { failedFlows.incrementAndGet(); return; }
                        if (post(gateway + "/api/v1/payments/" + ida + "/capture", m, "capture") != 200) { failedFlows.incrementAndGet(); return; }
                        captured.incrementAndGet();
                        capturedBy.computeIfAbsent(m.id(), k -> new AtomicInteger()).incrementAndGet();
                    } catch (Exception e) {
                        failedFlows.incrementAndGet();
                    } finally {
                        gate.release();
                    }
                });
            }
        }
        double seconds = (System.nanoTime() - started) / 1e9;

        System.out.println();
        System.out.printf("Finished in %.1f s: %d of %d payments fully captured (%.1f payments/s), %d flows failed%n",
                seconds, captured.get(), payments, captured.get() / seconds, failedFlows.get());
        report();

        boolean ok = true;
        System.out.println();
        System.out.printf("Idempotency: %d double-creates checked, %d returned different payments %s%n",
                replaysChecked.get(), replayMismatch.get(), replayMismatch.get() == 0 ? "[OK]" : "[FAIL]");
        ok &= replayMismatch.get() == 0;

        if (ledger != null) {
            System.out.println("Waiting for the ledger to catch up (Kafka saga) ...");
            long fee = amount * 200 / 10_000;
            long deadline = System.currentTimeMillis() + 180_000;
            for (Merchant m : merchants) {
                long expected = (long) capturedBy.getOrDefault(m.id(), new AtomicInteger()).get() * (amount - fee);
                long balance = -1;
                while (System.currentTimeMillis() < deadline) {
                    balance = ledgerBalance(ledger, m.id());
                    if (balance == expected) break;
                    Thread.sleep(1000);
                }
                boolean match = balance == expected;
                ok &= match;
                System.out.printf("Ledger %s: expected %d, found %d %s%n", m.id().substring(0, 8), expected, balance, match ? "[OK]" : "[FAIL]");
            }
        } else {
            System.out.println("(pass --ledger http://localhost:8083 to also check the ledger balances)");
        }
        ok &= failedFlows.get() == 0;
        System.out.println(ok ? "\nALL CHECKS PASSED" : "\nSOMETHING WENT WRONG (see above)");
        System.exit(ok ? 0 : 1);
    }

    static HttpResponse<String> create(String gateway, Merchant m, String idem, String body) {
        return send(HttpRequest.newBuilder(URI.create(gateway + "/api/v1/payments"))
                .header("Authorization", "Bearer " + m.key()).header("Idempotency-Key", idem)
                .header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofString(body)), "create");
    }

    static int post(String url, Merchant m, String call) {
        return send(HttpRequest.newBuilder(URI.create(url)).header("Authorization", "Bearer " + m.key())
                .POST(HttpRequest.BodyPublishers.noBody()), call).statusCode();
    }

    static String paymentId(HttpResponse<String> r) {
        if (r.statusCode() != 200 && r.statusCode() != 201) return null;
        Matcher m = ID.matcher(r.body());
        return m.find() ? m.group(1) : null;
    }

    static long ledgerBalance(String ledger, String merchantId) {
        try {
            String code = "MERCHANT:" + merchantId + ":PAYABLE:INR";
            HttpResponse<String> r = HTTP.send(HttpRequest.newBuilder(URI.create(
                    ledger + "/api/v1/ledger/accounts?code=" + code)).header("X-Internal-Token", System.getenv().getOrDefault("INTERNAL_TOKEN", "dev-internal-token")).GET().timeout(Duration.ofSeconds(10)).build(),
                    HttpResponse.BodyHandlers.ofString());
            if (r.statusCode() != 200) return -1;
            Matcher m = Pattern.compile("\"balance\"\\s*:\\s*(-?\\d+)").matcher(r.body());
            return m.find() ? Long.parseLong(m.group(1)) : -1;
        } catch (Exception e) {
            return -1;
        }
    }

    static HttpResponse<String> send(HttpRequest.Builder builder, String call) {
        long t0 = System.nanoTime();
        try {
            HttpResponse<String> r = HTTP.send(builder.timeout(Duration.ofSeconds(30)).build(), HttpResponse.BodyHandlers.ofString());
            RESULTS.add(new Result(call, r.statusCode(), System.nanoTime() - t0));
            return r;
        } catch (Exception e) {
            RESULTS.add(new Result(call, 0, System.nanoTime() - t0));
            return new SyntheticResponse(e.toString());
        }
    }

    static void report() {
        Map<String, List<Result>> byCall = new TreeMap<>();
        for (Result r : RESULTS) byCall.computeIfAbsent(r.call(), k -> new ArrayList<>()).add(r);
        System.out.printf("%-10s %6s %8s %8s %8s %8s   %s%n", "call", "count", "p50 ms", "p95 ms", "p99 ms", "max ms", "statuses");
        for (var e : byCall.entrySet()) {
            long[] ms = e.getValue().stream().mapToLong(Result::nanos).sorted().toArray();
            Map<Integer, Integer> statuses = new TreeMap<>();
            e.getValue().forEach(r -> statuses.merge(r.status(), 1, Integer::sum));
            System.out.printf("%-10s %6d %8.1f %8.1f %8.1f %8.1f   %s%n", e.getKey(), ms.length,
                    pct(ms, 50), pct(ms, 95), pct(ms, 99), ms[ms.length - 1] / 1e6, statuses);
        }
        System.out.println("(status 0 = no answer / timeout, 429 = rate limited, 503 = circuit breaker open)");
    }

    static double pct(long[] sorted, int p) {
        return sorted[Math.min(sorted.length - 1, (int) Math.ceil(p / 100.0 * sorted.length) - 1)] / 1e6;
    }

    /** What we return when the network call itself failed, so callers see status 0 instead of an exception. */
    static class SyntheticResponse implements HttpResponse<String> {
        private final String body;
        SyntheticResponse(String body) { this.body = body; }
        public int statusCode() { return 0; }
        public HttpRequest request() { return null; }
        public Optional<HttpResponse<String>> previousResponse() { return Optional.empty(); }
        public java.net.http.HttpHeaders headers() { return java.net.http.HttpHeaders.of(Map.of(), (a, b) -> true); }
        public String body() { return body; }
        public Optional<javax.net.ssl.SSLSession> sslSession() { return Optional.empty(); }
        public URI uri() { return null; }
        public HttpClient.Version version() { return HttpClient.Version.HTTP_1_1; }
    }
}
