package com.abhijeet.ledger.transfer;

import com.abhijeet.ledger.account.Account;
import com.abhijeet.ledger.account.AccountRepository;
import com.abhijeet.ledger.common.LedgerException;
import com.abhijeet.ledger.idempotency.IdempotencyStore;
import com.abhijeet.ledger.outbox.OutboxEvent;
import com.abhijeet.ledger.outbox.OutboxEventRepository;
import com.abhijeet.ledger.outbox.TransferCompletedEvent;
import com.abhijeet.ledger.transfer.TransferDtos.CreateTransferRequest;
import com.abhijeet.ledger.transfer.TransferDtos.TransferOutcome;
import com.abhijeet.ledger.transfer.TransferDtos.TransferResponse;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The money-moving core. Everything in {@link #transfer} runs in ONE database transaction: balances,
 * the journal row, both ledger entries and the outbox event commit together or not at all.
 */
@Service
public class TransferService {

    private final AccountRepository accounts;
    private final TransferRepository transfers;
    private final LedgerEntryRepository entries;
    private final OutboxEventRepository outbox;
    private final ObjectMapper json;

    public TransferService(AccountRepository accounts, TransferRepository transfers,
                           LedgerEntryRepository entries, OutboxEventRepository outbox, ObjectMapper json) {
        this.accounts = accounts;
        this.transfers = transfers;
        this.entries = entries;
        this.outbox = outbox;
        this.json = json;
    }

    @Transactional
    public TransferOutcome transfer(String tenantId, String idempotencyKey, String requestHash,
                                    CreateTransferRequest request) {
        // 1. Already done? (covers retries that arrive after the Redis entry expired, or with Redis down)
        Optional<TransferOutcome> previous = findPrevious(tenantId, idempotencyKey, requestHash);
        if (previous.isPresent()) {
            return previous.get();
        }

        if (request.fromAccountId().equals(request.toAccountId())) {
            throw LedgerException.unprocessable("SAME_ACCOUNT", "Source and destination must differ");
        }

        // 2. Lock both accounts in a GLOBAL order (smaller UUID first). If T1 locks A then B while T2
        //    locks B then A, they deadlock. Same order everywhere = no lock cycle = no deadlock.
        UUID firstId = min(request.fromAccountId(), request.toAccountId());
        UUID secondId = firstId.equals(request.fromAccountId()) ? request.toAccountId() : request.fromAccountId();
        Account first = lock(tenantId, firstId);
        Account second = lock(tenantId, secondId);
        Account from = first.getId().equals(request.fromAccountId()) ? first : second;
        Account to = from == first ? second : first;

        // 3. Business rules
        if (!from.getCurrency().equals(request.currency()) || !to.getCurrency().equals(request.currency())) {
            throw LedgerException.unprocessable("CURRENCY_MISMATCH",
                    "Both accounts must be in " + request.currency() + "; FX is out of scope");
        }

        // 4. Journal row first + flush: if a concurrent request with the same key won the race, the
        //    UNIQUE constraint fires HERE and the whole transaction rolls back (caller turns it into a replay).
        Transfer transfer = new Transfer(tenantId, idempotencyKey, requestHash, from.getId(), to.getId(),
                request.amountMinor(), request.currency(), request.reference());
        transfers.saveAndFlush(transfer);

        // 5. Double entry: one debit + one credit of the same amount. Sum of all balances stays constant.
        long fromBalance = from.debit(request.amountMinor());
        long toBalance = to.credit(request.amountMinor());
        entries.saveAll(List.of(
                new LedgerEntry(tenantId, transfer.getId(), from.getId(), LedgerEntry.Direction.DEBIT,
                        request.amountMinor(), fromBalance, transfer.getCreatedAt()),
                new LedgerEntry(tenantId, transfer.getId(), to.getId(), LedgerEntry.Direction.CREDIT,
                        request.amountMinor(), toBalance, transfer.getCreatedAt())));

        // 6. Event for the outside world, in the same transaction (transactional outbox).
        outbox.save(toOutboxEvent(transfer));

        // Account balance changes are flushed automatically at commit (JPA dirty checking).
        return new TransferOutcome(TransferResponse.from(transfer), false);
    }

    @Transactional(readOnly = true)
    public Optional<TransferOutcome> findPrevious(String tenantId, String idempotencyKey, String requestHash) {
        return transfers.findByTenantIdAndIdempotencyKey(tenantId, idempotencyKey).map(existing -> {
            if (!existing.getRequestHash().equals(requestHash)) {
                throw IdempotencyStore.keyReused();
            }
            return new TransferOutcome(TransferResponse.from(existing), true);
        });
    }

    @Transactional(readOnly = true)
    public TransferResponse get(String tenantId, UUID transferId) {
        return transfers.findByIdAndTenantId(transferId, tenantId)
                .map(TransferResponse::from)
                .orElseThrow(() -> LedgerException.notFound("Transfer", transferId));
    }

    private Account lock(String tenantId, UUID accountId) {
        // Filtering by tenantId means another tenant's account is simply "not found".
        return accounts.findForUpdate(accountId, tenantId)
                .orElseThrow(() -> LedgerException.notFound("Account", accountId));
    }

    private OutboxEvent toOutboxEvent(Transfer t) {
        UUID eventId = UUID.randomUUID();
        TransferCompletedEvent event = new TransferCompletedEvent(eventId, t.getTenantId(), t.getId(),
                t.getFromAccountId(), t.getToAccountId(), t.getAmountMinor(), t.getCurrency(), t.getCreatedAt());
        try {
            return new OutboxEvent(eventId, t.getTenantId(), "Transfer", t.getId(),
                    TransferCompletedEvent.TYPE, json.writeValueAsString(event), t.getCreatedAt());
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Cannot serialize event", e);
        }
    }

    private static UUID min(UUID a, UUID b) {
        return a.compareTo(b) <= 0 ? a : b;
    }
}
