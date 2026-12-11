"use client";

import { useEffect, useRef, useSyncExternalStore } from "react";
import {
  getMarketStreamManager,
  marketTopic,
  type MarketChannel,
  type MarketSocketEvent,
  type StreamStatus
} from "./market-stream-manager";

export type { MarketChannel, MarketSocketEvent, StreamStatus };

const subscribeIdle = () => () => {};
const getIdle = (): StreamStatus => "idle";

/**
 * Subscribes to a market-data topic on the shared multiplexed WebSocket
 * (`/ws/markets/stream`).
 *
 * Multiple components subscribing to the same or different channels share one
 * browser WebSocket connection. An empty `symbol` keeps the hook idle.
 */
export function useMarketStream(
  symbol: string,
  channel: MarketChannel,
  onEvent?: (event: MarketSocketEvent) => void
): StreamStatus {
  const topic = marketTopic(symbol, channel);
  const active = Boolean(topic);
  const onEventRef = useRef(onEvent);
  onEventRef.current = onEvent;

  const manager = getMarketStreamManager();
  const status = useSyncExternalStore<StreamStatus>(
    active ? (listener) => manager.subscribeStatus(listener) : subscribeIdle,
    active ? () => manager.getStatus() : getIdle,
    getIdle
  );

  useEffect(() => {
    if (!topic) return;
    return manager.subscribe(topic, (event) => {
      onEventRef.current?.(event);
    });
  }, [manager, topic]);

  return active ? status : "idle";
}
