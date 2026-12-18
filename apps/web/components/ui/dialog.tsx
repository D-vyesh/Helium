"use client";

import { cn } from "@/lib/utils/cn";
import * as DialogPrimitive from "@radix-ui/react-dialog";
import { X } from "lucide-react";
import type { ReactNode } from "react";

/**
 * Modal dialog: focus is trapped, Escape and the backdrop close it, and focus
 * returns to the trigger afterwards (Radix).
 */
export function Dialog({
  open,
  title,
  description,
  children,
  onClose,
  footer,
  size = "md"
}: Readonly<{
  open: boolean;
  title: ReactNode;
  description?: ReactNode;
  children: ReactNode;
  onClose: () => void;
  footer?: ReactNode;
  size?: "sm" | "md" | "lg";
}>) {
  return (
    <DialogPrimitive.Root onOpenChange={(next) => (next ? undefined : onClose())} open={open}>
      <DialogPrimitive.Portal>
        <DialogPrimitive.Overlay className="fixed inset-0 z-50 bg-[#03050a]/70 animate-fade-in" />
        <DialogPrimitive.Content
          className={cn(
            // Centred with the `translate` property, not `transform`: the
            // scale-in keyframes set `transform` (fill-mode both), which would
            // otherwise replace a translate-x/y utility and push the dialog
            // off-centre.
            "glass fixed left-1/2 top-1/2 z-50 max-h-[calc(100dvh-2rem)] w-[calc(100vw-2rem)] overflow-y-auto rounded-xl p-5 outline-none [translate:-50%_-50%] animate-scale-in",
            size === "sm" && "max-w-sm",
            size === "md" && "max-w-lg",
            size === "lg" && "max-w-2xl"
          )}
        >
          <div className="mb-4 flex items-start justify-between gap-4">
            <div>
              <DialogPrimitive.Title className="text-title-lg text-pearl">{title}</DialogPrimitive.Title>
              {description ? (
                <DialogPrimitive.Description className="mt-1 text-sm text-mist">{description}</DialogPrimitive.Description>
              ) : (
                <DialogPrimitive.Description className="sr-only">{typeof title === "string" ? title : "Dialog"}</DialogPrimitive.Description>
              )}
            </div>
            <DialogPrimitive.Close
              aria-label="Close"
              className="-mr-1 -mt-1 grid h-8 w-8 shrink-0 place-items-center rounded-md text-mist transition hover:bg-white/[0.07] hover:text-pearl"
            >
              <X aria-hidden className="h-4 w-4" />
            </DialogPrimitive.Close>
          </div>
          {children}
          {footer ? <div className="mt-5 flex flex-wrap justify-end gap-2">{footer}</div> : null}
        </DialogPrimitive.Content>
      </DialogPrimitive.Portal>
    </DialogPrimitive.Root>
  );
}

/**
 * Edge sheet: slides from the bottom on phones (`side="bottom"`) or from the
 * left for navigation.
 */
export function Sheet({
  open,
  title,
  children,
  onClose,
  side = "bottom"
}: Readonly<{
  open: boolean;
  title: string;
  children: ReactNode;
  onClose: () => void;
  side?: "bottom" | "left" | "right";
}>) {
  return (
    <DialogPrimitive.Root onOpenChange={(next) => (next ? undefined : onClose())} open={open}>
      <DialogPrimitive.Portal>
        <DialogPrimitive.Overlay className="fixed inset-0 z-50 bg-[#03050a]/70 animate-fade-in" />
        <DialogPrimitive.Content
          className={cn(
            "glass fixed z-50 flex flex-col overflow-hidden outline-none",
            side === "bottom" && "inset-x-0 bottom-0 max-h-[88dvh] rounded-t-xl animate-sheet-up pb-[env(safe-area-inset-bottom)]",
            side === "left" && "inset-y-0 left-0 w-[min(20rem,86vw)] rounded-r-xl animate-sheet-left",
            side === "right" && "inset-y-0 right-0 w-[min(24rem,92vw)] rounded-l-xl animate-fade-in"
          )}
        >
          <div className="flex items-center justify-between gap-3 border-b border-border/70 px-4 py-3">
            <DialogPrimitive.Title className="text-sm font-semibold text-pearl">{title}</DialogPrimitive.Title>
            <DialogPrimitive.Description className="sr-only">{title}</DialogPrimitive.Description>
            <DialogPrimitive.Close
              aria-label="Close"
              className="grid h-8 w-8 place-items-center rounded-md text-mist transition hover:bg-white/[0.07] hover:text-pearl"
            >
              <X aria-hidden className="h-4 w-4" />
            </DialogPrimitive.Close>
          </div>
          <div className="min-h-0 flex-1 overflow-y-auto p-4">{children}</div>
        </DialogPrimitive.Content>
      </DialogPrimitive.Portal>
    </DialogPrimitive.Root>
  );
}
