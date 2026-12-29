package com.paygrid.ledger;

import com.paygrid.common.PayGridException;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Disputes, two doors.
 *  - /api/v1/ledger/disputes: the platform (card-network feed, support). Internal, no gateway route.
 *  - /api/v1/disputes: what a merchant sees and does. Routed by the gateway, which sets X-Merchant-Id from the
 *    API key, so a merchant only ever reaches its own disputes.
 */
@RestController
public class DisputeController {

    public record OpenRequest(@NotNull UUID paymentId, @NotNull UUID merchantId, @Min(1) long amount,
                              @NotBlank @Pattern(regexp = "INR|USD|EUR") String currency,
                              @NotNull DisputeReason reason) {}

    public record ResolveRequest(@NotNull DisputeStatus outcome) {}

    public record EvidenceRequest(@NotBlank @Size(max = 2000) String text) {}

    /** Everything, for the platform. */
    public record InternalView(UUID id, UUID paymentId, UUID merchantId, String currency, long amount,
                               DisputeReason reason, DisputeStatus status, long heldFromPayable,
                               long heldFromReceivable, UUID holdTransactionId, UUID closeTransactionId,
                               Instant openedAt, Instant closedAt) {
        static InternalView of(Dispute d) {
            return new InternalView(d.getId(), d.getPaymentId(), d.getMerchantId(), d.getCurrency(), d.getAmount(),
                    d.getReason(), d.getStatus(), d.getHeldFromPayable(), d.getHeldFromReceivable(),
                    d.getHoldTransactionId(), d.getCloseTransactionId(), d.getOpenedAt(), d.getClosedAt());
        }
    }

    /** What a merchant needs: no merchant id (it knows who it is) and no ledger ids (the ledger is internal). */
    public record MyDispute(UUID id, UUID paymentId, String currency, long amount, DisputeReason reason,
                            DisputeStatus status, String evidence, Instant openedAt, Instant evidenceAt,
                            Instant closedAt) {
        static MyDispute of(Dispute d) {
            return new MyDispute(d.getId(), d.getPaymentId(), d.getCurrency(), d.getAmount(), d.getReason(),
                    d.getStatus(), d.getEvidence(), d.getOpenedAt(), d.getEvidenceAt(), d.getClosedAt());
        }
    }

    private final DisputeService service;

    public DisputeController(DisputeService service) {
        this.service = service;
    }

    // ---- platform

    @PostMapping("/api/v1/ledger/disputes")
    @ResponseStatus(HttpStatus.CREATED)
    public InternalView open(@Valid @RequestBody OpenRequest req) {
        return InternalView.of(service.open(req.paymentId(), req.merchantId(), req.amount(), req.currency(), req.reason()));
    }

    @GetMapping("/api/v1/ledger/disputes/{id}")
    public InternalView get(@PathVariable UUID id) {
        return InternalView.of(service.get(id));
    }

    @PostMapping("/api/v1/ledger/disputes/{id}/resolve")
    public InternalView resolve(@PathVariable UUID id, @Valid @RequestBody ResolveRequest req) {
        return InternalView.of(service.resolve(id, req.outcome()));
    }

    // ---- merchant

    @GetMapping("/api/v1/disputes")
    public List<MyDispute> mine(@RequestHeader("X-Merchant-Id") UUID merchantId,
                                @RequestParam(required = false) DisputeStatus status,
                                @RequestParam(defaultValue = "20") int size) {
        if (size < 1 || size > 100) {
            throw PayGridException.badRequest("INVALID_SIZE", "size must be between 1 and 100");
        }
        return service.list(merchantId, status, size).stream().map(MyDispute::of).toList();
    }

    @GetMapping("/api/v1/disputes/{id}")
    public MyDispute one(@RequestHeader("X-Merchant-Id") UUID merchantId, @PathVariable UUID id) {
        return MyDispute.of(service.mine(merchantId, id));
    }

    @PostMapping("/api/v1/disputes/{id}/evidence")
    public MyDispute evidence(@RequestHeader("X-Merchant-Id") UUID merchantId, @PathVariable UUID id,
                              @Valid @RequestBody EvidenceRequest req) {
        return MyDispute.of(service.submitEvidence(merchantId, id, req.text().trim()));
    }
}
