package com.helium.core.wallet.infrastructure;

import com.helium.core.wallet.domain.HdWalletChain;
import jakarta.persistence.LockModeType;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.stereotype.Repository;

@Repository
public interface HdWalletChainRepository extends JpaRepository<HdWalletChain, UUID> {
    Optional<HdWalletChain> findByNetworkCode(String networkCode);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select c from HdWalletChain c where c.networkCode = :networkCode")
    Optional<HdWalletChain> findByNetworkCodeForUpdate(String networkCode);
}
