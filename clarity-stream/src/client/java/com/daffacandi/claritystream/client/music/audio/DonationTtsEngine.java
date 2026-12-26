package com.daffacandi.claritystream.client.music.audio;

import com.daffacandi.claritystream.client.music.core.MusicConfig;
import org.jetbrains.annotations.Nullable;

import javax.sound.sampled.AudioFormat;
import javax.sound.sampled.AudioSystem;
import javax.sound.sampled.SourceDataLine;
import java.io.BufferedInputStream;
import java.io.InputStream;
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
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.Stream;

/**
 * Non-blocking Indonesian donation TTS + procedural alert chime engine.
 * Priority 1: Google Translate TTS MP3 decoded via ffmpeg.
 * Priority 2: Windows PowerShell SpeechSynthesizer offline fallback.
 */
public final class DonationTtsEngine implements AutoCloseable {
	private static final DonationTtsEngine INSTANCE = new DonationTtsEngine();
	private static final float CHIME_RATE = 44100.0f;
	private static final int MAX_TTS_CHUNK = 180;

	private static final org.slf4j.Logger LOGGER = org.slf4j.LoggerFactory.getLogger("ClarityTTS");
	private final ExecutorService executor = Executors.newSingleThreadExecutor(r -> {
		Thread t = new Thread(r, "Clarity-Donation-TTS");
		t.setDaemon(true);
		return t;
	});
	private final HttpClient http = HttpClient.newBuilder()
			.connectTimeout(Duration.ofSeconds(4))
			.followRedirects(HttpClient.Redirect.NORMAL)
			.build();
	private final AtomicBoolean speaking = new AtomicBoolean(false);
	private final AtomicBoolean cancelled = new AtomicBoolean(false);

	@Nullable
	private volatile Process activeProc;
	@Nullable
	private volatile SourceDataLine activeLine;
	private final short[] chimePcm;

	private DonationTtsEngine() {
		this.chimePcm = synthesizeChime();
	}

	public static DonationTtsEngine get() {
		return INSTANCE;
	}

	public boolean isSpeaking() {
		return speaking.get();
	}

	public void stop() {
		cancelled.set(true);
		speaking.set(false);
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
		Process p = activeProc;
		if (p != null) {
			p.destroyForcibly();
			activeProc = null;
		}
	}

	public void playDonation(String supporter, String amountText, String message, @Nullable Runnable afterTts) {
		MusicConfig cfg = MusicConfig.get();
		cancelled.set(false);
		executor.submit(() -> {
			speaking.set(true);
			try {
				playChime(Math.max(0.2f, cfg.ttsVolume));
				if (cfg.ttsEnabled && !cancelled.get()) {
					String cleanMsg = message == null ? "" : message.replaceAll("https?://\\S+", "").trim();
					String template = (cfg.ttsTemplate == null || cfg.ttsTemplate.isBlank())
							? "SociaBuzz, {amount} dari {name}. Pesan: {message}."
							: cfg.ttsTemplate;
					String text = template
							.replace("{amount}", amountText == null ? "" : amountText)
							.replace("{name}", supporter == null ? "Anonim" : supporter)
							.replace("{message}", cleanMsg.isEmpty() ? "Terima kasih" : cleanMsg);
					if (cleanMsg.isEmpty()) {
						text = text.replace("Pesan: Terima kasih.", "").trim();
					}
					boolean ok = speakGoogleId(text, cfg.ttsVolume);
					if (!ok && !cancelled.get()) {
						speakWindowsFallback(text);
					}
				}
			} catch (Throwable t) {
				LOGGER.warn("[ClarityTTS] error: {}", t.getMessage());
			} finally {
				speaking.set(false);
				if (afterTts != null && !cancelled.get()) {
					afterTts.run();
				}
			}
		});
	}

	private void playChime(float volume) {
		if (cancelled.get()) return;
		AudioFormat fmt = new AudioFormat(CHIME_RATE, 16, 1, true, false);
		SourceDataLine line = null;
		try {
			line = AudioSystem.getSourceDataLine(fmt);
			line.open(fmt, 8192);
			line.start();
			activeLine = line;
			byte[] buf = new byte[chimePcm.length * 2];
			float gain = Math.max(0.0f, Math.min(1.0f, volume)) * 0.45f;
			for (int i = 0; i < chimePcm.length; i++) {
				int s = Math.round(chimePcm[i] * gain);
				s = Math.max(Short.MIN_VALUE, Math.min(Short.MAX_VALUE, s));
				buf[i * 2] = (byte) (s & 0xFF);
				buf[i * 2 + 1] = (byte) ((s >>> 8) & 0xFF);
			}
			line.write(buf, 0, buf.length);
			if (!cancelled.get()) {
				line.drain();
			}
		} catch (Throwable ignored) {
		} finally {
			if (line != null) {
				try {
					line.stop();
					line.flush();
					line.close();
				} catch (Throwable ignored) {
				}
			}
			if (activeLine == line) activeLine = null;
		}
	}

