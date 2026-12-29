package com.paygrid.ledger;

import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.web.servlet.MockMvc;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.*;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/** Many requests open a dispute on the same payment at once: exactly one wins and the money is held once. */
@SpringBootTest
@AutoConfigureMockMvc
@ContextConfiguration(initializers = PostgresInitializer.class)
class DisputeConcurrencyOnPostgresIT {

    @Autowired MockMvc mvc;

    @Test
    void onlyOneOfManySimultaneousDisputesOnAPaymentIsOpened() throws Exception {
        UUID payment = UUID.randomUUID();
        UUID merchant = UUID.randomUUID();
        mvc.perform(post("/api/v1/ledger/payments/capture").contentType(MediaType.APPLICATION_JSON)
                .content("{\"paymentId\":\"" + payment + "\",\"merchantId\":\"" + merchant
                        + "\",\"amount\":100000,\"currency\":\"INR\"}"));

        String body = "{\"paymentId\":\"" + payment + "\",\"merchantId\":\"" + merchant
                + "\",\"amount\":30000,\"currency\":\"INR\",\"reason\":\"FRAUDULENT\"}";
        int callers = 8;
        ExecutorService pool = Executors.newFixedThreadPool(callers);
        CountDownLatch go = new CountDownLatch(1);
        List<Future<Integer>> results = new ArrayList<>();
        for (int i = 0; i < callers; i++) {
            results.add(pool.submit(() -> {
                go.await();
                return mvc.perform(post("/api/v1/ledger/disputes").contentType(MediaType.APPLICATION_JSON).content(body))
                        .andReturn().getResponse().getStatus();
            }));
        }
        go.countDown();
        int created = 0;
        int conflicts = 0;
        for (Future<Integer> f : results) {
            int status = f.get(30, TimeUnit.SECONDS);
            if (status == 201) created++;
            else if (status == 409) conflicts++;
        }
        pool.shutdown();

        assertEquals(1, created, "exactly one dispute is opened");
        assertEquals(callers - 1, conflicts, "everyone else is told it conflicts");
        String account = mvc.perform(get("/api/v1/ledger/accounts").param("code", "MERCHANT:" + merchant + ":PAYABLE:INR"))
                .andReturn().getResponse().getContentAsString();
        int payable = JsonPath.read(account, "$.balance");
        assertEquals(68000, payable, "the money is held once, not once per request");
    }
}
