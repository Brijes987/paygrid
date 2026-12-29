package com.paygrid.merchant;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

import java.util.UUID;

@RestController
@RequestMapping("/api/v1/merchants")
public class MerchantController {

    /** password is optional: with one, the merchant can also sign in to the dashboard with its email. */
    public record RegisterRequest(@NotBlank String name, @NotBlank @Email String email, String webhookUrl,
                                  @Size(min = 10, max = 128) String password) {}
    public record MerchantView(UUID id, String name, String email, String apiKeyPrefix, String status, int rateLimitPerSec) {
        static MerchantView of(Merchant m) {
            return new MerchantView(m.getId(), m.getName(), m.getEmail(), m.getApiKeyPrefix(),
                    m.getStatus().name(), m.getRateLimitPerSec());
        }
    }
    public record RegisterResponse(MerchantView merchant, String apiKey) {}
    public record AuthRequest(@NotBlank String apiKey) {}
    public record KeyResponse(String apiKey) {}
    public record SessionRequest(@NotBlank String token) {}

    private final MerchantService service;
    private final AuthService auth;

    public MerchantController(MerchantService service, AuthService auth) {
        this.service = service;
        this.auth = auth;
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public RegisterResponse register(@Valid @RequestBody RegisterRequest req) {
        var created = service.register(req.name(), req.email(), req.webhookUrl(), req.password());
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

    /** Internal endpoint: the gateway calls this to resolve a dashboard session cookie to a merchant. */
    @PostMapping("/internal/session")
    public MerchantView session(@Valid @RequestBody SessionRequest req) {
        return MerchantView.of(auth.resolve(req.token()));
    }

    @PostMapping("/{id}/rotate-key")
    public KeyResponse rotate(@PathVariable UUID id) {
        return new KeyResponse(service.rotateKey(id));
    }
}
