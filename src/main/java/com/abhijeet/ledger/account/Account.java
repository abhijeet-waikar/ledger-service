package com.abhijeet.ledger.account;

import com.abhijeet.ledger.common.LedgerException;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.time.Instant;
import java.util.UUID;

/**
 * An account holds a running balance. The balance is a cache of the ledger entries: the entries are
 * the truth, and the integration tests check that the two always agree.
 */
@Entity
@Table(name = "accounts")
public class Account {

    public enum Type {
        /** End-customer wallet. Can never go negative. */
        CUSTOMER,
        /** Tenant-owned account money enters/leaves through (e.g. funding). May go negative. */
        SYSTEM
    }

    public enum Status {
        ACTIVE,
        FROZEN
    }

    @Id
    private UUID id;

    @Column(name = "tenant_id", nullable = false)
    private String tenantId;

    @Column(name = "owner_ref", nullable = false)
    private String ownerRef;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Type type;

    @Column(nullable = false)
    private String currency;

    @Column(name = "balance_minor", nullable = false)
    private long balanceMinor;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Status status;

    @Version
    private long version;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    protected Account() {
        // for JPA
    }

    public Account(String tenantId, String ownerRef, Type type, String currency) {
        this.id = UUID.randomUUID();
        this.tenantId = tenantId;
        this.ownerRef = ownerRef;
        this.type = type;
        this.currency = currency;
        this.balanceMinor = 0;
        this.status = Status.ACTIVE;
        this.createdAt = Instant.now();
    }

    /** Removes money. Returns the new balance. */
    public long debit(long amountMinor) {
        requirePositive(amountMinor);
        requireActive();
        if (type == Type.CUSTOMER && balanceMinor < amountMinor) {
            throw LedgerException.unprocessable(
                    "INSUFFICIENT_FUNDS", "Account " + id + " has insufficient funds");
        }
        balanceMinor = Math.subtractExact(balanceMinor, amountMinor);
        return balanceMinor;
    }

    /** Adds money. Returns the new balance. */
    public long credit(long amountMinor) {
        requirePositive(amountMinor);
        requireActive();
        balanceMinor = Math.addExact(balanceMinor, amountMinor);
        return balanceMinor;
    }

    private void requireActive() {
        if (status != Status.ACTIVE) {
            throw LedgerException.unprocessable("ACCOUNT_NOT_ACTIVE", "Account " + id + " is " + status);
        }
    }

    private static void requirePositive(long amountMinor) {
        if (amountMinor <= 0) {
            throw LedgerException.unprocessable("INVALID_AMOUNT", "Amount must be positive");
        }
    }

    public UUID getId() {
        return id;
    }

    public String getTenantId() {
        return tenantId;
    }

    public String getOwnerRef() {
        return ownerRef;
    }

    public Type getType() {
        return type;
    }

    public String getCurrency() {
        return currency;
    }

    public long getBalanceMinor() {
        return balanceMinor;
    }

    public Status getStatus() {
        return status;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}
