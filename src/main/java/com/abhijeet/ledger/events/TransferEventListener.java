package com.abhijeet.ledger.events;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/**
 * Example downstream consumer (think: audit log, notifications, analytics). Lives in this service to
 * keep the demo small; in production it would be a separate service with its own database.
 *
 * <p>EXERCISE 1 (docs/LEARNING_GUIDE.md): make this consumer idempotent. The relay is at-least-once,
 * so the same eventId can arrive twice.
 */
@Component
public class TransferEventListener {

    private static final Logger log = LoggerFactory.getLogger(TransferEventListener.class);

    private final Counter consumed;

    public TransferEventListener(MeterRegistry meters) {
        this.consumed = meters.counter("ledger.events.consumed");
    }

    @KafkaListener(topics = "${ledger.kafka.transfer-topic}", groupId = "ledger-audit")
    public void onTransferEvent(ConsumerRecord<String, String> record) {
        consumed.increment();
        log.info("Audit: received event key={} partition={} offset={} payload={}",
                record.key(), record.partition(), record.offset(), record.value());
    }
}
