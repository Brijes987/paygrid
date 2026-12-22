package com.paygrid.outbox;

import org.springframework.jdbc.core.JdbcTemplate;

import java.net.InetAddress;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.UUID;

/**
 * A lease on the right to publish. With several copies of a service running, only the holder of this lease publishes
 * outbox events; the others wait. One publisher at a time keeps the events of one payment in order, which several
 * competing publishers could not guarantee (publisher A could be slow with event 1 while B already sent event 2).
 *
 * How it works: one row in outbox_relay_lease. A copy takes the lease with a single atomic UPDATE that only succeeds if
 * the lease is its own or has expired. It renews it on every poll. If the holder dies, the lease expires after the
 * time-to-live and another copy takes over. On a clean shutdown the lease is released at once.
 *
 * Limit: the expiry uses each copy's own clock, so copies' clocks must agree to within a small part of the time-to-live.
 */
public class RelayLease {

    private final JdbcTemplate jdbc;
    private final Duration ttl;
    private final String owner;
    private final Clock clock;
    private volatile boolean leader;

    public RelayLease(JdbcTemplate jdbc, Duration ttl) {
        this(jdbc, ttl, defaultOwner(), Clock.systemUTC());
    }

    public RelayLease(JdbcTemplate jdbc, Duration ttl, String owner, Clock clock) {
        this.jdbc = jdbc;
        this.ttl = ttl;
        this.owner = owner;
        this.clock = clock;
    }

    /** Takes or renews the lease. True means this copy may publish right now. */
    public boolean tryAcquire() {
        Instant now = clock.instant();
        int updated = jdbc.update(
                "UPDATE outbox_relay_lease SET owner = ?, expires_at = ? WHERE id = 1 AND (owner = ? OR expires_at < ?)",
                owner, at(now.plus(ttl)), owner, at(now));
        leader = updated == 1;
        return leader;
    }

    /** Gives the lease up immediately (clean shutdown) so another copy does not have to wait for it to expire. */
    public void release() {
        jdbc.update("UPDATE outbox_relay_lease SET expires_at = ? WHERE id = 1 AND owner = ?", at(Instant.EPOCH), owner);
        leader = false;
    }

    public boolean isLeader() {
        return leader;
    }

    public String owner() {
        return owner;
    }

    private static OffsetDateTime at(Instant instant) {
        return OffsetDateTime.ofInstant(instant, ZoneOffset.UTC);
    }

    private static String defaultOwner() {
        String host;
        try {
            host = InetAddress.getLocalHost().getHostName();
        } catch (Exception e) {
            host = "unknown-host";
        }
        return host + "-" + UUID.randomUUID().toString().substring(0, 8);
    }
}
