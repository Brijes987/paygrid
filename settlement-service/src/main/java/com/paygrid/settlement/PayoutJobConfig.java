package com.paygrid.settlement;

import org.springframework.batch.core.Job;
import org.springframework.batch.core.Step;
import org.springframework.batch.core.configuration.annotation.StepScope;
import org.springframework.batch.core.job.builder.JobBuilder;
import org.springframework.batch.core.repository.JobRepository;
import org.springframework.batch.core.step.builder.StepBuilder;
import org.springframework.batch.core.step.tasklet.Tasklet;
import org.springframework.batch.item.ItemProcessor;
import org.springframework.batch.item.ItemWriter;
import org.springframework.batch.item.support.ListItemReader;
import org.springframework.batch.repeat.RepeatStatus;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.retry.backoff.FixedBackOffPolicy;
import org.springframework.transaction.PlatformTransactionManager;

import java.nio.file.Path;
import java.time.LocalDate;

/**
 * The payout job, in three steps. Job parameters: settlementDate, currency, runId (unique per run).
 *
 *  1. createPayouts  each merchant the ledger owes at least minPayout gets a PENDING payout for the day, for exactly the
 *                    amount owed right now. A merchant that already has a payout for the day is skipped, so a second
 *                    run on the same day cannot create a second payout.
 *  2. bookPayouts    each PENDING payout is booked in the ledger. The ledger booking is idempotent, so retrying or
 *                    re-running can never pay twice. A temporary ledger failure is retried 3 times, then the payout is
 *                    left PENDING for the next run. A permanent refusal marks it FAILED.
 *  3. writePayoutFile BOOKED payouts go into a CSV for the bank and become SENT.
 */
@Configuration
public class PayoutJobConfig {

    @Bean
    Job payoutJob(JobRepository jobRepository,
                  @Qualifier("createPayoutsStep") Step createPayoutsStep,
                  @Qualifier("bookPayoutsStep") Step bookPayoutsStep,
                  @Qualifier("writePayoutFileStep") Step writePayoutFileStep) {
        return new JobBuilder("payoutJob", jobRepository)
                .start(createPayoutsStep)
                .next(bookPayoutsStep)
                .next(writePayoutFileStep)
                .build();
    }

    // ---- step 1: create payouts ----

    @Bean
    @StepScope
    ListItemReader<PayableAccount> payableReader(LedgerClient ledger, SettlementProperties props,
                                                 @Value("#{jobParameters['currency']}") String currency) {
        return new ListItemReader<>(ledger.payableAccounts(currency, props.minPayout()));
    }

    @Bean
    @StepScope
    ItemProcessor<PayableAccount, Payout> payoutCreator(PayoutRepository payouts,
                                                        @Value("#{jobParameters['settlementDate']}") String date,
                                                        @Value("#{jobParameters['currency']}") String currency) {
        LocalDate settlementDate = LocalDate.parse(date);
        return account -> payouts.existsByMerchantIdAndCurrencyAndSettlementDate(
                account.merchantId(), currency, settlementDate)
                ? null   // returning null filters the item out: this merchant already has today's payout
                : new Payout(account.merchantId(), currency, settlementDate, account.balance());
    }

    @Bean
    ItemWriter<Payout> payoutSaver(PayoutRepository payouts) {
        return chunk -> payouts.saveAll(chunk.getItems());
    }

    @Bean
    Step createPayoutsStep(JobRepository jobRepository, PlatformTransactionManager txManager,
                           @Qualifier("payableReader") ListItemReader<PayableAccount> reader,
                           @Qualifier("payoutCreator") ItemProcessor<PayableAccount, Payout> processor,
                           @Qualifier("payoutSaver") ItemWriter<Payout> writer) {
        return new StepBuilder("createPayouts", jobRepository)
                .<PayableAccount, Payout>chunk(20, txManager)
                .reader(reader)
                .processor(processor)
                .writer(writer)
                .build();
    }

    // ---- step 2: book payouts in the ledger ----

    @Bean
    @StepScope
    ListItemReader<Payout> pendingPayoutReader(PayoutRepository payouts,
                                               @Value("#{jobParameters['settlementDate']}") String date,
                                               @Value("#{jobParameters['currency']}") String currency) {
        // loaded once up front: the rows change status while the step runs, so paging through them live would skip some
        return new ListItemReader<>(payouts.findBySettlementDateAndCurrencyAndStatusOrderByCreatedAtAsc(
                LocalDate.parse(date), currency, PayoutStatus.PENDING));
    }

    @Bean
    ItemProcessor<Payout, Payout> payoutBooker(LedgerClient ledger) {
        return payout -> {
            LedgerClient.BookingResult result = ledger.bookPayout(
                    payout.getId(), payout.getMerchantId(), payout.getAmount(), payout.getCurrency());
            if (result.booked()) {
                payout.markBooked(result.transactionId());
            } else {
                payout.markFailed(result.rejection());
            }
            return payout;
        };
    }

    @Bean
    Step bookPayoutsStep(JobRepository jobRepository, PlatformTransactionManager txManager,
                         SettlementProperties props,
                         @Qualifier("pendingPayoutReader") ListItemReader<Payout> reader,
                         @Qualifier("payoutBooker") ItemProcessor<Payout, Payout> processor,
                         @Qualifier("payoutSaver") ItemWriter<Payout> writer) {
        FixedBackOffPolicy backOff = new FixedBackOffPolicy();
        backOff.setBackOffPeriod(props.retryBackoffMs());
        return new StepBuilder("bookPayouts", jobRepository)
                .<Payout, Payout>chunk(10, txManager)
                .reader(reader)
                .processor(processor)
                .writer(writer)
                .faultTolerant()
                .retry(LedgerUnavailableException.class)
                .retryLimit(3)
                .backOffPolicy(backOff)
                .skip(LedgerUnavailableException.class)   // after 3 tries: leave it PENDING for the next run
                .skipLimit(1000)
                .build();
    }

    // ---- step 3: write the bank file ----

    @Bean
    @StepScope
    Tasklet payoutFileTasklet(PayoutFileService files,
                              @Value("#{jobParameters['settlementDate']}") String date,
                              @Value("#{jobParameters['currency']}") String currency,
                              @Value("#{jobParameters['runId']}") String runId) {
        return (contribution, chunkContext) -> {
            Path file = files.writeFor(LocalDate.parse(date), currency, runId);
            if (file != null) {
                contribution.getStepExecution().getJobExecution().getExecutionContext()
                        .putString("payoutFile", file.toString());
            }
            return RepeatStatus.FINISHED;
        };
    }

    @Bean
    Step writePayoutFileStep(JobRepository jobRepository, PlatformTransactionManager txManager,
                             @Qualifier("payoutFileTasklet") Tasklet tasklet) {
        return new StepBuilder("writePayoutFile", jobRepository).tasklet(tasklet, txManager).build();
    }
}
