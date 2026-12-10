package com.helium.core.wallet.infrastructure;

import com.helium.core.wallet.domain.WithdrawalQueueItem;
import com.helium.core.wallet.domain.WithdrawalQueueStatus;
import jakarta.persistence.LockModeType;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface WithdrawalQueueRepository extends JpaRepository<WithdrawalQueueItem, UUID> {
    Optional<WithdrawalQueueItem> findByWithdrawalId(UUID withdrawalId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select item from WithdrawalQueueItem item where item.withdrawalId = :withdrawalId")
    Optional<WithdrawalQueueItem> findByWithdrawalIdForUpdate(@Param("withdrawalId") UUID withdrawalId);

    List<WithdrawalQueueItem> findTop50ByStatusOrderByUpdatedAtAsc(WithdrawalQueueStatus status);

    List<WithdrawalQueueItem> findTop50ByStatusInOrderByUpdatedAtAsc(List<WithdrawalQueueStatus> statuses);

    @Query(
        value = "select withdrawal_id from wallet_withdrawal_queue "
            + "where (status = 'WAITING_SIGN' "
            + "   or (status = 'BUILD_FAILED' and (next_build_attempt_at is null or next_build_attempt_at <= :now))) "
            + "  and withdrawal_id not in (:excludedIds) "
            + "order by case when status = 'WAITING_SIGN' then 0 else 1 end, created_at asc "
            + "limit 1 for update skip locked",
        nativeQuery = true
    )
    Optional<UUID> claimNextForBuild(@Param("now") Instant now, @Param("excludedIds") List<UUID> excludedIds);

    @Query(
        value = "select withdrawal_id from wallet_withdrawal_queue "
            + "where (status = 'WAITING_SIGNER' "
            + "   or (status = 'SIGN_FAILED' and (next_sign_attempt_at is null or next_sign_attempt_at <= :now)) "
            + "   or (status = 'AWAITING_OFFLINE_SIGNATURE' and updated_at <= :offlinePollBefore)) "
            + "  and withdrawal_id not in (:excludedIds) "
            + "order by case when status = 'WAITING_SIGNER' then 0 when status = 'SIGN_FAILED' then 1 else 2 end, created_at asc "
            + "limit 1 for update skip locked",
        nativeQuery = true
    )
    Optional<UUID> claimNextForSigning(
        @Param("now") Instant now,
        @Param("offlinePollBefore") Instant offlinePollBefore,
        @Param("excludedIds") List<UUID> excludedIds
    );

    @Query(
        value = "select withdrawal_id from wallet_withdrawal_queue "
            + "where (status = 'WAITING_BROADCAST' "
            + "   or (status = 'BROADCAST_FAILED' and (next_broadcast_attempt_at is null or next_broadcast_attempt_at <= :now))) "
            + "  and withdrawal_id not in (:excludedIds) "
            + "order by case when status = 'WAITING_BROADCAST' then 0 else 1 end, created_at asc "
            + "limit 1 for update skip locked",
        nativeQuery = true
    )
    Optional<UUID> claimNextForBroadcast(@Param("now") Instant now, @Param("excludedIds") List<UUID> excludedIds);

    @Query(
        value = "select withdrawal_id from wallet_withdrawal_queue "
            + "where (status in ('BROADCASTED', 'PENDING_CONFIRMATIONS', 'CONFIRMING') "
            + "   or (status = 'CONFIRMATION_FAILED' and (next_confirmation_attempt_at is null or next_confirmation_attempt_at <= :now))) "
            + "  and withdrawal_id not in (:excludedIds) "
            + "order by updated_at asc "
            + "limit 1 for update skip locked",
        nativeQuery = true
    )
    Optional<UUID> claimNextForConfirmation(@Param("now") Instant now, @Param("excludedIds") List<UUID> excludedIds);
}
