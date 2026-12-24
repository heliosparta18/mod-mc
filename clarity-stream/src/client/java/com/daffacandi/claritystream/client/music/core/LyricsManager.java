package com.daffacandi.claritystream.client.music.core;

import com.google.gson.Gson;
import org.jetbrains.annotations.Nullable;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Loads synced LRC lyrics from local sidecar files (<track>.lrc)
 * or asynchronously from lrclib.net (free, no API key), with in-memory caching.
 */
public final class LyricsManager implements AutoCloseable {
	private static final LyricsManager INSTANCE = new LyricsManager();
	private static final Gson GSON = new Gson();
	private static final Pattern LRC_TIME = Pattern.compile("\\[(\\d{1,2}):(\\d{2})(?:\\.(\\d{1,3}))?]");

	private final HttpClient http = HttpClient.newBuilder()
			.connectTimeout(Duration.ofSeconds(10))
			.build();
	private final ExecutorService executor = Executors.newSingleThreadExecutor(r -> {
		Thread t = new Thread(r, "Clarity-Lyrics-Fetcher");
		t.setDaemon(true);
		return t;
	});
	private final Map<String, List<LyricLine>> cache = new ConcurrentHashMap<>();
	private final Map<String, Boolean> inFlight = new ConcurrentHashMap<>();

	// 5-second periodic sync & tempo reconciliation against WATERMeDIA real-time clock
	private static final long SYNC_CHECK_INTERVAL_MS = 5000L;
	private String syncedTrackId = "";
	private long lastSyncCheckWallMs = 0L;
	private long anchorAudioMs = 0L;
	private long anchorWallMs = 0L;
	private long lastObservedStatePosMs = -1L;
	private long driftCorrectionMs = 0L;

	private LyricsManager() {
	}

	public static LyricsManager get() {
		return INSTANCE;
	}

	public record LyricLine(long timeMs, String text) {
	}

	public record ActiveLyric(String current, String next, float lineProgress) {
		public static final ActiveLyric NONE = new ActiveLyric("", "", 0.0f);
	}

	public boolean isLoading(String trackId) {
		return trackId != null && inFlight.containsKey(trackId);
	}

	public ActiveLyric resolve(TrackState state) {
		if (!state.hasTrack()) {
			syncedTrackId = "";
			return ActiveLyric.NONE;
		}
		String key = state.trackId();
		List<LyricLine> lines = cache.get(key);
		if (lines == null) {
			requestFetch(state);
			return ActiveLyric.NONE;
		}
		if (lines.isEmpty()) {
			return ActiveLyric.NONE;
		}

		long now = System.currentTimeMillis();
		long rawPos = Math.max(0L, state.positionMs());
		if (!key.equals(syncedTrackId)) {
			syncedTrackId = key;
			anchorAudioMs = rawPos;
			anchorWallMs = now;
			lastSyncCheckWallMs = now;
			lastObservedStatePosMs = rawPos;
			driftCorrectionMs = 0L;
		} else if (!state.playing()) {
			anchorAudioMs = rawPos;
			anchorWallMs = now;
			lastObservedStatePosMs = rawPos;
		} else {
			// Detect manual seek immediately
			if (lastObservedStatePosMs >= 0L && Math.abs(rawPos - lastObservedStatePosMs) > 1200L) {
				anchorAudioMs = rawPos;
				anchorWallMs = now;
				lastSyncCheckWallMs = now;
				driftCorrectionMs = 0L;
			}
			lastObservedStatePosMs = rawPos;

			// Every 5 seconds: reconcile interpolated lyric clock with WATERMeDIA audio position
			if (now - lastSyncCheckWallMs >= SYNC_CHECK_INTERVAL_MS) {
				long expectedPos = anchorAudioMs + (now - anchorWallMs);
				long drift = rawPos - expectedPos;
				if (Math.abs(drift) > 60L) {
					driftCorrectionMs = Math.max(-600L, Math.min(600L, drift));
					anchorAudioMs = rawPos;
					anchorWallMs = now;
				} else {
					driftCorrectionMs = 0L;
				}
				lastSyncCheckWallMs = now;
			}
		}

		long interpolatedPos = state.playing()
				? (anchorAudioMs + Math.max(0L, now - anchorWallMs) + (driftCorrectionMs / 2L))
				: rawPos;
		long pos = Math.max(0L, interpolatedPos + MusicConfig.get().lyricOffsetMs);
		int lo = 0;
		int hi = lines.size() - 1;
		int activeIdx = -1;
		while (lo <= hi) {
			int mid = (lo + hi) >>> 1;
			if (lines.get(mid).timeMs() <= pos) {
				activeIdx = mid;
				lo = mid + 1;
			} else {
				hi = mid - 1;
			}
		}
		if (activeIdx < 0) {
			return new ActiveLyric("", lines.get(0).text(), 0.0f);
		}
		LyricLine cur = lines.get(activeIdx);
		String next = (activeIdx + 1 < lines.size()) ? lines.get(activeIdx + 1).text() : "";
		long nextTime = (activeIdx + 1 < lines.size()) ? lines.get(activeIdx + 1).timeMs() : (cur.timeMs() + 4000L);
		long span = Math.max(500L, nextTime - cur.timeMs());
		float prog = Math.max(0.0f, Math.min(1.0f, (float) (pos - cur.timeMs()) / (float) span));
		return new ActiveLyric(cur.text(), next, prog);
	}

