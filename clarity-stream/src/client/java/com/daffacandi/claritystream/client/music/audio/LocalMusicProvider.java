package com.daffacandi.claritystream.client.music.audio;

import com.daffacandi.claritystream.client.music.core.MusicConfig;
import com.daffacandi.claritystream.client.music.core.MusicManager;
import com.daffacandi.claritystream.client.music.core.TrackState;
import net.minecraft.resources.Identifier;
import org.jetbrains.annotations.Nullable;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import java.util.stream.Stream;

/**
 * Local file MusicProvider powered by WATERMeDIA 3.0 (MRL + MediaPlayer + OpenAL).
 * Supports .ogg, .wav, .mp3, .flac, .m4a with UTF-8 paths and responsive non-blocking playback.
 */
public final class LocalMusicProvider implements MusicProvider {
	private final WaterMediaPlayerService wm = new WaterMediaPlayerService();
	private final AlbumArtLoader artLoader = new AlbumArtLoader();
	private final ScheduledExecutorService ticker = Executors.newSingleThreadScheduledExecutor(r -> {
		Thread t = new Thread(r, "Clarity-Local-Tick");
		t.setDaemon(true);
		return t;
	});

	private final AtomicBoolean started = new AtomicBoolean(false);
	private final AtomicBoolean playing = new AtomicBoolean(false);
	private final AtomicBoolean autoPlayNext = new AtomicBoolean(false);
	private final AtomicInteger consecutiveErrors = new AtomicInteger(0);
	private final float[] waveScratch = new float[12];

	private volatile float volume = 0.75f;
	private volatile int currentIndex = 0;
	private volatile long currentDurationMs = 0L;
	private volatile @Nullable String lastError;
	private volatile Consumer<TrackState> listener = state -> {};

	private List<TrackEntry> library = List.of();
	private List<TrackState.TrackSummary> summaries = List.of();

	@Override
	public void start(Consumer<TrackState> stateListener) {
		this.listener = stateListener;
		if (started.compareAndSet(false, true)) {
			scanLibrary();
			ticker.scheduleAtFixedRate(this::tickState, 60, 60, TimeUnit.MILLISECONDS);
			if (!library.isEmpty()) {
				TrackEntry first = library.get(0);
				publishState(first, 0, 0L, 0L, artLoader.getOrRequestThumbnail(first.path()), null);
			} else {
				publishEmpty();
			}
		}
	}

	@Override
	public void togglePlayPause() {
		if (library.isEmpty()) return;
		if (wm.currentGeneration() == 0L) {
			playCurrentTrack();
			return;
		}
		boolean nextPlay = !playing.get();
		playing.set(nextPlay);
		wm.setPaused(!nextPlay);
		TrackEntry entry = library.get(Math.max(0, Math.min(currentIndex, library.size() - 1)));
		publishState(entry, currentIndex, wm.currentTimeMs(), currentDurationMs,
				artLoader.getOrRequestThumbnail(entry.path()), lastError);
	}

	@Override
	public void next() {
		if (!library.isEmpty()) {
			currentIndex = (currentIndex + 1) % library.size();
			playCurrentTrack();
		}
	}

	@Override
	public void previous() {
		if (!library.isEmpty()) {
			currentIndex = (currentIndex - 1 + library.size()) % library.size();
			playCurrentTrack();
		}
	}

	@Override
	public void seekTo(long positionMs) {
		wm.seekTo(positionMs);
	}

	@Override
	public void selectTrack(int index) {
		if (index >= 0 && index < library.size()) {
			currentIndex = index;
			consecutiveErrors.set(0);
			playCurrentTrack();
		}
	}

	@Override
	public void setVolume(float volume) {
		this.volume = Math.max(0.0f, Math.min(1.0f, volume));
		wm.setVolume(this.volume);
	}

	@Override
	public void reloadLibrary() {
		ticker.execute(() -> {
			scanLibrary();
			if (library.isEmpty()) {
				publishEmpty();
			} else {
				int idx = Math.max(0, Math.min(currentIndex, library.size() - 1));
				TrackEntry entry = library.get(idx);
				publishState(entry, idx, wm.currentTimeMs(), currentDurationMs,
						artLoader.getOrRequestThumbnail(entry.path()), lastError);
			}
		});
	}

	@Nullable
	public Identifier thumbnailFor(String trackId) {
		if (trackId == null || trackId.isBlank()) return null;
		for (TrackEntry e : library) {
			if (e.id().equals(trackId)) {
				return artLoader.getOrRequestThumbnail(e.path());
			}
		}
		return null;
	}

	public List<TrackState.TrackSummary> playlistSummaries() {
		return summaries;
	}

	public int currentTrackIndex() {
		return currentIndex;
	}

	public void pausePlayback() {
		playing.set(false);
		wm.stop();
	}

	@Override
	public void close() {
		playing.set(false);
		wm.close();
		ticker.shutdownNow();
		artLoader.close();
	}

