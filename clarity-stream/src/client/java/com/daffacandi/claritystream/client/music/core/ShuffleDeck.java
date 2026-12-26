package com.daffacandi.claritystream.client.music.core;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Fisher-Yates anti-repeat shuffle deck, playback state machine, and button debounce guard.
 */
public final class ShuffleDeck {
	public enum PlaybackState {
		IDLE, LOADING, BUFFERING, PLAYING, PAUSED, ERROR
	}

	private final List<Integer> deck = new ArrayList<>();
	private final Set<Integer> played = new HashSet<>();
	private final Random rng = new Random();
	private int deckSize = 0;

	private static final Map<String, Long> LAST_ACTION = new ConcurrentHashMap<>();

	public static boolean allowAction(String key, long cooldownMs) {
		long now = System.currentTimeMillis();
		Long prev = LAST_ACTION.get(key);
		if (prev != null && now - prev < cooldownMs) {
			return false;
		}
		LAST_ACTION.put(key, now);
		return true;
	}

	public synchronized void reset(int playlistSize) {
		deck.clear();
		played.clear();
		deckSize = Math.max(0, playlistSize);
		for (int i = 0; i < deckSize; i++) deck.add(i);
		fisherYatesShuffle();
	}

	public synchronized int nextIndex(int playlistSize, int currentIdx) {
		if (playlistSize <= 0) return -1;
		if (playlistSize == 1) return 0;
		if (playlistSize != deckSize || played.size() >= playlistSize) {
			reset(playlistSize);
		}
		if (currentIdx >= 0 && currentIdx < playlistSize) {
			played.add(currentIdx);
		}
		for (int idx : deck) {
			if (!played.contains(idx)) {
				played.add(idx);
				return idx;
			}
		}
		reset(playlistSize);
		int first = deck.get(0);
		if (first == currentIdx && deck.size() > 1) first = deck.get(1);
		played.add(first);
		return first;
	}

	private void fisherYatesShuffle() {
		for (int i = deck.size() - 1; i > 0; i--) {
			int j = rng.nextInt(i + 1);
			int tmp = deck.get(i);
			deck.set(i, deck.get(j));
			deck.set(j, tmp);
		}
	}
}
