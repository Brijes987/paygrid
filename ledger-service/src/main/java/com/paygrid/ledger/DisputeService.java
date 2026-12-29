package com.paygrid.ledger;

import com.paygrid.common.PayGridException;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Chargebacks, booked in the ledger.
 *
 * OPEN  the money is put on hold at once, so it cannot be paid out while the dispute is undecided:
 *   DEBIT  merchant payable        what the merchant had available (up to the disputed amount)
 *   DEBIT  merchant receivable     the rest, if the merchant was already paid out: it now owes this to us
 *   CREDIT dispute hold            platform account that holds the disputed money
 * WON   the hold is given back:   DEBIT hold, CREDIT merchant payable / receivable (exactly what was taken)
 * LOST  the money goes to the cardholder's bank:   DEBIT hold, CREDIT gateway clearing
 *
 * Every posting has a reference ("dispute-hold:{id}", "dispute-resolve:{id}"), so a retry never books twice.
 * The dispute row changes in the same database transaction as its ledger entries.
 * Not modelled: the chargeback fee, and recovering a merchant's receivable from its future sales.
 */
@Service
public class DisputeService {

    private final AccountService accounts;
    private final AccountRepository accountRepo;
    private final LedgerService ledger;
    private final LedgerTransactionRepository transactions;
    private final LedgerEntryRepository entryRepo;
    private final DisputeRepository disputes;

    public DisputeService(AccountService accounts, AccountRepository accountRepo, LedgerService ledger,
                          LedgerTransactionRepository transactions, LedgerEntryRepository entryRepo,
                          DisputeRepository disputes) {
        this.accounts = accounts;
        this.accountRepo = accountRepo;
        this.ledger = ledger;
        this.transactions = transactions;
        this.entryRepo = entryRepo;
        this.disputes = disputes;
    }

    public Dispute open(UUID paymentId, UUID merchantId, long amount, String currency, DisputeReason reason) {
        LedgerTransaction capture = transactions.findByReference("payment-capture:" + paymentId)
                .orElseThrow(() -> new PayGridException(HttpStatus.NOT_FOUND, "PAYMENT_NOT_CAPTURED",
                        "Payment " + paymentId + " has no captured money in the ledger"));
        List<LedgerEntry> captureEntries = entryRepo.findByTransactionIdOrderByIdAsc(capture.getId());

        String payableCode = "MERCHANT:" + merchantId + ":PAYABLE:" + currency;
        Account payable = accountRepo.findByCode(payableCode).orElse(null);
        boolean belongsToMerchant = payable != null
                && captureEntries.stream().anyMatch(e -> e.getAccountId().equals(payable.getId()));
        if (!belongsToMerchant) {
            throw new PayGridException(HttpStatus.UNPROCESSABLE_ENTITY, "PAYMENT_MERCHANT_MISMATCH",
                    "Payment " + paymentId + " was not captured for this merchant in " + currency);
        }

        long gross = captureEntries.stream().filter(e -> e.getDirection() == Direction.DEBIT)
                .mapToLong(LedgerEntry::getAmount).sum();
        long alreadyLost = disputes.sumAmount(paymentId, DisputeStatus.LOST);
        if (amount > gross - alreadyLost) {
            throw new PayGridException(HttpStatus.UNPROCESSABLE_ENTITY, "DISPUTE_EXCEEDS_PAYMENT",
                    "Only " + (gross - alreadyLost) + " of this payment can still be disputed");
        }
        if (disputes.existsByOpenKey(paymentId.toString())) {
            throw PayGridException.conflict("DISPUTE_ALREADY_OPEN", "This payment already has an open dispute");
        }

        long fromPayable = Math.min(amount, payable.getBalance());
        long fromReceivable = amount - fromPayable;

        UUID id = UUID.randomUUID();
        Account hold = accounts.ensure("PLATFORM:DISPUTE_HOLD:" + currency, "Disputed money on hold",
                AccountType.LIABILITY, currency, false);
        List<LedgerService.EntryCommand> entries = new ArrayList<>();
        if (fromPayable > 0) {
            entries.add(new LedgerService.EntryCommand(payable.getId(), Direction.DEBIT, fromPayable, currency));
        }
        if (fromReceivable > 0) {
            Account receivable = receivable(merchantId, currency);
            entries.add(new LedgerService.EntryCommand(receivable.getId(), Direction.DEBIT, fromReceivable, currency));
        }
        entries.add(new LedgerService.EntryCommand(hold.getId(), Direction.CREDIT, amount, currency));

        ledger.post("dispute-hold:" + id, "Hold " + amount + " for dispute " + id + " on payment " + paymentId,
                entries, held -> disputes.saveAndFlush(new Dispute(id, paymentId, merchantId, currency, amount, reason,
                        fromPayable, fromReceivable, held.getId())));
        return disputes.findById(id).orElseThrow(() -> PayGridException.notFound("Dispute"));
    }

