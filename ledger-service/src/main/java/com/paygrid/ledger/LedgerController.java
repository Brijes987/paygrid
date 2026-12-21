package com.paygrid.ledger;

import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/ledger")
public class LedgerController {

    public record CreateAccountRequest(@NotBlank @Size(max = 150) String code, @NotBlank String name,
                                       @NotNull AccountType type,
                                       @NotBlank @Pattern(regexp = "INR|USD|EUR") String currency,
                                       boolean allowNegative) {}

    public record EntryRequest(@NotNull UUID accountId, @NotNull Direction direction,
                               @Min(1) long amount, @NotBlank String currency) {}

    public record PostRequest(@NotBlank @Size(max = 100) String reference, @Size(max = 255) String description,
                              @NotEmpty @Valid List<EntryRequest> entries) {}

    public record CaptureRequest(@NotNull UUID paymentId, @NotNull UUID merchantId, @Min(1) long amount,
                                 @NotBlank @Pattern(regexp = "INR|USD|EUR") String currency) {}

    public record AccountView(UUID id, String code, String name, AccountType type, String currency,
                              long balance, boolean allowNegative) {
        static AccountView of(Account a) {
            return new AccountView(a.getId(), a.getCode(), a.getName(), a.getType(), a.getCurrency(),
                    a.getBalance(), a.isAllowNegative());
        }
    }

    public record EntryView(Long id, UUID accountId, Direction direction, long amount, String currency,
                            Instant createdAt) {
        static EntryView of(LedgerEntry e) {
            return new EntryView(e.getId(), e.getAccountId(), e.getDirection(), e.getAmount(), e.getCurrency(),
                    e.getCreatedAt());
        }
    }

    public record TransactionView(UUID id, String reference, String description, Instant createdAt,
                                  List<EntryView> entries) {
        static TransactionView of(LedgerService.Result r) {
            var t = r.transaction();
            return new TransactionView(t.getId(), t.getReference(), t.getDescription(), t.getCreatedAt(),
                    r.entries().stream().map(EntryView::of).toList());
        }
    }

    public record PayoutRequest(@NotNull UUID payoutId, @NotNull UUID merchantId, @Min(1) long amount,
                                @NotBlank @Pattern(regexp = "INR|USD|EUR") String currency) {}

    /** A merchant the platform owes money to. */
    public record PayableView(UUID accountId, UUID merchantId, String currency, long balance) {}

    public record PageView<T>(List<T> items, long total, int page, int size) {}

    private final AccountService accounts;
    private final LedgerService ledger;
    private final CapturePostingService capture;
    private final PayoutPostingService payout;
    private final AccountRepository accountRepo;
    private final LedgerEntryRepository entryRepo;

    public LedgerController(AccountService accounts, LedgerService ledger, CapturePostingService capture,
                            PayoutPostingService payout, AccountRepository accountRepo,
                            LedgerEntryRepository entryRepo) {
        this.accounts = accounts;
        this.ledger = ledger;
        this.capture = capture;
        this.payout = payout;
        this.accountRepo = accountRepo;
        this.entryRepo = entryRepo;
    }

    @PostMapping("/accounts")
    @ResponseStatus(HttpStatus.CREATED)
    public AccountView createAccount(@Valid @RequestBody CreateAccountRequest req) {
        return AccountView.of(accounts.create(req.code(), req.name(), req.type(), req.currency(), req.allowNegative()));
    }

    @GetMapping("/accounts/{id}")
    public AccountView getAccount(@PathVariable UUID id) {
        return AccountView.of(accounts.get(id));
    }

    @GetMapping("/accounts")
    public AccountView getAccountByCode(@RequestParam String code) {
        return AccountView.of(accounts.getByCode(code));
    }

    /** Merchants owed at least minBalance: the input of a settlement run. */
    @GetMapping("/accounts/payable")
    public List<PayableView> payables(@RequestParam String currency,
                                      @RequestParam(defaultValue = "1") long minBalance) {
        if (!List.of("INR", "USD", "EUR").contains(currency)) {
            throw com.paygrid.common.PayGridException.badRequest("INVALID_CURRENCY", "Currency must be INR, USD or EUR");
        }
        return accountRepo.findByPrefix(AccountType.LIABILITY, "MERCHANT:%", currency, Math.max(minBalance, 1)).stream()
                .map(a -> toPayable(a))
                .filter(java.util.Objects::nonNull)
                .toList();
    }

    @GetMapping("/accounts/{id}/entries")
    public PageView<EntryView> entries(@PathVariable UUID id,
                                       @RequestParam(defaultValue = "0") int page,
                                       @RequestParam(defaultValue = "20") int size) {
        accounts.get(id);
        Page<LedgerEntry> result = entryRepo.findByAccountId(id,
                PageRequest.of(Math.max(page, 0), Math.min(Math.max(size, 1), 100), Sort.by(Sort.Direction.DESC, "id")));
        return new PageView<>(result.getContent().stream().map(EntryView::of).toList(),
                result.getTotalElements(), result.getNumber(), result.getSize());
    }

    @GetMapping("/accounts/{id}/verify")
    public AccountService.Verification verify(@PathVariable UUID id) {
        return accounts.verify(id);
    }

    @PostMapping("/transactions")
    public ResponseEntity<TransactionView> post(@Valid @RequestBody PostRequest req) {
        List<LedgerService.EntryCommand> commands = req.entries().stream()
                .map(e -> new LedgerService.EntryCommand(e.accountId(), e.direction(), e.amount(), e.currency()))
                .toList();
        return respond(ledger.post(req.reference(), req.description(), commands));
    }

    @GetMapping("/transactions/{id}")
    public TransactionView getTransaction(@PathVariable UUID id) {
        return TransactionView.of(ledger.getTransaction(id));
    }

    @PostMapping("/payments/capture")
    public ResponseEntity<TransactionView> capture(@Valid @RequestBody CaptureRequest req) {
        return respond(capture.postCapture(req.paymentId(), req.merchantId(), req.amount(), req.currency()));
    }

    @PostMapping("/payouts")
    public ResponseEntity<TransactionView> payout(@Valid @RequestBody PayoutRequest req) {
        return respond(payout.postPayout(req.payoutId(), req.merchantId(), req.amount(), req.currency()));
    }

    @GetMapping("/trial-balance")
    public List<LedgerService.TrialBalanceRow> trialBalance() {
        return ledger.trialBalance();
    }

    /** Account codes look like MERCHANT:{merchantId}:PAYABLE:{currency}; anything else is ignored. */
    private static PayableView toPayable(Account a) {
        String[] parts = a.getCode().split(":");
        if (parts.length != 4 || !parts[2].equals("PAYABLE")) {
            return null;
        }
        try {
            return new PayableView(a.getId(), UUID.fromString(parts[1]), a.getCurrency(), a.getBalance());
        } catch (IllegalArgumentException notAUuid) {
            return null;
        }
    }

    private ResponseEntity<TransactionView> respond(LedgerService.Result r) {
        var body = TransactionView.of(r);
        if (r.replayed()) {
            return ResponseEntity.ok().header("Idempotent-Replayed", "true").body(body);
        }
        return ResponseEntity.status(HttpStatus.CREATED).body(body);
    }
}
