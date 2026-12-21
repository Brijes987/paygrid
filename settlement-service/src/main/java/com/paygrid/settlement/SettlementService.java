package com.paygrid.settlement;

import com.paygrid.common.PayGridException;
import org.springframework.batch.core.*;
import org.springframework.batch.core.launch.JobLauncher;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Starts the two batch jobs and turns their results into something an API can return. */
@Service
public class SettlementService {

    public record PayoutRunSummary(Long jobExecutionId, String status, int created,
                                   Map<String, Long> payoutsByStatus, String payoutFile, String failure) {}

    public record ReconciliationDetail(ReconciliationRun run, List<ReconciliationItem> items) {}

    private final JobLauncher launcher;
    private final Job payoutJob;
    private final Job reconciliationJob;
    private final PayoutRepository payouts;
    private final ReconciliationRunRepository runs;
    private final ReconciliationItemRepository items;
    private final DataDirs dirs;

    public SettlementService(JobLauncher launcher,
                             @Qualifier("payoutJob") Job payoutJob,
                             @Qualifier("reconciliationJob") Job reconciliationJob,
                             PayoutRepository payouts, ReconciliationRunRepository runs,
                             ReconciliationItemRepository items, DataDirs dirs) {
        this.launcher = launcher;
        this.payoutJob = payoutJob;
        this.reconciliationJob = reconciliationJob;
        this.payouts = payouts;
        this.runs = runs;
        this.items = items;
        this.dirs = dirs;
    }

    /**
     * Runs the payout job and waits for it. Safe to call again for the same day: merchants that already have a payout
     * are skipped, PENDING payouts from an earlier failed run are finished, and nobody is paid twice.
     */
    public PayoutRunSummary runPayouts(LocalDate date, String currency) {
        JobParameters params = new JobParametersBuilder()
                .addString("settlementDate", date.toString())
                .addString("currency", currency)
                .addString("runId", UUID.randomUUID().toString())   // makes every run a new job instance
                .toJobParameters();
        JobExecution execution = launch(payoutJob, params);

        int created = (int) execution.getStepExecutions().stream()
                .filter(s -> s.getStepName().equals("createPayouts"))
                .mapToLong(StepExecution::getWriteCount).sum();
        Map<String, Long> byStatus = new LinkedHashMap<>();
        for (PayoutStatus status : PayoutStatus.values()) {
            byStatus.put(status.name(), payouts.countBySettlementDateAndCurrencyAndStatus(date, currency, status));
        }
        var context = execution.getExecutionContext();
        String file = context.containsKey("payoutFile") ? context.getString("payoutFile") : null;
        return new PayoutRunSummary(execution.getId(), execution.getStatus().name(), created, byStatus, file,
                failureOf(execution));
    }

    /** @param statementFileName the name of a file inside the statements folder; paths are not accepted */
    public ReconciliationRun reconcile(String statementFileName) {
        Path dir = dirs.statements();
        Path file = dir.resolve(statementFileName).normalize();
        if (!file.startsWith(dir) || file.equals(dir)) {
            throw PayGridException.badRequest("INVALID_STATEMENT_FILE",
                    "statementFile must be the name of a file in the statements folder");
        }
        if (!Files.isRegularFile(file)) {
            throw PayGridException.notFound("Statement file");
        }

        ReconciliationRun run = runs.save(new ReconciliationRun(statementFileName));
        JobParameters params = new JobParametersBuilder()
                .addString("statementPath", file.toString())
                .addString("runId", run.getId().toString())
                .toJobParameters();
        JobExecution execution = launch(reconciliationJob, params);

        StepExecution load = execution.getStepExecutions().stream()
                .filter(s -> s.getStepName().equals("loadStatement")).findFirst().orElse(null);
        ReconciliationRun finished = runs.findById(run.getId()).orElseThrow();
        finished.finish(execution.getStatus() == BatchStatus.COMPLETED ? RunStatus.COMPLETED : RunStatus.FAILED,
                load == null ? 0 : (int) load.getReadCount(), load == null ? 0 : (int) load.getReadSkipCount());
        return runs.save(finished);
    }

    public ReconciliationDetail reconciliation(UUID runId) {
        ReconciliationRun run = runs.findById(runId).orElseThrow(() -> PayGridException.notFound("Reconciliation run"));
        return new ReconciliationDetail(run, items.findByRunIdOrderByTypeAscReferenceAsc(runId));
    }

    public List<Payout> payouts(LocalDate date, String currency, PayoutStatus status) {
        return status == null
                ? payouts.findBySettlementDateAndCurrencyOrderByCreatedAtAsc(date, currency)
                : payouts.findBySettlementDateAndCurrencyAndStatusOrderByCreatedAtAsc(date, currency, status);
    }

    /** Demo helper: the statement a perfectly behaved bank would send for the payouts sent on that day. */
    public String generateStatement(LocalDate date, String currency) {
        List<Payout> sent = payouts.findBySettlementDateAndCurrencyAndStatusOrderByCreatedAtAsc(
                date, currency, PayoutStatus.SENT);
        if (sent.isEmpty()) {
            throw PayGridException.notFound("Sent payouts for " + date + " " + currency);
        }
        StringBuilder csv = new StringBuilder("reference,amount,currency\n");
        for (Payout p : sent) {
            csv.append(p.getId()).append(',').append(p.getAmount()).append(',').append(p.getCurrency()).append('\n');
        }
        String name = "statement-" + date + "-" + currency + ".csv";
        PayoutFileService.writeAtomically(dirs.statements().resolve(name), csv.toString());
        return name;
    }

    private JobExecution launch(Job job, JobParameters params) {
        try {
            return launcher.run(job, params);
        } catch (Exception e) {
            throw new IllegalStateException("Could not start job " + job.getName(), e);
        }
    }

    private static String failureOf(JobExecution execution) {
        if (execution.getStatus() == BatchStatus.COMPLETED) {
            return null;
        }
        return execution.getAllFailureExceptions().stream().findFirst()
                .map(Throwable::getMessage)
                .orElse(execution.getExitStatus().getExitDescription());
    }
}
