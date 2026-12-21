package com.paygrid.webhook;

import org.springframework.stereotype.Component;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Instant;

/** Makes the actual HTTP call. Never throws: every failure comes back as a Result so the caller can schedule a retry. */
@Component
public class WebhookSender {

    public record Result(boolean success, Integer statusCode, String error) {}

    private final WebhookProperties props;
    private final TargetUrlValidator validator;
    private final HttpClient client;

    public WebhookSender(WebhookProperties props, TargetUrlValidator validator) {
        this.props = props;
        this.validator = validator;
        this.client = HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(props.timeout())
                // a redirect could bounce us to an internal address after the URL check passed, so never follow one
                .followRedirects(HttpClient.Redirect.NEVER)
                .build();
    }

    public Result send(WebhookEndpoint endpoint, WebhookDelivery delivery) {
        try {
            validator.validate(endpoint.getUrl());
            long timestamp = Instant.now().getEpochSecond();
            HttpRequest request = HttpRequest.newBuilder(URI.create(endpoint.getUrl()))
                    .timeout(props.timeout())
                    .header("Content-Type", "application/json")
                    .header("User-Agent", "PayGrid-Webhooks/1.0")
                    .header("X-PayGrid-Event-Id", delivery.getEventId().toString())
                    .header("X-PayGrid-Event-Type", delivery.getEventType())
                    .header("X-PayGrid-Delivery-Attempt", String.valueOf(delivery.getAttempts() + 1))
                    .header("X-PayGrid-Signature",
                            WebhookSigner.header(endpoint.getSecret(), timestamp, delivery.getPayload()))
                    .POST(HttpRequest.BodyPublishers.ofString(delivery.getPayload()))
                    .build();
            HttpResponse<Void> response = client.send(request, HttpResponse.BodyHandlers.discarding());
            int code = response.statusCode();
            if (code >= 200 && code < 300) {
                return new Result(true, code, null);
            }
            return new Result(false, code, "HTTP " + code);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return new Result(false, null, "interrupted");
        } catch (Exception e) {
            return new Result(false, null, e.getClass().getSimpleName() + ": " + e.getMessage());
        }
    }
}
