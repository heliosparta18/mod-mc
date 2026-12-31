package com.daffacandi.claritystream.client.music.core;

import com.google.gson.Gson;
import org.jetbrains.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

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
import java.util.concurrent.atomic.AtomicLong;

/**
 * Loads synced LRC lyrics from local sidecar files (<track>.lrc)
 * or asynchronously from lrclib.net (free, no API key), with in-memory caching.
 */
public final class LyricsManager implements AutoCloseable {
	private static final Logger LOGGER = LoggerFactory.getLogger("ClarityLyrics");
	private static final LyricsManager INSTANCE = new LyricsManager();
	private static final Gson GSON = new Gson();
	private static final String USER_AGENT = "clarity-stream/1.0 (Minecraft Fabric 1.21.11)";

	private final HttpClient http = HttpClient.newBuilder()
			.connectTimeout(Duration.ofSeconds(5))
			.followRedirects(HttpClient.Redirect.NORMAL)
			.build();
	private final ExecutorService executor = Executors.newSingleThreadExecutor(r -> {
		Thread t = new Thread(r, "Clarity-Lyrics-Fetcher");
		t.setDaemon(true);
		return t;
	});
	private final Map<String, List<LyricLine>> cache = new ConcurrentHashMap<>();
	private final Map<String, Boolean> inFlight = new ConcurrentHashMap<>();
	private final AtomicLong requestGeneration = new AtomicLong(0L);
	private volatile String activeTrackKey = "";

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

	private static String normalizeKey(TrackState state) {
		String artist = cleanQuery(state.artist()).replaceAll("(?i)\\s*-\\s*Topic$", "").trim();
		String title = cleanQuery(state.title());
		if ((artist.isEmpty() || artist.equalsIgnoreCase("Unknown")) && title.contains(" - ")) {
			String[] parts = title.split(" - ", 2);
			artist = parts[0].trim();
			title = parts[1].trim();
		}
		return (artist.toLowerCase(java.util.Locale.ROOT) + "|" + title.toLowerCase(java.util.Locale.ROOT));
	}

	public void triggerFetchIfNeeded(TrackState state) {
		if (!state.hasTrack()) return;
		String key = normalizeKey(state);
		if (!cache.containsKey(key)) {
			requestFetch(state, key);
		}
	}