	private void requestFetch(TrackState state) {
		String key = state.trackId();
		if (inFlight.putIfAbsent(key, Boolean.TRUE) != null) {
			return;
		}
		executor.submit(() -> {
			try {
				List<LyricLine> parsed = tryLocalLrc(key);
				if (parsed.isEmpty()) {
					parsed = tryLrcLib(state.title(), state.artist(), state.durationMs());
				}
				if (parsed != null) {
					cache.put(key, parsed);
				}
			} catch (Throwable ignored) {
				// Do not permanently cache empty on transient network/timeout errors
			} finally {
				inFlight.remove(key);
			}
		});
	}

	private static List<LyricLine> tryLocalLrc(String trackId) {
		if (trackId.startsWith("smtc:")) {
			return List.of();
		}
		int dot = trackId.lastIndexOf('.');
		String stem = dot > 0 ? trackId.substring(0, dot) : trackId;
		Path lrcPath = MusicConfig.get().resolveMusicDirectory().resolve(stem + ".lrc");
		if (!Files.isRegularFile(lrcPath)) {
			return List.of();
		}
		try {
			return parseLrc(Files.readString(lrcPath, StandardCharsets.UTF_8));
		} catch (Throwable ignored) {
			return List.of();
		}
	}

	@Nullable
	private List<LyricLine> tryLrcLib(String title, String artist, long durationMs) {
		String cleanTitle = cleanQuery(title);
		if (cleanTitle.isEmpty()) {
			return List.of();
		}
		String cleanArtist = cleanQuery(artist);
		if (cleanTitle.contains(" - ")) {
			String[] parts = cleanTitle.split(" - ", 2);
			cleanArtist = parts[0].trim();
			cleanTitle = parts[1].trim();
		}
		cleanArtist = cleanArtist.replaceAll("(?i)\\s*(feat\\.|ft\\.|,|&| x ).*$", "").trim();
		cleanTitle = cleanTitle.replaceAll("(?i)\\s*(feat\\.|ft\\.).*$", "").trim();
		try {
			String url = "https://lrclib.net/api/get?track_name="
					+ URLEncoder.encode(cleanTitle, StandardCharsets.UTF_8)
					+ "&artist_name="
					+ URLEncoder.encode(cleanArtist, StandardCharsets.UTF_8)
					+ (durationMs > 1000L ? "&duration=" + (durationMs / 1000L) : "");

			HttpRequest req = HttpRequest.newBuilder(URI.create(url))
					.timeout(Duration.ofSeconds(15))
					.header("User-Agent", "Clarity-Minecraft-Mod/1.0")
					.GET()
					.build();

			HttpResponse<String> resp = http.send(req, HttpResponse.BodyHandlers.ofString());
			if (resp.statusCode() == 200) {
				LrcLibResponse data = GSON.fromJson(resp.body(), LrcLibResponse.class);
				List<LyricLine> fromExact = extractFromLrcObj(data, durationMs);
				if (!fromExact.isEmpty()) {
					return fromExact;
				}
			}

			String q = (cleanArtist + " " + cleanTitle).trim();
			String searchUrl = "https://lrclib.net/api/search?q=" + URLEncoder.encode(q, StandardCharsets.UTF_8);
			HttpRequest searchReq = HttpRequest.newBuilder(URI.create(searchUrl))
					.timeout(Duration.ofSeconds(15))
					.header("User-Agent", "Clarity-Minecraft-Mod/1.0")
					.GET()
					.build();
			HttpResponse<String> searchResp = http.send(searchReq, HttpResponse.BodyHandlers.ofString());
			if (searchResp.statusCode() == 200) {
				LrcLibResponse[] arr = GSON.fromJson(searchResp.body(), LrcLibResponse[].class);
				if (arr != null) {
					double targetSec = durationMs / 1000.0;
					LrcLibResponse bestSynced = null;
					double bestDiff = Double.MAX_VALUE;
					for (LrcLibResponse item : arr) {
						if (item != null && item.duration >= 30.0 && item.syncedLyrics != null && !item.syncedLyrics.isBlank()) {
							double diff = targetSec > 1.0 ? Math.abs(item.duration - targetSec) : 0.0;
							if (diff < bestDiff) {
								bestDiff = diff;
								bestSynced = item;
							}
						}
					}
					if (bestSynced != null) {
						return parseLrc(bestSynced.syncedLyrics);
					}
					for (LrcLibResponse item : arr) {
						List<LyricLine> plain = extractFromLrcObj(item, durationMs);
						if (!plain.isEmpty()) {
							return plain;
						}
					}
				}
				return List.of();
			}
		} catch (Throwable ignored) {
			return null;
		}
		return null;
	}

