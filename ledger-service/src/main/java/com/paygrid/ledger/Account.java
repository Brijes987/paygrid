package com.paygrid.ledger;

import com.paygrid.common.PayGridException;
import jakarta.persistence.*;
import org.springframework.http.HttpStatus;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "accounts")
public class Account {

    @Id
    private UUID id;

    @Column(nullable = false, unique = true, length = 150)
    private String code;

    @Column(nullable = false)
    private String name;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private AccountType type;

    @Column(nullable = false, length = 3)
    private String currency;

    /**
     * Cached balance in minor units, expressed on the account's normal side.
     * The entries table is the source of truth; this can always be rebuilt (see AccountService.verify).
     */
    @Column(nullable = false)
    private long balance;

    @Column(name = "allow_negative", nullable = false)
    private boolean allowNegative;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt = Instant.now();

    @Version
    private Long version;

    protected Account() {}

    public Account(String code, String name, AccountType type, String currency, boolean allowNegative) {
        this.id = UUID.randomUUID();
        this.code = code;
        this.name = name;
        this.type = type;
        this.currency = currency;
        this.allowNegative = allowNegative;
    }

    /** Effect of one entry on this account's balance: +amount on the normal side, -amount on the other. */
    public long signedDelta(Direction direction, long amount) {
        return direction == type.normalSide() ? amount : -amount;
    }

    public void applyDelta(long delta) {
        long next = Math.addExact(balance, delta);
        if (next < 0 && !allowNegative) {
            throw new PayGridException(HttpStatus.UNPROCESSABLE_ENTITY, "INSUFFICIENT_FUNDS",
                    "Account " + code + " would go negative (balance " + balance + ", change " + delta + ")");
        }
        this.balance = next;
    }

    public UUID getId() { return id; }
    public String getCode() { return code; }
    public String getName() { return name; }
    public AccountType getType() { return type; }
    public String getCurrency() { return currency; }
    public long getBalance() { return balance; }
    public boolean isAllowNegative() { return allowNegative; }
    public Instant getCreatedAt() { return createdAt; }
}
