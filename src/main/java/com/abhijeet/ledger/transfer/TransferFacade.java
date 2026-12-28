package com.abhijeet.ledger.transfer;

import com.abhijeet.ledger.idempotency.IdempotencyStore;
import com.abhijeet.ledger.transfer.TransferDtos.CreateTransferRequest;
import com.abhijeet.ledger.transfer.TransferDtos.TransferOutcome;
import com.abhijeet.ledger.transfer.TransferDtos.TransferResponse;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import java.util.Optional;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Component;

/**
 * Orchestrates one transfer request: idempotency (Redis) around the transactional core (Postgres),
 * plus metrics. Deliberately NOT @Transactional: the Redis calls must sit outside the DB transaction,
 * and a unique-constraint failure must be caught after the transaction has rolled back.
 */
@Component
public class TransferFacade {

    private final TransferService service;
    private final IdempotencyStore idempotency;
    private final MeterRegistry meters;
    private final Timer duration;

    public TransferFacade(TransferService service, IdempotencyStore idempotency, MeterRegistry meters) {
        this.service = service;
        this.idempotency = idempotency;
        this.meters = meters;
        this.duration = Timer.builder("ledger.transfer.duration")
                .description("End-to-end transfer handling time")
                .register(meters);
    }

    public TransferOutcome execute(String tenantId, String idempotencyKey, CreateTransferRequest request) {
        return duration.record(() -> doExecute(tenantId, idempotencyKey, request));
    }

    private TransferOutcome doExecute(String tenantId, String key, CreateTransferRequest request) {
        String hash = RequestHasher.hash(request);

        Optional<TransferResponse> cached = idempotency.begin(tenantId, key, hash, TransferResponse.class);
        if (cached.isPresent()) {
            count("replayed");
            return new TransferOutcome(cached.get(), true);
        }

        try {
            TransferOutcome outcome = service.transfer(tenantId, key, hash, request);
            idempotency.complete(tenantId, key, hash, outcome.response());
            count(outcome.replayed() ? "replayed" : "created");
            return outcome;
        } catch (DataIntegrityViolationException e) {
            // A concurrent request with the same key committed first (only possible when Redis was
            // bypassed). Return its result instead of an error.
            return replayWinnerOrRethrow(tenantId, key, hash, e);
        } catch (RuntimeException e) {
            idempotency.release(tenantId, key); // let the client retry with the same key
            count("rejected");
            throw e;
        }
    }

    private TransferOutcome replayWinnerOrRethrow(String tenantId, String key, String hash,
                                                  DataIntegrityViolationException original) {
        try {
            TransferOutcome winner = service.findPrevious(tenantId, key, hash).orElseThrow(() -> original);
            idempotency.complete(tenantId, key, hash, winner.response());
            count("replayed");
            return winner;
        } catch (RuntimeException e) {
            idempotency.release(tenantId, key);
            count("rejected");
            throw e;
        }
    }

    private void count(String outcome) {
        meters.counter("ledger.transfers", "outcome", outcome).increment();
    }
}
