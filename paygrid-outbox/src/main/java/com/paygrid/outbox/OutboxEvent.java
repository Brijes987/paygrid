package com.paygrid.outbox;

import jakarta.persistence.*;

import java.time.Instant;

/** One row per event waiting to be (or already) published. Written in the same DB transaction as the business change. */
@Entity
@Table(name = "outbox_events")
public class OutboxEvent {

    /** Auto-increment id doubles as the publishing order. */
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "aggregate_type", nullable = false, length = 50)
    private String aggregateType;

    @Column(name = "aggregate_id", nullable = false, length = 100)
    private String aggregateId;

    @Column(name = "event_type", nullable = false, length = 100)
    private String eventType;

    @Column(nullable = false, length = 100)
    private String topic;

    @Column(name = "event_key", nullable = false, length = 100)
    private String eventKey;

    @Column(nullable = false, length = 4000)
    private String payload;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt = Instant.now();

    @Column(name = "published_at")
    private Instant publishedAt;

    @Column(nullable = false)
    private int attempts;

    @Column(name = "last_error", length = 500)
    private String lastError;

    /** W3C trace context of the request that caused this event, so the trace can continue through Kafka. May be null. */
    @Column(name = "traceparent", length = 100)
    private String traceparent;

    protected OutboxEvent() {}

    public OutboxEvent(String topic, String eventKey, String aggregateType, String aggregateId,
                       String eventType, String payload) {
        this(topic, eventKey, aggregateType, aggregateId, eventType, payload, null);
    }

    public OutboxEvent(String topic, String eventKey, String aggregateType, String aggregateId,
                       String eventType, String payload, String traceparent) {
        this.traceparent = traceparent;
        this.topic = topic;
        this.eventKey = eventKey;
        this.aggregateType = aggregateType;
        this.aggregateId = aggregateId;
        this.eventType = eventType;
        this.payload = payload;
    }

    public Long getId() { return id; }
    public String getAggregateType() { return aggregateType; }
    public String getAggregateId() { return aggregateId; }
    public String getEventType() { return eventType; }
    public String getTopic() { return topic; }
    public String getEventKey() { return eventKey; }
    public String getPayload() { return payload; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getPublishedAt() { return publishedAt; }
    public int getAttempts() { return attempts; }
    public String getLastError() { return lastError; }
    public String getTraceparent() { return traceparent; }
}
