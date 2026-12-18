package com.paygrid.payment;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

public interface PaymentEventRepository extends JpaRepository<PaymentEvent, Long> {
    List<PaymentEvent> findByPaymentIdOrderByIdAsc(UUID paymentId);
    long countByPaymentIdAndToStatus(UUID paymentId, PaymentStatus toStatus);
    boolean existsByPaymentIdAndReason(UUID paymentId, String reason);
}
