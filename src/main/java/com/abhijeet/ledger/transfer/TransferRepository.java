package com.abhijeet.ledger.transfer;

import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface TransferRepository extends JpaRepository<Transfer, UUID> {

    Optional<Transfer> findByIdAndTenantId(UUID id, String tenantId);

    Optional<Transfer> findByTenantIdAndIdempotencyKey(String tenantId, String idempotencyKey);
}
