package com.abhijeet.ledger.account;

import com.abhijeet.ledger.account.AccountDtos.AccountResponse;
import com.abhijeet.ledger.account.AccountDtos.CreateAccountRequest;
import com.abhijeet.ledger.account.AccountDtos.EntryResponse;
import com.abhijeet.ledger.common.LedgerException;
import com.abhijeet.ledger.transfer.LedgerEntryRepository;
import java.util.List;
import java.util.UUID;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AccountService {

    private static final int MAX_PAGE = 200;

    private final AccountRepository accounts;
    private final LedgerEntryRepository entries;

    public AccountService(AccountRepository accounts, LedgerEntryRepository entries) {
        this.accounts = accounts;
        this.entries = entries;
    }

    @Transactional
    public AccountResponse create(String tenantId, CreateAccountRequest request) {
        Account account = new Account(tenantId, request.ownerRef(), request.type(), request.currency());
        return AccountResponse.from(accounts.save(account));
    }

    @Transactional(readOnly = true)
    public AccountResponse get(String tenantId, UUID accountId) {
        return AccountResponse.from(load(tenantId, accountId));
    }

    @Transactional(readOnly = true)
    public List<EntryResponse> statement(String tenantId, UUID accountId, int limit) {
        load(tenantId, accountId); // 404 if the account is not this tenant's
        int pageSize = Math.min(Math.max(limit, 1), MAX_PAGE);
        return entries
                .findByTenantIdAndAccountIdOrderByCreatedAtDesc(tenantId, accountId, PageRequest.of(0, pageSize))
                .stream()
                .map(EntryResponse::from)
                .toList();
    }

    private Account load(String tenantId, UUID accountId) {
        return accounts.findByIdAndTenantId(accountId, tenantId)
                .orElseThrow(() -> LedgerException.notFound("Account", accountId));
    }
}
