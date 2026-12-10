package com.helium.core.wallet.infrastructure;

import com.helium.core.wallet.domain.BtcUtxoLock;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface BtcUtxoLockRepository extends JpaRepository<BtcUtxoLock, UUID> {
    List<BtcUtxoLock> findAllByLockedByWithdrawalIdAndReleasedAtIsNull(UUID withdrawalId);

    boolean existsByNetworkCodeAndTxidAndVoutAndReleasedAtIsNull(String networkCode, String txid, int vout);
}