	private void playCurrentTrack() {
		if (library.isEmpty()) {
			publishEmpty();
			return;
		}
		int idx = Math.max(0, Math.min(currentIndex, library.size() - 1));
		currentIndex = idx;
		TrackEntry entry = library.get(idx);
		lastError = null;
		currentDurationMs = 0L;
		playing.set(true);
		autoPlayNext.set(true);
		Identifier art = artLoader.getOrRequestThumbnail(entry.path());
		publishState(entry, idx, 0L, 0L, art, null);

		String uri = entry.path().toAbsolutePath().toUri().toString();
		wm.playUriAsync(uri, new WaterMediaPlayerService.Callbacks() {
			@Override
			public void onBuffering() {
				if (currentIndex == idx) {
					publishState(entry, idx, wm.currentTimeMs(), currentDurationMs,
							artLoader.getOrRequestThumbnail(entry.path()), null);
				}
			}

			@Override
			public void onPlaying(long durationMs) {
				consecutiveErrors.set(0);
				currentDurationMs = durationMs;
				playing.set(true);
				lastError = null;
				publishState(entry, idx, wm.currentTimeMs(), durationMs,
						artLoader.getOrRequestThumbnail(entry.path()), null);
			}

			@Override
			public void onPaused() {
				playing.set(false);
				publishState(entry, idx, wm.currentTimeMs(), currentDurationMs,
						artLoader.getOrRequestThumbnail(entry.path()), lastError);
			}

			@Override
			public void onEnded() {
				if (autoPlayNext.getAndSet(false) && !library.isEmpty()) {
					next();
				}
			}

			@Override
			public void onError(String reason) {
				playing.set(false);
				lastError = "Gagal memuat: " + entry.title();
				publishState(entry, idx, 0L, 0L, artLoader.getOrRequestThumbnail(entry.path()), lastError);
				if (consecutiveErrors.incrementAndGet() < 3 && library.size() > 1) {
					next();
				}
			}
		});
	}

	private void tickState() {
		if (!playing.get() || library.isEmpty()) return;
		int idx = Math.max(0, Math.min(currentIndex, library.size() - 1));
		TrackEntry entry = library.get(idx);
		long pos = wm.currentTimeMs();
		long dur = wm.durationMs();
		if (dur > 0L) currentDurationMs = dur;
		updateWaveLevels(pos);
		publishState(entry, idx, pos, currentDurationMs, artLoader.getOrRequestThumbnail(entry.path()), lastError);
	}

	private void updateWaveLevels(long posMs) {
		double t = posMs / 180.0;
		for (int i = 0; i < waveScratch.length; i++) {
			float v = (float) (0.35 + 0.45 * Math.abs(Math.sin(t + i * 0.55)));
			waveScratch[i] = Math.min(1.0f, v);
		}
		MusicManager.get().updateWaveLevels(waveScratch);
	}

	private void scanLibrary() {
		Path dir = MusicConfig.get().resolveMusicDirectory();
		List<TrackEntry> found = new ArrayList<>();
		if (Files.isDirectory(dir)) {
			try (Stream<Path> walk = Files.list(dir)) {
				walk.filter(Files::isRegularFile)
						.filter(p -> {
							String n = p.getFileName().toString().toLowerCase(Locale.ROOT);
							return n.endsWith(".ogg") || n.endsWith(".wav")
									|| n.endsWith(".mp3") || n.endsWith(".flac") || n.endsWith(".m4a");
						})
						.sorted(Comparator.comparing(p -> p.getFileName().toString().toLowerCase(Locale.ROOT)))
						.forEach(p -> found.add(parseTrackEntry(p)));
			} catch (IOException ignored) {
			}
		}
		List<TrackState.TrackSummary> list = new ArrayList<>(found.size());
		for (TrackEntry e : found) {
			list.add(new TrackState.TrackSummary(e.id(), e.title(), e.artist(), 0L));
		}
		this.library = List.copyOf(found);
		this.summaries = List.copyOf(list);
	}

	private static TrackEntry parseTrackEntry(Path path) {
		String filename = path.getFileName().toString();
		int dot = filename.lastIndexOf('.');
		String stem = dot > 0 ? filename.substring(0, dot) : filename;
		String[] parts = stem.split(" - ", 2);
		if (parts.length == 2) {
			return new TrackEntry(filename, parts[1].trim(), parts[0].trim(), path);
		}
		return new TrackEntry(filename, stem, "Local Library", path);
	}

	private void publishState(TrackEntry entry, int idx, long posMs, long durationMs,
							  @Nullable Identifier art, @Nullable String err) {
		listener.accept(new TrackState(
				entry.id(),
				entry.title(),
				entry.artist(),
				posMs,
				durationMs,
				playing.get(),
				volume,
				idx,
				library.size(),
				art,
				summaries,
				err
		));
	}

	private void publishEmpty() {
		listener.accept(new TrackState(
				"",
				"No Track Playing",
				"Add .ogg/.mp3/.wav to config/clarity-music",
				0L,
				0L,
				false,
				volume,
				-1,
				0,
				null,
				List.of(),
				null
		));
	}

	private record TrackEntry(String id, String title, String artist, Path path) {
	}
}
