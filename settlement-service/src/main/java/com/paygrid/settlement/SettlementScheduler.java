package com.paygrid.settlement;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;

import java.time.LocalDate;
import java.time.ZoneOffset;

/** Runs the INR payout job every day at 02:00 UTC when paygrid.settlement.scheduler-enabled=true. */
@Configuration
@EnableScheduling
@ConditionalOnProperty(name = "paygrid.settlement.scheduler-enabled", havingValue = "true")
public class SettlementScheduler {

    private static final Logger log = LoggerFactory.getLogger(SettlementScheduler.class);

    private final SettlementService service;

    public SettlementScheduler(SettlementService service) {
        this.service = service;
    }

    @Scheduled(cron = "${paygrid.settlement.cron:0 0 2 * * *}", zone = "UTC")
    void daily() {
        var summary = service.runPayouts(LocalDate.now(ZoneOffset.UTC), "INR");
        log.info("scheduled settlement finished: {} {}", summary.status(), summary.payoutsByStatus());
    }
}
