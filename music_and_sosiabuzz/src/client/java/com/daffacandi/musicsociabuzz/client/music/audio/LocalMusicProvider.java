package com.daffacandi.musicsociabuzz.client.music.audio;

import com.daffacandi.musicsociabuzz.client.music.core.MusicConfig;
import com.daffacandi.musicsociabuzz.client.music.core.MusicManager;
import com.daffacandi.musicsociabuzz.client.music.core.TrackState;
import net.minecraft.resources.Identifier;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.stb.STBVorbis;
import org.lwjgl.stb.STBVorbisInfo;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;

import javax.sound.sampled.AudioFormat;
import javax.sound.sampled.AudioInputStream;
import javax.sound.sampled.AudioSystem;
import javax.sound.sampled.FloatControl;
import javax.sound.sampled.SourceDataLine;
import java.io.BufferedInputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.IntBuffer;
import java.nio.ShortBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;
import java.util.stream.Stream;

/**
 * Local file streaming MusicProvider (.ogg via LWJGL STBVorbis, .wav via AudioSystem)
 * running on a dedicated single background thread with chunked PCM streaming.
 */
public final class LocalMusicProvider implements MusicProvider {
	private static final int CHUNK_FRAMES = 1024;

	private final ExecutorService executor = Executors.newSingleThreadExecutor(r -> {
		Thread t = new Thread(r, "Clarity-Music-Audio");
		t.setDaemon(true);
		return t;
	});
	private final AlbumArtLoader artLoader = new AlbumArtLoader();

	private final AtomicBoolean running = new AtomicBoolean(false);
	private final AtomicBoolean playing = new AtomicBoolean(false);
	private final AtomicBoolean advanceRequested = new AtomicBoolean(false);
	private final AtomicLong pendingSeekMs = new AtomicLong(-1L);

	private volatile float volume = 0.75f;
	private volatile int currentIndex = 0;
	private volatile Consumer<TrackState> listener = state -> {};

	private List<TrackEntry> library = List.of();
	private List<TrackState.TrackSummary> summaries = List.of();
	private final float[] waveScratch = new float[12];
	private final AudioDspProcessor dsp = new AudioDspProcessor();
	@Nullable
	private volatile SourceDataLine activeLine;

	@Override
	public void start(Consumer<TrackState> stateListener) {
		this.listener = stateListener;
		if (running.compareAndSet(false, true)) {
			executor.submit(this::audioLoop);
		}
	}

	@Override
	public void togglePlayPause() {
		playing.set(!playing.get());
	}

	private void interruptActiveLine() {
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
	}

	@Override
	public void next() {
		if (!library.isEmpty()) {
			currentIndex = (currentIndex + 1) % library.size();
			advanceRequested.set(true);
			interruptActiveLine();
		}
	}

	@Override
	public void previous() {
		if (!library.isEmpty()) {
			currentIndex = (currentIndex - 1 + library.size()) % library.size();
			advanceRequested.set(true);
			interruptActiveLine();
		}
	}

	@Override
	public void seekTo(long positionMs) {
		pendingSeekMs.set(Math.max(0L, positionMs));
	}

	@Override
	public void selectTrack(int index) {
		if (index >= 0 && index < library.size()) {
			currentIndex = index;
			playing.set(true);
			advanceRequested.set(true);
			interruptActiveLine();
		}
	}

	@Override
	public void setVolume(float volume) {
		this.volume = Math.max(0.0f, Math.min(1.0f, volume));
	}

	@Override
	public void reloadLibrary() {
		executor.submit(this::scanLibrary);
	}

	@Nullable
	public Identifier thumbnailFor(String trackId) {
		if (trackId == null || trackId.isBlank()) {
			return null;
		}
		for (TrackEntry e : library) {
			if (e.id().equals(trackId)) {
				return artLoader.getOrRequestThumbnail(e.path());
			}
		}
		return null;
	}

	@Override
	public void close() {
		running.set(false);
		playing.set(false);
		advanceRequested.set(true);
		executor.shutdownNow();
		artLoader.close();
	}

