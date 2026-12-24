package com.daffacandi.musicsociabuzz.client.music.audio;

import com.daffacandi.musicsociabuzz.client.music.core.MusicManager;
import com.daffacandi.musicsociabuzz.client.music.core.TrackState;
import net.minecraft.resources.Identifier;
import org.jetbrains.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.sound.sampled.AudioFormat;
import javax.sound.sampled.AudioSystem;
import javax.sound.sampled.FloatControl;
import javax.sound.sampled.SourceDataLine;
import java.io.BufferedInputStream;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;
import java.util.stream.Stream;

/**
 * Multi-provider online music engine with progressive search,
 * strict FFmpeg CRLF headers, 4.5s playback watchdog, and smart auto-fallback.
 */
public final class OnlineMusicProvider implements MusicProvider {
	private static final Logger LOGGER = LoggerFactory.getLogger("ClarityAudio");
	private static final int CHUNK_BYTES = 8192;

	private final ExecutorService streamExecutor = Executors.newSingleThreadExecutor(r -> {
		Thread t = new Thread(r, "Clarity-Online-Stream");
		t.setDaemon(true);
		t.setPriority(Thread.MAX_PRIORITY - 1);
		return t;
	});
	private final ScheduledExecutorService watchdogExecutor = Executors.newSingleThreadScheduledExecutor(r -> {
		Thread t = new Thread(r, "Clarity-Online-Watchdog");
		t.setDaemon(true);
		return t;
	});

	private final AtomicBoolean active = new AtomicBoolean(false);
	private final AtomicBoolean playing = new AtomicBoolean(false);
	private final AtomicBoolean stopTrack = new AtomicBoolean(false);
	private final AtomicLong playbackGen = new AtomicLong(0L);
	private final float[] waveScratch = new float[12];
	private final ThumbnailCache thumbnails = new ThumbnailCache();
	private final OnlineSourceFetcher fetcher = new OnlineSourceFetcher();
	private final Map<String, String> artworkUrls = new ConcurrentHashMap<>();
	private final Map<String, MusicSourceProvider.TrackCandidate> candidateMap = new ConcurrentHashMap<>();
	private final AudioDspProcessor dsp = new AudioDspProcessor();

