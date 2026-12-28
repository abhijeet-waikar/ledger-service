package com.abhijeet.ledger.transfer;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.UUID;

public final class TransferDtos {

    private TransferDtos() {}

    public record CreateTransferRequest(
            @NotNull UUID fromAccountId,
            @NotNull UUID toAccountId,
            @Positive long amountMinor,
            @NotNull @Pattern(regexp = "^[A-Z]{3}$") String currency,
            @Size(max = 140) String reference) {}

    public record TransferResponse(
            UUID id,
            UUID fromAccountId,
            UUID toAccountId,
            long amountMinor,
            String currency,
            String reference,
            Transfer.Status status,
            Instant createdAt) {

        public static TransferResponse from(Transfer t) {
            return new TransferResponse(
                    t.getId(), t.getFromAccountId(), t.getToAccountId(), t.getAmountMinor(),
                    t.getCurrency(), t.getReference(), t.getStatus(), t.getCreatedAt());
        }
    }

    /** Result of executing a transfer: replayed = true when an earlier identical request is returned. */
    public record TransferOutcome(TransferResponse response, boolean replayed) {}
}
