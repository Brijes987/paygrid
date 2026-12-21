package com.paygrid.settlement;

import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;

import java.time.LocalDate;
import java.util.UUID;

import static org.hamcrest.Matchers.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class SettlementApiTest extends SettlementTestBase {

    @Test
    void aRunCanBeStartedAndInspectedThroughTheApi() throws Exception {
        LocalDate day = nextDate();
        UUID m = UUID.randomUUID();
        LEDGER.owes(new StubLedger.Owed(m, 64_000));

        mvc.perform(post("/api/v1/settlement/runs").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"settlementDate\":\"" + day + "\",\"currency\":\"INR\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status", is("COMPLETED")))
                .andExpect(jsonPath("$.created", is(1)))
                .andExpect(jsonPath("$.payoutsByStatus.SENT", is(1)));

        mvc.perform(get("/api/v1/settlement/payouts").param("date", day.toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(1)))
                .andExpect(jsonPath("$[0].merchantId", is(m.toString())))
                .andExpect(jsonPath("$[0].amount", is(64000)))
                .andExpect(jsonPath("$[0].status", is("SENT")));

        mvc.perform(get("/api/v1/settlement/payouts").param("date", day.toString()).param("status", "FAILED"))
                .andExpect(jsonPath("$", hasSize(0)));
    }

    @Test
    void aRunWithoutABodyDefaultsToTodayInRupees() throws Exception {
        mvc.perform(post("/api/v1/settlement/runs"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status", is("COMPLETED")))
                .andExpect(jsonPath("$.created", is(0)));
    }

    @Test
    void anInvalidCurrencyIsRejected() throws Exception {
        mvc.perform(post("/api/v1/settlement/runs").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"currency\":\"XYZ\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code", is("VALIDATION_FAILED")));
        mvc.perform(get("/api/v1/settlement/payouts").param("currency", "XYZ"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code", is("INVALID_CURRENCY")));
    }

    @Test
    void payoutsCanBeReconciledAgainstAGeneratedBankStatement() throws Exception {
        LocalDate day = nextDate();
        LEDGER.owes(new StubLedger.Owed(UUID.randomUUID(), 25_000), new StubLedger.Owed(UUID.randomUUID(), 35_000));
        service.runPayouts(day, "INR");

        String statement = JsonPath.read(mvc.perform(post("/api/v1/settlement/dev/bank-statement")
                        .param("date", day.toString()).param("currency", "INR"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(), "$.statementFile");

        String body = mvc.perform(post("/api/v1/settlement/reconciliations").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"statementFile\":\"" + statement + "\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status", is("COMPLETED")))
                .andExpect(jsonPath("$.matched", is(2)))
                .andExpect(jsonPath("$.exceptions", is(0)))
                .andReturn().getResponse().getContentAsString();
        String runId = JsonPath.read(body, "$.id");

        mvc.perform(get("/api/v1/settlement/reconciliations/" + runId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.run.matched", is(2)))
                .andExpect(jsonPath("$.items", hasSize(2)))
                .andExpect(jsonPath("$.items[*].type", everyItem(is("MATCHED"))));

        mvc.perform(get("/api/v1/settlement/payouts").param("date", day.toString()).param("status", "SETTLED"))
                .andExpect(jsonPath("$", hasSize(2)));
    }

    @Test
    void unknownRunsAndFilesAndPathsAreRefused() throws Exception {
        mvc.perform(get("/api/v1/settlement/reconciliations/" + UUID.randomUUID()))
                .andExpect(status().isNotFound());
        mvc.perform(post("/api/v1/settlement/reconciliations").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"statementFile\":\"nope.csv\"}"))
                .andExpect(status().isNotFound());
        mvc.perform(post("/api/v1/settlement/reconciliations").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"statementFile\":\"../payouts/x.csv\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code", is("INVALID_STATEMENT_FILE")));
    }
}
