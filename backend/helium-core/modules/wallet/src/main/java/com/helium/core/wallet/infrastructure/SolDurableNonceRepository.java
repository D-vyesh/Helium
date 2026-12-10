package com.helium.core.wallet.infrastructure;

import com.helium.core.wallet.domain.SolDurableNonce;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface SolDurableNonceRepository extends JpaRepository<SolDurableNonce, UUID> {
    @Query(
        value = "select * from wallet_sol_durable_nonces "
            + "where network_code = :networkCode and locked_by_withdrawal_id is null "
            + "order by updated_at asc limit 1 for update skip locked",
        nativeQuery = true
    )
    Optional<SolDurableNonce> claimAvailable(String networkCode);

    List<SolDurableNonce> findAllByLockedByWithdrawalId(UUID withdrawalId);
}
