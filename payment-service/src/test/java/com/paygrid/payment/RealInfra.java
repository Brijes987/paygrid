package com.paygrid.payment;

import org.apache.kafka.clients.admin.AdminClient;
import org.apache.kafka.clients.admin.NewTopic;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.utility.DockerImageName;

import java.util.List;
import java.util.Map;

/**
 * One real PostgreSQL and one real Kafka per test JVM, started the first time a test asks for them and removed by
 * Testcontainers when the JVM ends. Same images as docker-compose, so "works in the test" means "works in compose".
 */
final class RealInfra {

    private static PostgreSQLContainer<?> postgres;
    private static KafkaContainer kafka;

    private RealInfra() {}

    static synchronized PostgreSQLContainer<?> postgres() {
        if (postgres == null) {
            postgres = new PostgreSQLContainer<>("postgres:16");
            postgres.start();
        }
        return postgres;
    }

    static synchronized KafkaContainer kafka() {
        if (kafka == null) {
            kafka = new KafkaContainer(DockerImageName.parse("apache/kafka:3.8.0"));
            kafka.start();
            // create the shared topics up front, as the services would, so listeners never wait for auto-creation
            try (AdminClient admin = AdminClient.create(Map.of("bootstrap.servers", kafka.getBootstrapServers()))) {
                admin.createTopics(List.of(new NewTopic("payment.events", 3, (short) 1),
                        new NewTopic("payment.status", 3, (short) 1),
                        new NewTopic("ledger.events", 3, (short) 1))).all().get();
            } catch (Exception e) {
                throw new IllegalStateException("could not create the Kafka topics", e);
            }
        }
        return kafka;
    }
}
