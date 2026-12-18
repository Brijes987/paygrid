package com.paygrid.merchant;

import org.springframework.data.jpa.repository.JpaRepository;
import java.util.Optional;
import java.util.UUID;

public interface MerchantRepository extends JpaRepository<Merchant, UUID> {
    Optional<Merchant> findByApiKeyHash(String apiKeyHash);
    boolean existsByEmail(String email);
}