	private void audioLoop() {
		scanLibrary();
		while (running.get()) {
			if (library.isEmpty()) {
				publishEmpty();
				sleepQuietly(250L);
				continue;
			}
			advanceRequested.set(false);
			int idx = Math.max(0, Math.min(library.size() - 1, currentIndex));
			currentIndex = idx;
			TrackEntry entry = library.get(idx);

			boolean finishedNaturally = streamTrack(entry, idx);
			if (running.get() && finishedNaturally && !advanceRequested.get()) {
				currentIndex = (idx + 1) % library.size();
			}
		}
	}

	private boolean streamTrack(TrackEntry entry, int idx) {
		Identifier art = artLoader.loadForTrack(entry.path());
		String lower = entry.path().getFileName().toString().toLowerCase(Locale.ROOT);
		if (lower.endsWith(".ogg")) {
			return streamOgg(entry, idx, art);
		}
		if (lower.endsWith(".wav")) {
			return streamWav(entry, idx, art);
		}
		return streamViaFfmpeg(entry, idx, art);
	}

	private boolean streamOgg(TrackEntry entry, int idx, @Nullable Identifier art) {
		long handle = 0L;
		ByteBuffer oggMem = null;
		SourceDataLine line = null;
		try (MemoryStack stack = MemoryStack.stackPush()) {
			byte[] rawBytes = Files.readAllBytes(entry.path());
			oggMem = MemoryUtil.memAlloc(rawBytes.length);
			oggMem.put(rawBytes).flip();
			IntBuffer error = stack.mallocInt(1);
			handle = STBVorbis.stb_vorbis_open_memory(oggMem, error, null);
			if (handle == 0L) {
				playing.set(false);
				publishError(entry, idx, art, "Gagal memutar OGG (kode " + error.get(0) + ")");
				return false;
			}

			STBVorbisInfo info = STBVorbisInfo.malloc(stack);
			STBVorbis.stb_vorbis_get_info(handle, info);
			int channels = info.channels();
			int sampleRate = info.sample_rate();
			int totalSamples = STBVorbis.stb_vorbis_stream_length_in_samples(handle);
			long durationMs = sampleRate > 0 ? (totalSamples * 1000L) / sampleRate : 0L;

			AudioFormat pcmFormat = new AudioFormat(sampleRate, 16, channels, true, false);
			line = AudioSystem.getSourceDataLine(pcmFormat);
			line.open(pcmFormat, CHUNK_FRAMES * channels * 2 * 4);
			line.start();
			activeLine = line;

			ShortBuffer pcmShorts = org.lwjgl.system.MemoryUtil.memAllocShort(CHUNK_FRAMES * channels);
			byte[] pcmBytes = new byte[CHUNK_FRAMES * channels * 2];
			long currentFrame = 0L;
			float lastVol = -1.0f;

			try {
				while (running.get() && !advanceRequested.get()) {
					if (Math.abs(volume - lastVol) > 0.005f) {
						applyLineVolume(line, volume);
						lastVol = volume;
					}

					long seekTarget = pendingSeekMs.getAndSet(-1L);
					if (seekTarget >= 0L && sampleRate > 0) {
						int targetSample = (int) Math.min(totalSamples, (seekTarget * sampleRate) / 1000L);
						STBVorbis.stb_vorbis_seek(handle, targetSample);
						currentFrame = targetSample;
						line.flush();
					}

					if (art == null) {
						art = artLoader.loadForTrack(entry.path());
					}
					long posMs = sampleRate > 0 ? (currentFrame * 1000L) / sampleRate : 0L;
					// Subtract audio hardware buffer latency so lyrics match speaker output
					long bufferedMs = Math.max(0L, posMs - 180L);
					publishState(entry, idx, bufferedMs, durationMs, art);

					if (!playing.get()) {
						MusicManager.get().clearWaveLevels();
						sleepQuietly(50L);
						continue;
					}

					pcmShorts.clear();
					int framesRead = STBVorbis.stb_vorbis_get_samples_short_interleaved(handle, channels, pcmShorts);
					if (framesRead <= 0) {
						MusicManager.get().clearWaveLevels();
						line.drain();
						return true;
					}

					int totalShorts = framesRead * channels;
					for (int i = 0; i < totalShorts; i++) {
						short s = pcmShorts.get(i);
						pcmBytes[i * 2] = (byte) (s & 0xFF);
						pcmBytes[i * 2 + 1] = (byte) ((s >> 8) & 0xFF);
					}
					dsp.processPcm16(pcmBytes, totalShorts * 2, channels, sampleRate);
					pushWaveFromShorts(pcmShorts, totalShorts);
					line.write(pcmBytes, 0, totalShorts * 2);
					currentFrame += framesRead;
				}
			} finally {
				org.lwjgl.system.MemoryUtil.memFree(pcmShorts);
			}
			return false;
		} catch (Throwable t) {
			publishError(entry, idx, art, t.getMessage());
			sleepQuietly(500L);
			return true;
		} finally {
			activeLine = null;
			if (line != null) {
				line.stop();
				line.flush();
				line.close();
			}
			if (handle != 0L) {
				STBVorbis.stb_vorbis_close(handle);
			}
			if (oggMem != null) {
				MemoryUtil.memFree(oggMem);
			}
		}
	}

