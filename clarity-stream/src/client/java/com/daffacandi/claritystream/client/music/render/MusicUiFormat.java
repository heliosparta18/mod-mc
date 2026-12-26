package com.daffacandi.claritystream.client.music.render;

import java.util.Locale;

/**
 * Shared pure UI formatting helpers extracted from MusicExpandedScreen.
 */
public final class MusicUiFormat {
	private MusicUiFormat() {}

	public static String formatTime(long ms) {
		long sec = Math.max(0L, ms / 1000L);
		return String.format(Locale.ROOT, "%02d:%02d", sec / 60L, sec % 60L);
	}

	public static String formatDb(float db) {
		return (db >= 0.05f ? "+" : "") + String.format(Locale.ROOT, "%.1f dB", db);
	}

	public static String sourceDisplayName(String id) {
		if (id == null) return "All";
		return switch (id) {
			case "yt" -> "YouTube";
			case "dz" -> "Deezer";
			case "it" -> "iTunes";
			case "js" -> "JioSaavn";
			case "sc" -> "SoundCloud";
			case "sp" -> "Spotify";
			case "jm" -> "Jamendo";
			case "au" -> "Audius";
			case "bl" -> "Bilibili";
			default -> "All";
		};
	}
}
