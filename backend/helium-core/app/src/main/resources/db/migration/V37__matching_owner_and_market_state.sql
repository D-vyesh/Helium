-- V37: Matching engine support for self-trade prevention and admin market halts.

-- Which user owns each matching order, so the engine can prevent self-trades.
-- Nullable: rows written before this migration (and synthetic orders) have no owner and are
-- never treated as self-trades.
alter table matching_orders
    add column if not exists owner_id uuid;

-- When the market last changed status. updated_at moves on every sequence, so it cannot tell
-- the halt scheduler how long a market has been HALTED or in AUCTION.
alter table matching_market_state
    add column if not exists status_changed_at timestamp with time zone;

update matching_market_state
set status_changed_at = updated_at
where status_changed_at is null;

-- Markets halted by an administrator stay halted until an administrator resumes them; the
-- circuit-breaker scheduler only auto-resumes automatic (volatility) halts.
alter table matching_market_state
    add column if not exists manual_halt boolean not null default false;
