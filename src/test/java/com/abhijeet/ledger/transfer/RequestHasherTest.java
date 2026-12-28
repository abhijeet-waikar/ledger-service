package com.abhijeet.ledger.transfer;

import static org.assertj.core.api.Assertions.assertThat;

import com.abhijeet.ledger.transfer.TransferDtos.CreateTransferRequest;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class RequestHasherTest {

    private final UUID a = UUID.randomUUID();
    private final UUID b = UUID.randomUUID();

    @Test
    void sameRequestSameHash() {
        var r1 = new CreateTransferRequest(a, b, 100, "INR", "rent");
        var r2 = new CreateTransferRequest(a, b, 100, "INR", "rent");

        assertThat(RequestHasher.hash(r1)).isEqualTo(RequestHasher.hash(r2)).hasSize(64);
    }

    @Test
    void anyFieldChangeChangesHash() {
        var base = new CreateTransferRequest(a, b, 100, "INR", "rent");

        assertThat(RequestHasher.hash(base))
                .isNotEqualTo(RequestHasher.hash(new CreateTransferRequest(a, b, 101, "INR", "rent")))
                .isNotEqualTo(RequestHasher.hash(new CreateTransferRequest(b, a, 100, "INR", "rent")))
                .isNotEqualTo(RequestHasher.hash(new CreateTransferRequest(a, b, 100, "USD", "rent")))
                .isNotEqualTo(RequestHasher.hash(new CreateTransferRequest(a, b, 100, "INR", null)));
    }
}
