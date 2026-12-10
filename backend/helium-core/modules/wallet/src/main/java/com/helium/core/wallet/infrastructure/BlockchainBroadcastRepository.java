package com.helium.core.wallet.infrastructure;

import com.helium.core.wallet.domain.BlockchainBroadcast;
import com.helium.core.wallet.domain.BlockchainBroadcastStatus;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface BlockchainBroadcastRepository extends JpaRepository<BlockchainBroadcast, UUID> {
    int countByWithdrawalId(UUID withdrawalId);

    Optional<BlockchainBroadcast> findFirstByWithdrawalIdAndStatusOrderByCreatedAtDesc(
        UUID withdrawalId,
        BlockchainBroadcastStatus status
    );

    List<BlockchainBroadcast> findTop100ByOrderByCreatedAtDesc();

    List<BlockchainBroadcast> findTop100ByStatusAndBroadcastedAtBeforeOrderByBroadcastedAtAsc(
        BlockchainBroadcastStatus status,
        Instant before
    );

    @Query("""
        select b from BlockchainBroadcast b
        where b.status = 'BROADCASTED'
          and b.broadcastedAt < :cutoff
          and not exists (
              select 1 from WithdrawalConfirmation c
              where c.withdrawalId = b.withdrawalId
                and c.status = 'CONFIRMED'
          )
        order by b.broadcastedAt asc
        """)
    List<BlockchainBroadcast> findStuckUnconfirmedBroadcasts(@Param("cutoff") Instant cutoff);
}
