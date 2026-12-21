package com.paygrid.payment.risk;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;
import java.util.UUID;

public interface RiskAssessmentRepository extends JpaRepository<RiskAssessment, UUID> {
    Optional<RiskAssessment> findTopByPaymentIdOrderByCreatedAtDesc(UUID paymentId);
}
