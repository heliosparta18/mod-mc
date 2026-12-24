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
 * Multi-provider online music engine powered by WATERMeDIA 3.0 (MRL + MediaPlayer + OpenAL)
 * with progressive search (YT/JS/SC/AU/BL), responsive instant playback, and smart auto-fallback.
 */
public final class OnlineMusicProvider implements MusicProvider {
	private static final Logger LOGGER = LoggerFactory.getLogger("ClarityWaterAudio");

	private final WaterMediaPlayerService wm = new WaterMediaPlayerService();
	private final ThumbnailCache thumbnails = new ThumbnailCache();
	private final OnlineSourceFetcher fetcher = new OnlineSourceFetcher();
	private final Map<String, String> artworkUrls = new ConcurrentHashMap<>();
	private final Map<String, MusicSourceProvider.TrackCandidate> candidateMap = new ConcurrentHashMap<>();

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
		fetcher.searchProgressive(query.trim(), sid, list -> applyCandidates(list, onPartialResults), onAllDone);
	}

	private void applyCandidates(List<MusicSourceProvider.TrackCandidate> list, Consumer<List<SearchResult>> onResults) {
		List<SearchResult> parsed = new ArrayList<>(list.size());
		List<TrackState.TrackSummary> summaries = new ArrayList<>(list.size());
		for (MusicSourceProvider.TrackCandidate c : list) {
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
		fetcher.preResolveTop(list);
	}

	public void playIndex(int index) {
		if (index < 0 || index >= results.size()) return;
		this.currentIndex = index;
		SearchResult item = results.get(index);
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
		MusicSourceProvider.TrackCandidate cand = candidateMap.get(item.id());

		// For YouTube, WATERMeDIA 3.0 can resolve watch URL directly via MRL, or use pre-resolved stream URL.
		String initialUri = null;
		try {
			if ("yt".equals(item.providerId()) && cand != null && cand.pageOrStreamUrl() != null) {
				MusicSourceProvider.ResolvedStream cached = null;
				try {
					cached = fetcher.resolveStream(cand);
				} catch (Exception ignored) {
				}
				initialUri = (cached != null && cached.url() != null && !cached.url().isBlank())
						? cached.url()
						: cand.pageOrStreamUrl();
			} else if (cand != null) {
				MusicSourceProvider.ResolvedStream resolved = fetcher.resolveStream(cand);
				if (resolved != null && resolved.url() != null && !resolved.url().isBlank()) {
					initialUri = resolved.url();
				}
			} else if (item.url() != null && !item.url().isBlank()) {
				initialUri = item.url();
			}
		} catch (Exception e) {
			LOGGER.warn("[OnlineWaterMedia] Gagal resolve stream {}: {}", item.badgeCode(), e.getMessage());
		}

		if (seq != playSeq.get()) return;
		if (initialUri == null || initialUri.isBlank()) {
			tryFallbackOrFail(item, idx, seq, item.badgeCode() + " tidak mengembalikan stream");
			return;
		}

		playWithWaterMedia(item, idx, seq, initialUri, true);
	}

	private void playWithWaterMedia(SearchResult item, int idx, long seq, String uri, boolean allowFallback) {
		if (seq != playSeq.get()) return;
		wm.playUriAsync(uri, new WaterMediaPlayerService.Callbacks() {
			@Override
			public void onBuffering() {
				if (seq != playSeq.get()) return;
				buffering = true;
				publishState(item, idx, wm.currentTimeMs(), lastError);
			}

			@Override
			public void onPlaying(long durationMs) {
				if (seq != playSeq.get()) return;
				buffering = false;
				playing.set(true);
				if (durationMs > 0L) currentDurationMs = durationMs;
				lastError = null;
				publishState(item, idx, wm.currentTimeMs(), null);
			}

			@Override
			public void onPaused() {
				if (seq != playSeq.get()) return;
				buffering = false;
				playing.set(false);
				publishState(item, idx, wm.currentTimeMs(), lastError);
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
				LOGGER.warn("[OnlineWaterMedia] {} gagal ({}): {}", item.badgeCode(), item.title(), reason);
				if (allowFallback) {
					resolveExec.execute(() -> tryFallbackOrFail(item, idx, seq, reason));
				} else {
					buffering = false;
					playing.set(false);
					setError(trimErr(item.badgeCode() + ": " + reason));
					publishState(item, idx, 0L, lastError);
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
						playWithWaterMedia(item, idx, seq, altStream.url(), false);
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
		long pos = wm.currentTimeMs();
		long dur = wm.durationMs();
		if (dur > 0L) currentDurationMs = dur;
		if (playing.get() && !buffering) {
			updateWaveLevels(pos);
		}
		publishState(item, currentIndex, pos, lastError);
	}

	private void updateWaveLevels(long posMs) {
		double t = posMs / 170.0;
		for (int i = 0; i < waveScratch.length; i++) {
			float v = (float) (0.35 + 0.50 * Math.abs(Math.sin(t + i * 0.6)));
			waveScratch[i] = Math.min(1.0f, v);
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
		wm.stop();
	}

	@Override
	public void togglePlayPause() {
		if (currentIndex < 0 && !results.isEmpty()) {
			playIndex(0);
			return;
		}
		boolean nextPlay = !playing.get();
		playing.set(nextPlay);
		wm.setPaused(!nextPlay);
		if (currentIndex >= 0 && currentIndex < results.size()) {
			publishState(results.get(currentIndex), currentIndex, wm.currentTimeMs(), lastError);
		}
	}

	@Override
	public void next() {
		if (!results.isEmpty()) {
			int next = (currentIndex + 1) % results.size();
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
		wm.seekTo(positionMs);
	}

	@Override
	public void selectTrack(int index) {
		playIndex(index);
	}

	@Override
	public void setVolume(float volume) {
		this.volume = Math.max(0.0f, Math.min(1.0f, volume));
		wm.setVolume(this.volume);
	}

	@Override
	public void reloadLibrary() {
		loadTrending();
	}

	@Override
	public void close() {
		pausePlayback();
		wm.close();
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