	private boolean speakGoogleId(String text, float volume) {
		String ffmpeg = findFfmpeg();
		if (ffmpeg == null) return false;
		List<String> chunks = splitChunks(text, MAX_TTS_CHUNK);
		for (String chunk : chunks) {
			if (cancelled.get()) return true;
			if (chunk.isBlank()) continue;
			Path tmpMp3 = null;
			Process ff = null;
			SourceDataLine line = null;
			try {
				String encoded = URLEncoder.encode(chunk, StandardCharsets.UTF_8);
				String url = "https://translate.google.com/translate_tts?ie=UTF-8&tl=id&client=tw-ob&q=" + encoded;
				HttpRequest req = HttpRequest.newBuilder(URI.create(url))
						.timeout(Duration.ofSeconds(5))
						.header("User-Agent", "Mozilla/5.0")
						.GET()
						.build();
				HttpResponse<byte[]> resp = http.send(req, HttpResponse.BodyHandlers.ofByteArray());
				if (resp.statusCode() != 200 || resp.body().length < 256) {
					return false;
				}
				tmpMp3 = Files.createTempFile("clarity-tts-", ".mp3");
				Files.write(tmpMp3, resp.body());

				ff = new ProcessBuilder(
						ffmpeg, "-hide_banner", "-loglevel", "error",
						"-i", tmpMp3.toAbsolutePath().toString(),
						"-f", "s16le", "-acodec", "pcm_s16le", "-ar", "24000", "-ac", "1", "pipe:1"
				).start();
				activeProc = ff;

				AudioFormat fmt = new AudioFormat(24000, 16, 1, true, false);
				line = AudioSystem.getSourceDataLine(fmt);
				line.open(fmt, 16384);
				line.start();
				activeLine = line;

				byte[] buf = new byte[4096];
				float gain = Math.max(0.05f, Math.min(1.0f, volume));
				try (InputStream in = new BufferedInputStream(ff.getInputStream(), 16384)) {
					int read;
					while (!cancelled.get() && (read = in.read(buf, 0, buf.length)) >= 0) {
						applyGainS16LE(buf, read, gain);
						line.write(buf, 0, read);
					}
					if (!cancelled.get()) {
						line.drain();
					}
				}
			} catch (Throwable t) {
				LOGGER.warn("[ClarityTTS][Google] {}", t.getMessage());
				return false;
			} finally {
				if (line != null) {
					try {
						line.stop();
						line.flush();
						line.close();
					} catch (Throwable ignored) {
					}
				}
				if (activeLine == line) activeLine = null;
				if (ff != null) ff.destroyForcibly();
				activeProc = null;
				if (tmpMp3 != null) {
					try {
						Files.deleteIfExists(tmpMp3);
					} catch (Throwable ignored) {
					}
				}
			}
		}
		return true;
	}

	private void speakWindowsFallback(String text) {
		if (!System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win")) {
			return;
		}
		String trimmed = text.length() > 200 ? text.substring(0, 200) : text;
		String safe = trimmed.replace("'", " ").replace("\"", " ").replace("\n", " ").replace("\r", " ");
		String script = "Add-Type -AssemblyName System.Speech; $s = New-Object System.Speech.Synthesis.SpeechSynthesizer; $s.Rate = 1; $s.Speak('" + safe + "')";
		Process p = null;
		try {
			p = new ProcessBuilder("powershell.exe", "-NoProfile", "-Command", script).start();
			activeProc = p;
			if (!p.waitFor(12, java.util.concurrent.TimeUnit.SECONDS)) {
				p.destroyForcibly();
			}
		} catch (Throwable t) {
			LOGGER.warn("[ClarityTTS][WinFallback] {}", t.getMessage());
		} finally {
			if (p != null) p.destroyForcibly();
			activeProc = null;
		}
	}

	private static void applyGainS16LE(byte[] buf, int len, float gain) {
		if (Math.abs(gain - 1.0f) < 0.02f) return;
		for (int i = 0; i + 1 < len; i += 2) {
			short s = (short) ((buf[i] & 0xFF) | (buf[i + 1] << 8));
			int v = Math.round(s * gain);
			v = Math.max(Short.MIN_VALUE, Math.min(Short.MAX_VALUE, v));
			buf[i] = (byte) (v & 0xFF);
			buf[i + 1] = (byte) ((v >>> 8) & 0xFF);
		}
	}

	private static List<String> splitChunks(String text, int maxLen) {
		List<String> out = new ArrayList<>();
		String s = text == null ? "" : text.trim();
		while (s.length() > maxLen) {
			int split = s.lastIndexOf(' ', maxLen);
			if (split <= 0) split = maxLen;
			out.add(s.substring(0, split).trim());
			s = s.substring(split).trim();
		}
		if (!s.isEmpty()) out.add(s);
		return out;
	}

	private static short[] synthesizeChime() {
		// Clean 2-note soft notification ding (C6 -> G6)
		int n1 = Math.round(CHIME_RATE * 0.14f);
		int n2 = Math.round(CHIME_RATE * 0.24f);
		short[] pcm = new short[n1 + n2];
		for (int i = 0; i < n1; i++) {
			float t = i / CHIME_RATE;
			float env = (1.0f - (float) Math.exp(-t / 0.006f)) * (float) Math.exp(-t / 0.08f);
			pcm[i] = (short) Math.round(Math.sin(2.0 * Math.PI * 1046.5 * t) * env * 22000.0);
		}
		for (int i = 0; i < n2; i++) {
			float t = i / CHIME_RATE;
			float env = (1.0f - (float) Math.exp(-t / 0.006f)) * (float) Math.exp(-t / 0.12f);
			pcm[n1 + i] = (short) Math.round(Math.sin(2.0 * Math.PI * 1567.98 * t) * env * 20000.0);
		}
		return pcm;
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
					if (found != null) return found.toAbsolutePath().toString();
				} catch (Throwable ignored) {
				}
			}
		}
		return System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win") ? "ffmpeg.exe" : "ffmpeg";
	}

	@Override
	public void close() {
		stop();
		executor.shutdownNow();
	}
}
