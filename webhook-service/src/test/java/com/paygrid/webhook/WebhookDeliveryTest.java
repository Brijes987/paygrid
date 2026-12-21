package com.paygrid.webhook;

import com.paygrid.common.PayGridException;
import com.paygrid.common.events.PaymentStatusChangedEvent;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/** The whole delivery path, from an incoming event to an HTTP call, against a stub merchant server. */
@SpringBootTest
class WebhookDeliveryTest {

    @Autowired PaymentStatusHandler handler;
    @Autowired WebhookDispatcher dispatcher;
    @Autowired WebhookService service;
    @Autowired WebhookDeliveryRepository deliveries;
    @Autowired WebhookEndpointRepository endpoints;
    @Autowired ObjectMapper mapper;

    @BeforeEach
    void clean() {
        deliveries.deleteAll();
    }

    private String eventJson(UUID merchant, UUID payment, String status) throws Exception {
        return mapper.writeValueAsString(PaymentStatusChangedEvent.of(payment, merchant, status, 49_900, "INR",
                status.equals("REFUNDED") ? "compensation" : null, Instant.now()));
    }

    private WebhookDelivery only(UUID merchant) {
        List<WebhookDelivery> list = service.listDeliveries(merchant, null, 10);
        assertEquals(1, list.size());
        return list.get(0);
    }

    @Test
    void anEventFansOutToActiveEndpointsOnlyAndReplaysAreIgnored() throws Exception {
        UUID merchant = UUID.randomUUID();
        UUID payment = UUID.randomUUID();
        service.createEndpoint(merchant, "http://127.0.0.1:9/a");
        WebhookEndpoint disabled = service.createEndpoint(merchant, "http://127.0.0.1:9/b");
        service.deactivate(merchant, disabled.getId());
        String json = eventJson(merchant, payment, "CAPTURED");

        assertEquals(1, handler.handle(json), "only the active endpoint gets a delivery");
        assertEquals(0, handler.handle(json), "Kafka redelivering the same event creates nothing new");
        assertEquals(1, service.listDeliveries(merchant, null, 10).size());
    }

    @Test
    void aMerchantWithNoEndpointsGetsNothing() throws Exception {
        assertEquals(0, handler.handle(eventJson(UUID.randomUUID(), UUID.randomUUID(), "CAPTURED")));
    }

    @Test
    void aSuccessfulDeliveryIsSignedAndMarkedDelivered() throws Exception {
        UUID merchant = UUID.randomUUID();
        UUID payment = UUID.randomUUID();
        try (StubServer merchantServer = StubServer.alwaysStatus(200)) {
            WebhookEndpoint endpoint = service.createEndpoint(merchant, merchantServer.url());
            handler.handle(eventJson(merchant, payment, "CAPTURED"));

            dispatcher.dispatchDue();

            WebhookDelivery d = only(merchant);
            assertEquals(DeliveryStatus.DELIVERED, d.getStatus());
            assertEquals(1, d.getAttempts());
            assertEquals(200, d.getLastStatusCode());
            assertNotNull(d.getDeliveredAt());

            assertEquals(1, merchantServer.received.size());
            StubServer.Received r = merchantServer.received.get(0);
            assertEquals("/hook", r.path());
            assertEquals("payment.captured", r.headers().get("x-paygrid-event-type"));
            assertEquals(d.getEventId().toString(), r.headers().get("x-paygrid-event-id"));
            assertEquals("1", r.headers().get("x-paygrid-delivery-attempt"));
            assertTrue(r.body().contains("\"type\":\"payment.captured\""), r.body());
            assertTrue(r.body().contains(payment.toString()));
            assertTrue(r.body().contains("\"amount\":49900"));
            assertTrue(WebhookSigner.verify(endpoint.getSecret(), r.headers().get("x-paygrid-signature"),
                            r.body(), 300, Instant.now().getEpochSecond()),
                    "the merchant can verify the call with the secret it was given");
        }
    }

