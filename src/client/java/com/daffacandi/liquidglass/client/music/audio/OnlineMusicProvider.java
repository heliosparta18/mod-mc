package com.daffacandi.liquidglass.client.music.audio;

import com.daffacandi.liquidglass.client.music.core.MusicManager;
import com.daffacandi.liquidglass.client.music.core.TrackState;
import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import net.minecraft.resources.Identifier;
import org.jetbrains.annotations.Nullable;

import javax.sound.sampled.AudioFormat;
import javax.sound.sampled.AudioSystem;
import javax.sound.sampled.FloatControl;
import javax.sound.sampled.SourceDataLine;
import java.io.BufferedInputStream;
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
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;
import java.util.stream.Stream;

/**
 * Fast online music provider powered by Audius Open REST API (discoveryprovider.audius.co).
 * Streams directly via ffmpeg without yt-dlp startup overhead.
 */
public final class OnlineMusicProvider implements MusicProvider {
	private static final Gson GSON = new Gson();
	private static final String AUDIUS_BASE = "https://discoveryprovider.audius.co/v1";
	private static final String APP_NAME = "ClarityMod";
	private static final int CHUNK_BYTES = 8192;

	private final HttpClient http = HttpClient.newBuilder()
			.connectTimeout(Duration.ofSeconds(6))
			.followRedirects(HttpClient.Redirect.NORMAL)
			.build();

	private final ExecutorService searchExecutor = Executors.newSingleThreadExecutor(r -> {
		Thread t = new Thread(r, "Clarity-Audius-Search");
		t.setDaemon(true);
		return t;
	});
	private final ExecutorService streamExecutor = Executors.newSingleThreadExecutor(r -> {
		Thread t = new Thread(r, "Clarity-Audius-Stream");
		t.setDaemon(true);
		t.setPriority(Thread.MAX_PRIORITY - 1);
		return t;
	});
	private final ExecutorService prefetchExecutor = Executors.newFixedThreadPool(3, r -> {
		Thread t = new Thread(r, "Clarity-Audius-Prefetch");
		t.setDaemon(true);
		return t;
	});

	private final AtomicBoolean active = new AtomicBoolean(false);
	private final AtomicBoolean playing = new AtomicBoolean(false);
	private final AtomicBoolean stopTrack = new AtomicBoolean(false);
	private final AtomicLong playbackGen = new AtomicLong(0L);
	private final float[] waveScratch = new float[12];
	private final ThumbnailCache thumbnails = new ThumbnailCache();
	private final Map<String, String> artworkUrls = new ConcurrentHashMap<>();
	private final Map<String, String> directStreamUrls = new ConcurrentHashMap<>();
	private final AudioDspProcessor dsp = new AudioDspProcessor();

	private volatile float volume = 0.75f;
	private volatile Consumer<TrackState> listener = state -> {};
	private volatile List<SearchResult> results = List.of();
	private volatile List<TrackState.TrackSummary> summaryCache = List.of();
	private volatile int currentIndex = -1;
	@Nullable
	private volatile Process activeFfmpeg;
	@Nullable
	private volatile SourceDataLine activeLine;

	public record SearchResult(String id, String title, String artist, String url, long durationMs) {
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

	private void loadTrending() {
		fetchTracks(AUDIUS_BASE + "/tracks/trending?limit=25&app_name=" + APP_NAME, res -> {}, err -> {});
	}

	public void search(String query, Consumer<List<SearchResult>> onResults, Consumer<String> onError) {
		if (query == null || query.isBlank()) {
			return;
		}
		String url = AUDIUS_BASE + "/tracks/search?query="
				+ URLEncoder.encode(query.trim(), StandardCharsets.UTF_8)
				+ "&limit=25&app_name=" + APP_NAME;
		fetchTracks(url, onResults, onError);
	}

	private void fetchTracks(String url, Consumer<List<SearchResult>> onResults, Consumer<String> onError) {
		searchExecutor.submit(() -> {
			try {
				HttpRequest req = HttpRequest.newBuilder(URI.create(url))
						.timeout(Duration.ofSeconds(8))
						.header("Accept", "application/json")
						.GET()
						.build();
				HttpResponse<String> resp = http.send(req, HttpResponse.BodyHandlers.ofString());
				if (resp.statusCode() != 200) {
					onError.accept("HTTP " + resp.statusCode());
					return;
				}
				JsonObject root = GSON.fromJson(resp.body(), JsonObject.class);
				List<SearchResult> parsed = new ArrayList<>();
				if (root != null && root.has("data") && root.get("data").isJsonArray()) {
					JsonArray arr = root.getAsJsonArray("data");
					for (JsonElement el : arr) {
						if (!el.isJsonObject()) continue;
						JsonObject o = el.getAsJsonObject();
						String id = optStr(o, "id", "");
						String title = optStr(o, "title", "Unknown");
						String artist = "Audius";
						if (o.has("user") && o.get("user").isJsonObject()) {
							artist = optStr(o.getAsJsonObject("user"), "name", "Audius");
						}
						if (o.has("artwork") && o.get("artwork").isJsonObject()) {
							JsonObject art = o.getAsJsonObject("artwork");
							String artUrl = optStr(art, "480x480", optStr(art, "150x150", ""));
							if (!artUrl.isEmpty() && !id.isEmpty()) {
								artworkUrls.put(id, artUrl);
								thumbnails.getOrRequest(id, artUrl);
							}
						}
						long durMs = o.has("duration") && !o.get("duration").isJsonNull()
								? Math.round(o.get("duration").getAsDouble() * 1000.0)
								: 0L;
						if (!id.isEmpty()) {
							String streamUrl = AUDIUS_BASE + "/tracks/" + id + "/stream?app_name=" + APP_NAME;
							parsed.add(new SearchResult(id, title, artist, streamUrl, durMs));
						}
					}
				}
				List<TrackState.TrackSummary> summaries = new ArrayList<>(parsed.size());
				for (SearchResult r : parsed) {
					summaries.add(new TrackState.TrackSummary("yt:" + r.id(), r.title(), r.artist(), r.durationMs()));
				}
				this.summaryCache = List.copyOf(summaries);
				this.results = List.copyOf(parsed);
				onResults.accept(this.results);
				prefetchRedirectUrls(this.results);
			} catch (Throwable t) {
				onError.accept(t.getMessage() == null ? "Search failed" : t.getMessage());
			}
		});
	}

