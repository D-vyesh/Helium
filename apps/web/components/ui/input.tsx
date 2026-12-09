import { cn } from "@/lib/utils/cn";
import { forwardRef, useId, type InputHTMLAttributes, type ReactNode, type TextareaHTMLAttributes } from "react";

export const inputClass =
  "well h-10 w-full rounded-md px-3 text-sm text-pearl placeholder:text-mist/60 outline-none transition " +
  "focus:border-ion/70 focus:ring-2 focus:ring-ion/20 disabled:cursor-not-allowed disabled:opacity-50 " +
  "aria-[invalid=true]:border-sell/60 aria-[invalid=true]:ring-sell/15";

export const Input = forwardRef<HTMLInputElement, InputHTMLAttributes<HTMLInputElement>>(function Input({ className, ...props }, ref) {
  return <input className={cn(inputClass, className)} ref={ref} {...props} />;
});

export const Textarea = forwardRef<HTMLTextAreaElement, TextareaHTMLAttributes<HTMLTextAreaElement>>(function Textarea({ className, ...props }, ref) {
  return <textarea className={cn(inputClass, "h-auto min-h-24 py-2.5", className)} ref={ref} {...props} />;
});

/**
 * Numeric input with a trailing unit (asset symbol). Uses tabular figures so
 * digits do not shift while typing.
 */
export const AmountInput = forwardRef<
  HTMLInputElement,
  InputHTMLAttributes<HTMLInputElement> & { unit?: ReactNode; leading?: ReactNode; invalid?: boolean }
>(function AmountInput({ className, unit, leading, invalid, ...props }, ref) {
  return (
    <div
      className={cn(
        "well flex h-11 items-center overflow-hidden rounded-md transition focus-within:border-ion/70 focus-within:ring-2 focus-within:ring-ion/20",
        invalid && "border-sell/60",
        className
      )}
    >
      {leading ? <span className="pl-3 text-xs text-mist">{leading}</span> : null}
      <input
        aria-invalid={invalid || undefined}
        autoComplete="off"
        className="num min-w-0 flex-1 bg-transparent px-3 text-right text-[0.9375rem] font-medium text-pearl outline-none placeholder:text-mist/50"
        inputMode="decimal"
        ref={ref}
        {...props}
      />
      {unit ? <span className="flex h-full min-w-14 items-center justify-center border-l border-border/80 px-3 text-xs font-medium text-mist">{unit}</span> : null}
    </div>
  );
});

/**
 * Label + control + hint/error. Without `htmlFor` the label wraps the control,
 * which associates them implicitly; with `htmlFor` it points at the control id.
 */
export function Field({
  label,
  hint,
  error,
  children,
  className,
  htmlFor
}: Readonly<{
  label: ReactNode;
  hint?: ReactNode;
  error?: string;
  children: ReactNode;
  className?: string;
  htmlFor?: string;
}>) {
  const messageId = useId();
  const message = error ? (
    <p className="text-xs text-sell" id={messageId} role="alert">
      {error}
    </p>
  ) : hint ? (
    <p className="text-xs text-mist/80" id={messageId}>
      {hint}
    </p>
  ) : null;

  if (htmlFor) {
    return (
      <div className={cn("space-y-1.5", className)}>
        <label className="block text-xs font-medium text-mist" htmlFor={htmlFor}>
          {label}
        </label>
        {children}
        {message}
      </div>
    );
  }
  return (
    <div className={cn("space-y-1.5", className)}>
      <label className="block space-y-1.5">
        <span className="block text-xs font-medium text-mist">{label}</span>
        {children}
      </label>
      {message}
    </div>
  );
}
