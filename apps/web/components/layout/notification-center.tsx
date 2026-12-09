"use client";

import { Button } from "@/components/ui/button";
import { EmptyState, ErrorState, LoadingState } from "@/components/ui/state";
import { heliumApi } from "@/lib/api/client";
import type { ExchangeNotification } from "@/lib/api/types";
import { queryKeys } from "@/lib/query/keys";
import { cn } from "@/lib/utils/cn";
import { humanize, shortDate } from "@/lib/utils/format";
import { useNotificationStream } from "@/lib/ws/notification-stream";
import * as Popover from "@radix-ui/react-popover";
import { useInfiniteQuery, useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { Bell, Check, CheckCheck, Trash2 } from "lucide-react";
import { useMemo } from "react";

const PAGE_SIZE = 50;

export function NotificationCenter() {
  const queryClient = useQueryClient();
  const unreadQuery = useQuery({ queryKey: queryKeys.notificationUnreadCount, queryFn: heliumApi.notificationUnreadCount });
  const notificationsQuery = useInfiniteQuery({
    queryKey: queryKeys.notifications,
    queryFn: ({ pageParam }) => heliumApi.notifications(pageParam, PAGE_SIZE),
    initialPageParam: undefined as string | undefined,
    getNextPageParam: (lastPage) => (lastPage.length === PAGE_SIZE ? lastPage[lastPage.length - 1]?.createdAt : undefined)
  });

  const refresh = () => {
    void queryClient.invalidateQueries({ queryKey: queryKeys.notifications });
    void queryClient.invalidateQueries({ queryKey: queryKeys.notificationUnreadCount });
  };

  const status = useNotificationStream((event) => {
    if (event.type === "notification" || event.type === "unread-count") {
      refresh();
    }
    if (event.type === "preferences") {
      void queryClient.invalidateQueries({ queryKey: queryKeys.preferences });
      void queryClient.invalidateQueries({ queryKey: queryKeys.dashboardActivity });
    }
  });

  const markRead = useMutation({ mutationFn: heliumApi.markNotificationRead, onSuccess: refresh });
  const markAllRead = useMutation({ mutationFn: heliumApi.markAllNotificationsRead, onSuccess: refresh });
  const remove = useMutation({ mutationFn: heliumApi.deleteNotification, onSuccess: refresh });

  const notifications = useMemo(() => notificationsQuery.data?.pages.flat() ?? [], [notificationsQuery.data]);
  const grouped = useMemo(() => groupByDay(notifications), [notifications]);
  const unread = unreadQuery.data?.unread ?? 0;

  return (
    <Popover.Root>
      <Popover.Trigger
        aria-label={unread > 0 ? `Notifications, ${unread} unread` : "Notifications"}
        className="relative grid h-9 w-9 shrink-0 place-items-center rounded-md text-mist transition hover:bg-white/[0.06] hover:text-pearl"
      >
        <Bell aria-hidden className="h-[1.125rem] w-[1.125rem]" />
        {unread > 0 ? (
          <span className="num absolute -right-0.5 -top-0.5 grid h-4 min-w-4 place-items-center rounded-full bg-sell px-1 text-[0.625rem] font-semibold text-white">
            {unread > 99 ? "99+" : unread}
          </span>
        ) : null}
      </Popover.Trigger>
      <Popover.Portal>
        <Popover.Content
          align="end"
          className="glass z-50 flex max-h-[min(640px,calc(100dvh-6rem))] w-[min(420px,calc(100vw-1.5rem))] flex-col overflow-hidden rounded-xl animate-scale-in"
          collisionPadding={12}
          sideOffset={10}
        >
          <div className="flex items-center justify-between gap-3 border-b border-border/70 px-4 py-3">
            <div>
              <p className="text-sm font-semibold text-pearl">Notifications</p>
              <p className="mt-0.5 flex items-center gap-1.5 text-xs text-mist">
                <span className={cn("h-1.5 w-1.5 rounded-full", status === "connected" ? "bg-buy" : "bg-warning")} />
                {status === "connected" ? "Live" : "Showing saved history"}
              </p>
            </div>
            <Button disabled={!unread || markAllRead.isPending} onClick={() => markAllRead.mutate()} size="sm" variant="ghost">
              <CheckCheck aria-hidden />
              Mark all read
            </Button>
          </div>
          <div className="min-h-0 flex-1 overflow-y-auto p-2">
            {notificationsQuery.isLoading ? <LoadingState label="Loading notifications" /> : null}
            {notificationsQuery.isError ? (
              <ErrorState error={notificationsQuery.error} onRetry={() => void notificationsQuery.refetch()} title="Notifications didn't load" />
            ) : null}
            {!notificationsQuery.isLoading && !notificationsQuery.isError && !notifications.length ? (
              <EmptyState framed={false} title="You're all caught up" detail="Fills, deposits, withdrawals and security events will show up here." />
            ) : null}
            {grouped.map((group) => (
              <section key={group.day}>
                <p className="px-2 pb-1 pt-3 text-micro font-medium text-mist/70">{group.day}</p>
                <ul>
                  {group.items.map((notification) => (
                    <NotificationRow
                      key={notification.id}
                      notification={notification}
                      onDelete={() => remove.mutate(notification.id)}
                      onRead={() => markRead.mutate(notification.id)}
                    />
                  ))}
                </ul>
              </section>
            ))}
            {notificationsQuery.hasNextPage ? (
              <Button
                className="mt-2 w-full"
                disabled={notificationsQuery.isFetchingNextPage}
                onClick={() => void notificationsQuery.fetchNextPage()}
                variant="secondary"
              >
                {notificationsQuery.isFetchingNextPage ? "Loading" : "Load older"}
              </Button>
            ) : null}
          </div>
        </Popover.Content>
      </Popover.Portal>
    </Popover.Root>
  );
}

function NotificationRow({
  notification,
  onRead,
  onDelete
}: Readonly<{ notification: ExchangeNotification; onRead: () => void; onDelete: () => void }>) {
  return (
    <li className="group relative flex gap-3 rounded-md px-2 py-2.5 transition hover:bg-white/[0.04]">
      <span
        aria-hidden
        className={cn("mt-1.5 h-2 w-2 shrink-0 rounded-full", notification.read ? "bg-transparent" : categoryDot(notification.category))}
      />
      <div className="min-w-0 flex-1">
        <p className={cn("text-sm", notification.read ? "text-pearl/80" : "font-medium text-pearl")}>{notification.title}</p>
        <p className="mt-0.5 text-xs text-mist">{notification.message}</p>
        <p className="mt-1 text-[0.6875rem] text-mist/70">
          {humanize(notification.category)} · {shortDate(notification.createdAt)}
        </p>
      </div>
      <div className="flex shrink-0 items-start gap-0.5 opacity-100 transition sm:opacity-0 sm:group-hover:opacity-100 sm:group-focus-within:opacity-100">
        {!notification.read ? (
          <button aria-label="Mark as read" className="grid h-7 w-7 place-items-center rounded-sm text-mist hover:bg-white/[0.07] hover:text-pearl" onClick={onRead} type="button">
            <Check aria-hidden className="h-3.5 w-3.5" />
          </button>
        ) : null}
        <button aria-label="Delete notification" className="grid h-7 w-7 place-items-center rounded-sm text-mist hover:bg-sell/10 hover:text-sell" onClick={onDelete} type="button">
          <Trash2 aria-hidden className="h-3.5 w-3.5" />
        </button>
      </div>
    </li>
  );
}

function groupByDay(notifications: ExchangeNotification[]) {
  const map = new Map<string, ExchangeNotification[]>();
  notifications.forEach((notification) => {
    const day = new Intl.DateTimeFormat("en-US", { month: "short", day: "2-digit", year: "numeric" }).format(new Date(notification.createdAt));
    map.set(day, [...(map.get(day) ?? []), notification]);
  });
  return [...map.entries()].map(([day, items]) => ({ day, items }));
}

function categoryDot(category: string) {
  if (category === "TRADING" || category === "MARKET") return "bg-ion";
  if (category === "SECURITY" || category === "ADMIN") return "bg-warning";
  if (category === "WALLET") return "bg-buy";
  if (category === "SYSTEM") return "bg-sell";
  return "bg-mist";
}
