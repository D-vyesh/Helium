package com.helium.core.wallet.infrastructure;

import com.helium.core.wallet.domain.SweepItem;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface SweepItemRepository extends JpaRepository<SweepItem, UUID> {
    List<SweepItem> findAllByBatchId(UUID batchId);

    boolean existsByDepositId(UUID depositId);
}
