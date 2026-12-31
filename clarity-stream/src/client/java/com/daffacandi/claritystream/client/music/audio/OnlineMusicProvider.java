package com.daffacandi.claritystream.client.music.audio;

import com.daffacandi.claritystream.client.music.core.MusicManager;
import com.daffacandi.claritystream.client.music.core.TrackState;
import net.minecraft.resources.Identifier;
import org.jetbrains.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;

/**
 * Multi-provider online music engine powered by in-process Native FFmpeg (JavaCPP) + SourceDataLine
 * with progressive search (YT/JS/SC/AU/BL), responsive instant playback, and smart auto-fallback.
 */
public final class OnlineMusicProvider implements MusicProvider {
	private static final Logger LOGGER = LoggerFactory.getLogger("ClarityNativeAudio");

	private final NativeFfmpegAudioService audio = new NativeFfmpegAudioService();
	private final ThumbnailCache thumbnails = new ThumbnailCache();
	private final OnlineSourceFetcher fetcher = new OnlineSourceFetcher();
	private final Map<String, String> artworkUrls = new ConcurrentHashMap<>();
	private final Map<String, MusicSourceProvider.TrackCandidate> candidateMap = new ConcurrentHashMap<>();
	private final List<SearchResult> queue = new java.util.concurrent.CopyOnWriteArrayList<>();

	private final ExecutorService resolveExec = Executors.newCachedThreadPool(r -> {
		Thread t = new Thread(r, "Clarity-Online-Resolve");
		t.setDaemon(true);
		return t;
	});
	private final ScheduledExecutorService ticker = Executors.newSingleThreadScheduledExecutor(r -> {
		Thread t = new Thread(r, "Clarity-Online-Tick");
		t.setDaemon(true);
		return t;
	});

	private final AtomicBoolean active = new AtomicBoolean(false);
	private final AtomicBoolean playing = new AtomicBoolean(false);
	private final AtomicLong playSeq = new AtomicLong(0L);
	private final float[] waveScratch = new float[12];

	private volatile float volume = 0.75f;
	private volatile Consumer<TrackState> listener = state -> {};
	private volatile List<SearchResult> results = List.of();
	private volatile List<TrackState.TrackSummary> summaryCache = List.of();
	private volatile int currentIndex = -1;
	@Nullable
	private volatile SearchResult currentPlayingItem = null;
	private volatile long currentDurationMs = 0L;
	private volatile boolean buffering = false;
	private volatile long errorExpiresAtMs = 0L;
	@Nullable
	private volatile String lastError;

	public record SearchResult(String id, String providerId, String badgeCode, int badgeColor,
							   String title, String artist, String url, long durationMs) {
	}

	public boolean isCached(String id) {
		return id != null && fetcher.getCachedAudioFile(id) != null;
	}

	public MusicSourceProvider.ProviderStatus providerStatus(String providerId) {
		return fetcher.statusOf(providerId);
	}

	public OnlineSourceFetcher.ProviderInfo providerInfo(String providerId) {
		return fetcher.infoOf(providerId);
	}

	@Override
	public void start(Consumer<TrackState> stateListener) {
		this.listener = stateListener;
		if (active.compareAndSet(false, true)) {
			loadTrending();
			ticker.scheduleAtFixedRate(this::tickState, 60, 60, TimeUnit.MILLISECONDS);
		}
	}

	public List<SearchResult> currentResults() {
		return results;
	}

	@Nullable
	public Identifier thumbnailFor(String trackId) {
		return thumbnails.getOrRequest(trackId, artworkUrls.get(trackId));
	}

	public boolean isBuffering() {
		return buffering;
	}

	public List<SearchResult> queueItems() {
		return List.copyOf(queue);
	}

	public void addToQueue(SearchResult item) {
		if (item == null) return;
		queue.add(item);
	}

	public void removeFromQueue(int index) {
		if (index >= 0 && index < queue.size()) {
			queue.remove(index);
		}
	}

	public void moveQueueItem(int index, int delta) {
		int target = index + delta;
		if (index < 0 || index >= queue.size() || target < 0 || target >= queue.size()) return;
		SearchResult item = queue.remove(index);
		queue.add(target, item);
	}

	public void clearQueue() {
		queue.clear();
	}

	public void playUrlDirect(String rawUrl) {
		if (rawUrl == null || rawUrl.isBlank()) return;
		String trimmed = rawUrl.trim();
		String id = "url_" + Integer.toHexString(trimmed.hashCode());
		SearchResult item = new SearchResult(id, "yt", "URL", 0xFF38BDF8, trimmed, "Direct Stream", trimmed, 0L);
		playDirectResult(item);
	}

	public void playQueueIndex(int index) {
		if (index < 0 || index >= queue.size()) return;
		SearchResult item = queue.remove(index);
		playDirectResult(item);
	}

	public void playFavorite(com.daffacandi.claritystream.client.music.core.MusicConfig.SavedTrack fav) {
		if (fav == null || fav.id == null || fav.id.isBlank()) return;
		SearchResult item = new SearchResult(fav.id, fav.providerId, fav.badgeCode, fav.badgeColor,
				fav.title, fav.artist, fav.url, fav.durationMs);
		playDirectResult(item);
	}

