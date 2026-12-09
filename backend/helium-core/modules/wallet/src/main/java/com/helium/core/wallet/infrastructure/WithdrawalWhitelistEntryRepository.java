package com.helium.core.wallet.infrastructure;

import com.helium.core.wallet.domain.WithdrawalWhitelistEntry;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface WithdrawalWhitelistEntryRepository extends JpaRepository<WithdrawalWhitelistEntry, UUID> {
    List<WithdrawalWhitelistEntry> findAllByUserIdAndRemovedAtIsNullOrderByCreatedAtAsc(UUID userId);

    List<WithdrawalWhitelistEntry> findAllByUserIdAndNetworkCodeAndAddressAndRemovedAtIsNull(
        UUID userId,
        String networkCode,
        String address
    );
}
