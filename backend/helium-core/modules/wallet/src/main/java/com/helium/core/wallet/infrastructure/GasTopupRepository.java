package com.helium.core.wallet.infrastructure;

import com.helium.core.wallet.domain.GasTopup;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface GasTopupRepository extends JpaRepository<GasTopup, UUID> {
    List<GasTopup> findAllByNetworkCodeAndDestinationAddressAndStatusIn(
        String networkCode,
        String destinationAddress,
        List<String> statuses
    );
}
