package com.paygrid.settlement;

import org.springframework.data.jpa.repository.JpaRepository;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.UUID;

public interface PayoutRepository extends JpaRepository<Payout, UUID> {

    boolean existsByMerchantIdAndCurrencyAndSettlementDate(UUID merchantId, String currency, LocalDate settlementDate);

    List<Payout> findBySettlementDateAndCurrencyAndStatusOrderByCreatedAtAsc(
            LocalDate settlementDate, String currency, PayoutStatus status);

    List<Payout> findBySettlementDateAndCurrencyOrderByCreatedAtAsc(LocalDate settlementDate, String currency);

    List<Payout> findByStatus(PayoutStatus status);

    List<Payout> findByMerchantIdOrderByCreatedAtDesc(UUID merchantId, Pageable page);

    List<Payout> findByMerchantIdAndStatusOrderByCreatedAtDesc(UUID merchantId, PayoutStatus status, Pageable page);

    @Query("select coalesce(sum(p.amount), 0) from Payout p "
            + "where p.merchantId = :merchantId and p.currency = :currency and p.status in :statuses")
    long sumAmount(@Param("merchantId") UUID merchantId, @Param("currency") String currency,
                   @Param("statuses") Collection<PayoutStatus> statuses);

    long countBySettlementDateAndCurrencyAndStatus(LocalDate settlementDate, String currency, PayoutStatus status);
}
