package com.paygrid.settlement;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

public interface BankStatementLineRepository extends JpaRepository<BankStatementLine, UUID> {
    List<BankStatementLine> findByRunIdOrderByLineNoAsc(UUID runId);
}
