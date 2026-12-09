"use client";

import { useEffect, useRef, useState, type ElementType, type ReactNode } from "react";

/**
 * A container that scrolls its own content. While the content overflows it
 * becomes a named, focusable region, so keyboard users can scroll it with the
 * arrow keys; when everything fits it adds no extra tab stop.
 */
export function ScrollRegion({
  as: Tag = "div",
  label,
  className,
  children
}: Readonly<{ as?: ElementType; label: string; className?: string; children: ReactNode }>) {
  const ref = useRef<HTMLElement>(null);
  const [overflowing, setOverflowing] = useState(false);

  useEffect(() => {
    const element = ref.current;
    if (!element) return;
    const measure = () => setOverflowing(element.scrollWidth > element.clientWidth + 1 || element.scrollHeight > element.clientHeight + 1);
    measure();
    // Size changes catch resizing; mutations catch rows streaming into a container whose height is already capped.
    const resize = new ResizeObserver(measure);
    resize.observe(element);
    const mutations = new MutationObserver(measure);
    mutations.observe(element, { childList: true, subtree: true });
    return () => {
      resize.disconnect();
      mutations.disconnect();
    };
  }, []);

  return (
    <Tag
      // A plain div may only carry a name as a region; lists and code blocks keep theirs.
      aria-label={overflowing || Tag !== "div" ? label : undefined}
      className={className}
      ref={ref}
      role={overflowing && Tag === "div" ? "region" : undefined}
      tabIndex={overflowing ? 0 : undefined}
    >
      {children}
    </Tag>
  );
}
