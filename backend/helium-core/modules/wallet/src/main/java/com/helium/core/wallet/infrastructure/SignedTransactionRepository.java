package com.helium.core.wallet.infrastructure;

import com.helium.core.wallet.domain.SignedTransaction;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface SignedTransactionRepository extends JpaRepository<SignedTransaction, UUID> {
    @Query("select s from SignedTransaction s where s.withdrawalId = :withdrawalId and s.active = true")
    Optional<SignedTransaction> findByWithdrawalId(UUID withdrawalId);

    Optional<SignedTransaction> findByWithdrawalIdAndActiveTrue(UUID withdrawalId);

    List<SignedTransaction> findAllByWithdrawalIdOrderByAttemptVersionDesc(UUID withdrawalId);

    @Query("select coalesce(max(s.attemptVersion), 0) from SignedTransaction s where s.withdrawalId = :withdrawalId")
    int maxAttemptVersion(UUID withdrawalId);

    List<SignedTransaction> findTop100ByOrderBySignedAtDesc();
}
