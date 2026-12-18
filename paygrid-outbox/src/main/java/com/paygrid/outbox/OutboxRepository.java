package com.paygrid.outbox;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;

public interface OutboxRepository extends JpaRepository<OutboxEvent, Long> {

    List<OutboxEvent> findTop50ByPublishedAtIsNullOrderByIdAsc();

    List<OutboxEvent> findByAggregateIdOrderByIdAsc(String aggregateId);

    long countByPublishedAtIsNull();

    @Transactional
    @Modifying
    @Query("update OutboxEvent e set e.publishedAt = :at where e.id = :id")
    int markPublished(@Param("id") Long id, @Param("at") Instant at);

    @Transactional
    @Modifying
    @Query("update OutboxEvent e set e.attempts = e.attempts + 1, e.lastError = :error where e.id = :id")
    int recordFailure(@Param("id") Long id, @Param("error") String error);
}