	public void playDirectResult(SearchResult item) {
		if (item == null) return;
		if (!candidateMap.containsKey(item.id()) && item.url() != null && !item.url().isBlank()) {
			String rawId = item.id().contains("_") ? item.id().substring(item.id().indexOf('_') + 1) : item.id();
			candidateMap.put(item.id(), new MusicSourceProvider.TrackCandidate(
					rawId, item.providerId(), item.badgeCode(), item.badgeColor(),
					item.title(), item.artist(), item.url(), artworkUrls.get(item.id()), item.durationMs()));
		}
		this.currentIndex = -1;
		this.currentPlayingItem = item;
		recordRecentTrack(item.id(), item.title());
		long seq = playSeq.incrementAndGet();
		this.lastError = null;
		this.errorExpiresAtMs = 0L;
		this.buffering = true;
		this.playing.set(true);
		this.currentDurationMs = item.durationMs();
		publishState(item, -1, 0L, null);
		resolveExec.execute(() -> startStreamWithFallback(item, -1, seq));
	}

	private void loadTrending() {
		long sid = fetcher.nextSearchId();
		fetcher.loadTrendingProgressive(sid, list -> applyCandidates(list, res -> {}), () -> {});
	}

	public void search(String query, Consumer<List<SearchResult>> onPartialResults, Runnable onAllDone) {
		if (query == null || query.isBlank()) {
			onAllDone.run();
			return;
		}
		long sid = fetcher.nextSearchId();
		fetcher.searchProgressive(query.trim(), sid,
				list -> applyCandidates(list, onPartialResults),
				onAllDone);
	}

	private void applyCandidates(List<MusicSourceProvider.TrackCandidate> list, Consumer<List<SearchResult>> onResults) {
		List<SearchResult> parsed = new ArrayList<>(list.size());
		List<TrackState.TrackSummary> summaries = new ArrayList<>(list.size());
		java.util.Set<String> seenKeys = new java.util.HashSet<>();
		for (MusicSourceProvider.TrackCandidate c : list) {
			String key = dedupKey(c.title(), c.artist());
			if (!key.isEmpty() && !seenKeys.add(key)) {
				continue;
			}
			String uid = c.badgeCode() + "_" + c.id();
			candidateMap.put(uid, c);
			if (c.artworkUrl() != null && !c.artworkUrl().isBlank()) {
				artworkUrls.put(uid, c.artworkUrl());
				thumbnails.getOrRequest(uid, c.artworkUrl());
			}
			parsed.add(new SearchResult(uid, c.providerId(), c.badgeCode(), c.badgeColor(),
					c.title(), c.artist(), c.pageOrStreamUrl(), c.durationMs()));
			summaries.add(new TrackState.TrackSummary("yt:" + uid, c.title(), c.artist(), c.durationMs()));
		}
		this.summaryCache = List.copyOf(summaries);
		this.results = List.copyOf(parsed);
		onResults.accept(this.results);
	}

	private static final int PLAYED_HISTORY_MAX = 50;
	private static final java.util.LinkedHashSet<String> PLAYED_HISTORY_IDS = new java.util.LinkedHashSet<>();
	private static final java.util.Deque<String> RECENT_NORM_TITLES = new java.util.ArrayDeque<>();
	private static final java.util.Deque<String[]> RECENT_WORD_SETS = new java.util.ArrayDeque<>();
	private static final Object RECENT_LOCK = new Object();
	private final java.util.concurrent.atomic.AtomicInteger consecutiveErrors = new java.util.concurrent.atomic.AtomicInteger(0);

	private static String normalizeTitleCore(String title) {
		if (title == null) return "";
		String t = title.toLowerCase(java.util.Locale.ROOT)
				.replaceAll("\\([^)]*\\)|\\[[^]]*]", " ")
				.replaceAll("\\b(lyrics?|lirik|official\\s*(audio|video|music\\s*video|lyric\\s*video)?|remix|slowed|reverb|sped\\s*up|karaoke|instrumental|live|acoustic|cover|hd|4k|hq|audio|video|feat\\.?|ft\\.?)\\b", " ")
				.replaceAll("[^a-z0-9]", "");
		return t;
	}

	private static String dedupKey(String title, String artist) {
		String t = normalizeTitleCore(title);
		String a = (artist == null ? "" : artist)
				.toLowerCase(java.util.Locale.ROOT)
				.replaceAll("\\b(vevo|music|lyrics?|official|topic|rap|records?)\\b", "")
				.replaceAll("[^a-z0-9]", "");
		if (t.isEmpty()) return "";
		return t + "|" + a;
	}

