package com.paygrid.ledger;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.UUID;

public interface LedgerEntryRepository extends JpaRepository<LedgerEntry, Long> {

    List<LedgerEntry> findByTransactionIdOrderByIdAsc(UUID transactionId);

    Page<LedgerEntry> findByAccountId(UUID accountId, Pageable pageable);

    @Query("select coalesce(sum(e.amount), 0) from LedgerEntry e where e.accountId = :accountId and e.direction = :direction")
    long sumAmount(@Param("accountId") UUID accountId, @Param("direction") Direction direction);

    /** Rows of [currency, direction, total]. */
    @Query("select e.currency, e.direction, sum(e.amount) from LedgerEntry e group by e.currency, e.direction")
    List<Object[]> totalsByCurrencyAndDirection();
}
