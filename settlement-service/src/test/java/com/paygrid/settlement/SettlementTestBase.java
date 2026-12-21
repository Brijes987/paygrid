package com.paygrid.settlement;

import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Shared setup. All settlement tests extend this, so they share one Spring context, one stub ledger and one temporary
 * data folder (Spring Batch creates its tables once per database, so one context is also the simplest thing).
 */
@SpringBootTest
@AutoConfigureMockMvc
abstract class SettlementTestBase {

    static final StubLedger LEDGER = new StubLedger();
    static final Path DATA_DIR = tempDir();
    private static final AtomicInteger DAY = new AtomicInteger();

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("paygrid.settlement.ledger-url", LEDGER::url);
        registry.add("paygrid.settlement.data-dir", DATA_DIR::toString);
    }

    @Autowired SettlementService service;
    @Autowired PayoutRepository payouts;
    @Autowired MockMvc mvc;

    @BeforeEach
    void cleanSlate() {
        payouts.deleteAll();
        LEDGER.owes();
    }

    /** Every test gets its own settlement date, so tests cannot see each other's payouts. */
    static LocalDate nextDate() {
        return LocalDate.of(2030, 1, 1).plusDays(DAY.incrementAndGet());
    }

    private static Path tempDir() {
        try {
            return Files.createTempDirectory("paygrid-settlement-test");
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }
}
