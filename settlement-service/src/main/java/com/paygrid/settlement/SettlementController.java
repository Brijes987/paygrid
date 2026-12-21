package com.paygrid.settlement;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;

/**
 * Operations API for the finance team. It is NOT routed through the public gateway: only people and jobs inside the
 * platform network may start settlements or upload bank statements.
 */
@RestController
@RequestMapping("/api/v1/settlement")
public class SettlementController {

    public record RunRequest(LocalDate settlementDate, @Pattern(regexp = "INR|USD|EUR") String currency) {}

    public record ReconcileRequest(@NotBlank String statementFile) {}

    public record PayoutView(UUID id, UUID merchantId, String currency, LocalDate settlementDate, long amount,
                             PayoutStatus status, UUID ledgerTransactionId, String failureReason,
                             Instant sentAt, Instant settledAt) {
        static PayoutView of(Payout p) {
            return new PayoutView(p.getId(), p.getMerchantId(), p.getCurrency(), p.getSettlementDate(), p.getAmount(),
                    p.getStatus(), p.getLedgerTransactionId(), p.getFailureReason(), p.getSentAt(), p.getSettledAt());
        }
    }

    /** linesRead = valid lines loaded; linesSkipped = malformed lines that were ignored. */
    public record RunView(UUID id, String statementFile, RunStatus status, int linesRead, int linesSkipped,
                          int matched, int amountMismatch, int missingInBank, int unknownInBank, int duplicateInBank,
                          int exceptions) {
        static RunView of(ReconciliationRun r) {
            return new RunView(r.getId(), r.getStatementFile(), r.getStatus(), r.getLinesRead(), r.getLinesSkipped(),
                    r.getMatched(), r.getAmountMismatch(), r.getMissingInBank(), r.getUnknownInBank(),
                    r.getDuplicateInBank(), r.exceptions());
        }
    }

    public record ItemView(ItemType type, String reference, UUID payoutId, Long expectedAmount, Long actualAmount,
                           String currency, String detail) {
        static ItemView of(ReconciliationItem i) {
            return new ItemView(i.getType(), i.getReference(), i.getPayoutId(), i.getExpectedAmount(),
                    i.getActualAmount(), i.getCurrency(), i.getDetail());
        }
    }

    public record RunDetail(RunView run, List<ItemView> items) {}

    private final SettlementService service;

    public SettlementController(SettlementService service) {
        this.service = service;
    }

    @PostMapping("/runs")
    public ResponseEntity<SettlementService.PayoutRunSummary> run(@Valid @RequestBody(required = false) RunRequest req) {
        LocalDate date = req == null || req.settlementDate() == null ? LocalDate.now(ZoneOffset.UTC) : req.settlementDate();
        String currency = req == null || req.currency() == null ? "INR" : req.currency();
        var summary = service.runPayouts(date, currency);
        return ResponseEntity.status("COMPLETED".equals(summary.status()) ? 200 : 500).body(summary);
    }

    @GetMapping("/payouts")
    public List<PayoutView> payouts(@RequestParam(required = false) LocalDate date,
                                    @RequestParam(defaultValue = "INR") String currency,
                                    @RequestParam(required = false) PayoutStatus status) {
        if (!List.of("INR", "USD", "EUR").contains(currency)) {
            throw com.paygrid.common.PayGridException.badRequest("INVALID_CURRENCY", "Currency must be INR, USD or EUR");
        }
        LocalDate day = date == null ? LocalDate.now(ZoneOffset.UTC) : date;
        return service.payouts(day, currency, status).stream().map(PayoutView::of).toList();
    }

    @PostMapping("/reconciliations")
    public RunView reconcile(@Valid @RequestBody ReconcileRequest req) {
        return RunView.of(service.reconcile(req.statementFile()));
    }

    @GetMapping("/reconciliations/{id}")
    public RunDetail reconciliation(@PathVariable UUID id) {
        var detail = service.reconciliation(id);
        return new RunDetail(RunView.of(detail.run()), detail.items().stream().map(ItemView::of).toList());
    }
}
