"use client";

import { wsBaseUrl } from "@/lib/api/http";

export type MarketChannel = "ticker" | "trades" | "orderbook" | "candles" | "all-tickers";
export type StreamStatus = "idle" | "connecting" | "connected" | "disconnected" | "unavailable";

export type MarketSocketEvent = {
  type: string;
  topic: string;
  time: string;
  payload: unknown;
};

export type TopicListener = (event: MarketSocketEvent) => void;

export type WebSocketFactory = (url: string) => WebSocket;

export type MarketStreamManagerOptions = {
  resolveBaseUrl?: () => string;
  createSocket?: WebSocketFactory;
  closeGraceMs?: number;
  staleAfterMs?: number;
  maxBackoffMs?: number;
};

const DEFAULT_CLOSE_GRACE_MS = 250;
const DEFAULT_STALE_AFTER_MS = 45_000;
const DEFAULT_MAX_BACKOFF_MS = 15_000;

export function marketTopic(symbol: string, channel: MarketChannel): string {
  if (!symbol) return "";
  if (channel === "all-tickers") return "ALL/TICKERS";
  return `${symbol.trim().toUpperCase()}/${channel.toUpperCase()}`;
}

/**
 * Single shared multiplexed WebSocket connection per browser tab.
 *
 * Components subscribe to topics (e.g. "BTCUSDT/TICKER", "BTCUSDT/ORDERBOOK",
 * "ALL/TICKERS") through reference-counted listeners. A single socket to
 * `/ws/markets/stream` carries every active topic, eliminating duplicate
 * connections and redundant JSON parsing across widgets.
 */
export class MarketStreamManager {
  private readonly resolveBaseUrl: () => string;
  private readonly createSocket: WebSocketFactory;
  private readonly closeGraceMs: number;
  private readonly staleAfterMs: number;
  private readonly maxBackoffMs: number;

  private readonly listenersByTopic = new Map<string, Set<TopicListener>>();
  private readonly statusListeners = new Set<() => void>();

  private socket: WebSocket | null = null;
  private status: StreamStatus = "idle";
  private attempts = 0;
  private lastFrameAt = Date.now();
  private reconnectTimer: ReturnType<typeof setTimeout> | null = null;
  private closeGraceTimer: ReturnType<typeof setTimeout> | null = null;
  private staleTimer: ReturnType<typeof setInterval> | null = null;

  constructor(options: MarketStreamManagerOptions = {}) {
    this.resolveBaseUrl = options.resolveBaseUrl ?? wsBaseUrl;
    this.createSocket = options.createSocket ?? ((url) => new WebSocket(url));
    this.closeGraceMs = options.closeGraceMs ?? DEFAULT_CLOSE_GRACE_MS;
    this.staleAfterMs = options.staleAfterMs ?? DEFAULT_STALE_AFTER_MS;
    this.maxBackoffMs = options.maxBackoffMs ?? DEFAULT_MAX_BACKOFF_MS;
  }

  getStatus(): StreamStatus {
    return this.status;
  }

  activeTopics(): string[] {
    return [...this.listenersByTopic.keys()];
  }

  subscribeStatus(listener: () => void): () => void {
    this.statusListeners.add(listener);
    return () => {
      this.statusListeners.delete(listener);
    };
  }

  subscribe(topic: string, listener: TopicListener): () => void {
    const normalized = topic.trim().toUpperCase();
    if (!normalized) {
      return () => {};
    }

    if (this.closeGraceTimer) {
      clearTimeout(this.closeGraceTimer);
      this.closeGraceTimer = null;
    }

    let listeners = this.listenersByTopic.get(normalized);
    const isNewTopic = !listeners;
    if (!listeners) {
      listeners = new Set();
      this.listenersByTopic.set(normalized, listeners);
    }
    listeners.add(listener);

    if (isNewTopic && this.socket?.readyState === WebSocket.OPEN) {
      this.sendControl({ op: "subscribe", topics: [normalized] });
    } else if (!this.socket && !this.reconnectTimer) {
      this.connect();
    }

    let unsubscribed = false;
    return () => {
      if (unsubscribed) return;
      unsubscribed = true;
      const set = this.listenersByTopic.get(normalized);
      if (!set) return;
      set.delete(listener);
      if (set.size === 0) {
        this.listenersByTopic.delete(normalized);
        if (this.socket?.readyState === WebSocket.OPEN) {
          this.sendControl({ op: "unsubscribe", topics: [normalized] });
        }
      }
      if (this.listenersByTopic.size === 0) {
        this.scheduleGraceClose();
      }
    };
  }

