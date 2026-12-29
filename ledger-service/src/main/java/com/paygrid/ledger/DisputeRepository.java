package com.paygrid.ledger;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.UUID;

public interface DisputeRepository extends JpaRepository<Dispute, UUID> {

    boolean existsByOpenKey(String openKey);

    List<Dispute> findByMerchantIdOrderByOpenedAtDesc(UUID merchantId, Pageable page);

    List<Dispute> findByMerchantIdAndStatusOrderByOpenedAtDesc(UUID merchantId, DisputeStatus status, Pageable page);

    @Query("select coalesce(sum(d.amount), 0) from Dispute d where d.paymentId = :paymentId and d.status = :status")
    long sumAmount(@Param("paymentId") UUID paymentId, @Param("status") DisputeStatus status);
}
