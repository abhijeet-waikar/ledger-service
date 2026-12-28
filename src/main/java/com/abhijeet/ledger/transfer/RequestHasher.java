package com.abhijeet.ledger.transfer;

import com.abhijeet.ledger.transfer.TransferDtos.CreateTransferRequest;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

/**
 * Fingerprint of a transfer request. If a client reuses an Idempotency-Key with a DIFFERENT body,
 * that is a client bug: we reject it instead of silently returning the old result.
 */
public final class RequestHasher {

    private RequestHasher() {}

    public static String hash(CreateTransferRequest r) {
        String canonical = String.join("|",
                r.fromAccountId().toString(),
                r.toAccountId().toString(),
                Long.toString(r.amountMinor()),
                r.currency(),
                r.reference() == null ? "" : r.reference());
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(canonical.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is always available in the JDK", e);
        }
    }
}
