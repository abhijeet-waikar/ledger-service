package com.abhijeet.ledger.outbox;

import com.abhijeet.ledger.common.LedgerProperties;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicLong;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Polls the outbox and publishes to Kafka. Delivery is AT-LEAST-ONCE: if the process dies after
 * Kafka acknowledged but before published_at is committed, the event is sent again on restart.
 * Consumers must de-duplicate by eventId.
 */
@Component
public class OutboxRelay {

    private static final Logger log = LoggerFactory.getLogger(OutboxRelay.class);

    private final OutboxEventRepository repository;
    private final KafkaTemplate<String, String> kafka;
    private final TransactionTemplate tx;
    private final String topic;
    private final int batchSize;
    private final Counter published;
    private final Counter failures;
    private final AtomicLong pending = new AtomicLong();

    public OutboxRelay(OutboxEventRepository repository, KafkaTemplate<String, String> kafka,
                       TransactionTemplate tx, LedgerProperties props, MeterRegistry meters) {
        this.repository = repository;
        this.kafka = kafka;
        this.tx = tx;
        this.topic = props.kafka().transferTopic();
        this.batchSize = props.outbox().batchSize();
        this.published = meters.counter("ledger.outbox.published");
        this.failures = meters.counter("ledger.outbox.publish.failures");
        Gauge.builder("ledger.outbox.pending", pending, AtomicLong::get)
                .description("Events written but not yet published to Kafka (consumer lag starts here)")
                .register(meters);
    }

    @Scheduled(fixedDelayString = "${ledger.outbox.poll-interval-ms}")
    public void publishPending() {
        tx.executeWithoutResult(status -> {
            List<OutboxEvent> batch = repository.lockNextBatch(batchSize);
            for (OutboxEvent event : batch) {
                try {
                    // Key = aggregate id (the transfer id). Events with the same key land on the same
                    // partition, in order. Per-ACCOUNT ordering would need the account id as key (DESIGN.md).
                    kafka.send(topic, event.getAggregateId().toString(), event.getPayload())
                            .get(5, TimeUnit.SECONDS);
                    event.markPublished(Instant.now());
                    published.increment();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return;
                } catch (ExecutionException | TimeoutException e) {
                    // Stop this batch; rows already marked are committed, the rest retry next poll.
                    failures.increment();
                    log.warn("Outbox publish failed for event {}; will retry", event.getId(), e);
                    return;
                }
            }
        });
        pending.set(repository.countByPublishedAtIsNull());
    }
}