  dispose(): void {
    this.listenersByTopic.clear();
    this.clearTimers();
    if (this.socket) {
      const current = this.socket;
      this.socket = null;
      current.onopen = null;
      current.onmessage = null;
      current.onclose = null;
      current.onerror = null;
      current.close();
    }
    this.setStatus("idle");
  }

  private setStatus(next: StreamStatus): void {
    if (this.status === next) return;
    this.status = next;
    this.statusListeners.forEach((listener) => listener());
  }

  private connect(): void {
    if (this.listenersByTopic.size === 0) {
      this.setStatus("idle");
      return;
    }
    if (this.socket && (this.socket.readyState === WebSocket.OPEN || this.socket.readyState === WebSocket.CONNECTING)) {
      return;
    }

    let base: string;
    try {
      base = this.resolveBaseUrl();
    } catch {
      this.setStatus("unavailable");
      return;
    }

    this.setStatus(this.attempts === 0 ? "connecting" : "disconnected");
    let ws: WebSocket;
    try {
      ws = this.createSocket(`${base}/ws/markets/stream`);
    } catch {
      this.scheduleReconnect();
      return;
    }
    this.socket = ws;

    ws.onopen = () => {
      if (this.socket !== ws) return;
      this.attempts = 0;
      this.lastFrameAt = Date.now();
      this.setStatus("connected");
      const topics = [...this.listenersByTopic.keys()];
      if (topics.length > 0) {
        this.sendControl({ op: "subscribe", topics });
      }
      this.ensureStaleMonitor();
    };

    ws.onmessage = (message) => {
      if (this.socket !== ws) return;
      this.lastFrameAt = Date.now();
      try {
        const event = JSON.parse(message.data as string) as MarketSocketEvent;
        if (!event || typeof event.topic !== "string") return;
        const listeners = this.listenersByTopic.get(event.topic.toUpperCase());
        if (!listeners || listeners.size === 0) return;
        listeners.forEach((listener) => listener(event));
      } catch {
        // Ignore malformed frames; REST fallback remains intact.
      }
    };

    ws.onclose = () => {
      if (this.socket !== ws) return;
      this.socket = null;
      if (this.listenersByTopic.size === 0) {
        this.clearTimers();
        this.setStatus("idle");
        return;
      }
      this.setStatus("disconnected");
      this.scheduleReconnect();
    };

    ws.onerror = () => {
      if (this.socket !== ws) return;
      ws.close();
    };
  }

  private sendControl(frame: { op: "subscribe" | "unsubscribe"; topics: string[] }): void {
    if (this.socket?.readyState !== WebSocket.OPEN || frame.topics.length === 0) {
      return;
    }
    try {
      this.socket.send(JSON.stringify(frame));
    } catch {
      // Reconnect flow handles broken sockets.
    }
  }

  private scheduleReconnect(): void {
    if (this.reconnectTimer || this.listenersByTopic.size === 0) return;
    this.attempts += 1;
    const baseDelay = Math.min(1000 * 2 ** Math.min(this.attempts, 4), this.maxBackoffMs);
    const jitter = Math.floor(Math.random() * 250);
    this.reconnectTimer = setTimeout(() => {
      this.reconnectTimer = null;
      this.connect();
    }, baseDelay + jitter);
  }

  private scheduleGraceClose(): void {
    if (this.closeGraceTimer) return;
    this.closeGraceTimer = setTimeout(() => {
      this.closeGraceTimer = null;
      if (this.listenersByTopic.size > 0) return;
      this.dispose();
    }, this.closeGraceMs);
  }

  private ensureStaleMonitor(): void {
    if (this.staleTimer) return;
    this.staleTimer = setInterval(() => {
      if (this.socket?.readyState === WebSocket.OPEN && Date.now() - this.lastFrameAt > this.staleAfterMs) {
        this.socket.close();
      }
    }, 5000);
  }

  private clearTimers(): void {
    if (this.reconnectTimer) {
      clearTimeout(this.reconnectTimer);
      this.reconnectTimer = null;
    }
    if (this.closeGraceTimer) {
      clearTimeout(this.closeGraceTimer);
      this.closeGraceTimer = null;
    }
    if (this.staleTimer) {
      clearInterval(this.staleTimer);
      this.staleTimer = null;
    }
  }
}

let sharedManager: MarketStreamManager | null = null;

export function getMarketStreamManager(): MarketStreamManager {
  sharedManager ??= new MarketStreamManager();
  return sharedManager;
}
