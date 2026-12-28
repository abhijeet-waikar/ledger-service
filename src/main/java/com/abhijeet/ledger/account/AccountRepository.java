package com.abhijeet.ledger.account;

import jakarta.persistence.LockModeType;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface AccountRepository extends JpaRepository<Account, UUID> {

    Optional<Account> findByIdAndTenantId(UUID id, String tenantId);

    /**
     * SELECT ... FOR UPDATE: takes a row lock held until the transaction commits, so two transfers
     * touching the same account run one after the other instead of both reading the old balance.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select a from Account a where a.id = :id and a.tenantId = :tenantId")
    Optional<Account> findForUpdate(@Param("id") UUID id, @Param("tenantId") String tenantId);
}
