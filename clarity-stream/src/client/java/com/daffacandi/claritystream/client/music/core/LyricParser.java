package com.daffacandi.claritystream.client.music.core;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Pure LRC parser with multi-timestamp support, [offset:ms] handling,
 * metadata tag stripping, and Unicode sanitization against □ glyph boxes.
 */
public final class LyricParser {
	private static final Pattern LRC_TIME = Pattern.compile("\\[(\\d{1,2}):(\\d{2})(?:[.:](\\d{1,3}))?]");
	private static final Pattern OFFSET_TAG = Pattern.compile("(?i)\\[offset:\\s*(-?\\d+)\\s*]");

	private LyricParser() {}

	public static String sanitize(String raw) {
		if (raw == null || raw.isEmpty()) return "";
		StringBuilder sb = new StringBuilder(raw.length());
		for (int i = 0; i < raw.length(); i++) {
			char c = raw.charAt(i);
			switch (c) {
				case '\u2018', '\u2019', '\u02BC' -> sb.append('\'');
				case '\u201C', '\u201D' -> sb.append('"');
				case '\u2013', '\u2014', '\u2015' -> sb.append('-');
				case '\u2026' -> sb.append("...");
				case '\u00A0' -> sb.append(' ');
				case '\u200B', '\u200C', '\u200D', '\uFEFF' -> { /* strip zero-width */ }
				default -> {
					if (c >= 32 || c == '\t') sb.append(c);
				}
			}
		}
		return sb.toString().replaceAll("\\s{2,}", " ").trim();
	}

	public static List<LyricsManager.LyricLine> parse(String lrc) {
		if (lrc == null || lrc.isBlank()) return List.of();
		long offsetMs = 0L;
		Matcher om = OFFSET_TAG.matcher(lrc);
		if (om.find()) {
			try { offsetMs = Long.parseLong(om.group(1)); } catch (NumberFormatException ignored) {}
		}

		List<LyricsManager.LyricLine> result = new ArrayList<>();
		for (String line : lrc.split("\\R")) {
			String trimmed = line.trim();
			if (trimmed.isEmpty()) continue;
			Matcher m = LRC_TIME.matcher(trimmed);
			String text = sanitize(LRC_TIME.matcher(trimmed).replaceAll(""));
			if (text.isEmpty()) continue;
			// Ignore pure metadata lines without timestamps
			boolean anyTime = false;
			while (m.find()) {
				anyTime = true;
				long min = Long.parseLong(m.group(1));
				long sec = Long.parseLong(m.group(2));
				String frac = m.group(3);
				long ms = 0L;
				if (frac != null) {
					if (frac.length() == 1) ms = Long.parseLong(frac) * 100L;
					else if (frac.length() == 2) ms = Long.parseLong(frac) * 10L;
					else ms = Long.parseLong(frac);
				}
				long totalMs = Math.max(0L, (min * 60L + sec) * 1000L + ms + offsetMs);
				result.add(new LyricsManager.LyricLine(totalMs, text));
			}
			if (!anyTime) continue;
		}
		result.sort(Comparator.comparingLong(LyricsManager.LyricLine::timeMs));
		return List.copyOf(result);
	}
}
