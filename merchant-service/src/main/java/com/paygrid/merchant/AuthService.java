package com.paygrid.merchant;

import com.paygrid.common.PayGridException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;

/**
 * Signing in to the dashboard with an email and a password.
 *
 * - The browser gets a random 256-bit token in an HttpOnly cookie. Only its SHA-256 is stored, so a copy of the
 *   database cannot be used to sign in.
 * - Wrong passwords are counted per account. After a few in a row the account is locked for a while, which makes
 *   guessing impractical. The same answer is given for an unknown email and a wrong password.
 * - The API key is a separate credential for servers. It still works, and signing in does not reveal it.
 */
@Service
public class AuthService {

    public record LoggedIn(Merchant merchant, String token, Duration ttl) {}

    static final int MAX_PASSWORD_LENGTH = 128;   // PBKDF2 cost grows with length, so cap what we are willing to hash
    private static final SecureRandom RANDOM = new SecureRandom();

    private final MerchantUserRepository users;
    private final LoginSessionRepository sessions;
    private final MerchantRepository merchants;
    private final PasswordHasher hasher;
    private final Duration sessionTtl;
    private final int maxFailed;
    private final Duration lockDuration;

    public AuthService(MerchantUserRepository users, LoginSessionRepository sessions, MerchantRepository merchants,
                       PasswordHasher hasher,
                       @Value("${paygrid.auth.session-ttl:8h}") Duration sessionTtl,
                       @Value("${paygrid.auth.max-failed-attempts:5}") int maxFailed,
                       @Value("${paygrid.auth.lock-duration:15m}") Duration lockDuration) {
        this.users = users;
        this.sessions = sessions;
        this.merchants = merchants;
        this.hasher = hasher;
        this.sessionTtl = sessionTtl;
        this.maxFailed = maxFailed;
        this.lockDuration = lockDuration;
    }

    /** The failed-attempt counter must survive the exception that reports the failure, hence noRollbackFor. */
    @Transactional(noRollbackFor = PayGridException.class)
    public LoggedIn login(String rawEmail, String password) {
        String email = normalize(rawEmail);
        MerchantUser user = password.length() > MAX_PASSWORD_LENGTH ? null : users.findByEmail(email).orElse(null);
        Instant now = Instant.now();
        if (user == null) {
            hasher.verifyAgainstDecoy(password);
            throw badCredentials();
        }
        if (user.isLocked(now)) {
            throw new PayGridException(HttpStatus.TOO_MANY_REQUESTS, "TOO_MANY_ATTEMPTS",
                    "Too many wrong passwords. Try again in a few minutes.");
        }
        if (!hasher.verify(password, user.getPasswordHash())) {
            user.failedLogin(now, maxFailed, lockDuration);
            throw badCredentials();
        }
        Merchant merchant = merchants.findById(user.getMerchantId()).orElseThrow(AuthService::badCredentials);
        if (merchant.getStatus() != Merchant.Status.ACTIVE) {
            throw new PayGridException(HttpStatus.FORBIDDEN, "MERCHANT_SUSPENDED", "Merchant is suspended");
        }
        user.succeeded();
        sessions.deleteExpired(user.getId(), now);
        String token = newToken();
        sessions.save(new LoginSession(hash(token), user.getId(), merchant.getId(), now.plus(sessionTtl)));
        return new LoggedIn(merchant, token, sessionTtl);
    }

    /** Used by the gateway on every dashboard request. */
    @Transactional(noRollbackFor = PayGridException.class)
    public Merchant resolve(String token) {
        LoginSession s = sessions.findById(hash(token))
                .orElseThrow(() -> new PayGridException(HttpStatus.UNAUTHORIZED, "INVALID_SESSION", "Sign in again"));
        if (s.getExpiresAt().isBefore(Instant.now())) {
            sessions.delete(s);
            throw new PayGridException(HttpStatus.UNAUTHORIZED, "INVALID_SESSION", "Your session expired. Sign in again.");
        }
        Merchant m = merchants.findById(s.getMerchantId())
                .orElseThrow(() -> new PayGridException(HttpStatus.UNAUTHORIZED, "INVALID_SESSION", "Sign in again"));
        if (m.getStatus() != Merchant.Status.ACTIVE) {
            throw new PayGridException(HttpStatus.FORBIDDEN, "MERCHANT_SUSPENDED", "Merchant is suspended");
        }
        return m;
    }

    @Transactional
    public void logout(String token) {
        sessions.deleteById(hash(token));
    }

    static String normalize(String email) {
        return email.trim().toLowerCase(java.util.Locale.ROOT);
    }

    private static PayGridException badCredentials() {
        return new PayGridException(HttpStatus.UNAUTHORIZED, "INVALID_CREDENTIALS", "Wrong email or password");
    }

    private static String newToken() {
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    static String hash(String token) {
        return ApiKeys.hash(token);   // SHA-256 hex
    }
}
