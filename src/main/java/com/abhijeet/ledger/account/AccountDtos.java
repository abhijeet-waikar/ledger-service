package com.abhijeet.ledger.account;

import com.abhijeet.ledger.transfer.LedgerEntry;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.UUID;

/** Request/response records for the accounts API. Entities are never exposed directly. */
public final class AccountDtos {

    private AccountDtos() {}

    public record CreateAccountRequest(
            @NotBlank @Size(max = 128) String ownerRef,
            @NotNull Account.Type type,
            @NotNull @Pattern(regexp = "^[A-Z]{3}$", message = "must be an ISO 4217 code, e.g. INR") String currency) {}

    public record AccountResponse(
            UUID id,
            String ownerRef,
            Account.Type type,
            String currency,
            long balanceMinor,
            Account.Status status,
            Instant createdAt) {

        public static AccountResponse from(Account a) {
            return new AccountResponse(
                    a.getId(), a.getOwnerRef(), a.getType(), a.getCurrency(),
                    a.getBalanceMinor(), a.getStatus(), a.getCreatedAt());
        }
    }

    public record EntryResponse(
            UUID id,
            UUID transferId,
            LedgerEntry.Direction direction,
            long amountMinor,
            long balanceAfterMinor,
            Instant createdAt) {

        public static EntryResponse from(LedgerEntry e) {
            return new EntryResponse(
                    e.getId(), e.getTransferId(), e.getDirection(),
                    e.getAmountMinor(), e.getBalanceAfterMinor(), e.getCreatedAt());
        }
    }
}