    /** The decision from the card network. Repeating the same decision is harmless; the opposite one is refused. */
    public Dispute resolve(UUID id, DisputeStatus outcome) {
        if (outcome != DisputeStatus.WON && outcome != DisputeStatus.LOST) {
            throw PayGridException.badRequest("INVALID_OUTCOME", "outcome must be WON or LOST");
        }
        Dispute d = disputes.findById(id).orElseThrow(() -> PayGridException.notFound("Dispute"));
        if (!d.getStatus().isOpen()) {
            if (d.getStatus() == outcome) {
                return d;
            }
            throw PayGridException.conflict("DISPUTE_CLOSED", "This dispute was already decided: " + d.getStatus());
        }

        String currency = d.getCurrency();
        Account hold = accounts.getByCode("PLATFORM:DISPUTE_HOLD:" + currency);
        List<LedgerService.EntryCommand> entries = new ArrayList<>();
        entries.add(new LedgerService.EntryCommand(hold.getId(), Direction.DEBIT, d.getAmount(), currency));
        if (outcome == DisputeStatus.WON) {
            if (d.getHeldFromPayable() > 0) {
                Account payable = accounts.getByCode("MERCHANT:" + d.getMerchantId() + ":PAYABLE:" + currency);
                entries.add(new LedgerService.EntryCommand(payable.getId(), Direction.CREDIT, d.getHeldFromPayable(), currency));
            }
            if (d.getHeldFromReceivable() > 0) {
                Account receivable = receivable(d.getMerchantId(), currency);
                entries.add(new LedgerService.EntryCommand(receivable.getId(), Direction.CREDIT, d.getHeldFromReceivable(), currency));
            }
        } else {
            Account clearing = accounts.ensure("PLATFORM:GATEWAY_CLEARING:" + currency, "Gateway clearing",
                    AccountType.ASSET, currency, true);
            entries.add(new LedgerService.EntryCommand(clearing.getId(), Direction.CREDIT, d.getAmount(), currency));
        }

        ledger.post("dispute-resolve:" + id, "Dispute " + id + " " + outcome, entries, closing -> {
            Dispute fresh = disputes.findById(id).orElseThrow(() -> PayGridException.notFound("Dispute"));
            fresh.close(outcome, closing.getId());
        });
        return disputes.findById(id).orElseThrow(() -> PayGridException.notFound("Dispute"));
    }

    /** The merchant answers the dispute. Only its own disputes are visible: others answer 404. */
    @Transactional
    public Dispute submitEvidence(UUID merchantId, UUID id, String text) {
        Dispute d = mine(merchantId, id);
        if (d.getStatus() == DisputeStatus.UNDER_REVIEW) {
            throw PayGridException.conflict("EVIDENCE_ALREADY_SUBMITTED", "Evidence was already sent for this dispute");
        }
        if (d.getStatus() != DisputeStatus.NEEDS_RESPONSE) {
            throw PayGridException.conflict("DISPUTE_CLOSED", "This dispute was already decided: " + d.getStatus());
        }
        d.submitEvidence(text);
        return d;
    }

    @Transactional(readOnly = true)
    public Dispute mine(UUID merchantId, UUID id) {
        Dispute d = disputes.findById(id).orElseThrow(() -> PayGridException.notFound("Dispute"));
        if (!d.getMerchantId().equals(merchantId)) {
            throw PayGridException.notFound("Dispute");
        }
        return d;
    }

    @Transactional(readOnly = true)
    public List<Dispute> list(UUID merchantId, DisputeStatus status, int size) {
        PageRequest page = PageRequest.of(0, size);
        return status == null
                ? disputes.findByMerchantIdOrderByOpenedAtDesc(merchantId, page)
                : disputes.findByMerchantIdAndStatusOrderByOpenedAtDesc(merchantId, status, page);
    }

    @Transactional(readOnly = true)
    public Dispute get(UUID id) {
        return disputes.findById(id).orElseThrow(() -> PayGridException.notFound("Dispute"));
    }

    private Account receivable(UUID merchantId, String currency) {
        return accounts.ensure("MERCHANT:" + merchantId + ":RECEIVABLE:" + currency, "Merchant receivable",
                AccountType.ASSET, currency, false);
    }
}
