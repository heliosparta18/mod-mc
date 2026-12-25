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
	private volatile long currentDurationMs = 0L;
	private volatile boolean buffering = false;
	private volatile long errorExpiresAtMs = 0L;
	@Nullable
	private volatile String lastError;

	public record SearchResult(String id, String providerId, String badgeCode, int badgeColor,
							   String title, String artist, String url, long durationMs) {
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
		int idx = results.indexOf(item);
		if (idx >= 0) {
			playIndex(idx);
			return;
		}
		this.currentIndex = -1;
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

	private static String dedupKey(String title, String artist) {
		String t = (title == null ? "" : title)
				.toLowerCase(java.util.Locale.ROOT)
				.replaceAll("\\([^)]*\\)|\\[[^]]*]", "")
				.replaceAll("[^a-z0-9]", "");
		String a = (artist == null ? "" : artist)
				.toLowerCase(java.util.Locale.ROOT)
				.replaceAll("[^a-z0-9]", "");
		if (t.isEmpty()) return "";
		return t + "|" + (a.length() > 14 ? a.substring(0, 14) : a);
	}

	public void playIndex(int index) {
		if (index < 0 || index >= results.size()) return;
		this.currentIndex = index;
		SearchResult item = results.get(index);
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
		// 2. Fast pure-HTTP exact match (JS/SC) for YT clicks -> starts in ~1-2s without spawning yt-dlp.exe
		if ("yt".equals(item.providerId()) && cand != null) {
			resolved = fetcher.tryFastExactMatchForYt(cand);
		}
		// 3. Standard resolver (yt-dlp / provider HTTP) if no fast exact match
		if (resolved == null && seq == playSeq.get()) {
			try {
				if (cand != null) {
					resolved = fetcher.resolveStream(cand);
				}
			} catch (Exception e) {
				LOGGER.warn("[OnlineNativeAudio] Gagal resolve stream {}: {}", item.badgeCode(), e.getMessage());
			}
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
		playWithNativeFfmpeg(item, idx, seq, streamUrl, headers, false);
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
				lastError = null;
				publishState(item, idx, audio.currentTimeMs(), null);
				preCacheNextTrack(idx + 1, seq);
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
					setError(trimErr(item.badgeCode() + ": " + reason));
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
		SearchResult alt = findAlternativeCandidate(item);
		if (alt != null) {
			MusicSourceProvider.TrackCandidate altCand = candidateMap.get(alt.id());
			if (altCand != null) {
				try {
					MusicSourceProvider.ResolvedStream altStream = fetcher.resolveStream(altCand);
					if (altStream != null && altStream.url() != null && !altStream.url().isBlank()) {
						setError("Dialihkan ke " + alt.badgeCode() + ": " + trimErr(reason));
						playWithNativeFfmpeg(item, idx, seq, altStream.url(), altStream.httpHeaders(), false);
						return;
					}
				} catch (Exception ignored) {
				}
			}
		}
		buffering = false;
		playing.set(false);
		setError(trimErr(item.badgeCode() + ": " + reason));
		publishState(item, idx, 0L, lastError);
	}

	@Nullable
	private SearchResult findAlternativeCandidate(SearchResult failed) {
		String norm = failed.title().toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9\\s]", "").trim();
		String firstWord = norm.split("\\s+")[0];
		for (SearchResult r : results) {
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
		if (currentIndex < 0 || currentIndex >= results.size()) return;
		if (lastError != null && errorExpiresAtMs > 0L && System.currentTimeMillis() > errorExpiresAtMs) {
			lastError = null;
			errorExpiresAtMs = 0L;
		}
		if (!playing.get() && !buffering) return;
		SearchResult item = results.get(currentIndex);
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
		if (currentIndex >= 0 && currentIndex < results.size()) {
			publishState(results.get(currentIndex), currentIndex, audio.currentTimeMs(), lastError);
		}
	}

	@Override
	public void next() {
		var cfg = com.daffacandi.claritystream.client.music.core.MusicConfig.get();
		if (cfg.repeatMode == com.daffacandi.claritystream.client.music.core.MusicConfig.RepeatMode.ONE
				&& currentIndex >= 0 && currentIndex < results.size()) {
			playIndex(currentIndex);
			return;
		}
		if (!queue.isEmpty()) {
			SearchResult nextQueued = queue.remove(0);
			playDirectResult(nextQueued);
			return;
		}
		if (!results.isEmpty()) {
			if (cfg.shuffleEnabled && results.size() > 1) {
				int pick = java.util.concurrent.ThreadLocalRandom.current().nextInt(results.size());
				if (pick == currentIndex) pick = (pick + 1) % results.size();
				playIndex(pick);
				return;
			}
			int next = currentIndex + 1;
			if (next >= results.size()) {
				if (cfg.repeatMode == com.daffacandi.claritystream.client.music.core.MusicConfig.RepeatMode.ALL) {
					next = 0;
				} else {
					return;
				}
			}
			playIndex(next);
		}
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
