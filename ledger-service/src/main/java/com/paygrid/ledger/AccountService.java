package com.paygrid.ledger;

import com.paygrid.common.PayGridException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.UUID;

@Service
public class AccountService {

    public record Verification(UUID accountId, long cachedBalance, long recomputedBalance, boolean consistent) {}

    private final AccountRepository accounts;
    private final LedgerEntryRepository entries;
    private final TransactionTemplate tx;

    public AccountService(AccountRepository accounts, LedgerEntryRepository entries,
                          PlatformTransactionManager txManager) {
        this.accounts = accounts;
        this.entries = entries;
        this.tx = new TransactionTemplate(txManager);
    }

    public Account create(String code, String name, AccountType type, String currency, boolean allowNegative) {
        if (accounts.existsByCode(code)) {
            throw PayGridException.conflict("ACCOUNT_EXISTS", "Account code already exists: " + code);
        }
        return accounts.save(new Account(code, name, type, currency, allowNegative));
    }

    /** Get-or-create, safe when several requests try to create the same account at once. */
    public Account ensure(String code, String name, AccountType type, String currency, boolean allowNegative) {
        return accounts.findByCode(code).orElseGet(() -> {
            try {
                return tx.execute(s -> accounts.saveAndFlush(new Account(code, name, type, currency, allowNegative)));
            } catch (DataIntegrityViolationException raced) {
                return accounts.findByCode(code).orElseThrow(() -> raced);
            }
        });
    }

    @Transactional(readOnly = true)
    public Account get(UUID id) {
        return accounts.findById(id).orElseThrow(() -> PayGridException.notFound("Account"));
    }

    @Transactional(readOnly = true)
    public Account getByCode(String code) {
        return accounts.findByCode(code).orElseThrow(() -> PayGridException.notFound("Account"));
    }

    /** Rebuilds the balance from the immutable entries and compares it with the cached balance. */
    @Transactional(readOnly = true)
    public Verification verify(UUID id) {
        Account a = get(id);
        long debits = entries.sumAmount(id, Direction.DEBIT);
        long credits = entries.sumAmount(id, Direction.CREDIT);
        long recomputed = a.getType().normalSide() == Direction.DEBIT ? debits - credits : credits - debits;
        return new Verification(id, a.getBalance(), recomputed, a.getBalance() == recomputed);
    }
}
