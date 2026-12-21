package com.paygrid.payment;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import com.paygrid.payment.risk.RuleHit;
import org.springframework.data.domain.Page;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Merchant identity arrives in the X-Merchant-Id header. In a later step the API Gateway will
 * authenticate the API key and inject this header, so merchants can never spoof it.
 */
@RestController
@RequestMapping("/api/v1/payments")
public class PaymentController {

    public record CreateRequest(
            @Min(1) long amount,
            @NotBlank @Pattern(regexp = "INR|USD|EUR") String currency,
            @Size(max = 255) String description) {}

    public record FailRequest(@NotBlank String reason) {}

    public record PaymentView(UUID id, UUID merchantId, long amount, String currency, PaymentStatus status,
                              String description, String failureReason, Instant createdAt, Instant updatedAt) {
        static PaymentView of(Payment p) {
            return new PaymentView(p.getId(), p.getMerchantId(), p.getAmount(), p.getCurrency(), p.getStatus(),
                    p.getDescription(), p.getFailureReason(), p.getCreatedAt(), p.getUpdatedAt());
        }
    }

    public record EventView(PaymentStatus from, PaymentStatus to, String reason, Instant at) {
        static EventView of(PaymentEvent e) {
            return new EventView(e.getFromStatus(), e.getToStatus(), e.getReason(), e.getCreatedAt());
        }
    }

    public record RiskView(int score, String decision, List<RuleHit> hits, Instant assessedAt) {}

    public record PageView(List<PaymentView> items, long total, int page, int size) {}

    private final PaymentService service;

    public PaymentController(PaymentService service) { this.service = service; }

    @PostMapping
    public ResponseEntity<PaymentView> create(@RequestHeader("X-Merchant-Id") UUID merchantId,
                                              @RequestHeader("Idempotency-Key") String idempotencyKey,
                                              @Valid @RequestBody CreateRequest req) {
        var result = service.create(merchantId, idempotencyKey, req.amount(), req.currency(), req.description());
        var body = PaymentView.of(result.payment());
        if (result.replayed()) {
            return ResponseEntity.ok().header("Idempotent-Replayed", "true").body(body);
        }
        return ResponseEntity.status(HttpStatus.CREATED).body(body);
    }

    @GetMapping("/{id}")
    public PaymentView get(@RequestHeader("X-Merchant-Id") UUID merchantId, @PathVariable UUID id) {
        return PaymentView.of(service.get(merchantId, id));
    }

    @GetMapping("/{id}/events")
    public List<EventView> events(@RequestHeader("X-Merchant-Id") UUID merchantId, @PathVariable UUID id) {
        return service.history(merchantId, id).stream().map(EventView::of).toList();
    }

    /** The fraud verdict for this payment. 404 until the payment has been authorized. */
    @GetMapping("/{id}/risk")
    public RiskView risk(@RequestHeader("X-Merchant-Id") UUID merchantId, @PathVariable UUID id) {
        var detail = service.riskOf(merchantId, id);
        var a = detail.assessment();
        return new RiskView(a.getScore(), a.getDecision().name(), detail.hits(), a.getCreatedAt());
    }

    @GetMapping
    public PageView list(@RequestHeader("X-Merchant-Id") UUID merchantId,
                         @RequestParam(required = false) PaymentStatus status,
                         @RequestParam(defaultValue = "0") int page,
                         @RequestParam(defaultValue = "20") int size) {
        Page<Payment> result = service.list(merchantId, status, page, size);
        return new PageView(result.getContent().stream().map(PaymentView::of).toList(),
                result.getTotalElements(), result.getNumber(), result.getSize());
    }

    @PostMapping("/{id}/authorize")
    public PaymentView authorize(@RequestHeader("X-Merchant-Id") UUID merchantId, @PathVariable UUID id) {
        return PaymentView.of(service.transition(merchantId, id, PaymentStatus.AUTHORIZED, null));
    }

    @PostMapping("/{id}/capture")
    public PaymentView capture(@RequestHeader("X-Merchant-Id") UUID merchantId, @PathVariable UUID id) {
        return PaymentView.of(service.transition(merchantId, id, PaymentStatus.CAPTURED, null));
    }

    @PostMapping("/{id}/fail")
    public PaymentView fail(@RequestHeader("X-Merchant-Id") UUID merchantId, @PathVariable UUID id,
                            @Valid @RequestBody FailRequest req) {
        return PaymentView.of(service.transition(merchantId, id, PaymentStatus.FAILED, req.reason()));
    }

    @PostMapping("/{id}/refund")
    public PaymentView refund(@RequestHeader("X-Merchant-Id") UUID merchantId, @PathVariable UUID id) {
        return PaymentView.of(service.transition(merchantId, id, PaymentStatus.REFUNDED, "refund requested"));
    }
}
