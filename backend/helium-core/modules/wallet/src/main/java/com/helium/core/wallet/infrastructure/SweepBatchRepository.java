package com.helium.core.wallet.infrastructure;

import com.helium.core.wallet.domain.SweepBatch;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface SweepBatchRepository extends JpaRepository<SweepBatch, UUID> {
    List<SweepBatch> findAllByStatusOrderByCreatedAtAsc(String status);
}
