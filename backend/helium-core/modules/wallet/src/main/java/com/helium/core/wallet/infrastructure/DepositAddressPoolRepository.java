package com.helium.core.wallet.infrastructure;

import com.helium.core.wallet.domain.DepositAddressPoolEntry;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface DepositAddressPoolRepository extends JpaRepository<DepositAddressPoolEntry, UUID> {
    @Query(
        value = "select * from wallet_deposit_address_pool "
            + "where network_code = :networkCode and allocated_user_id is null "
            + "order by created_at asc limit 1 for update skip locked",
        nativeQuery = true
    )
    Optional<DepositAddressPoolEntry> claimNextAvailable(String networkCode);

    long countByNetworkCodeAndAllocatedUserIdIsNull(String networkCode);

    Optional<DepositAddressPoolEntry> findByNetworkCodeAndAddress(String networkCode, String address);
}
