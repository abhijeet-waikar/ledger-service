package com.abhijeet.ledger.account;

import com.abhijeet.ledger.account.AccountDtos.AccountResponse;
import com.abhijeet.ledger.account.AccountDtos.CreateAccountRequest;
import com.abhijeet.ledger.account.AccountDtos.EntryResponse;
import com.abhijeet.ledger.common.RequestHeaders;
import jakarta.validation.Valid;
import java.net.URI;
import java.util.List;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/v1/accounts")
public class AccountController {

    private final AccountService service;

    public AccountController(AccountService service) {
        this.service = service;
    }

    @PostMapping
    public ResponseEntity<AccountResponse> create(
            @RequestHeader(RequestHeaders.TENANT_ID) String tenantId,
            @Valid @RequestBody CreateAccountRequest request) {
        AccountResponse created = service.create(RequestHeaders.requireTenant(tenantId), request);
        return ResponseEntity.created(URI.create("/v1/accounts/" + created.id())).body(created);
    }

    @GetMapping("/{accountId}")
    public AccountResponse get(
            @RequestHeader(RequestHeaders.TENANT_ID) String tenantId,
            @PathVariable UUID accountId) {
        return service.get(RequestHeaders.requireTenant(tenantId), accountId);
    }

    @GetMapping("/{accountId}/entries")
    public List<EntryResponse> entries(
            @RequestHeader(RequestHeaders.TENANT_ID) String tenantId,
            @PathVariable UUID accountId,
            @RequestParam(defaultValue = "50") int limit) {
        return service.statement(RequestHeaders.requireTenant(tenantId), accountId, limit);
    }
}