	private static List<LyricLine> extractFromLrcObj(@Nullable LrcLibResponse data, long durationMs) {
		if (data == null) {
			return List.of();
		}
		if (data.syncedLyrics != null && !data.syncedLyrics.isBlank()) {
			return parseLrc(data.syncedLyrics);
		}
		if (data.plainLyrics != null && !data.plainLyrics.isBlank()) {
			return distributePlainLyrics(data.plainLyrics, durationMs > 0 ? durationMs : 180_000L);
		}
		return List.of();
	}

	private static List<LyricLine> distributePlainLyrics(String plain, long durationMs) {
		List<String> nonEmpty = new ArrayList<>();
		for (String line : plain.split("\\R")) {
			String t = line.trim();
			if (!t.isEmpty()) {
				nonEmpty.add(t);
			}
		}
		if (nonEmpty.isEmpty()) {
			return List.of();
		}
		List<LyricLine> out = new ArrayList<>(nonEmpty.size());
		long step = Math.max(1500L, durationMs / nonEmpty.size());
		for (int i = 0; i < nonEmpty.size(); i++) {
			out.add(new LyricLine(i * step, nonEmpty.get(i)));
		}
		return List.copyOf(out);
	}

	private static String cleanQuery(String raw) {
		if (raw == null || raw.equalsIgnoreCase("Local Library") || raw.equalsIgnoreCase("Windows Media")) {
			return "";
		}
		return raw.replaceAll("\\[[^\\]]*]", "")
				.replaceAll("\\([^)]*\\)", "")
				.replaceAll("\\|.*$", "")
				.replaceAll("(?i)\\b(official\\s*(music\\s*)?(video|audio|lyric(s)?)|lyric(s)?\\s*video|lirik(\\s*lagu)?|music\\s*video|mv|hd|4k|topic|vevo)\\b", "")
				.replaceAll("\\s{2,}", " ")
				.replaceAll("^[\\s\\-]+|[\\s\\-]+$", "")
				.trim();
	}

	private static List<LyricLine> parseLrc(String lrc) {
		List<LyricLine> result = new ArrayList<>();
		for (String line : lrc.split("\\R")) {
			Matcher m = LRC_TIME.matcher(line);
			String text = LRC_TIME.matcher(line).replaceAll("").trim();
			if (text.isEmpty()) {
				continue;
			}
			while (m.find()) {
				long min = Long.parseLong(m.group(1));
				long sec = Long.parseLong(m.group(2));
				String frac = m.group(3);
				long ms = 0L;
				if (frac != null) {
					if (frac.length() == 1) ms = Long.parseLong(frac) * 100L;
					else if (frac.length() == 2) ms = Long.parseLong(frac) * 10L;
					else ms = Long.parseLong(frac);
				}
				long totalMs = (min * 60L + sec) * 1000L + ms;
				result.add(new LyricLine(totalMs, text));
			}
		}
		result.sort(Comparator.comparingLong(LyricLine::timeMs));
		return List.copyOf(result);
	}

	@Override
	public void close() {
		cache.clear();
		inFlight.clear();
		executor.shutdownNow();
	}

	private static final class LrcLibResponse {
		double duration;
		@Nullable
		String syncedLyrics;
		@Nullable
		String plainLyrics;
	}
}
