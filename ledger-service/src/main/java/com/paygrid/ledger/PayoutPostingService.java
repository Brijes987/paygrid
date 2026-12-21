package com.paygrid.ledger;

import org.springframework.stereotype.Service;

import java.util.List;
import java.util.UUID;

/**
 * Books a payout to a merchant:
 *   DEBIT  merchant payable   (we no longer owe the merchant this money)   amount
 *   CREDIT platform bank      (cash leaves our bank account)               amount
 * The reference "payout:{payoutId}" makes the booking idempotent, so a settlement run that is retried or restarted
 * can never pay the same payout twice. The merchant payable account may not go negative, so a payout larger than
 * what the merchant is owed is refused (INSUFFICIENT_FUNDS) even if the caller has a bug.
 *
 * The bank account is allowed to go negative: moving money from the payment gateway into our bank account is not
 * modelled yet (see ADR 0005).
 */
@Service
public class PayoutPostingService {

    private final AccountService accounts;
    private final LedgerService ledger;

    public PayoutPostingService(AccountService accounts, LedgerService ledger) {
        this.accounts = accounts;
        this.ledger = ledger;
    }

    public LedgerService.Result postPayout(UUID payoutId, UUID merchantId, long amount, String currency) {
        Account merchant = accounts.getByCode("MERCHANT:" + merchantId + ":PAYABLE:" + currency);
        Account bank = accounts.ensure("PLATFORM:BANK:" + currency, "Bank account", AccountType.ASSET, currency, true);
        return ledger.post("payout:" + payoutId, "Payout " + payoutId + " to merchant " + merchantId, List.of(
                new LedgerService.EntryCommand(merchant.getId(), Direction.DEBIT, amount, currency),
                new LedgerService.EntryCommand(bank.getId(), Direction.CREDIT, amount, currency)));
    }
}
