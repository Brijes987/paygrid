package com.paygrid.merchant;

import com.paygrid.common.PayGridException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

@Service
public class MerchantService {

    public record Created(Merchant merchant, String plaintextApiKey) {}

    private final MerchantRepository repo;

    public MerchantService(MerchantRepository repo) { this.repo = repo; }

    @Transactional
    public Created register(String name, String email, String webhookUrl) {
        if (repo.existsByEmail(email)) {
            throw PayGridException.conflict("EMAIL_TAKEN", "A merchant with this email already exists");
        }
        String key = ApiKeys.generate();
        Merchant m = repo.save(new Merchant(name, email, ApiKeys.hash(key), ApiKeys.displayPrefix(key), webhookUrl));
        return new Created(m, key);
    }

    @Transactional(readOnly = true)
    public Merchant get(UUID id) {
        return repo.findById(id).orElseThrow(() -> PayGridException.notFound("Merchant"));
    }

    /** Used by the API gateway to authenticate a request. */
    @Transactional(readOnly = true)
    public Merchant authenticate(String apiKey) {
        Merchant m = repo.findByApiKeyHash(ApiKeys.hash(apiKey))
                .orElseThrow(() -> new PayGridException(org.springframework.http.HttpStatus.UNAUTHORIZED,
                        "INVALID_API_KEY", "Unknown API key"));
        if (m.getStatus() != Merchant.Status.ACTIVE) {
            throw new PayGridException(org.springframework.http.HttpStatus.FORBIDDEN,
                    "MERCHANT_SUSPENDED", "Merchant is suspended");
        }
        return m;
    }

    @Transactional
    public String rotateKey(UUID id) {
        Merchant m = get(id);
        String key = ApiKeys.generate();
        m.rotateKey(ApiKeys.hash(key), ApiKeys.displayPrefix(key));
        return key;
    }
}
