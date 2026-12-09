"use client";

import { cn } from "@/lib/utils/cn";
import { CheckCircle2, Info, X, XCircle } from "lucide-react";
import { useEffect } from "react";
import { create } from "zustand";

type ToastTone = "info" | "success" | "danger";
type ToastItem = { id: number; message: string; tone: ToastTone };

const useToastStore = create<{
  items: ToastItem[];
  push: (message: string, tone: ToastTone) => void;
  dismiss: (id: number) => void;
}>((set) => ({
  items: [],
  push: (message, tone) => {
    const id = Date.now() + Math.random();
    set((state) => ({ items: [...state.items.slice(-3), { id, message, tone }] }));
    window.setTimeout(() => set((state) => ({ items: state.items.filter((item) => item.id !== id) })), 5000);
  },
  dismiss: (id) => set((state) => ({ items: state.items.filter((item) => item.id !== id) }))
}));

/** Show a toast from anywhere (event handlers, mutation callbacks). */
export function toast(message: string, tone: ToastTone = "info") {
  useToastStore.getState().push(message, tone);
}

/**
 * Declarative form kept for existing call sites: renders nothing itself and
 * forwards each new message to the global toaster.
 */
export function Toast({ message, tone = "info" }: Readonly<{ message?: string; tone?: ToastTone }>) {
  useEffect(() => {
    if (message) toast(message, tone);
  }, [message, tone]);
  return null;
}

const toneIcon = {
  info: <Info aria-hidden className="h-4 w-4 text-ion" />,
  success: <CheckCircle2 aria-hidden className="h-4 w-4 text-buy" />,
  danger: <XCircle aria-hidden className="h-4 w-4 text-sell" />
};

export function Toaster() {
  const items = useToastStore((state) => state.items);
  const dismiss = useToastStore((state) => state.dismiss);
  return (
    <div
      aria-live="polite"
      className="pointer-events-none fixed inset-x-3 bottom-20 z-[60] flex flex-col items-end gap-2 sm:bottom-5 sm:left-auto sm:right-5"
      role="status"
    >
      {items.map((item) => (
        <div
          className={cn(
            "glass pointer-events-auto flex w-full max-w-sm items-start gap-3 rounded-lg px-4 py-3 text-sm text-pearl animate-sheet-up",
            item.tone === "danger" && "border-sell/40",
            item.tone === "success" && "border-buy/35"
          )}
          key={item.id}
        >
          <span className="mt-0.5">{toneIcon[item.tone]}</span>
          <p className="min-w-0 flex-1 break-words">{item.message}</p>
          <button aria-label="Dismiss" className="-mr-1 rounded-sm p-0.5 text-mist hover:text-pearl" onClick={() => dismiss(item.id)} type="button">
            <X aria-hidden className="h-4 w-4" />
          </button>
        </div>
      ))}
    </div>
  );
}