	private static void recordRecentTrack(@Nullable String id, String title) {
		synchronized (RECENT_LOCK) {
			if (id != null && !id.isBlank()) {
				PLAYED_HISTORY_IDS.remove(id);
				PLAYED_HISTORY_IDS.add(id);
				while (PLAYED_HISTORY_IDS.size() > PLAYED_HISTORY_MAX) {
					var it = PLAYED_HISTORY_IDS.iterator();
					it.next();
					it.remove();
				}
			}
			String core = normalizeTitleCore(title);
			if (!core.isEmpty()) {
				RECENT_NORM_TITLES.remove(core);
				RECENT_NORM_TITLES.addLast(core);
				while (RECENT_NORM_TITLES.size() > PLAYED_HISTORY_MAX) {
					RECENT_NORM_TITLES.removeFirst();
				}
			}
			String[] words = normalizeWords(title);
			if (words.length > 0) {
				RECENT_WORD_SETS.addLast(words);
				while (RECENT_WORD_SETS.size() > PLAYED_HISTORY_MAX) {
					RECENT_WORD_SETS.removeFirst();
				}
			}
		}
	}

	private static int playedHistorySize() {
		synchronized (RECENT_LOCK) {
			return Math.max(PLAYED_HISTORY_IDS.size(), RECENT_NORM_TITLES.size());
		}
	}

	private static boolean isInPlayedHistory(@Nullable String id, @Nullable String title, @Nullable String artist) {
		synchronized (RECENT_LOCK) {
			if (id != null && !id.isBlank() && PLAYED_HISTORY_IDS.contains(id)) {
				return true;
			}
		}
		return isTooSimilarToRecent(title, artist);
	}

	private static void recordRecentTitle(String title) {
		recordRecentTrack(null, title);
	}

	private static boolean isTooSimilarToRecent(String title, String artist) {
		String rawL = ((title == null ? "" : title) + " " + (artist == null ? "" : artist)).toLowerCase(java.util.Locale.ROOT);
		// Blacklist common lyric/reupload/remix channels & tags on auto-next
		if (rawL.matches(".*\\b(lyrics?|lirik|indolirik|karaoke|remix|slowed|reverb|8d|nightcore|speed\\s*up|sped\\s*up)\\b.*")) {
			return true;
		}
		String core = normalizeTitleCore(title);
		if (core.isEmpty()) return false;
		String[] curTokens = normalizeWords(title);
		synchronized (RECENT_LOCK) {
			for (String prev : RECENT_NORM_TITLES) {
				if (prev.equals(core)) return true;
				int minLen = Math.min(prev.length(), core.length());
				if (minLen >= 6 && (prev.contains(core) || core.contains(prev))) return true;
			}
			for (String[] prevTokens : RECENT_WORD_SETS) {
				// Same 2-word prefix (e.g. "merry christmas ...")
				if (curTokens.length >= 2 && prevTokens.length >= 2
						&& curTokens[0].equals(prevTokens[0]) && curTokens[1].equals(prevTokens[1])) {
					return true;
				}
				// Token overlap (Jaccard >= 0.50)
				if (curTokens.length > 0 && prevTokens.length > 0) {
					java.util.Set<String> s1 = new java.util.HashSet<>(java.util.Arrays.asList(curTokens));
					java.util.Set<String> s2 = new java.util.HashSet<>(java.util.Arrays.asList(prevTokens));
					int inter = 0;
					for (String w : s1) if (s2.contains(w)) inter++;
					int union = s1.size() + s2.size() - inter;
					if (union > 0 && ((float) inter / (float) union) >= 0.50f) {
						return true;
					}
				}
			}
		}
		return false;
	}

	private static final java.util.Deque<String[]> RECENT_WORD_SETS_UNUSED = null;

	private static String[] normalizeWords(String title) {
		if (title == null) return new String[0];
		String clean = title.toLowerCase(java.util.Locale.ROOT)
				.replaceAll("\\([^)]*\\)|\\[[^]]*]", " ")
				.replaceAll("[^a-z0-9\\s]", " ")
				.trim();
		if (clean.isEmpty()) return new String[0];
		return clean.split("\\s+");
	}

	public void playIndex(int index) {
		if (index < 0 || index >= results.size()) return;
		this.currentIndex = index;
		SearchResult item = results.get(index);
		this.currentPlayingItem = item;
		recordRecentTrack(item.id(), item.title());
		com.daffacandi.claritystream.client.music.core.MusicConfig.get().addPlayHistory(
				new com.daffacandi.claritystream.client.music.core.MusicConfig.SavedTrack(
						item.id(), item.providerId(), item.badgeCode(), item.badgeColor(),
						item.title(), item.artist(), item.url(), item.durationMs()));
		long seq = playSeq.incrementAndGet();
		this.lastError = null;
		this.errorExpiresAtMs = 0L;
		this.buffering = true;
		this.playing.set(true);
		this.currentDurationMs = item.durationMs();
		publishState(item, index, 0L, null);

		resolveExec.execute(() -> startStreamWithFallback(item, index, seq));
	}

