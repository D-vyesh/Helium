package com.helium.core.wallet.infrastructure;

import com.helium.core.wallet.domain.HotColdPolicy;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface HotColdPolicyRepository extends JpaRepository<HotColdPolicy, UUID> {
    Optional<HotColdPolicy> findByAssetCodeAndNetworkCode(String assetCode, String networkCode);

    Optional<HotColdPolicy> findByNetworkCode(String networkCode);

    List<HotColdPolicy> findAllBySweepEnabledTrue();

    boolean existsByHotAddressOrColdAddress(String hotAddress, String coldAddress);
}