	public ActiveLyric resolve(TrackState state) {
		if (!state.hasTrack()) {
			syncedTrackId = "";
			activeTrackKey = "";
			return ActiveLyric.NONE;
		}
		String key = normalizeKey(state);
		if (!key.equals(activeTrackKey)) {
			activeTrackKey = key;
			requestGeneration.incrementAndGet();
		}
		List<LyricLine> lines = cache.get(key);
		if (lines == null) {
			requestFetch(state, key);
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
			// Detect seek or audio-latency drift immediately
			if (lastObservedStatePosMs >= 0L && Math.abs(rawPos - lastObservedStatePosMs) > 600L) {
				anchorAudioMs = rawPos;
				anchorWallMs = now;
				lastSyncCheckWallMs = now;
				driftCorrectionMs = 0L;
			}
			lastObservedStatePosMs = rawPos;

			// Keep lyric clock tightly locked to latency-compensated audio position
			if (now - lastSyncCheckWallMs >= 1000L) {
				anchorAudioMs = rawPos;
				anchorWallMs = now;
				driftCorrectionMs = 0L;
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

	private void requestFetch(TrackState state, String key) {
		if (inFlight.putIfAbsent(key, Boolean.TRUE) != null) {
			return;
		}
		final long token = requestGeneration.get();
		final String trackId = state.trackId();
		executor.submit(() -> {
			try {
				List<LyricLine> parsed = tryLocalLrc(trackId);
				if (parsed.isEmpty()) {
					parsed = tryLrcLib(state.title(), state.artist(), state.durationMs());
				}
				// Cache only confirmed results (null = transient network error, allow retry later)
				if (parsed != null) {
					cache.put(key, parsed);
					LOGGER.info("[Lyrics] Result -> key='{}' lines={}", key, parsed.size());
				}
				if (token != requestGeneration.get()) {
					return; // Stale response ignored for active display
				}
			} catch (Throwable t) {
				LOGGER.warn("[Lyrics] Error -> key='{}' err={}", key, t.toString());
			} finally {
				inFlight.remove(key);
			}
		});
	}

	private static List<LyricLine> tryLocalLrc(String trackId) {
		if (trackId == null || trackId.isBlank() || trackId.contains(":") || trackId.startsWith("http")) {
			return List.of();
		}
		int dot = trackId.lastIndexOf('.');
		String stem = dot > 0 ? trackId.substring(0, dot) : trackId;
		try {
			Path lrcPath = MusicConfig.get().resolveMusicDirectory().resolve(stem + ".lrc");
			if (!Files.isRegularFile(lrcPath)) {
				return List.of();
			}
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
		String cleanArtist = cleanQuery(artist).replaceAll("(?i)\\s*-\\s*Topic$", "").trim();
		if (cleanTitle.contains(" - ")) {
			String[] parts = cleanTitle.split(" - ", 2);
			String lhs = parts[0].trim();
			String rhs = parts[1].trim();
			if (!lhs.isEmpty() && !rhs.isEmpty()) {
				cleanArtist = lhs;
				cleanTitle = rhs;
			}
		}
		cleanArtist = cleanArtist.replaceAll("(?i)\\s*(feat\\.|ft\\.|,|&| x ).*$", "").trim();
		cleanTitle = cleanTitle.replaceAll("(?i)\\s*(feat\\.|ft\\.).*$", "").trim();
		LOGGER.info("[Lyrics] Fetch -> artist='{}' title='{}' dur={}s", cleanArtist, cleanTitle, durationMs / 1000L);
		try {
			String url = "https://lrclib.net/api/get?track_name="
					+ URLEncoder.encode(cleanTitle, StandardCharsets.UTF_8)
					+ "&artist_name="
					+ URLEncoder.encode(cleanArtist, StandardCharsets.UTF_8)
					+ (durationMs > 1000L ? "&duration=" + (durationMs / 1000L) : "");

			HttpRequest req = HttpRequest.newBuilder(URI.create(url))
					.timeout(Duration.ofSeconds(5))
					.header("User-Agent", USER_AGENT)
					.GET()
					.build();

			HttpResponse<String> resp = http.send(req, HttpResponse.BodyHandlers.ofString());
			LOGGER.info("[Lyrics] GET HTTP {} for '{}'", resp.statusCode(), cleanTitle);
			if (resp.statusCode() == 200) {
				LrcLibResponse data = GSON.fromJson(resp.body(), LrcLibResponse.class);
				List<LyricLine> fromExact = extractFromLrcObj(data, durationMs);
				if (!fromExact.isEmpty()) {
					return fromExact;
				}
			}

			// Fallback 1: search artist + title
			String q1 = (cleanArtist + " " + cleanTitle).trim();
			List<LyricLine> s1 = searchLrcLib(q1, durationMs);
			if (!s1.isEmpty()) return s1;

			// Fallback 2: search title only (fixes channel/artist mismatches)
			if (!cleanArtist.isEmpty() && !q1.equals(cleanTitle)) {
				List<LyricLine> s2 = searchLrcLib(cleanTitle, durationMs);
				if (!s2.isEmpty()) return s2;
			}
			return List.of();
		} catch (Throwable t) {
			LOGGER.warn("[Lyrics] Error -> HTTP fetch failed for '{}': {}", cleanTitle, t.toString());
			return null;
		}
	}

	private List<LyricLine> searchLrcLib(String query, long durationMs) throws Exception {
		String searchUrl = "https://lrclib.net/api/search?q=" + URLEncoder.encode(query, StandardCharsets.UTF_8);
		HttpRequest searchReq = HttpRequest.newBuilder(URI.create(searchUrl))
				.timeout(Duration.ofSeconds(5))
				.header("User-Agent", USER_AGENT)
				.GET()
				.build();
		HttpResponse<String> searchResp = http.send(searchReq, HttpResponse.BodyHandlers.ofString());
		LOGGER.info("[Lyrics] SEARCH HTTP {} q='{}'", searchResp.statusCode(), query);
		if (searchResp.statusCode() != 200) return List.of();

		LrcLibResponse[] arr = GSON.fromJson(searchResp.body(), LrcLibResponse[].class);
		if (arr == null || arr.length == 0) return List.of();

		double targetSec = durationMs / 1000.0;
		String qLower = query.toLowerCase(java.util.Locale.ROOT);
		LrcLibResponse bestSynced = null;
		double bestScore = Double.MAX_VALUE;
		for (LrcLibResponse item : arr) {
			if (item == null || item.syncedLyrics == null || item.syncedLyrics.isBlank()) continue;
			double diff = targetSec > 1.0 ? Math.abs(item.duration - targetSec) : 0.0;
			// Penalize mismatched versions (live/remix/slowed/sped up/cover/karaoke) unless queried
			String nameLow = ((item.trackName == null ? "" : item.trackName) + " " + (item.albumName == null ? "" : item.albumName)).toLowerCase(java.util.Locale.ROOT);
			double penalty = 0.0;
			for (String tag : new String[]{"live", "remix", "slowed", "sped up", "speed up", "karaoke", "instrumental", "cover", "acoustic"}) {
				if (nameLow.contains(tag) && !qLower.contains(tag)) penalty += 20.0;
			}
			// Strongly prefer tight duration matches (<= 3s), reject extreme mismatches when better exist
			double score = diff + penalty + (diff > 3.0 ? 8.0 : 0.0);
			if (score < bestScore) {
				bestScore = score;
				bestSynced = item;
			}
		}
		if (bestSynced != null) {
			LOGGER.info("[Lyrics] Picked '{}' dur={}s (target={}s)",
					bestSynced.trackName, Math.round(bestSynced.duration), Math.round(targetSec));
		}
		return bestSynced != null ? parseLrc(bestSynced.syncedLyrics) : List.of();
	}

	private static List<LyricLine> extractFromLrcObj(@Nullable LrcLibResponse data, long durationMs) {
		if (data != null && data.syncedLyrics != null && !data.syncedLyrics.isBlank()) {
			return parseLrc(data.syncedLyrics);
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
		return LyricParser.parse(lrc);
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
		String trackName;
		@Nullable
		String albumName;
		@Nullable
		String syncedLyrics;
		@Nullable
		String plainLyrics;
	}
}