	private void startStreamWithFallback(SearchResult item, int idx, long seq) {
		if (seq != playSeq.get()) return;

		// 1. Instant local disk cache HIT (< 0.5s, zero yt-dlp & zero network)
		java.nio.file.Path cachedFile = fetcher.getCachedAudioFile(item.id());
		if (cachedFile != null) {
			LOGGER.info("[OnlineNativeAudio] Cache HIT for {} -> {}", item.id(), cachedFile.getFileName());
			playWithNativeFfmpeg(item, idx, seq, cachedFile.toAbsolutePath().toString(), null, false);
			return;
		}

		MusicSourceProvider.TrackCandidate cand = candidateMap.get(item.id());

		MusicSourceProvider.ResolvedStream resolved = null;
		// 2. Always resolve YT directly first so audio matches the exact track & lyric timestamps (no SC/DZ swap drift!)
		if (seq == playSeq.get()) {
			try {
				if (cand != null) {
					resolved = fetcher.resolveStream(cand);
				}
			} catch (Exception e) {
				LOGGER.warn("[OnlineNativeAudio] Gagal resolve stream {}: {}", item.badgeCode(), e.getMessage());
			}
		}
		// 3. Only if direct resolve failed, try fast exact match bridge for YT
		if (resolved == null && "yt".equals(item.providerId()) && cand != null && seq == playSeq.get()) {
			resolved = fetcher.tryFastExactMatchForYt(cand);
		}

		if (seq != playSeq.get()) return;
		String streamUrl = resolved != null ? resolved.url() : (cand == null ? item.url() : null);
		Map<String, String> headers = resolved != null ? resolved.httpHeaders() : null;
		if (streamUrl == null || streamUrl.isBlank()) {
			tryFallbackOrFail(item, idx, seq, item.badgeCode() + " gagal mengambil stream");
			return;
		}

		// Save to disk cache in background so the next play is instant
		fetcher.cacheAudioAsync(item.id(), streamUrl, headers);
		// Pass allowFallback=true so a failed stream retries ANOTHER source for THIS SAME SONG before ever giving up
		playWithNativeFfmpeg(item, idx, seq, streamUrl, headers, true);
	}

	private void preCacheTopHit(long seq) {
		resolveExec.execute(() -> {
			if (seq != playSeq.get()) return;
			HitsEntry peek;
			synchronized (hitsPoolLock) {
				if (hitsPool.isEmpty()) {
					refillHitsPool(currentPlayingItem);
				}
				peek = hitsPool.peekFirst();
			}
			if (peek == null || seq != playSeq.get()) return;
			String uid = peek.track().badgeCode() + "_" + peek.track().id();
			if (fetcher.getCachedAudioFile(uid) != null) return;
			try {
				MusicSourceProvider.ResolvedStream rs = fetcher.resolveStream(peek.track());
				if (rs != null && rs.url() != null && !rs.url().isBlank() && seq == playSeq.get()) {
					fetcher.cacheAudioAsync(uid, rs.url(), rs.httpHeaders());
					LOGGER.info("[Queue:Hits] Pre-cached next hit: {}", peek.track().title());
				}
			} catch (Exception e) {
				LOGGER.debug("[Queue:Hits] Pre-cache skipped: {}", e.getMessage());
			}
		});
	}

	private void preCacheNextTrack(int nextIdx, long seq) {
		if (results.isEmpty() || nextIdx < 0) return;
		int wrapped = nextIdx % results.size();
		SearchResult nextItem = results.get(wrapped);
		if (fetcher.getCachedAudioFile(nextItem.id()) != null) return;
		MusicSourceProvider.TrackCandidate nextCand = candidateMap.get(nextItem.id());
		if (nextCand == null) return;
		resolveExec.execute(() -> {
			if (seq != playSeq.get()) return;
			try {
				MusicSourceProvider.ResolvedStream rs = null;
				if ("yt".equals(nextItem.providerId())) {
					// Never spawn competing yt-dlp.exe in background; only fast pure-HTTP exact match!
					rs = fetcher.tryFastExactMatchForYt(nextCand);
				} else if (!"dz".equals(nextItem.providerId()) && !"it".equals(nextItem.providerId()) && !"sp".equals(nextItem.providerId())) {
					rs = fetcher.resolveStream(nextCand);
				}
				if (rs != null && rs.url() != null && !rs.url().isBlank() && seq == playSeq.get()) {
					fetcher.cacheAudioAsync(nextItem.id(), rs.url(), rs.httpHeaders());
					LOGGER.info("[OnlineNativeAudio] Pre-cached next track: {}", nextItem.title());
				}
			} catch (Exception e) {
				LOGGER.debug("[OnlineNativeAudio] Pre-cache next skipped: {}", e.getMessage());
			}
		});
	}

