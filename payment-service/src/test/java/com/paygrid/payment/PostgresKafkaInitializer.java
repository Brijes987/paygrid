package com.paygrid.payment;

import org.springframework.boot.test.util.TestPropertyValues;
import org.springframework.context.ApplicationContextInitializer;
import org.springframework.context.ConfigurableApplicationContext;

/** Real PostgreSQL and real Kafka, with the Kafka listeners and the outbox relay switched on like in production. */
public class PostgresKafkaInitializer implements ApplicationContextInitializer<ConfigurableApplicationContext> {

    @Override
    public void initialize(ConfigurableApplicationContext context) {
        new PostgresInitializer().initialize(context);
        TestPropertyValues.of(
                "spring.kafka.bootstrap-servers=" + RealInfra.kafka().getBootstrapServers(),
                "paygrid.kafka.listener-enabled=true",
                "paygrid.kafka.topics-enabled=true",
                "paygrid.outbox.relay-enabled=true",
                "paygrid.outbox.poll-ms=200").applyTo(context);
    }
}
