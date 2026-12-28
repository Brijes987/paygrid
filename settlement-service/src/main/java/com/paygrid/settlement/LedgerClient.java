package com.paygrid.settlement;

import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** The two things settlement needs from the ledger. */
@Component
public class LedgerClient {

    /** booked=true: money moved (or had already moved). booked=false: refused for good, with the ledger's reason. */
    public record BookingResult(boolean booked, UUID transactionId, String rejection) {
        static BookingResult ok(UUID transactionId) { return new BookingResult(true, transactionId, null); }
        static BookingResult rejected(String reason) { return new BookingResult(false, null, reason); }
    }

    record TransactionRef(UUID id) {}

    record AccountBalance(long balance) {}

    private static final Pattern ERROR_CODE = Pattern.compile("\"code\"\\s*:\\s*\"([A-Z_]+)\"");

    private final RestClient client;

    public LedgerClient(RestClient.Builder builder, SettlementProperties props) {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(2000);
        factory.setReadTimeout(15000);
        RestClient.Builder b = builder.baseUrl(props.ledgerUrl()).requestFactory(factory);
        if (props.internalToken() != null && !props.internalToken().isBlank()) {
            b = b.defaultHeader("X-Internal-Token", props.internalToken());
        }
        this.client = b.build();
    }

    /** What the ledger says we owe this merchant right now. A merchant with no account yet is owed nothing. */
    public long payableBalance(UUID merchantId, String currency) {
        try {
            AccountBalance account = client.get()
                    .uri(uri -> uri.path("/api/v1/ledger/accounts")
                            .queryParam("code", "MERCHANT:" + merchantId + ":PAYABLE:" + currency)
                            .build())
                    .retrieve()
                    .body(AccountBalance.class);
            return account == null ? 0 : account.balance();
        } catch (HttpClientErrorException.NotFound e) {
            return 0;
        } catch (RestClientException e) {
            throw new LedgerUnavailableException("Could not read the balance from the ledger: " + e.getMessage(), e);
        }
    }

    public List<PayableAccount> payableAccounts(String currency, long minBalance) {
        try {
            PayableAccount[] accounts = client.get()
                    .uri(uri -> uri.path("/api/v1/ledger/accounts/payable")
                            .queryParam("currency", currency)
                            .queryParam("minBalance", minBalance)
                            .build())
                    .retrieve()
                    .body(PayableAccount[].class);
            return accounts == null ? List.of() : List.of(accounts);
        } catch (RestClientException e) {
            throw new LedgerUnavailableException("Could not read payable accounts from the ledger: " + e.getMessage(), e);
        }
    }

    /**
     * Idempotent on the ledger side (reference "payout:{payoutId}"), so calling this twice for the same payout is safe.
     * A 4xx answer is final; a 5xx or a network problem is temporary and throws LedgerUnavailableException.
     */
    public BookingResult bookPayout(UUID payoutId, UUID merchantId, long amount, String currency) {
        try {
            TransactionRef ref = client.post()
                    .uri("/api/v1/ledger/payouts")
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(Map.of("payoutId", payoutId, "merchantId", merchantId, "amount", amount, "currency", currency))
                    .retrieve()
                    .body(TransactionRef.class);
            return BookingResult.ok(ref == null ? null : ref.id());
        } catch (HttpClientErrorException e) {
            Matcher m = ERROR_CODE.matcher(e.getResponseBodyAsString());
            String code = m.find() ? m.group(1) : "HTTP_" + e.getStatusCode().value();
            return BookingResult.rejected("ledger refused the payout: " + code);
        } catch (RestClientException e) {
            throw new LedgerUnavailableException("Ledger unavailable while booking payout " + payoutId + ": " + e.getMessage(), e);
        }
    }
}