	private void playWithNativeFfmpeg(SearchResult item, int idx, long seq, String uri,
									  @Nullable Map<String, String> headers, boolean allowFallback) {
		if (seq != playSeq.get()) return;
		audio.playAsync(uri, headers, new NativeFfmpegAudioService.Callbacks() {
			@Override
			public void onBuffering() {
				if (seq != playSeq.get()) return;
				buffering = true;
				publishState(item, idx, audio.currentTimeMs(), lastError);
			}

			@Override
			public void onPlaying(long durationMs) {
				if (seq != playSeq.get()) return;
				buffering = false;
				playing.set(true);
				if (durationMs > 0L) currentDurationMs = durationMs;
				consecutiveErrors.set(0);
				lastError = null;
				publishState(item, idx, audio.currentTimeMs(), null);
				preCacheTopHit(seq);
			}

			@Override
			public void onPaused() {
				if (seq != playSeq.get()) return;
				buffering = false;
				playing.set(false);
				publishState(item, idx, audio.currentTimeMs(), lastError);
			}

			@Override
			public void onEnded() {
				if (seq != playSeq.get()) return;
				buffering = false;
				next();
			}

			@Override
			public void onError(String reason) {
				if (seq != playSeq.get()) return;
				LOGGER.warn("[OnlineNativeAudio] {} gagal ({}): {}", item.badgeCode(), item.title(), reason);
				if (allowFallback) {
					resolveExec.execute(() -> tryFallbackOrFail(item, idx, seq, reason));
				} else {
					buffering = false;
					playing.set(false);
					setError(formatUserError(reason));
					publishState(item, idx, 0L, lastError);
				}
			}

			@Override
			public void onWave(byte[] pcmBytes, int byteCount) {
				if (seq == playSeq.get()) {
					pushWave(pcmBytes, byteCount);
				}
			}
		});
	}

	private void tryFallbackOrFail(SearchResult item, int idx, long seq, String reason) {
		if (seq != playSeq.get()) return;
		// 1. Always retry the SAME SONG via its primary resolver (e.g. YouTube yt-dlp) if fast match failed
		MusicSourceProvider.TrackCandidate selfCand = candidateMap.get(item.id());
		if (selfCand != null && "yt".equals(item.providerId())) {
			try {
				MusicSourceProvider.ResolvedStream ytStream = fetcher.resolveStream(selfCand);
				if (ytStream != null && ytStream.url() != null && !ytStream.url().isBlank()) {
					fetcher.cacheAudioAsync(item.id(), ytStream.url(), ytStream.httpHeaders());
					playWithNativeFfmpeg(item, idx, seq, ytStream.url(), ytStream.httpHeaders(), false);
					return;
				}
			} catch (Exception e) {
				LOGGER.warn("[OnlineNativeAudio] Primary YT fallback gagal untuk {}: {}", item.title(), e.getMessage());
			}
		}
		// 2. Try alternative YT candidate for the SAME song (e.g. - Topic vs [OFFICIAL], max 1 retry)
		if ("yt".equals(item.providerId())) {
			SearchResult altYt = findAlternativeYtCandidate(item);
			if (altYt != null) {
				MusicSourceProvider.TrackCandidate altYtCand = candidateMap.get(altYt.id());
				if (altYtCand != null) {
					try {
						MusicSourceProvider.ResolvedStream altStream = fetcher.resolveStream(altYtCand);
						if (altStream != null && altStream.url() != null && !altStream.url().isBlank()) {
							LOGGER.info("[OnlineNativeAudio] Fallback YT kandidat alternatif: {}", altYt.title());
							playWithNativeFfmpeg(item, idx, seq, altStream.url(), altStream.httpHeaders(), false);
							return;
						}
					} catch (Exception e) {
						LOGGER.warn("[OnlineNativeAudio] Alternatif YT gagal untuk {}: {}", altYt.title(), e.getMessage());
					}
				}
			}
		}
		// 3. Try an alternative provider candidate for the SAME song (matching title/artist)
		SearchResult alt = findAlternativeCandidate(item);
		if (alt != null) {
			MusicSourceProvider.TrackCandidate altCand = candidateMap.get(alt.id());
			if (altCand != null) {
				try {
					MusicSourceProvider.ResolvedStream altStream = fetcher.resolveStream(altCand);
					if (altStream != null && altStream.url() != null && !altStream.url().isBlank()) {
						setError("Dialihkan ke " + alt.badgeCode());
						playWithNativeFfmpeg(item, idx, seq, altStream.url(), altStream.httpHeaders(), false);
						return;
					}
				} catch (Exception e) {
					LOGGER.warn("[OnlineNativeAudio] Alternatif {} gagal: {}", alt.badgeCode(), e.getMessage());
				}
			}
		}
		// 4. Do NOT jump to a different song — keep the user's selected song and show a clear error
		buffering = false;
		playing.set(false);
		setError(formatUserError(reason));
		publishState(item, idx, 0L, lastError);
	}

	private static String formatUserError(@Nullable String reason) {
		if (reason == null || reason.isBlank()) return "Sumber stream bermasalah";
		String low = reason.toLowerCase(Locale.ROOT);
		if (low.contains("403") || low.contains("forbidden")) return "Server menolak akses (403)";
		if (low.contains("429") || low.contains("rate")) return "Terlalu banyak permintaan (429)";
		if (low.contains("timeout") || low.contains("timed out")) return "Koneksi stream timeout";
		if (low.contains("codec") || low.contains("format") || low.contains("didukung")) return "Format audio tidak didukung";
		if (low.contains("tidak tersedia")) return "Stream audio tidak tersedia";
		return "Gagal memutar (" + (reason.length() > 42 ? reason.substring(0, 42) + "..." : reason) + ")";
	}

	@Nullable
	private SearchResult findAlternativeYtCandidate(SearchResult failed) {
		String core = normalizeTitleCore(failed.title());
		if (core.isEmpty()) return null;
		for (SearchResult r : results) {
			if (!"yt".equals(r.providerId()) || r.id().equals(failed.id())) continue;
			String rCore = normalizeTitleCore(r.title());
			if (!rCore.isEmpty() && (rCore.equals(core) || rCore.contains(core) || core.contains(rCore))) {
				return r;
			}
		}
		return null;
	}

