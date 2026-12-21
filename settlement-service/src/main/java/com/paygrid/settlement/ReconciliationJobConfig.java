package com.paygrid.settlement;

import org.springframework.batch.core.Job;
import org.springframework.batch.core.Step;
import org.springframework.batch.core.configuration.annotation.StepScope;
import org.springframework.batch.core.job.builder.JobBuilder;
import org.springframework.batch.core.repository.JobRepository;
import org.springframework.batch.core.step.builder.StepBuilder;
import org.springframework.batch.core.step.tasklet.Tasklet;
import org.springframework.batch.item.ItemWriter;
import org.springframework.batch.item.file.FlatFileItemReader;
import org.springframework.batch.item.file.FlatFileParseException;
import org.springframework.batch.item.file.LineMapper;
import org.springframework.batch.item.file.builder.FlatFileItemReaderBuilder;
import org.springframework.batch.repeat.RepeatStatus;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.io.FileSystemResource;
import org.springframework.transaction.PlatformTransactionManager;

import java.util.UUID;

/**
 * The reconciliation job. Job parameters: statementPath (absolute path of the CSV), runId (the ReconciliationRun row).
 *
 *  1. loadStatement  reads the CSV "reference,amount,currency" into bank_statement_lines. A malformed line is skipped
 *                    and counted, not fatal: one bad row must not stop a whole day's reconciliation.
 *  2. compare        matches the lines against our payouts (see ReconciliationService).
 */
@Configuration
public class ReconciliationJobConfig {

    @Bean
    Job reconciliationJob(JobRepository jobRepository,
                          @Qualifier("loadStatementStep") Step loadStatementStep,
                          @Qualifier("compareStep") Step compareStep) {
        return new JobBuilder("reconciliationJob", jobRepository)
                .start(loadStatementStep)
                .next(compareStep)
                .build();
    }

    @Bean
    @StepScope
    FlatFileItemReader<BankStatementLine> statementReader(@Value("#{jobParameters['statementPath']}") String path,
                                                          @Value("#{jobParameters['runId']}") String runId) {
        UUID run = UUID.fromString(runId);
        return new FlatFileItemReaderBuilder<BankStatementLine>()
                .name("statementReader")
                .resource(new FileSystemResource(path))
                .linesToSkip(1)                                 // the header
                .lineMapper(lineMapper(run))
                .build();
    }

    /** reference,amount,currency  e.g.  3f2a...,98000,INR */
    static LineMapper<BankStatementLine> lineMapper(UUID run) {
        return (line, lineNumber) -> {
            String[] parts = line.split(",", -1);
            if (parts.length != 3) {
                throw new FlatFileParseException("expected 3 columns: reference,amount,currency", line, lineNumber);
            }
            String reference = parts[0].trim();
            String currency = parts[2].trim();
            if (reference.isEmpty() || reference.length() > 100) {
                throw new FlatFileParseException("bad reference", line, lineNumber);
            }
            if (!currency.matches("[A-Z]{3}")) {
                throw new FlatFileParseException("bad currency", line, lineNumber);
            }
            long amount;
            try {
                amount = Long.parseLong(parts[1].trim());
            } catch (NumberFormatException e) {
                throw new FlatFileParseException("amount is not a whole number", line, lineNumber);
            }
            if (amount <= 0) {
                throw new FlatFileParseException("amount must be positive", line, lineNumber);
            }
            return new BankStatementLine(run, lineNumber, reference, amount, currency);
        };
    }

    @Bean
    ItemWriter<BankStatementLine> statementSaver(BankStatementLineRepository lines) {
        return chunk -> lines.saveAll(chunk.getItems());
    }

    @Bean
    Step loadStatementStep(JobRepository jobRepository, PlatformTransactionManager txManager,
                           @Qualifier("statementReader") FlatFileItemReader<BankStatementLine> reader,
                           @Qualifier("statementSaver") ItemWriter<BankStatementLine> writer) {
        return new StepBuilder("loadStatement", jobRepository)
                .<BankStatementLine, BankStatementLine>chunk(100, txManager)
                .reader(reader)
                .writer(writer)
                .faultTolerant()
                .skip(FlatFileParseException.class)
                .skipLimit(1000)
                .build();
    }

    @Bean
    @StepScope
    Tasklet compareTasklet(ReconciliationService service, @Value("#{jobParameters['runId']}") String runId) {
        UUID run = UUID.fromString(runId);
        return (contribution, chunkContext) -> {
            service.compare(run);
            return RepeatStatus.FINISHED;
        };
    }

    @Bean
    Step compareStep(JobRepository jobRepository, PlatformTransactionManager txManager,
                     @Qualifier("compareTasklet") Tasklet tasklet) {
        return new StepBuilder("compare", jobRepository).tasklet(tasklet, txManager).build();
    }
}
