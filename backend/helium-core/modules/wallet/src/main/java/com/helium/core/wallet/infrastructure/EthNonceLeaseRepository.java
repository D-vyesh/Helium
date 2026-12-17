package com.helium.core.wallet.infrastructure;

import com.helium.core.wallet.domain.EthNonceLease;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface EthNonceLeaseRepository extends JpaRepository<EthNonceLease, UUID> {
    @Query(
        "select max(l.nonce) from EthNonceLease l "
            + "where l.sourceAddress = :sourceAddress and l.chainId = :chainId "
            + "and l.status in ('LEASED', 'BROADCASTED', 'CONFIRMED')"
    )
    Optional<Long> findMaxActiveNonce(String sourceAddress, long chainId);

    List<EthNonceLease> findAllByWithdrawalId(UUID withdrawalId);

    Optional<EthNonceLease> findFirstByWithdrawalIdAndStatusInOrderByLeasedAtDesc(UUID withdrawalId, List<String> statuses);

    Optional<EthNonceLease> findFirstBySweepBatchIdAndStatusInOrderByLeasedAtDesc(UUID sweepBatchId, List<String> statuses);

    Optional<EthNonceLease> findFirstByTxHashAndStatusInOrderByLeasedAtDesc(String txHash, List<String> statuses);
}
