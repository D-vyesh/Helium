import { MarketStreamManager, marketTopic, type MarketSocketEvent } from "@/lib/ws/market-stream-manager";
import { afterEach, describe, expect, it, vi } from "vitest";

class FakeWebSocket {
  static readonly CONNECTING = 0;
  static readonly OPEN = 1;
  static readonly CLOSING = 2;
  static readonly CLOSED = 3;

  readonly url: string;
  readyState = FakeWebSocket.CONNECTING;
  sent: string[] = [];
  onopen: ((event: Event) => void) | null = null;
  onmessage: ((event: MessageEvent) => void) | null = null;
  onclose: ((event: CloseEvent) => void) | null = null;
  onerror: ((event: Event) => void) | null = null;

  constructor(url: string) {
    this.url = url;
  }

  open() {
    this.readyState = FakeWebSocket.OPEN;
    this.onopen?.(new Event("open"));
  }

  receive(event: MarketSocketEvent) {
    this.onmessage?.({ data: JSON.stringify(event) } as MessageEvent);
  }

  send(data: string) {
    this.sent.push(data);
  }

  close() {
    if (this.readyState === FakeWebSocket.CLOSED) return;
    this.readyState = FakeWebSocket.CLOSED;
    this.onclose?.({} as CloseEvent);
  }
}

describe("MarketStreamManager", () => {
  afterEach(() => {
    vi.useRealTimers();
  });

  it("multiplexes multiple topics and listeners onto a single WebSocket", () => {
    const sockets: FakeWebSocket[] = [];
    // Ensure global WebSocket constants exist in Node test environment.
    vi.stubGlobal("WebSocket", FakeWebSocket);

    const manager = new MarketStreamManager({
      resolveBaseUrl: () => "ws://localhost:8080",
      createSocket: (url) => {
        const ws = new FakeWebSocket(url);
        sockets.push(ws);
        return ws as unknown as WebSocket;
      },
      closeGraceMs: 10
    });

    const receivedA: MarketSocketEvent[] = [];
    const receivedB: MarketSocketEvent[] = [];
    const receivedBook: MarketSocketEvent[] = [];

    const unsubA = manager.subscribe(marketTopic("btcusdt", "ticker"), (e) => receivedA.push(e));
    const unsubB = manager.subscribe(marketTopic("BTCUSDT", "ticker"), (e) => receivedB.push(e));
    const unsubBook = manager.subscribe(marketTopic("BTCUSDT", "orderbook"), (e) => receivedBook.push(e));

    expect(sockets).toHaveLength(1);
    expect(sockets[0].url).toBe("ws://localhost:8080/ws/markets/stream");

    sockets[0].open();
    expect(manager.getStatus()).toBe("connected");
    expect(sockets[0].sent).toHaveLength(1);
    expect(JSON.parse(sockets[0].sent[0])).toEqual({
      op: "subscribe",
      topics: ["BTCUSDT/TICKER", "BTCUSDT/ORDERBOOK"]
    });

    // Incoming ticker frame fans out to both ticker listeners, not orderbook listener
    sockets[0].receive({ type: "ticker", topic: "BTCUSDT/TICKER", time: "2026-01-01T00:00:00Z", payload: { lastPrice: 64100 } });
    expect(receivedA).toHaveLength(1);
    expect(receivedB).toHaveLength(1);
    expect(receivedBook).toHaveLength(0);

    // Unsubscribing one of two listeners keeps the topic subscribed
    unsubA();
    expect(sockets[0].sent).toHaveLength(1);

    // Unsubscribing the last listener sends unsubscribe
    unsubB();
    expect(JSON.parse(sockets[0].sent[1])).toEqual({
      op: "unsubscribe",
      topics: ["BTCUSDT/TICKER"]
    });

    unsubBook();
    manager.dispose();
  });

  it("re-subscribes all active topics after an unexpected disconnect", () => {
    vi.useFakeTimers();
    const sockets: FakeWebSocket[] = [];
    vi.stubGlobal("WebSocket", FakeWebSocket);

    const manager = new MarketStreamManager({
      resolveBaseUrl: () => "ws://localhost:8080",
      createSocket: (url) => {
        const ws = new FakeWebSocket(url);
        sockets.push(ws);
        return ws as unknown as WebSocket;
      }
    });

    const unsub = manager.subscribe(marketTopic("ALL", "all-tickers"), () => {});
    sockets[0].open();
    expect(JSON.parse(sockets[0].sent[0])).toEqual({ op: "subscribe", topics: ["ALL/TICKERS"] });

    sockets[0].close();
    expect(manager.getStatus()).toBe("disconnected");

    vi.advanceTimersByTime(3000);
    expect(sockets).toHaveLength(2);
    sockets[1].open();
    expect(JSON.parse(sockets[1].sent[0])).toEqual({ op: "subscribe", topics: ["ALL/TICKERS"] });

    unsub();
    manager.dispose();
  });
});
