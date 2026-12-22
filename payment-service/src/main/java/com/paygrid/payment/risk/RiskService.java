package com.paygrid.payment.risk;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.paygrid.payment.Payment;
import com.paygrid.payment.PaymentMetrics;
import com.paygrid.payment.PaymentRepository;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Gathers what the rules need from the database, runs the engine and records the verdict. */
@Service
public class RiskService {

    /** What assess() produced: the saved audit row and the engine's result. */
    public record Outcome(RiskAssessment assessment, RiskResult result) {
        /** Reason text stored on a declined payment. */
        public String declineReason() {
            String codes = String.join(", ", result.hits().stream().map(RuleHit::code).toList());
            return "fraud declined: score " + result.score() + " [" + codes + "]";
        }
    }

    private final PaymentRepository payments;
    private final RiskAssessmentRepository assessments;
    private final RiskEngine engine;
    private final ObjectMapper mapper;
    private final PaymentMetrics metrics;

    public RiskService(PaymentRepository payments, RiskAssessmentRepository assessments,
                       RiskEngine engine, ObjectMapper mapper, PaymentMetrics metrics) {
        this.metrics = metrics;
        this.payments = payments;
        this.assessments = assessments;
        this.engine = engine;
        this.mapper = mapper;
    }

    /** Called inside the authorize transaction, so the assessment is saved atomically with the decision's effect. */
    public Outcome assess(Payment payment) {
        int createdLastMinute = (int) payments.countByMerchantIdAndCreatedAtAfter(
                payment.getMerchantId(), Instant.now().minusSeconds(60));
        List<Payment> history = payments
                .findTop30ByMerchantIdAndIdNotOrderByCreatedAtDesc(payment.getMerchantId(), payment.getId())
                .stream()
                .filter(h -> h.getCurrency().equals(payment.getCurrency()))
                .toList();
        double average = history.stream().mapToLong(Payment::getAmount).average().orElse(0);

        RiskResult result = engine.evaluate(new RiskContext(payment.getMerchantId(), payment.getAmount(),
                payment.getCurrency(), createdLastMinute, history.size(), average));
        RiskAssessment saved = assessments.save(new RiskAssessment(payment.getId(), payment.getMerchantId(),
                result.score(), result.decision(), toJson(result.hits())));
        metrics.fraudDecision(result.decision());
        return new Outcome(saved, result);
    }

    public Optional<RiskAssessment> find(UUID paymentId) {
        return assessments.findTopByPaymentIdOrderByCreatedAtDesc(paymentId);
    }

    public List<RuleHit> hitsOf(RiskAssessment assessment) {
        try {
            return mapper.readValue(assessment.getHits(), new TypeReference<List<RuleHit>>() {});
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Corrupt risk assessment " + assessment.getId(), e);
        }
    }

    private String toJson(List<RuleHit> hits) {
        try {
            return mapper.writeValueAsString(hits);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }
}
