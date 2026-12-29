package com.paygrid.merchant;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseCookie;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.time.Duration;
import java.util.UUID;

/**
 * Dashboard sign-in. The gateway routes /api/v1/auth/**: login is public (rate limited per IP), the rest needs a session.
 * The cookie is HttpOnly (page scripts cannot read it), SameSite=Strict (other sites cannot send it) and, behind
 * HTTPS, Secure.
 */
@RestController
@RequestMapping("/api/v1/auth")
public class AuthController {

    public static final String COOKIE = "paygrid_session";

    public record LoginRequest(@NotBlank @Size(max = 255) String email, @NotBlank String password) {}

    private final AuthService auth;
    private final MerchantService merchants;
    private final boolean secureCookie;

    public AuthController(AuthService auth, MerchantService merchants,
                          @Value("${paygrid.auth.cookie-secure:false}") boolean secureCookie) {
        this.auth = auth;
        this.merchants = merchants;
        this.secureCookie = secureCookie;
    }

    @PostMapping("/login")
    public ResponseEntity<MerchantController.MerchantView> login(@Valid @RequestBody LoginRequest req) {
        var in = auth.login(req.email(), req.password());
        return ResponseEntity.ok()
                .header(HttpHeaders.SET_COOKIE, cookie(in.token(), in.ttl()).toString())
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .body(MerchantController.MerchantView.of(in.merchant()));
    }

    @PostMapping("/logout")
    public ResponseEntity<Void> logout(@CookieValue(name = COOKIE, required = false) String token) {
        if (token != null && !token.isBlank()) {
            auth.logout(token);
        }
        return ResponseEntity.noContent()
                .header(HttpHeaders.SET_COOKIE, cookie("", Duration.ZERO).toString())
                .build();
    }

    /** Who am I? The gateway has already checked the cookie and sets X-Merchant-Id. */
    @GetMapping("/me")
    public MerchantController.MerchantView me(@RequestHeader("X-Merchant-Id") UUID merchantId) {
        return MerchantController.MerchantView.of(merchants.get(merchantId));
    }

    private ResponseCookie cookie(String value, Duration maxAge) {
        return ResponseCookie.from(COOKIE, value)
                .httpOnly(true).secure(secureCookie).sameSite("Strict").path("/").maxAge(maxAge).build();
    }
}
