package com.paygrid.settlement;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/** A fake ledger-service: says who is owed what, and books payouts, optionally failing in a scripted way. */
final class StubLedger {

    record Owed(UUID merchantId, long balance) {}

    private static final Pattern PAYOUT_ID = Pattern.compile("\"payoutId\"\\s*:\\s*\"([^\"]+)\"");
    private static final Pattern MERCHANT_ID = Pattern.compile("\"merchantId\"\\s*:\\s*\"([^\"]+)\"");

    private final HttpServer server;
    private volatile List<Owed> owed = List.of();
    private final Map<UUID, Deque<Integer>> scripts = new ConcurrentHashMap<>();
    private final Map<UUID, AtomicInteger> calls = new ConcurrentHashMap<>();
    final List<String> payoutBodies = new CopyOnWriteArrayList<>();

    StubLedger() {
        try {
            server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
        server.setExecutor(Executors.newFixedThreadPool(2, r -> {
            Thread t = new Thread(r, "stub-ledger");
            t.setDaemon(true);
            return t;
        }));
        server.createContext("/api/v1/ledger/accounts/payable", this::payable);
        server.createContext("/api/v1/ledger/payouts", this::payout);
        server.createContext("/api/v1/ledger/accounts", this::account);
        server.start();
    }

    String url() {
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    /** Replaces the list of merchants the ledger says it owes money to. */
    void owes(Owed... merchants) {
        owed = List.of(merchants);
    }

    /** The next calls to book a payout for this merchant answer with these HTTP statuses, in order (then 201). */
    void script(UUID merchant, Integer... statuses) {
        scripts.put(merchant, new ArrayDeque<>(List.of(statuses)));
    }

    int callsFor(UUID merchant) {
        return calls.getOrDefault(merchant, new AtomicInteger()).get();
    }

    List<String> bodiesFor(UUID merchant) {
        return payoutBodies.stream().filter(b -> b.contains(merchant.toString())).toList();
    }

    private void payable(HttpExchange ex) throws IOException {
        Map<String, String> query = new HashMap<>();
        String raw = ex.getRequestURI().getRawQuery();
        if (raw != null) {
            for (String pair : raw.split("&")) {
                String[] kv = pair.split("=", 2);
                query.put(kv[0], kv.length > 1 ? kv[1] : "");
            }
        }
        long min = Long.parseLong(query.getOrDefault("minBalance", "1"));
        String currency = query.getOrDefault("currency", "INR");
        String json = owed.stream().filter(o -> o.balance() >= min)
                .map(o -> "{\"accountId\":\"" + UUID.randomUUID() + "\",\"merchantId\":\"" + o.merchantId()
                        + "\",\"currency\":\"" + currency + "\",\"balance\":" + o.balance() + "}")
                .collect(Collectors.joining(",", "[", "]"));
        respond(ex, 200, json);
    }

    /** GET /accounts?code=MERCHANT:{id}:PAYABLE:INR: the balance if the merchant is in owes(), 404 otherwise. */
    private void account(HttpExchange ex) throws IOException {
        if (ex.getRequestURI().getPath().endsWith("/payable")) {   // handled by the longer context
            payable(ex);
            return;
        }
        String q = ex.getRequestURI().getRawQuery();
        String code = q == null ? "" : java.net.URLDecoder.decode(q.replace("code=", ""), StandardCharsets.UTF_8);
        for (Owed o : owed) {
            if (code.equals("MERCHANT:" + o.merchantId() + ":PAYABLE:INR")) {
                respond(ex, 200, "{\"id\":\"" + UUID.randomUUID() + "\",\"code\":\"" + code
                        + "\",\"balance\":" + o.balance() + "}");
                return;
            }
        }
        respond(ex, 404, "{\"code\":\"NOT_FOUND\"}");
    }

    private void payout(HttpExchange ex) throws IOException {
        String body = new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
        payoutBodies.add(body);
        Matcher m = MERCHANT_ID.matcher(body);
        UUID merchant = m.find() ? UUID.fromString(m.group(1)) : null;
        calls.computeIfAbsent(merchant, k -> new AtomicInteger()).incrementAndGet();
        Deque<Integer> script = scripts.get(merchant);
        int status = (script == null || script.isEmpty()) ? 201 : script.poll();
        switch (status) {
            case 201 -> respond(ex, 201, "{\"id\":\"" + UUID.randomUUID() + "\",\"reference\":\"payout\"}");
            case 422 -> respond(ex, 422, "{\"code\":\"INSUFFICIENT_FUNDS\",\"message\":\"not enough\"}");
            default -> respond(ex, status, "{\"code\":\"UNAVAILABLE\"}");
        }
    }

    private static void respond(HttpExchange ex, int status, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().set("Content-Type", "application/json");
        ex.sendResponseHeaders(status, bytes.length);
        ex.getResponseBody().write(bytes);
        ex.close();
    }
}
