package com.abhijeet.ledger.common;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** Typed view of the {@code ledger.*} block in application.yml. */
@ConfigurationProperties(prefix = "ledger")
public record LedgerProperties(Kafka kafka, Outbox outbox, Idempotency idempotency) {

    public record Kafka(String transferTopic) {}

    public record Outbox(int batchSize, long pollIntervalMs) {}

    /** ttl: how long a completed response is replayable. inProgressTtl: lease on a claimed key, so a
     * crash between DB commit and Redis update cannot block retries for the full ttl. */
    public record Idempotency(Duration ttl, Duration inProgressTtl) {}
}