	public void playIndex(int index) {
		if (index < 0 || index >= results.size()) {
			return;
		}
		currentIndex = index;
		long gen = playbackGen.incrementAndGet();
		stopCurrentStream();
		playing.set(true);
		SearchResult item = results.get(index);
		publishState(item, index, 0L, null);
		streamExecutor.submit(() -> streamTrack(item, index, gen, 0L));
	}

	public void stopPlayback() {
		playbackGen.incrementAndGet();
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

	private void prefetchRedirectUrls(List<SearchResult> list) {
		int limit = Math.min(5, list.size());
		for (int i = 0; i < limit; i++) {
			SearchResult item = list.get(i);
			if (directStreamUrls.containsKey(item.id())) {
				continue;
			}
			prefetchExecutor.submit(() -> {
				if (!active.get()) {
					return;
				}
				try {
					HttpRequest req = HttpRequest.newBuilder(URI.create(item.url()))
							.timeout(Duration.ofSeconds(5))
							.header("Range", "bytes=0-0")
							.GET()
							.build();
					HttpResponse<Void> resp = http.send(req, HttpResponse.BodyHandlers.discarding());
					if (resp.statusCode() >= 200 && resp.statusCode() < 400) {
						directStreamUrls.put(item.id(), resp.uri().toString());
					}
				} catch (Throwable ignored) {
				}
			});
		}
	}

	@Override
	public void close() {
		active.set(false);
		playing.set(false);
		stopCurrentStream();
		artworkUrls.clear();
		directStreamUrls.clear();
		searchExecutor.shutdownNow();
		streamExecutor.shutdownNow();
		prefetchExecutor.shutdownNow();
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
			publishState(item, idx, 0L, "ffmpeg missing");
			return;
		}

		publishState(item, idx, startOffsetMs, null);
		SourceDataLine line = null;
		Process ff = null;
		try {
			List<String> cmd = new ArrayList<>();
			cmd.add(ffmpeg);
			cmd.add("-hide_banner");
			cmd.add("-loglevel");
			cmd.add("error");
			cmd.add("-rw_timeout");
			cmd.add("8000000");
			cmd.add("-analyzeduration");
			cmd.add("0");
			cmd.add("-probesize");
			cmd.add("8192");
			cmd.add("-reconnect");
			cmd.add("1");
			cmd.add("-reconnect_streamed");
			cmd.add("1");
			cmd.add("-reconnect_delay_max");
			cmd.add("2");
			if (startOffsetMs > 0L) {
				cmd.add("-ss");
				cmd.add(String.format(java.util.Locale.ROOT, "%.2f", startOffsetMs / 1000.0));
			}
			cmd.add("-i");
			cmd.add(directStreamUrls.getOrDefault(item.id(), item.url()));
			cmd.add("-f");
			cmd.add("s16le");
			cmd.add("-acodec");
			cmd.add("pcm_s16le");
			cmd.add("-ar");
			cmd.add("44100");
			cmd.add("-ac");
			cmd.add("2");
			cmd.add("pipe:1");

			ProcessBuilder ffPb = new ProcessBuilder(cmd);
			ff = ffPb.start();
			activeFfmpeg = ff;

			AudioFormat pcmFormat = new AudioFormat(44100, 16, 2, true, false);
			line = AudioSystem.getSourceDataLine(pcmFormat);
			line.open(pcmFormat, 176400);
			line.start();
			activeLine = line;

			byte[] buf = new byte[CHUNK_BYTES];
			long bytesPlayed = (startOffsetMs * 44100L * 4L) / 1000L;
			long lastPublishMs = 0L;
			float lastVol = -1.0f;

			try (BufferedInputStream in = new BufferedInputStream(ff.getInputStream(), 262144)) {
				while (active.get() && !stopTrack.get() && gen == playbackGen.get()) {
					if (Math.abs(volume - lastVol) > 0.005f) {
						applyLineVolume(line, volume);
						lastVol = volume;
					}
					long nowMs = System.currentTimeMillis();
					if (nowMs - lastPublishMs >= 100L) {
						long posMs = (bytesPlayed * 1000L) / (44100L * 4L);
						publishState(item, idx, posMs, null);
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
						line.drain();
						if (active.get() && !stopTrack.get() && gen == playbackGen.get() && bytesPlayed > 0L) {
							next();
						}
						return;
					}
					dsp.processPcm16(buf, read, 2, 44100);
					pushWave(buf, read);
					line.write(buf, 0, read);
					bytesPlayed += read;
				}
			}
		} catch (Throwable t) {
			if (!stopTrack.get() && gen == playbackGen.get()) {
				publishState(item, idx, 0L, t.getMessage());
			}
		} finally {
			if (line != null) {
				line.stop();
				line.flush();
				line.close();
			}
			if (ff != null) {
				ff.destroyForcibly();
			}
			activeFfmpeg = null;
			activeLine = null;
		}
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

	private static String optStr(JsonObject o, String key, String fallback) {
		return o.has(key) && !o.get(key).isJsonNull() ? o.get(key).getAsString() : fallback;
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
