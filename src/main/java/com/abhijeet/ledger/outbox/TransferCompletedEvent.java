package com.abhijeet.ledger.outbox;

import java.time.Instant;
import java.util.UUID;

/**
 * Public event contract published to Kafka. eventId lets consumers de-duplicate, because the outbox
 * relay guarantees at-least-once delivery, not exactly-once.
 */
public record TransferCompletedEvent(
        UUID eventId,
        String tenantId,
        UUID transferId,
        UUID fromAccountId,
        UUID toAccountId,
        long amountMinor,
        String currency,
        Instant occurredAt) {

    public static final String TYPE = "TransferCompleted";
}