	private static final java.util.Map<String, Long> PROVIDER_COOLDOWN_UNTIL = new java.util.concurrent.ConcurrentHashMap<>();

	@Nullable
	private SearchResult findAlternativeCandidate(SearchResult failed) {
		PROVIDER_COOLDOWN_UNTIL.put(failed.providerId(), System.currentTimeMillis() + 60_000L);
		long now = System.currentTimeMillis();
		String norm = failed.title().toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9\\s]", "").trim();
		String firstWord = norm.split("\\s+")[0];
		for (SearchResult r : results) {
			if ("bl".equals(r.providerId())) continue;
			long coolUntil = PROVIDER_COOLDOWN_UNTIL.getOrDefault(r.providerId(), 0L);
			if (coolUntil > now) continue;
			if (!r.providerId().equals(failed.providerId()) && !r.id().equals(failed.id())) {
				String rt = r.title().toLowerCase(Locale.ROOT);
				if (!firstWord.isEmpty() && rt.contains(firstWord)) {
					return r;
				}
			}
		}
		return null;
	}

	private void tickState() {
		SearchResult item = this.currentPlayingItem;
		if (item == null) return;
		if (lastError != null && errorExpiresAtMs > 0L && System.currentTimeMillis() > errorExpiresAtMs) {
			lastError = null;
			errorExpiresAtMs = 0L;
		}
		if (!playing.get() && !buffering) return;
		long pos = audio.currentTimeMs();
		long dur = audio.durationMs();
		if (dur > 0L) currentDurationMs = dur;
		publishState(item, currentIndex, pos, lastError);
	}

	private void pushWave(byte[] bytes, int byteCount) {
		int sampleCount = byteCount / 2;
		int bands = waveScratch.length;
		int stride = Math.max(1, sampleCount / bands);
		for (int b = 0; b < bands; b++) {
			int start = b * stride;
			int end = Math.min(sampleCount, start + stride);
			double sum = 0.0;
			int n = 0;
			for (int i = start; i < end; i += 2) {
				int lo = bytes[i * 2] & 0xFF;
				int hi = bytes[i * 2 + 1];
				short sample = (short) ((hi << 8) | lo);
				float s = sample / 32768.0f;
				sum += s * s;
				n++;
			}
			float rms = n > 0 ? (float) Math.sqrt(sum / n) : 0.0f;
			float level = Math.min(1.0f, rms * 4.5f);
			float prev = waveScratch[b];
			waveScratch[b] = level > prev ? (prev + (level - prev) * 0.65f) : (prev + (level - prev) * 0.22f);
		}
		MusicManager.get().updateWaveLevels(waveScratch);
	}

	public void stopPlayback() {
		pausePlayback();
	}

	public void pausePlayback() {
		playSeq.incrementAndGet();
		playing.set(false);
		buffering = false;
		lastError = null;
		errorExpiresAtMs = 0L;
		audio.stop();
	}

	@Override
	public void togglePlayPause() {
		if (currentIndex < 0 && !results.isEmpty()) {
			playIndex(0);
			return;
		}
		boolean nextPlay = !playing.get();
		playing.set(nextPlay);
		audio.setPaused(!nextPlay);
		if (currentPlayingItem != null) {
			publishState(currentPlayingItem, currentIndex, audio.currentTimeMs(), lastError);
		}
	}

	private static final String[] RADIO_MIX_QUERIES = {
			"global top hits", "pop hits mix", "r&b chill vibes", "hip hop trending",
			"indie pop playlist", "electronic dance hits", "viral hits 2025", "indonesian pop hits",
			"throwback classics", "acoustic chill mix"
	};
	private int radioCursor = 0;

	private static final java.util.Set<String> STOP_WORDS = java.util.Set.of(
			"the", "and", "for", "you", "with", "from", "that", "this", "are", "was",
			"dan", "yang", "dari", "untuk", "ini", "itu", "ada", "feat", "ft", "vs",
			"official", "audio", "video", "music", "song", "songs", "version", "edit"
	);

	private static boolean sharesTitleToken(String candidateTitle, @Nullable String activeTitle) {
		if (candidateTitle == null || activeTitle == null || activeTitle.isBlank()) return false;
		java.util.Set<String> activeTokens = new java.util.HashSet<>();
		for (String w : normalizeWords(activeTitle)) {
			if (w.length() >= 3 && !STOP_WORDS.contains(w)) activeTokens.add(w);
		}
		if (activeTokens.isEmpty()) return false;
		for (String w : normalizeWords(candidateTitle)) {
			if (w.length() >= 3 && !STOP_WORDS.contains(w) && activeTokens.contains(w)) {
				return true;
			}
		}
		return false;
	}

	private static boolean isHardRejected(@Nullable String id, String title, @Nullable String artist, long durMs, @Nullable SearchResult active) {
		if (title == null || title.isBlank()) return true;
		var blocked = com.daffacandi.claritystream.client.music.core.MusicConfig.get().blockedTrackIds;
		if (id != null && blocked != null && blocked.contains(id)) return true;
		// Strict 60s - 420s (1 - 7 minutes) duration rule
		if (durMs > 0L && (durMs < 60_000L || durMs > 420_000L)) return true;
		String raw = (title + " " + (artist == null ? "" : artist)).toLowerCase(Locale.ROOT);
		if (raw.matches(".*\\b(dj|remix|koplo|jedag\\s*jedug|tiktok|lyrics?|lirik|indolirik|karaoke|cover|slowed|reverb|nightcore|speed\\s*up|sped\\s*up|8d|bass\\s*boosted|live|mashup|full\\s*album|vlog|reaction|podcast|mukbang|cobain|no\\s*cut|poem|puisi|review|tutorial|belajar|hewan|episode|playlist|compilation|1\\s*hour|2\\s*hour|gameplay|shorts?)\\b.*")) {
			return true;
		}
		if (active != null && sharesTitleToken(title, active.title())) {
			return true;
		}
		// Compare against FULL 30-track session playedHistory (ID + normalized title + core tokens)
		return isInPlayedHistory(id, title, artist);
	}

	private static boolean isValidMusicRadioCandidate(MusicSourceProvider.TrackCandidate c) {
		return isValidMusicRadioCandidate(c, null);
	}

	private static boolean isValidMusicRadioCandidate(MusicSourceProvider.TrackCandidate c, @Nullable SearchResult active) {
		if (c == null || "bl".equals(c.providerId())) return false;
		String uid = c.badgeCode() + "_" + c.id();
		return !isHardRejected(uid, c.title(), c.artist(), c.durationMs(), active);
	}

	private static final String[] CHART_GLOBAL_QUERIES = {
			"billboard hot 100 official audio", "global top hits official audio", "top english pop songs official audio"
	};
	private static final String[] CHART_ID_QUERIES = {
			"lagu indonesia populer hits official audio", "top hits indonesia official audio", "lagu viral indonesia official audio"
	};
	private static final String[] TRENDING_GENRE_QUERIES = {
			"r&b hits official audio", "hip hop trending official audio", "indie pop hits official audio",
			"electronic dance hits official audio", "throwback classics official audio", "acoustic chill hits official audio"
	};
	private record HitsEntry(String source, MusicSourceProvider.TrackCandidate track) {}
	private final java.util.Deque<HitsEntry> hitsPool = new java.util.ArrayDeque<>();
	private final Object hitsPoolLock = new Object();
	private final java.util.Random hitsRng = new java.util.Random(System.nanoTime());

	private void fisherYatesShuffle(List<HitsEntry> list) {
		for (int i = list.size() - 1; i > 0; i--) {
			int j = hitsRng.nextInt(i + 1);
			HitsEntry tmp = list.get(i);
			list.set(i, list.get(j));
			list.set(j, tmp);
		}
	}

	private HitsEntry pollNextHit(@Nullable SearchResult current) {
		synchronized (hitsPoolLock) {
			while (!hitsPool.isEmpty()) {
				HitsEntry e = hitsPool.removeFirst();
				if (isValidMusicRadioCandidate(e.track(), current)) {
					return e;
				}
			}
		}
		return null;
	}

	private int refillHitsPool(@Nullable SearchResult current) {
		int bucket = (radioCursor++) % 3;
		String source;
		String query;
		if (bucket == 0) {
			source = "CHART_GLOBAL";
			query = CHART_GLOBAL_QUERIES[hitsRng.nextInt(CHART_GLOBAL_QUERIES.length)];
		} else if (bucket == 1) {
			source = "CHART_ID";
			query = CHART_ID_QUERIES[hitsRng.nextInt(CHART_ID_QUERIES.length)];
		} else {
			source = "TRENDING";
			query = TRENDING_GENRE_QUERIES[hitsRng.nextInt(TRENDING_GENRE_QUERIES.length)];
		}
		List<MusicSourceProvider.TrackCandidate> fetched = new ArrayList<>();
		try {
			List<MusicSourceProvider.TrackCandidate> yt = fetcher.searchSingle("yt", query);
			if (yt != null) fetched.addAll(yt);
		} catch (Exception ignored) {}
		try {
			List<MusicSourceProvider.TrackCandidate> sc = fetcher.searchSingle("sc", query);
			if (sc != null) fetched.addAll(sc);
		} catch (Exception ignored) {}
		try {
			List<MusicSourceProvider.TrackCandidate> js = fetcher.searchSingle("js", query);
			if (js != null) fetched.addAll(js);
		} catch (Exception ignored) {}

		List<HitsEntry> fresh = new ArrayList<>();
		for (MusicSourceProvider.TrackCandidate c : fetched) {
			if (isValidMusicRadioCandidate(c, current)) {
				fresh.add(new HitsEntry(source, c));
			}
		}
		fisherYatesShuffle(fresh);
		synchronized (hitsPoolLock) {
			hitsPool.addAll(fresh);
			return hitsPool.size();
		}
	}

	private void fetchAndPlayDiverseRadio(@Nullable SearchResult current) {
		long seq = playSeq.incrementAndGet();
		// 100% decoupled from History, Search, and Recently Played!
		HitsEntry instant = pollNextHit(current);
		if (instant != null) {
			playHitEntry(instant);
			int remain;
			synchronized (hitsPoolLock) { remain = hitsPool.size(); }
			if (remain < 4) {
				resolveExec.execute(() -> refillHitsPool(current));
			}
			return;
		}
		buffering = true;
		resolveExec.execute(() -> {
			if (seq != playSeq.get()) return;
			try {
				int poolSize = refillHitsPool(current);
				if (poolSize == 0 && seq == playSeq.get()) {
					// Try one more different chart bucket before reporting empty
					poolSize = refillHitsPool(current);
				}
				if (seq != playSeq.get()) return;
				HitsEntry pick = pollNextHit(current);
				if (pick == null) {
					buffering = false;
					LOGGER.info("[Queue:Hits] source=EMPTY poolSize=0 historySize={} next=NONE", playedHistorySize());
					setError("Chart hits sementara kosong, coba lagi");
					return;
				}
				playHitEntry(pick);
			} catch (Exception e) {
				LOGGER.warn("[Queue:Hits] Random Hits Engine gagal: {}", e.getMessage());
				buffering = false;
			}
		});
	}

	private void playHitEntry(HitsEntry entry) {
		MusicSourceProvider.TrackCandidate pick = entry.track();
		String uid = pick.badgeCode() + "_" + pick.id();
		candidateMap.put(uid, pick);
		if (pick.artworkUrl() != null && !pick.artworkUrl().isBlank()) {
			artworkUrls.put(uid, pick.artworkUrl());
			thumbnails.getOrRequest(uid, pick.artworkUrl());
		}
		SearchResult sr = new SearchResult(uid, pick.providerId(), pick.badgeCode(), pick.badgeColor(),
				pick.title(), pick.artist(), pick.pageOrStreamUrl(), pick.durationMs());
		int poolSize;
		synchronized (hitsPoolLock) { poolSize = hitsPool.size(); }
		LOGGER.info("[Queue:Hits] source={} poolSize={} historySize={} next=\"{} - {}\"",
				entry.source(), poolSize, playedHistorySize(), sr.title(), sr.artist());
		playDirectResult(sr);
	}

	private final com.daffacandi.claritystream.client.music.core.ShuffleDeck shuffleDeck = new com.daffacandi.claritystream.client.music.core.ShuffleDeck();

	@Override
	public void next() {
		var cfg = com.daffacandi.claritystream.client.music.core.MusicConfig.get();
		SearchResult cur = this.currentPlayingItem;
		if (cur != null) {
			long posMs = com.daffacandi.claritystream.client.music.core.MusicManager.get().currentState().positionMs();
			if (posMs > 0L && posMs < 20_000L) {
				cfg.recordTrackSkip(cur.id());
			}
		}
		if (cfg.repeatMode == com.daffacandi.claritystream.client.music.core.MusicConfig.RepeatMode.ONE && cur != null) {
			playDirectResult(cur);
			return;
		}
		if (!queue.isEmpty()) {
			SearchResult nextQueued = queue.remove(0);
			LOGGER.info("[Queue] source=USER_QUEUE rejected=0 next=\"{} - {}\"", nextQueued.title(), nextQueued.artist());
			playDirectResult(nextQueued);
			return;
		}
		// ABSOLUTE RULE: NEVER cycle through searchResults — always advance via LIBRARY or ARTIST_RADIO!
		fetchAndPlayDiverseRadio(cur);
	}

	@Override
	public void previous() {
		if (!results.isEmpty()) {
			int prev = (currentIndex - 1 + results.size()) % results.size();
			playIndex(prev);
		}
	}

	@Override
	public void seekTo(long positionMs) {
		audio.seekTo(positionMs);
	}

	@Override
	public void selectTrack(int index) {
		playIndex(index);
	}

	@Override
	public void setVolume(float volume) {
		this.volume = Math.max(0.0f, Math.min(1.0f, volume));
		audio.setVolume(this.volume);
	}

	@Override
	public void reloadLibrary() {
		loadTrending();
	}

	@Override
	public void close() {
		pausePlayback();
		audio.close();
		resolveExec.shutdownNow();
		ticker.shutdownNow();
		fetcher.close();
		thumbnails.close();
	}

	private void setError(String msg) {
		this.lastError = msg;
		this.errorExpiresAtMs = System.currentTimeMillis() + 6000L;
	}

	private static String trimErr(String s) {
		return s.length() > 38 ? s.substring(0, 35) + "..." : s;
	}

	private void publishState(SearchResult item, int idx, long posMs, @Nullable String err) {
		Identifier artTex = thumbnails.getOrRequest(item.id(), artworkUrls.get(item.id()));
		listener.accept(new TrackState(
				"yt:" + item.id(),
				item.title(),
				item.artist(),
				posMs,
				currentDurationMs > 0L ? currentDurationMs : item.durationMs(),
				playing.get(),
				volume,
				idx,
				results.size(),
				artTex,
				summaryCache,
				err
		));
	}
}
