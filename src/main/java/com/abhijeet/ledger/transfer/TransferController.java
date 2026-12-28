package com.abhijeet.ledger.transfer;

import com.abhijeet.ledger.common.RequestHeaders;
import com.abhijeet.ledger.transfer.TransferDtos.CreateTransferRequest;
import com.abhijeet.ledger.transfer.TransferDtos.TransferOutcome;
import com.abhijeet.ledger.transfer.TransferDtos.TransferResponse;
import jakarta.validation.Valid;
import java.net.URI;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/v1/transfers")
public class TransferController {

    private final TransferFacade facade;
    private final TransferService service;

    public TransferController(TransferFacade facade, TransferService service) {
        this.facade = facade;
        this.service = service;
    }

    /**
     * Idempotency-Key is REQUIRED: a client that times out must be able to retry safely without
     * moving money twice. A replay returns the original 201 body plus "Idempotent-Replayed: true".
     */
    @PostMapping
    public ResponseEntity<TransferResponse> create(
            @RequestHeader(RequestHeaders.TENANT_ID) String tenantId,
            @RequestHeader(RequestHeaders.IDEMPOTENCY_KEY) String idempotencyKey,
            @Valid @RequestBody CreateTransferRequest request) {
        TransferOutcome outcome = facade.execute(
                RequestHeaders.requireTenant(tenantId),
                RequestHeaders.requireIdempotencyKey(idempotencyKey),
                request);
        return ResponseEntity.created(URI.create("/v1/transfers/" + outcome.response().id()))
                .header(RequestHeaders.IDEMPOTENT_REPLAYED, Boolean.toString(outcome.replayed()))
                .body(outcome.response());
    }

    @GetMapping("/{transferId}")
    public TransferResponse get(
            @RequestHeader(RequestHeaders.TENANT_ID) String tenantId,
            @PathVariable UUID transferId) {
        return service.get(RequestHeaders.requireTenant(tenantId), transferId);
    }
}
