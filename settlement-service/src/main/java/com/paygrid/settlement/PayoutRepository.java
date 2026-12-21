package com.paygrid.settlement;

import org.springframework.data.jpa.repository.JpaRepository;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

public interface PayoutRepository extends JpaRepository<Payout, UUID> {

    boolean existsByMerchantIdAndCurrencyAndSettlementDate(UUID merchantId, String currency, LocalDate settlementDate);

    List<Payout> findBySettlementDateAndCurrencyAndStatusOrderByCreatedAtAsc(
            LocalDate settlementDate, String currency, PayoutStatus status);

    List<Payout> findBySettlementDateAndCurrencyOrderByCreatedAtAsc(LocalDate settlementDate, String currency);

    List<Payout> findByStatus(PayoutStatus status);

    long countBySettlementDateAndCurrencyAndStatus(LocalDate settlementDate, String currency, PayoutStatus status);
}