	private boolean streamViaFfmpeg(TrackEntry entry, int idx, @Nullable Identifier art) {
		String ffmpeg = findFfmpeg();
		if (ffmpeg == null) {
			playing.set(false);
			publishError(entry, idx, art, "Gagal memutar: format tidak didukung (perlu ffmpeg)");
			return false;
		}
		SourceDataLine line = null;
		Process ff = null;
		try {
			ff = new ProcessBuilder(
					ffmpeg, "-hide_banner", "-loglevel", "error",
					"-i", entry.path().toAbsolutePath().toString(),
					"-vn", "-f", "s16le", "-acodec", "pcm_s16le", "-ar", "44100", "-ac", "2", "pipe:1"
			).start();
			AudioFormat fmt = new AudioFormat(44100, 16, 2, true, false);
			line = AudioSystem.getSourceDataLine(fmt);
			line.open(fmt, 8192);
			line.start();
			activeLine = line;

			byte[] buf = new byte[4096];
			long bytesWritten = 0L;
			try (BufferedInputStream in = new BufferedInputStream(ff.getInputStream(), 16384)) {
				while (running.get() && !advanceRequested.get()) {
					if (!playing.get()) {
						MusicManager.get().clearWaveLevels();
						sleepQuietly(25L);
						continue;
					}
					int r = in.read(buf, 0, buf.length);
					if (r < 0) {
						break;
					}
					if (r > 0) {
						dsp.processPcm16(buf, r, 2, 44100);
						pushWaveFromPcmBytes(buf, r);
						applyLineVolume(line, volume);
						line.write(buf, 0, r);
						bytesWritten += r;
						long posMs = (bytesWritten * 1000L) / 176400L;
						publishState(entry, idx, posMs, 0L, art);
					}
				}
			}
			if (bytesWritten == 0L && !advanceRequested.get()) {
				playing.set(false);
				publishError(entry, idx, art, "Gagal memutar: format tidak didukung");
				return false;
			}
			if (!advanceRequested.get() && running.get()) {
				line.drain();
			}
			return true;
		} catch (Throwable t) {
			playing.set(false);
			publishError(entry, idx, art, "Gagal memutar: " + entry.id());
			return false;
		} finally {
			activeLine = null;
			if (line != null) {
				try {
					line.stop();
					line.flush();
					line.close();
				} catch (Throwable ignored) {
				}
			}
			if (ff != null) {
				ff.destroyForcibly();
			}
		}
	}