	private volatile float volume = 0.75f;
	private volatile Consumer<TrackState> listener = state -> {};
	private volatile List<SearchResult> results = List.of();
	private volatile List<TrackState.TrackSummary> summaryCache = List.of();
	private volatile int currentIndex = -1;
	private volatile boolean buffering = false;
	private volatile long errorExpiresAtMs = 0L;
	@Nullable
	private volatile String lastError;
	@Nullable
	private volatile Process activeFfmpeg;
	@Nullable
	private volatile SourceDataLine activeLine;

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
		if (index < 0 || index >= results.size()) {
			return;
		}
		currentIndex = index;
		long gen = playbackGen.incrementAndGet();
		stopCurrentStream();
		buffering = true;
		playing.set(true);
		SearchResult item = results.get(index);
		publishState(item, index, 0L, null);
		streamExecutor.submit(() -> streamTrack(item, index, gen, 0L));
	}

	public void stopPlayback() {
		playbackGen.incrementAndGet();
		buffering = false;
		playing.set(false);
		stopCurrentStream();
	}

	@Override
	public void togglePlayPause() {
		playing.set(!playing.get());
	}

	@Override
	public void next() {
		if (!results.isEmpty()) {
			playIndex((currentIndex + 1) % results.size());
		}
	}

	@Override
	public void previous() {
		if (!results.isEmpty()) {
			playIndex((currentIndex - 1 + results.size()) % results.size());
		}
	}

	@Override
	public void seekTo(long positionMs) {
		if (currentIndex < 0 || currentIndex >= results.size()) {
			return;
		}
		long clampedMs = Math.max(0L, positionMs);
		long gen = playbackGen.incrementAndGet();
		stopCurrentStream();
		playing.set(true);
		SearchResult item = results.get(currentIndex);
		publishState(item, currentIndex, clampedMs, null);
		streamExecutor.submit(() -> streamTrack(item, currentIndex, gen, clampedMs));
	}

	@Override
	public void selectTrack(int index) {
		playIndex(index);
	}

	@Override
	public void setVolume(float volume) {
		this.volume = Math.max(0.0f, Math.min(1.0f, volume));
	}

	@Override
	public void reloadLibrary() {
		loadTrending();
	}

	@Override
	public void close() {
		active.set(false);
		playing.set(false);
		stopCurrentStream();
		fetcher.close();
		artworkUrls.clear();
		candidateMap.clear();
		watchdogExecutor.shutdownNow();
		streamExecutor.shutdownNow();
		thumbnails.close();
	}

	private void stopCurrentStream() {
		stopTrack.set(true);
		SourceDataLine l = activeLine;
		if (l != null) {
			try {
				l.stop();
				l.flush();
				l.close();
			} catch (Throwable ignored) {
			}
			activeLine = null;
		}
		Process p = activeFfmpeg;
		if (p != null) {
			p.destroyForcibly();
			activeFfmpeg = null;
		}
	}

	private void streamTrack(SearchResult item, int idx, long gen, long startOffsetMs) {
		if (gen != playbackGen.get() || !active.get()) {
			return;
		}
		stopTrack.set(false);
		String ffmpeg = findFfmpeg();
		if (ffmpeg == null) {
			buffering = false;
			setError("ffmpeg tidak ditemukan");
			publishState(item, idx, 0L, lastError);
			return;
		}

		MusicSourceProvider.TrackCandidate primary = candidateMap.get(item.id());
		if (primary == null) {
			if (tryPlayResolved(item, idx, gen, startOffsetMs, ffmpeg,
					new MusicSourceProvider.ResolvedStream(item.url(), Map.of(), true), item.badgeCode())) {
				return;
			}
			buffering = false;
			setError("Stream gagal dimuat");
			publishState(item, idx, 0L, lastError);
			return;
		}

		String primaryFailReason = "Unknown";
		try {
			MusicSourceProvider.ResolvedStream resolved = fetcher.resolveStream(primary);
			if (resolved != null && tryPlayResolved(item, idx, gen, startOffsetMs, ffmpeg, resolved, primary.badgeCode())) {
				return;
			}
			primaryFailReason = "Stream empty/timeout";
		} catch (Exception e) {
			primaryFailReason = e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName();
		}
		LOGGER.error("[ClarityAudio][FAIL] Provider={}, Track='{}', Reason={}", primary.badgeCode(), item.title(), primaryFailReason);

		if (stopTrack.get() || gen != playbackGen.get() || !active.get()) {
			return;
		}

		// Smart Auto-Fallback: 1) check already-loaded results in memory, 2) quick-lookup healthy providers
		String[] fallbackOrder = { "js", "sc", "au", "bl" };
		String normTitle = item.title().toLowerCase(Locale.ROOT).trim();
		for (String altId : fallbackOrder) {
			if (altId.equals(primary.providerId()) || stopTrack.get() || gen != playbackGen.get() || !active.get()) {
				continue;
			}
			MusicSourceProvider.TrackCandidate memMatch = null;
			for (MusicSourceProvider.TrackCandidate cand : candidateMap.values()) {
				if (altId.equals(cand.providerId()) && cand.title().toLowerCase(Locale.ROOT).contains(normTitle)) {
					memMatch = cand;
					break;
				}
			}
			try {
				if (memMatch == null) {
					List<MusicSourceProvider.TrackCandidate> found = fetcher.searchSingle(altId, (item.title() + " " + item.artist()).trim());
					if (!found.isEmpty()) memMatch = found.get(0);
				}
				if (memMatch != null) {
					setError(primary.badgeCode() + " gagal -> Beralih ke [" + memMatch.badgeCode() + "]");
					publishState(item, idx, 0L, lastError);
					MusicSourceProvider.ResolvedStream altStream = fetcher.resolveStream(memMatch);
					if (altStream != null && tryPlayResolved(item, idx, gen, startOffsetMs, ffmpeg, altStream, memMatch.badgeCode())) {
						return;
					}
				}
			} catch (Exception ex) {
				LOGGER.error("[ClarityAudio][FAIL] Fallback Provider={}, Reason={}", altId.toUpperCase(Locale.ROOT), ex.getMessage());
			}
		}

		if (!stopTrack.get() && gen == playbackGen.get()) {
			buffering = false;
			setError("Gagal memuat (" + primary.badgeCode() + ": " + trimErr(primaryFailReason) + ")");
			publishState(item, idx, 0L, lastError);
		}
	}

	private boolean tryPlayResolved(SearchResult item, int idx, long gen, long startOffsetMs,
									String ffmpeg, MusicSourceProvider.ResolvedStream audio, String badge) {
		SourceDataLine line = null;
		Process ff = null;
		ScheduledFuture<?> watchdog = null;
		final AtomicBoolean firstFrameSeen = new AtomicBoolean(false);
		final Deque<String> stderrLines = new ArrayDeque<>(10);
		long baseBytes = (startOffsetMs * 44100L * 4L) / 1000L;
		long bytesReadThisRun = 0L;

		try {
			List<String> cmd = new ArrayList<>();
			cmd.add(ffmpeg);
			cmd.add("-hide_banner");
			cmd.add("-loglevel");
			cmd.add("error");
			if (audio.httpHeaders() != null && !audio.httpHeaders().isEmpty()) {
				StringBuilder hdr = new StringBuilder();
				for (Map.Entry<String, String> e : audio.httpHeaders().entrySet()) {
					if (e.getKey() != null && e.getValue() != null) {
						hdr.append(e.getKey()).append(": ").append(e.getValue()).append("\r\n");
					}
				}
				if (!hdr.isEmpty()) {
					cmd.add("-headers");
					cmd.add(hdr.toString());
				}
			}
			if (audio.needsReconnect()) {
				cmd.add("-reconnect");
				cmd.add("1");
				cmd.add("-reconnect_streamed");
				cmd.add("1");
				cmd.add("-reconnect_delay_max");
				cmd.add("2");
			}
			cmd.add("-rw_timeout");
			cmd.add("5000000");
			cmd.add("-analyzeduration");
			cmd.add("500000");
			cmd.add("-probesize");
			cmd.add("500000");
			if (startOffsetMs > 0L) {
				cmd.add("-ss");
				cmd.add(String.format(Locale.ROOT, "%.2f", startOffsetMs / 1000.0));
			}
			cmd.add("-i");
			cmd.add(audio.url());
			cmd.add("-f");
			cmd.add("s16le");
			cmd.add("-acodec");
			cmd.add("pcm_s16le");
			cmd.add("-ar");
			cmd.add("44100");
			cmd.add("-ac");
			cmd.add("2");
			cmd.add("pipe:1");

			ff = new ProcessBuilder(cmd).start();
			activeFfmpeg = ff;
			final Process runningFf = ff;
			Thread errReader = new Thread(() -> {
				try (BufferedReader br = new BufferedReader(new InputStreamReader(runningFf.getErrorStream(), StandardCharsets.UTF_8))) {
					String l;
					while ((l = br.readLine()) != null) {
						synchronized (stderrLines) {
							if (stderrLines.size() >= 10) stderrLines.removeFirst();
							stderrLines.addLast(l);
						}
					}
				} catch (Exception ignored) {
				}
			}, "Clarity-FFmpeg-Stderr");
			errReader.setDaemon(true);
			errReader.start();

			// 4.5s Playback Watchdog
			watchdog = watchdogExecutor.schedule(() -> {
				if (!firstFrameSeen.get() && !stopTrack.get() && gen == playbackGen.get()) {
					LOGGER.error("[ClarityAudio][FAIL] Provider={}, Reason=Watchdog timeout (>4.5s no PCM frame)", badge);
					runningFf.destroyForcibly();
				}
			}, 4500L, TimeUnit.MILLISECONDS);

			AudioFormat pcmFormat = new AudioFormat(44100, 16, 2, true, false);
			line = AudioSystem.getSourceDataLine(pcmFormat);
			line.open(pcmFormat, 8192);
			line.start();
			activeLine = line;

			byte[] buf = new byte[CHUNK_BYTES];
			long lastPublishMs = 0L;
			float lastVol = -1.0f;

			try (BufferedInputStream in = new BufferedInputStream(ff.getInputStream(), 65536)) {
				while (active.get() && !stopTrack.get() && gen == playbackGen.get()) {
					if (Math.abs(volume - lastVol) > 0.005f) {
						applyLineVolume(line, volume);
						lastVol = volume;
					}
					long nowMs = System.currentTimeMillis();
					if (nowMs - lastPublishMs >= 100L && bytesReadThisRun > 0L) {
						buffering = false;
						if (lastError != null && System.currentTimeMillis() > errorExpiresAtMs) {
							lastError = null;
						}
						long posMs = ((baseBytes + bytesReadThisRun) * 1000L) / (44100L * 4L);
						publishState(item, idx, posMs, lastError);
						lastPublishMs = nowMs;
					}

					if (!playing.get()) {
						MusicManager.get().clearWaveLevels();
						Thread.sleep(50L);
						continue;
					}

					int read = in.read(buf, 0, buf.length);
					if (read < 0) {
						MusicManager.get().clearWaveLevels();
						if (bytesReadThisRun == 0L) {
							String errDetail;
							synchronized (stderrLines) {
								errDetail = String.join(" | ", stderrLines);
							}
							LOGGER.error("[ClarityAudio][FAIL] Provider={}, Reason={}", badge, errDetail.isEmpty() ? "EOF before audio" : errDetail);
							return false;
						}
						line.drain();
						if (active.get() && !stopTrack.get() && gen == playbackGen.get()) {
							next();
						}
						return true;
					}
					if (!firstFrameSeen.getAndSet(true)) {
						buffering = false;
						if (watchdog != null) watchdog.cancel(false);
						long posMs = ((baseBytes + bytesReadThisRun) * 1000L) / (44100L * 4L);
						publishState(item, idx, posMs, lastError);
					}
					dsp.processPcm16(buf, read, 2, 44100);
					pushWave(buf, read);
					line.write(buf, 0, read);
					bytesReadThisRun += read;
				}
			}
			return true;
		} catch (Exception e) {
			LOGGER.error("[ClarityAudio][FAIL] Provider={}, Exception={}", badge, e.getMessage());
			return false;
		} finally {
			if (watchdog != null) watchdog.cancel(false);
			if (line != null) {
				try {
					line.stop();
					line.flush();
					line.close();
				} catch (Exception ignored) {
				}
			}
			if (ff != null) {
				ff.destroyForcibly();
			}
			activeFfmpeg = null;
			activeLine = null;
		}
	}

	private void setError(String msg) {
		this.lastError = msg;
		this.errorExpiresAtMs = System.currentTimeMillis() + 6000L;
	}

	private static String trimErr(String s) {
		return s.length() > 36 ? s.substring(0, 33) + "..." : s;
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
			waveScratch[b] = Math.min(1.0f, rms * 2.8f);
		}
		MusicManager.get().updateWaveLevels(waveScratch);
	}

	private void publishState(SearchResult item, int idx, long posMs, @Nullable String err) {
		Identifier artTex = thumbnails.getOrRequest(item.id(), artworkUrls.get(item.id()));
		listener.accept(new TrackState(
				"yt:" + item.id(),
				item.title(),
				item.artist(),
				posMs,
				item.durationMs(),
				playing.get(),
				volume,
				idx,
				results.size(),
				artTex,
				summaryCache,
				err
		));
	}

	@Nullable
	private static String findFfmpeg() {
		String localAppData = System.getenv("LOCALAPPDATA");
		if (localAppData != null) {
			Path ffmpegRoot = Path.of(localAppData, "ffmpeg");
			if (Files.isDirectory(ffmpegRoot)) {
				try (Stream<Path> walk = Files.walk(ffmpegRoot, 4)) {
					Path found = walk.filter(Files::isRegularFile)
							.filter(p -> p.getFileName().toString().equalsIgnoreCase("ffmpeg.exe"))
							.findFirst()
							.orElse(null);
					if (found != null) {
						return found.toAbsolutePath().toString();
					}
				} catch (Throwable ignored) {
				}
			}
		}
		return System.getProperty("os.name", "").toLowerCase().contains("win") ? "ffmpeg.exe" : "ffmpeg";
	}

	private static void applyLineVolume(SourceDataLine line, float linearVolume) {
		if (!line.isControlSupported(FloatControl.Type.MASTER_GAIN)) {
			return;
		}
		FloatControl gain = (FloatControl) line.getControl(FloatControl.Type.MASTER_GAIN);
		float dB = linearVolume <= 0.001f ? gain.getMinimum() : (float) (20.0 * Math.log10(linearVolume));
		gain.setValue(Math.max(gain.getMinimum(), Math.min(gain.getMaximum(), dB)));
	}
}
