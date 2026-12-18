package com.paygrid.merchant;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

import java.util.UUID;

@RestController
@RequestMapping("/api/v1/merchants")
public class MerchantController {

    public record RegisterRequest(@NotBlank String name, @NotBlank @Email String email, String webhookUrl) {}
    public record MerchantView(UUID id, String name, String email, String apiKeyPrefix, String status, int rateLimitPerSec) {
        static MerchantView of(Merchant m) {
            return new MerchantView(m.getId(), m.getName(), m.getEmail(), m.getApiKeyPrefix(),
                    m.getStatus().name(), m.getRateLimitPerSec());
        }
    }
    public record RegisterResponse(MerchantView merchant, String apiKey) {}
    public record AuthRequest(@NotBlank String apiKey) {}
    public record KeyResponse(String apiKey) {}

    private final MerchantService service;

    public MerchantController(MerchantService service) { this.service = service; }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public RegisterResponse register(@Valid @RequestBody RegisterRequest req) {
        var created = service.register(req.name(), req.email(), req.webhookUrl());
        return new RegisterResponse(MerchantView.of(created.merchant()), created.plaintextApiKey());
    }

    @GetMapping("/{id}")
    public MerchantView get(@PathVariable UUID id) {
        return MerchantView.of(service.get(id));
    }

    /** Internal endpoint: the gateway calls this to resolve an API key to a merchant. */
    @PostMapping("/internal/authenticate")
    public MerchantView authenticate(@Valid @RequestBody AuthRequest req) {
        return MerchantView.of(service.authenticate(req.apiKey()));
    }

    @PostMapping("/{id}/rotate-key")
    public KeyResponse rotate(@PathVariable UUID id) {
        return new KeyResponse(service.rotateKey(id));
    }
}