	@Nullable
	private static String findFfmpeg() {
		String localAppData = System.getenv("LOCALAPPDATA");
		if (localAppData != null) {
			Path root = Path.of(localAppData, "ffmpeg");
			if (Files.isDirectory(root)) {
				try (Stream<Path> walk = Files.walk(root, 4)) {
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
		return System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win") ? "ffmpeg.exe" : "ffmpeg";
	}

	private boolean streamWav(TrackEntry entry, int idx, @Nullable Identifier art) {
		try (AudioInputStream in = AudioSystem.getAudioInputStream(entry.path().toFile())) {
			AudioFormat base = in.getFormat();
			AudioFormat decodedFormat = new AudioFormat(
					AudioFormat.Encoding.PCM_SIGNED,
					base.getSampleRate(),
					16,
					base.getChannels(),
					base.getChannels() * 2,
					base.getSampleRate(),
					false
			);
			try (AudioInputStream pcm = AudioSystem.getAudioInputStream(decodedFormat, in);
				 SourceDataLine line = AudioSystem.getSourceDataLine(decodedFormat)) {
				line.open(decodedFormat, CHUNK_FRAMES * decodedFormat.getFrameSize());
				line.start();

				long frameLength = in.getFrameLength();
				long durationMs = (frameLength > 0 && base.getFrameRate() > 0)
						? (long) ((frameLength * 1000.0) / base.getFrameRate())
						: 0L;

				byte[] buffer = new byte[CHUNK_FRAMES * decodedFormat.getFrameSize()];
				long bytesPlayed = 0L;
				float lastVol = -1.0f;

				while (running.get() && !advanceRequested.get()) {
					if (Math.abs(volume - lastVol) > 0.005f) {
						applyLineVolume(line, volume);
						lastVol = volume;
					}

					// shortcut: WAV stream restart-free seek omitted; clear pendingSeekMs
					pendingSeekMs.set(-1L);

					if (art == null) {
						art = artLoader.loadForTrack(entry.path());
					}
					long framesPlayed = bytesPlayed / Math.max(1, decodedFormat.getFrameSize());
					long posMs = decodedFormat.getFrameRate() > 0
							? (long) ((framesPlayed * 1000.0) / decodedFormat.getFrameRate())
							: 0L;
					long bufferedMs = Math.max(0L, posMs - 180L);
					publishState(entry, idx, bufferedMs, durationMs, art);

					if (!playing.get()) {
						MusicManager.get().clearWaveLevels();
						sleepQuietly(50L);
						continue;
					}

					int read = pcm.read(buffer, 0, buffer.length);
					if (read < 0) {
						MusicManager.get().clearWaveLevels();
						line.drain();
						return true;
					}
					dsp.processPcm16(buffer, read, decodedFormat.getChannels(), (int) decodedFormat.getSampleRate());
					pushWaveFromPcmBytes(buffer, read);
					line.write(buffer, 0, read);
					bytesPlayed += read;
				}
				return false;
			}
		} catch (Throwable t) {
			publishError(entry, idx, art, t.getMessage());
			sleepQuietly(500L);
			return true;
		}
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

	private void publishState(TrackEntry entry, int idx, long posMs, long durationMs, @Nullable Identifier art) {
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
				null
		));
	}

	private void publishError(TrackEntry entry, int idx, @Nullable Identifier art, @Nullable String msg) {
		listener.accept(new TrackState(
				entry.id(),
				entry.title(),
				entry.artist(),
				0L,
				0L,
				false,
				volume,
				idx,
				library.size(),
				art,
				summaries,
				msg
		));
	}

	private void publishEmpty() {
		listener.accept(new TrackState(
				"",
				"No Track Playing",
				"Add .ogg or .wav to config/clarity-music",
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

	private void pushWaveFromShorts(ShortBuffer buf, int count) {
		int bands = waveScratch.length;
		int stride = Math.max(1, count / bands);
		for (int b = 0; b < bands; b++) {
			int start = b * stride;
			int end = Math.min(count, start + stride);
			double sum = 0.0;
			int n = 0;
			for (int i = start; i < end; i += 2) {
				float s = buf.get(i) / 32768.0f;
				sum += s * s;
				n++;
			}
			float rms = n > 0 ? (float) Math.sqrt(sum / n) : 0.0f;
			waveScratch[b] = Math.min(1.0f, rms * 2.8f);
		}
		MusicManager.get().updateWaveLevels(waveScratch);
	}

	private void pushWaveFromPcmBytes(byte[] bytes, int byteCount) {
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

	private static void applyLineVolume(SourceDataLine line, float linearVolume) {
		if (!line.isControlSupported(FloatControl.Type.MASTER_GAIN)) {
			return;
		}
		FloatControl gain = (FloatControl) line.getControl(FloatControl.Type.MASTER_GAIN);
		float dB = linearVolume <= 0.001f
				? gain.getMinimum()
				: (float) (20.0 * Math.log10(linearVolume));
		gain.setValue(Math.max(gain.getMinimum(), Math.min(gain.getMaximum(), dB)));
	}

	private static void sleepQuietly(long ms) {
		try {
			Thread.sleep(ms);
		} catch (InterruptedException ignored) {
			Thread.currentThread().interrupt();
		}
	}

	private record TrackEntry(String id, String title, String artist, Path path) {
	}
}
