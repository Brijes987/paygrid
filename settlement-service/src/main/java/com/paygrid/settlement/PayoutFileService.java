package com.paygrid.settlement;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * Writes the file that would be handed to the bank: one line per booked payout. The payout id is the reference, which
 * is how the bank statement can be matched back to us later.
 */
@Service
public class PayoutFileService {

    private final PayoutRepository payouts;
    private final DataDirs dirs;

    public PayoutFileService(PayoutRepository payouts, DataDirs dirs) {
        this.payouts = payouts;
        this.dirs = dirs;
    }

    /** @return the file written, or null when there was nothing to send */
    @Transactional
    public Path writeFor(LocalDate date, String currency, String runId) {
        List<Payout> booked = payouts.findBySettlementDateAndCurrencyAndStatusOrderByCreatedAtAsc(
                date, currency, PayoutStatus.BOOKED);
        if (booked.isEmpty()) {
            return null;
        }
        StringBuilder csv = new StringBuilder("reference,merchantId,amount,currency\n");
        for (Payout p : booked) {
            csv.append(p.getId()).append(',').append(p.getMerchantId()).append(',')
                    .append(p.getAmount()).append(',').append(p.getCurrency()).append('\n');
        }
        String shortRun = runId == null ? UUID.randomUUID().toString().substring(0, 8)
                : runId.substring(0, Math.min(8, runId.length()));
        Path file = dirs.payouts().resolve("payouts-" + date + "-" + currency + "-" + shortRun + ".csv");
        writeAtomically(file, csv.toString());

        booked.forEach(p -> {
            p.markSent();
            payouts.save(p);
        });
        return file;
    }

    /** Write to a temp file and move it into place, so nobody ever sees a half-written payout file. */
    static void writeAtomically(Path target, String content) {
        try {
            Files.createDirectories(target.getParent());
            Path tmp = Files.createTempFile(target.getParent(), "write-", ".tmp");
            Files.writeString(tmp, content, StandardCharsets.UTF_8);
            Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException e) {
            throw new IllegalStateException("Could not write " + target, e);
        }
    }
}
