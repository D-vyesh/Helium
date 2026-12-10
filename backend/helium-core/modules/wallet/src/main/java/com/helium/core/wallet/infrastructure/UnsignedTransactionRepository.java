package com.helium.core.wallet.infrastructure;

import com.helium.core.wallet.domain.UnsignedTransaction;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface UnsignedTransactionRepository extends JpaRepository<UnsignedTransaction, UUID> {
    @Query("select u from UnsignedTransaction u where u.withdrawalId = :withdrawalId and u.active = true")
    Optional<UnsignedTransaction> findByWithdrawalId(UUID withdrawalId);

    Optional<UnsignedTransaction> findByWithdrawalIdAndActiveTrue(UUID withdrawalId);

    List<UnsignedTransaction> findAllByWithdrawalIdOrderByAttemptVersionDesc(UUID withdrawalId);

    @Query("select coalesce(max(u.attemptVersion), 0) from UnsignedTransaction u where u.withdrawalId = :withdrawalId")
    int maxAttemptVersion(UUID withdrawalId);
}
