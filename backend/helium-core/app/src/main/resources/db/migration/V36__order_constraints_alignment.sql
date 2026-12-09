-- V36: Align order check constraints with the Java enums.
--
-- V33 taught the Java code about MARKET, STOP_LIMIT and POST_ONLY orders, the STOP_PENDING and
-- SUSPICIOUS order statuses and the AUCTION market state, but the check constraints created in
-- V6/V8/V9 still only allowed the original LIMIT/MARKET values. Any such order failed at insert.
--
-- Enum sources of truth:
--   trading  OrderType            MARKET, LIMIT, STOP_LIMIT, POST_ONLY
--   trading  OrderStatus          RECEIVED .. REJECTED, STOP_PENDING, SUSPICIOUS
--   matching MatchingOrderType    LIMIT, MARKET, STOP_LIMIT, POST_ONLY
--   matching MatchingOrderStatus  STOP_PENDING, ACTIVE, PARTIALLY_FILLED, FILLED, CANCELLED, EXPIRED, REJECTED
--   matching MarketMatchingStatus ACTIVE, HALTED, AUCTION

-- ---- trading_orders ---------------------------------------------------------------------------

alter table trading_orders drop constraint if exists ck_trading_orders_type;
alter table trading_orders
    add constraint ck_trading_orders_type
        check (order_type in ('MARKET', 'LIMIT', 'STOP_LIMIT', 'POST_ONLY'));

alter table trading_orders drop constraint if exists ck_trading_orders_status;
alter table trading_orders
    add constraint ck_trading_orders_status check (
        status in (
            'RECEIVED',
            'VALIDATED',
            'FUNDS_RESERVED',
            'SENT_TO_MATCHING',
            'STOP_PENDING',
            'OPEN',
            'PARTIALLY_FILLED',
            'FILLED',
            'CANCEL_REQUESTED',
            'CANCELLED',
            'EXPIRED',
            'REJECTED',
            'SUSPICIOUS'
        )
    );

-- ---- trading_order_history --------------------------------------------------------------------

alter table trading_order_history drop constraint if exists ck_trading_order_history_status;
alter table trading_order_history
    add constraint ck_trading_order_history_status check (
        status in (
            'RECEIVED',
            'VALIDATED',
            'FUNDS_RESERVED',
            'SENT_TO_MATCHING',
            'STOP_PENDING',
            'OPEN',
            'PARTIALLY_FILLED',
            'FILLED',
            'CANCEL_REQUESTED',
            'CANCELLED',
            'EXPIRED',
            'REJECTED',
            'SUSPICIOUS'
        )
    );

-- ---- matching_orders --------------------------------------------------------------------------

alter table matching_orders drop constraint if exists ck_matching_orders_type;
alter table matching_orders
    add constraint ck_matching_orders_type
        check (order_type in ('LIMIT', 'MARKET', 'STOP_LIMIT', 'POST_ONLY'));

alter table matching_orders drop constraint if exists ck_matching_orders_status;
alter table matching_orders
    add constraint ck_matching_orders_status check (
        status in ('STOP_PENDING', 'ACTIVE', 'PARTIALLY_FILLED', 'FILLED', 'CANCELLED', 'EXPIRED', 'REJECTED')
    );

-- V8 loose status/remaining rule: a STOP_PENDING order has not traded, so nothing is filled yet.
alter table matching_orders drop constraint if exists ck_matching_orders_status_remaining;
alter table matching_orders
    add constraint ck_matching_orders_status_remaining check (
        (status = 'FILLED' and remaining_quantity = 0)
        or (status in ('STOP_PENDING', 'ACTIVE', 'PARTIALLY_FILLED', 'CANCELLED', 'EXPIRED', 'REJECTED')
            and remaining_quantity >= 0)
    );

-- V9 strict status/remaining rule, extended with STOP_PENDING.
alter table matching_orders drop constraint if exists ck_matching_orders_status_remaining_strict;
alter table matching_orders
    add constraint ck_matching_orders_status_remaining_strict check (
        (status in ('STOP_PENDING', 'ACTIVE') and remaining_quantity = quantity)
        or (status = 'PARTIALLY_FILLED' and remaining_quantity > 0 and remaining_quantity < quantity)
        or (status = 'FILLED' and remaining_quantity = 0)
        or (status in ('CANCELLED', 'EXPIRED', 'REJECTED') and remaining_quantity >= 0 and remaining_quantity <= quantity)
    );

-- ---- matching_market_state --------------------------------------------------------------------

alter table matching_market_state drop constraint if exists ck_matching_market_state_status;
alter table matching_market_state
    add constraint ck_matching_market_state_status check (status in ('ACTIVE', 'HALTED', 'AUCTION'));
