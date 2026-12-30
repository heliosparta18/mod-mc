package com.daffacandi.honor.client;

import com.daffacandi.honor.ReputationTier;

import java.util.LinkedList;

/**
 * Lightweight bounded FIFO/priority notification queue (max 5 items, 150ms gap after Outro).
 * War/Event banners are prioritized ahead of normal daily notifications.
 */
public final class HonorNotificationQueue {
	public enum Kind {
		HONOR_NOTIF,
		GIFT_TOAST,
		EVENT_BANNER,
		OUTLAW_ENTRY
	}

	public record Entry(
			Kind kind,
			ReputationTier tier,
			int eventOrdinal,
			boolean isVictory,
			String title,
			String subtitle,
			long totalMs
	) {}

	private static final int MAX_SIZE = 5;
	private static final long GAP_MS = 150L;
	private static final LinkedList<Entry> QUEUE = new LinkedList<>();
	private static long nextAllowedMs = 0L;

	private HonorNotificationQueue() {}

	public static void enqueue(Entry entry) {
		if (entry == null) return;
		if (entry.kind == Kind.EVENT_BANNER) {
			QUEUE.addFirst(entry);
		} else {
			QUEUE.addLast(entry);
		}
		while (QUEUE.size() > MAX_SIZE) {
			// Drop oldest non-event notification first
			int dropIdx = -1;
			for (int i = 0; i < QUEUE.size(); i++) {
				if (QUEUE.get(i).kind != Kind.EVENT_BANNER) {
					dropIdx = i;
					break;
				}
			}
			if (dropIdx >= 0) QUEUE.remove(dropIdx);
			else QUEUE.removeLast();
		}
	}

	public static void markFinished(long nowMs) {
		nextAllowedMs = nowMs + GAP_MS;
	}

	public static boolean canStartNext(long nowMs) {
		return !QUEUE.isEmpty() && nowMs >= nextAllowedMs;
	}

	public static Entry pollNext() {
		return QUEUE.pollFirst();
	}

	public static void clear() {
		QUEUE.clear();
		nextAllowedMs = 0L;
	}
}
