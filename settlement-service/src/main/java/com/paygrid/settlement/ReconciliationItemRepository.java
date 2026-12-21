package com.paygrid.settlement;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

public interface ReconciliationItemRepository extends JpaRepository<ReconciliationItem, UUID> {
    List<ReconciliationItem> findByRunIdOrderByTypeAscReferenceAsc(UUID runId);
    List<ReconciliationItem> findByRunIdAndTypeOrderByReferenceAsc(UUID runId, ItemType type);
}
