package com.paygrid.ledger;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface AccountRepository extends JpaRepository<Account, UUID> {

    Optional<Account> findByCode(String code);

    boolean existsByCode(String code);

    /** Settlement: accounts of the given type whose code starts with a prefix, with at least minBalance. */
    @Query("select a from Account a where a.type = :type and a.code like :prefix and a.currency = :currency "
            + "and a.balance >= :minBalance order by a.code")
    List<Account> findByPrefix(@Param("type") AccountType type, @Param("prefix") String prefix,
                               @Param("currency") String currency, @Param("minBalance") long minBalance);

    /**
     * SELECT ... FOR UPDATE on all given accounts, always in the same order (by id).
     * Consistent lock ordering is what prevents deadlocks when two transfers touch the same
     * accounts in opposite directions.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select a from Account a where a.id in :ids order by a.id")
    List<Account> lockAllById(@Param("ids") Collection<UUID> ids);
}