    @Test
    void aFailingEndpointIsRetriedAndEventuallySucceeds() throws Exception {
        UUID merchant = UUID.randomUUID();
        try (StubServer merchantServer = new StubServer(n -> n == 1 ? 500 : 200)) {
            service.createEndpoint(merchant, merchantServer.url());
            handler.handle(eventJson(merchant, UUID.randomUUID(), "CAPTURED"));

            dispatcher.dispatchDue();
            WebhookDelivery afterFirst = only(merchant);
            assertEquals(DeliveryStatus.PENDING, afterFirst.getStatus(), "a 500 means try again later");
            assertEquals(1, afterFirst.getAttempts());
            assertEquals(500, afterFirst.getLastStatusCode());

            dispatcher.dispatchDue();
            WebhookDelivery afterSecond = only(merchant);
            assertEquals(DeliveryStatus.DELIVERED, afterSecond.getStatus());
            assertEquals(2, afterSecond.getAttempts());
            assertEquals("2", merchantServer.received.get(1).headers().get("x-paygrid-delivery-attempt"));
            assertEquals(merchantServer.received.get(0).body(), merchantServer.received.get(1).body(),
                    "a retry sends the identical body");
        }
    }

    @Test
    void itGivesUpAfterTheLastAttemptAndAMerchantCanRedeliver() throws Exception {
        UUID merchant = UUID.randomUUID();
        try (StubServer merchantServer = new StubServer(n -> n <= 3 ? 503 : 200)) {
            service.createEndpoint(merchant, merchantServer.url());
            handler.handle(eventJson(merchant, UUID.randomUUID(), "CAPTURED"));

            for (int i = 0; i < 5; i++) {
                dispatcher.dispatchDue();
            }
            WebhookDelivery failed = only(merchant);
            assertEquals(DeliveryStatus.FAILED, failed.getStatus());
            assertEquals(3, failed.getAttempts(), "test config: first attempt plus two retries");
            assertEquals("HTTP 503", failed.getLastError());
            assertEquals(3, merchantServer.received.size(), "no attempts after giving up");

            WebhookDelivery requeued = service.redeliver(merchant, failed.getId());
            assertEquals(DeliveryStatus.PENDING, requeued.getStatus());
            assertEquals(0, requeued.getAttempts());

            dispatcher.dispatchDue();
            assertEquals(DeliveryStatus.DELIVERED, only(merchant).getStatus());
        }
    }

    @Test
    void anUnreachableEndpointCountsAsAFailedAttempt() throws Exception {
        UUID merchant = UUID.randomUUID();
        service.createEndpoint(merchant, "http://127.0.0.1:1/hook");
        handler.handle(eventJson(merchant, UUID.randomUUID(), "CAPTURED"));

        dispatcher.dispatchDue();

        WebhookDelivery d = only(merchant);
        assertEquals(DeliveryStatus.PENDING, d.getStatus());
        assertEquals(1, d.getAttempts());
        assertNull(d.getLastStatusCode());
        assertNotNull(d.getLastError());
    }

    @Test
    void deactivatingTheEndpointStopsPendingDeliveries() throws Exception {
        UUID merchant = UUID.randomUUID();
        try (StubServer merchantServer = StubServer.alwaysStatus(200)) {
            WebhookEndpoint endpoint = service.createEndpoint(merchant, merchantServer.url());
            handler.handle(eventJson(merchant, UUID.randomUUID(), "CAPTURED"));
            service.deactivate(merchant, endpoint.getId());

            dispatcher.dispatchDue();

            assertEquals(0, merchantServer.received.size(), "nothing is sent to a disabled endpoint");
            assertEquals(DeliveryStatus.FAILED, only(merchant).getStatus());
        }
    }

    @Test
    void onlyFailedDeliveriesCanBeRedelivered() throws Exception {
        UUID merchant = UUID.randomUUID();
        try (StubServer merchantServer = StubServer.alwaysStatus(200)) {
            service.createEndpoint(merchant, merchantServer.url());
            handler.handle(eventJson(merchant, UUID.randomUUID(), "CAPTURED"));
            dispatcher.dispatchDue();
            WebhookDelivery delivered = only(merchant);

            PayGridException e = assertThrows(PayGridException.class,
                    () -> service.redeliver(merchant, delivered.getId()));
            assertEquals("NOT_REDELIVERABLE", e.code());
            assertThrows(PayGridException.class, () -> service.redeliver(UUID.randomUUID(), delivered.getId()));
        }
    }
}
