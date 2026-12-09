package com.helium.core.trading.infrastructure;

import com.helium.core.trading.domain.Order;
import jakarta.persistence.LockModeType;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface OrderRepository extends JpaRepository<Order, UUID> {
    Optional<Order> findByUserIdAndClientOrderId(UUID userId, String clientOrderId);

    List<Order> findByUserIdOrderByCreatedAtDesc(UUID userId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select tradingOrder from Order tradingOrder where tradingOrder.id = :id")
    Optional<Order> findByIdForUpdate(@Param("id") UUID id);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
        select tradingOrder from Order tradingOrder
        where tradingOrder.marketSymbol = :marketSymbol
          and tradingOrder.timeInForce = 'DAY'
          and tradingOrder.status in ('OPEN', 'PARTIALLY_FILLED', 'STOP_PENDING')
        """)
    List<Order> findOpenDayOrdersForUpdate(@Param("marketSymbol") String marketSymbol);

    /** Open DAY orders placed before {@code closedAt}, i.e. due to expire at that close. */
    @Query("""
        select tradingOrder.id from Order tradingOrder
        where tradingOrder.marketSymbol = :marketSymbol
          and tradingOrder.timeInForce = 'DAY'
          and tradingOrder.status in ('OPEN', 'PARTIALLY_FILLED', 'STOP_PENDING')
          and tradingOrder.createdAt < :closedAt
        order by tradingOrder.createdAt asc
        """)
    List<UUID> findOpenDayOrderIdsCreatedBefore(
        @Param("marketSymbol") String marketSymbol,
        @Param("closedAt") java.time.Instant closedAt
    );

    /** Orders still able to rest on the book, for per-user open order limits. */
    @Query("""
        select count(tradingOrder) from Order tradingOrder
        where tradingOrder.userId = :userId
          and tradingOrder.marketSymbol = :marketSymbol
          and tradingOrder.status in ('RECEIVED', 'VALIDATED', 'FUNDS_RESERVED', 'SENT_TO_MATCHING',
                                      'STOP_PENDING', 'OPEN', 'PARTIALLY_FILLED', 'CANCEL_REQUESTED')
        """)
    long countOpenOrders(@Param("userId") UUID userId, @Param("marketSymbol") String marketSymbol);
}
