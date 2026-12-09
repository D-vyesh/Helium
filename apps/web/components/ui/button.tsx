import { cn } from "@/lib/utils/cn";
import Link from "next/link";
import { forwardRef, type AnchorHTMLAttributes, type ButtonHTMLAttributes } from "react";

const base =
  "inline-flex select-none items-center justify-center gap-2 whitespace-nowrap rounded-md font-medium transition-[background-color,color,box-shadow,transform,opacity] duration-150 " +
  "focus-visible:outline focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-ion active:translate-y-px " +
  "disabled:pointer-events-none disabled:opacity-45 [&_svg]:size-4 [&_svg]:shrink-0";

const variants = {
  /** Pearl glass — the one high-emphasis action on a surface. */
  primary:
    "bg-[linear-gradient(180deg,#ffffff,#dfe6f1)] text-[#0b1222] shadow-pearl hover:bg-[linear-gradient(180deg,#ffffff,#eaf0f8)]",
  secondary:
    "border border-border bg-white/[0.045] text-pearl shadow-[inset_0_1px_0_rgb(255_255_255/0.06)] hover:bg-white/[0.08] hover:border-mist/30",
  ghost: "text-mist hover:bg-white/[0.06] hover:text-pearl",
  danger: "border border-sell/35 bg-sell/12 text-sell hover:bg-sell/20",
  buy: "bg-buy text-[#04160f] shadow-[inset_0_1px_0_rgb(255_255_255/0.35)] hover:bg-buy/90",
  sell: "bg-sell text-[#22050a] shadow-[inset_0_1px_0_rgb(255_255_255/0.35)] hover:bg-sell/90",
  link: "h-auto px-0 text-ion underline-offset-4 hover:underline"
};

const sizes = {
  sm: "h-8 px-3 text-xs",
  md: "h-10 px-4 text-sm",
  lg: "h-12 px-5 text-[0.9375rem]",
  icon: "h-9 w-9 p-0"
};

export type ButtonVariant = keyof typeof variants;
export type ButtonSize = keyof typeof sizes;

export function buttonClass({ variant = "primary", size = "md", className }: { variant?: ButtonVariant; size?: ButtonSize; className?: string } = {}) {
  return cn(base, variants[variant], variant === "link" ? "" : sizes[size], className);
}

export const Button = forwardRef<
  HTMLButtonElement,
  ButtonHTMLAttributes<HTMLButtonElement> & { variant?: ButtonVariant; size?: ButtonSize }
>(function Button({ className, variant = "primary", size = "md", type = "button", ...props }, ref) {
  return <button className={buttonClass({ variant, size, className })} ref={ref} type={type} {...props} />;
});

export function ButtonLink({
  className,
  variant = "primary",
  size = "md",
  href,
  ...props
}: AnchorHTMLAttributes<HTMLAnchorElement> & { href: string; variant?: ButtonVariant; size?: ButtonSize }) {
  return <Link className={buttonClass({ variant, size, className })} href={href} {...props} />;
}
