package com.helium.core.wallet.infrastructure;

import com.helium.core.wallet.domain.Deposit;
import com.helium.core.wallet.domain.DepositStatus;
import jakarta.persistence.LockModeType;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface DepositRepository extends JpaRepository<Deposit, UUID> {
    Optional<Deposit> findByNetworkCodeAndTxHashAndOutputIndex(String networkCode, String txHash, int outputIndex);

    List<Deposit> findAllByNetworkCodeAndStatusIn(String networkCode, Collection<DepositStatus> statuses);

    @Query("""
        select d from Deposit d
        where d.networkCode = :networkCode
          and (
            d.status in ('DETECTED', 'PENDING_CONFIRMATIONS', 'CONFIRMED')
            or (d.status = 'POSTED_TO_LEDGER' and d.postedAt >= :finalityCutoff)
          )
        """)
    List<Deposit> findDepositsMonitoringWindow(
        @Param("networkCode") String networkCode,
        @Param("finalityCutoff") Instant finalityCutoff
    );

    @Query("""
        select d from Deposit d
        where d.networkCode = :networkCode
          and d.status = 'POSTED_TO_LEDGER'
          and not exists (select 1 from SweepItem s where s.depositId = d.id)
        order by d.postedAt asc
        """)
    List<Deposit> findUnsweptPostedDeposits(@Param("networkCode") String networkCode);

    long countByAssetCodeAndNetworkCodeAndStatus(String assetCode, String networkCode, DepositStatus status);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select deposit from Deposit deposit where deposit.id = :id")
    Optional<Deposit> findByIdForUpdate(@Param("id") UUID id);

    @Query("""
        select coalesce(sum(deposit.amount), 0)
        from Deposit deposit
        where deposit.assetCode = :assetCode
          and deposit.networkCode = :networkCode
          and deposit.status = :status
        """)
    BigDecimal sumAmountByAssetCodeAndNetworkCodeAndStatus(
        @Param("assetCode") String assetCode,
        @Param("networkCode") String networkCode,
        @Param("status") DepositStatus status
    );
}
