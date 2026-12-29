package com.paygrid.merchant;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.UUID;

public interface LoginSessionRepository extends JpaRepository<LoginSession, String> {

    @Modifying
    @Query("delete from LoginSession s where s.userId = :userId and s.expiresAt < :now")
    int deleteExpired(@Param("userId") UUID userId, @Param("now") Instant now);

    long countByUserId(UUID userId);
}
