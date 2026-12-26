package com.daffacandi.claritystream.client.music.core;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.jetbrains.annotations.Nullable;

import javax.sound.sampled.AudioFormat;
import javax.sound.sampled.AudioSystem;
import javax.sound.sampled.SourceDataLine;
import java.io.BufferedInputStream;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.text.NumberFormat;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * Built-in lightweight local HTTP Webhook receiver for SociaBuzz Tribe donations
 * (POST http://localhost:21214/sociabuzz) using Java 21's standard HttpServer.
 */
public final class SociaBuzzManager implements AutoCloseable {
	private static final SociaBuzzManager INSTANCE = new SociaBuzzManager();
	private static final int PORT = 21214;
	private static final int MAX_HISTORY = 15;
	private static final long ALERT_DURATION_MS = 6000L;
	private static final Gson GSON = new Gson();
	private static final Pattern YT_URL_PATTERN = Pattern.compile("(https?://(?:www\\.|m\\.)?(?:youtube\\.com/watch\\?v=|youtu\\.be/)[A-Za-z0-9_\\-]+)");
	private static final Pattern TUNNEL_URL_PATTERN = Pattern.compile("(https://[a-zA-Z0-9\\-]+\\.trycloudflare\\.com)");

	public static final int VIDEO_W = 160;
	public static final int VIDEO_H = 90;
	private static final int VIDEO_FRAME_BYTES = VIDEO_W * VIDEO_H * 4;

	private final Deque<DonationAlert> history = new ArrayDeque<>(MAX_HISTORY);
	private final AtomicReference<List<DonationAlert>> historyRef = new AtomicReference<>(List.of());
	private final AtomicReference<DonationAlert> activeAlertRef = new AtomicReference<>(null);
	private final AtomicReference<byte[]> latestVideoFrame = new AtomicReference<>(null);
	private final ExecutorService mediaExecutor = Executors.newSingleThreadExecutor(r -> {
		Thread t = new Thread(r, "Clarity-MediaShare");
		t.setDaemon(true);
		return t;
	});
	private final ExecutorService videoExecutor = Executors.newSingleThreadExecutor(r -> {
		Thread t = new Thread(r, "Clarity-MediaShare-Video");
		t.setDaemon(true);
		return t;
	});
	private final ExecutorService tunnelExecutor = Executors.newSingleThreadExecutor(r -> {
		Thread t = new Thread(r, "Clarity-Cloudflared");
		t.setDaemon(true);
		return t;
	});
	private final AtomicBoolean mediaStop = new AtomicBoolean(false);

	@Nullable
	private HttpServer server;
	@Nullable
	private volatile Process tunnelProcess;
	@Nullable
	private volatile Process mediaYtDlp;
	@Nullable
	private volatile Process mediaFfmpeg;
	@Nullable
	private volatile Process videoFfmpeg;
	@Nullable
	private volatile SourceDataLine mediaLine;
	@Nullable
	private volatile String publicWebhookUrl;
	private volatile boolean listening = false;
	private volatile boolean hudEnabled = true;
	private volatile boolean mediaShareEnabled = true;
	private volatile boolean mediaPlaying = false;
	private volatile boolean queuePaused = false;
	private volatile long mediaStartedAtMs = 0L;
	private volatile long mediaDurationMs = 30000L;
	private volatile String activeMediaTitle = "";
	private volatile String statusText = "Stopped";

	private SociaBuzzManager() {
	}

	public static SociaBuzzManager get() {
		return INSTANCE;
	}

	public record DonationAlert(String supporter, String amountText, String message, long timestampMs, long amountRaw, String mediaUrl) {
		public DonationAlert(String supporter, String amountText, String message, long timestampMs) {
			this(supporter, amountText, message, timestampMs, 0L, "");
		}
	}

	public boolean isQueuePaused() {
		return queuePaused;
	}

	public void toggleQueuePaused() {
		queuePaused = !queuePaused;
	}

	public float mediaProgress() {
		if (!mediaPlaying || mediaStartedAtMs <= 0L || mediaDurationMs <= 0L) return 0.0f;
		long elapsed = Math.max(0L, System.currentTimeMillis() - mediaStartedAtMs);
		return Math.min(1.0f, (float) elapsed / (float) mediaDurationMs);
	}

	public boolean isTtsSpeaking() {
		return com.daffacandi.claritystream.client.music.audio.DonationTtsEngine.get().isSpeaking();
	}

	public boolean isListening() {
		return listening;
	}

	public boolean isHudEnabled() {
		return hudEnabled;
	}

	public void toggleHud() {
		hudEnabled = !hudEnabled;
	}

	public boolean isMediaShareEnabled() {
		return mediaShareEnabled;
	}

	public void toggleMediaShare() {
		mediaShareEnabled = !mediaShareEnabled;
		if (!mediaShareEnabled) {
			skipMediaShare();
		}
	}

	public boolean isMediaPlaying() {
		return mediaPlaying;
	}

	public String activeMediaTitle() {
		return activeMediaTitle;
	}

	@Nullable
	public byte[] pollVideoFrame() {
		return latestVideoFrame.getAndSet(null);
	}

	public void skipMediaShare() {
		mediaStop.set(true);
		mediaPlaying = false;
		latestVideoFrame.set(null);
		SourceDataLine l = mediaLine;
		if (l != null) {
			try {
				l.stop();
				l.flush();
				l.close();
			} catch (Throwable ignored) {
			}
			mediaLine = null;
		}
		if (mediaYtDlp != null) {
			mediaYtDlp.destroyForcibly();
			mediaYtDlp = null;
		}
		if (mediaFfmpeg != null) {
			mediaFfmpeg.destroyForcibly();
			mediaFfmpeg = null;
		}
		if (videoFfmpeg != null) {
			videoFfmpeg.destroyForcibly();
			videoFfmpeg = null;
		}
	}

	public String status() {
		return statusText;
	}

	public String webhookUrl() {
		return publicWebhookUrl != null ? publicWebhookUrl : "http://localhost:" + PORT + "/sociabuzz";
	}

	public boolean hasPublicUrl() {
		return publicWebhookUrl != null;
	}

	public List<DonationAlert> history() {
		return historyRef.get();
	}

	@Nullable
	public DonationAlert activeAlert() {
		DonationAlert cur = activeAlertRef.get();
		if (cur == null) {
			return null;
		}
		if (System.currentTimeMillis() - cur.timestampMs() > ALERT_DURATION_MS) {
			activeAlertRef.compareAndSet(cur, null);
			return null;
		}
		return cur;
	}

	public void startServer() {
		if (listening) {
			return;
		}
		try {
			HttpServer srv = HttpServer.create(new InetSocketAddress("127.0.0.1", PORT), 0);
			srv.createContext("/sociabuzz", this::handleWebhook);
			srv.setExecutor(Executors.newSingleThreadExecutor(r -> {
				Thread t = new Thread(r, "Clarity-SociaBuzz-Webhook");
				t.setDaemon(true);
				return t;
			}));
			srv.start();
			server = srv;
			listening = true;
			publicWebhookUrl = null;
			statusText = "Starting tunnel...";
			tunnelExecutor.submit(this::runCloudflareTunnel);
		} catch (IOException e) {
			statusText = "Port " + PORT + " busy";
		}
	}

	public void stopServer() {
		listening = false;
		publicWebhookUrl = null;
		statusText = "Stopped";
		Process tp = tunnelProcess;
		if (tp != null) {
			tp.destroyForcibly();
			tunnelProcess = null;
		}
		if (server != null) {
			server.stop(0);
			server = null;
		}
	}

	private void runCloudflareTunnel() {
		try {
			Path bin = ensureCloudflared();
			if (bin == null || !listening) {
				if (listening) {
					statusText = "Local only (tunnel err)";
				}
				return;
			}
			ProcessBuilder pb = new ProcessBuilder(
					bin.toAbsolutePath().toString(),
					"tunnel", "--no-autoupdate", "--url", "http://127.0.0.1:" + PORT
			);
			pb.redirectErrorStream(true);
			Process p = pb.start();
			tunnelProcess = p;

			try (BufferedReader br = new BufferedReader(new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8))) {
				String line;
				while (listening && (line = br.readLine()) != null) {
					if (publicWebhookUrl == null) {
						Matcher m = TUNNEL_URL_PATTERN.matcher(line);
						if (m.find()) {
							publicWebhookUrl = m.group(1) + "/sociabuzz";
							statusText = "Online! Copy URL";
						}
					}
				}
			}
		} catch (Throwable t) {
			if (listening) {
				statusText = "Tunnel error";
			}
		}
	}

	@Nullable
	private Path ensureCloudflared() {
		String localAppData = System.getenv("LOCALAPPDATA");
		Path dir = localAppData != null ? Path.of(localAppData, "clarity-tools") : Path.of("clarity-tools");
		boolean isWin = System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win");
		Path bin = dir.resolve(isWin ? "cloudflared.exe" : "cloudflared");
		if (Files.isRegularFile(bin)) {
			return bin;
		}
		if (!isWin) {
			return Path.of("cloudflared");
		}
		try {
			statusText = "Downloading tunnel...";
			Files.createDirectories(dir);
			HttpClient client = HttpClient.newBuilder()
					.connectTimeout(Duration.ofSeconds(10))
					.followRedirects(HttpClient.Redirect.NORMAL)
					.build();
			HttpRequest req = HttpRequest.newBuilder(
					URI.create("https://github.com/cloudflare/cloudflared/releases/latest/download/cloudflared-windows-amd64.exe"))
					.timeout(Duration.ofSeconds(120))
					.GET()
					.build();
			HttpResponse<InputStream> resp = client.send(req, HttpResponse.BodyHandlers.ofInputStream());
			if (resp.statusCode() != 200) {
				return null;
			}
			Path tmp = dir.resolve("cloudflared.tmp");
			try (InputStream in = resp.body()) {
				Files.copy(in, tmp, StandardCopyOption.REPLACE_EXISTING);
			}
			Files.move(tmp, bin, StandardCopyOption.REPLACE_EXISTING);
			return bin;
		} catch (Throwable ignored) {
			return null;
		}
	}

	public void triggerTestAlert() {
		pushDonation("ViewerTest", "Rp 25.000", "Semangat live streaming-nya!", 25000L, "", true, null);
	}

	public void triggerTestMediaShare() {
		activeMediaTitle = "Alan Walker - Force";
		String testUrl = "https://www.youtube.com/watch?v=lqYQXIt4SpA";
		pushDonation("MediaTester", "IDR 50.000", "Sukses selalu ya!", 50000L, testUrl, true, null);
		if (mediaShareEnabled && !queuePaused) {
			playMediaShare(testUrl);
		}
	}

	public void replayDonation(DonationAlert item) {
		if (item == null) return;
		boolean hasMedia = item.mediaUrl() != null && !item.mediaUrl().isBlank();
		pushDonation(item.supporter(), item.amountText(), item.message(), item.amountRaw(), item.mediaUrl(), false,
				(hasMedia && mediaShareEnabled && !queuePaused) ? () -> {
					activeMediaTitle = "MediaShare Replay";
					playMediaShare(item.mediaUrl());
				} : null);
	}

	private void handleWebhook(HttpExchange exchange) throws IOException {
		if (!"POST".equalsIgnoreCase(exchange.getRequestMethod())) {
			sendResponse(exchange, 200, "Clarity SociaBuzz Webhook Ready");
			return;
		}
		byte[] bodyBytes = exchange.getRequestBody().readAllBytes();
		String body = new String(bodyBytes, StandardCharsets.UTF_8);
		try {
			JsonObject obj = GSON.fromJson(body, JsonObject.class);
			if (obj != null) {
				String supporter = optStr(obj, "supporter_name", optStr(obj, "supporter", "Anonymous"));
				String currency = optStr(obj, "currency", "Rp");
				long amountRaw = obj.has("amount_raw") && !obj.get("amount_raw").isJsonNull()
						? obj.get("amount_raw").getAsLong()
						: (obj.has("amount") && !obj.get("amount").isJsonNull() ? obj.get("amount").getAsLong() : 0L);
				String formattedAmt = amountRaw > 0
						? currency + " " + NumberFormat.getIntegerInstance(Locale.GERMANY).format(amountRaw)
						: optStr(obj, "amount_formatted", currency);
				String message = optStr(obj, "message", "");
				String mediaUrl = optStr(obj, "media_share_url", optStr(obj, "youtube_url", optStr(obj, "url", "")));
				if (mediaUrl.isEmpty() && !message.isEmpty()) {
					Matcher m = YT_URL_PATTERN.matcher(message);
					if (m.find()) {
						mediaUrl = m.group(1);
					}
				}
				final String finalMediaUrl = mediaUrl;
				final boolean shouldPlayMedia = mediaShareEnabled && !queuePaused && !finalMediaUrl.isEmpty();
				if (shouldPlayMedia) {
					activeMediaTitle = optStr(obj, "media_title", "YouTube MediaShare");
				}
				pushDonation(supporter, formattedAmt, message, amountRaw, finalMediaUrl, true,
						shouldPlayMedia ? () -> playMediaShare(finalMediaUrl) : null);
			}
			sendResponse(exchange, 200, "{\"ok\":true}");
		} catch (Throwable t) {
			sendResponse(exchange, 400, "{\"ok\":false}");
		}
	}

	private void pushDonation(String supporter, String amountText, String message, long amountRaw,
							  String mediaUrl, boolean countForGoal, @Nullable Runnable afterTts) {
		DonationAlert alert = new DonationAlert(supporter, amountText, message, System.currentTimeMillis(),
				Math.max(0L, amountRaw), mediaUrl == null ? "" : mediaUrl);
		activeAlertRef.set(alert);
		synchronized (history) {
			if (history.size() >= MAX_HISTORY) {
				history.removeFirst();
			}
			history.addLast(alert);
			historyRef.set(List.copyOf(history));
		}
		if (countForGoal && amountRaw > 0L) {
			MusicConfig cfg = MusicConfig.get();
			cfg.goalCurrent = Math.max(0L, cfg.goalCurrent + amountRaw);
			cfg.save();
		}
		com.daffacandi.claritystream.client.music.audio.DonationTtsEngine.get()
				.playDonation(supporter, amountText, message, afterTts);
	}

	private static void sendResponse(HttpExchange exchange, int code, String body) throws IOException {
		byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
		exchange.getResponseHeaders().set("Content-Type", "application/json");
		exchange.sendResponseHeaders(code, bytes.length);
		exchange.getResponseBody().write(bytes);
		exchange.close();
	}

	private static String optStr(JsonObject o, String key, String fallback) {
		return o.has(key) && !o.get(key).isJsonNull() ? o.get(key).getAsString() : fallback;
	}

	@Nullable
	private volatile String cachedTestStreamUrl;

	private void playMediaShare(String youtubeUrl) {
		skipMediaShare();
		mediaExecutor.submit(() -> {
			String ytDlp = findTool("yt-dlp.exe", "yt-dlp");
			String ffmpeg = findTool("ffmpeg.exe", "ffmpeg");
			mediaStop.set(false);
			mediaPlaying = true;
			mediaStartedAtMs = System.currentTimeMillis();
			mediaDurationMs = 30000L;
			SourceDataLine line = null;
			Process ff = null;
			try {
				String streamUrl = null;
				if (ytDlp != null && ffmpeg != null) {
					streamUrl = "https://www.youtube.com/watch?v=lqYQXIt4SpA".equals(youtubeUrl) ? cachedTestStreamUrl : null;
					if (streamUrl == null) {
						try {
							Process urlProc = new ProcessBuilder(
									ytDlp, "--no-warnings", "--socket-timeout", "6", "-f", "best[height<=360]/best", "-g", youtubeUrl
							).start();
							mediaYtDlp = urlProc;
							try (BufferedReader br = new BufferedReader(new InputStreamReader(urlProc.getInputStream(), StandardCharsets.UTF_8))) {
								streamUrl = br.readLine();
							}
							if (!urlProc.waitFor(15, java.util.concurrent.TimeUnit.SECONDS)) {
			urlProc.destroyForcibly();
		}
							mediaYtDlp = null;
							if (streamUrl != null && streamUrl.startsWith("http")
									&& "https://www.youtube.com/watch?v=lqYQXIt4SpA".equals(youtubeUrl)) {
								cachedTestStreamUrl = streamUrl.trim();
							}
						} catch (Throwable ignored) {
							mediaYtDlp = null;
						}
					}
				}
				if (streamUrl == null || !streamUrl.startsWith("http")) {
					if (!mediaStop.get()) {
						runBuiltInVideoFallback();
					}
					return;
				}
				final String finalUrl = streamUrl.trim();
				videoExecutor.submit(() -> streamMediaVideo(ffmpeg, finalUrl));

				ff = new ProcessBuilder(
						ffmpeg, "-hide_banner", "-loglevel", "error",
						"-analyzeduration", "0", "-probesize", "32768",
						"-i", finalUrl, "-vn",
						"-f", "s16le", "-acodec", "pcm_s16le", "-ar", "44100", "-ac", "2", "pipe:1"
				).start();
				mediaFfmpeg = ff;

				AudioFormat fmt = new AudioFormat(44100, 16, 2, true, false);
				line = AudioSystem.getSourceDataLine(fmt);
				line.open(fmt, 131072);
				line.start();
				mediaLine = line;

				byte[] buf = new byte[8192];
				try (BufferedInputStream in = new BufferedInputStream(ff.getInputStream(), 131072)) {
					int read;
					while (!mediaStop.get() && (read = in.read(buf, 0, buf.length)) >= 0) {
						line.write(buf, 0, read);
					}
					if (!mediaStop.get()) {
						line.drain();
					}
				}
			} catch (Throwable ignored) {
			} finally {
				mediaStop.set(true);
				mediaPlaying = false;
				latestVideoFrame.set(null);
				if (line != null) {
					line.stop();
					line.flush();
					line.close();
				}
				if (ff != null) ff.destroyForcibly();
				if (videoFfmpeg != null) videoFfmpeg.destroyForcibly();
				mediaYtDlp = null;
				mediaFfmpeg = null;
				videoFfmpeg = null;
				mediaLine = null;
			}
		});
	}

	private void streamMediaVideo(String ffmpeg, String streamUrl) {
		Process vf = null;
		try {
			vf = new ProcessBuilder(
					ffmpeg, "-hide_banner", "-loglevel", "error", "-re",
					"-analyzeduration", "0", "-probesize", "32768",
					"-i", streamUrl,
					"-vf", "scale=" + VIDEO_W + ":" + VIDEO_H + ",fps=15",
					"-f", "rawvideo", "-pix_fmt", "rgba", "pipe:1"
			).start();
			videoFfmpeg = vf;
			byte[] frame = new byte[VIDEO_FRAME_BYTES];
			try (BufferedInputStream in = new BufferedInputStream(vf.getInputStream(), VIDEO_FRAME_BYTES * 2)) {
				while (!mediaStop.get()) {
					int off = 0;
					while (off < VIDEO_FRAME_BYTES) {
						int r = in.read(frame, off, VIDEO_FRAME_BYTES - off);
						if (r < 0) {
							return;
						}
						off += r;
					}
					latestVideoFrame.set(frame.clone());
				}
			}
		} catch (Throwable ignored) {
		} finally {
			if (vf != null) {
				vf.destroyForcibly();
			}
			videoFfmpeg = null;
		}
	}

	private void runBuiltInVideoFallback() {
		byte[] frame = new byte[VIDEO_FRAME_BYTES];
		long startMs = System.currentTimeMillis();
		int tick = 0;
		while (!mediaStop.get() && (System.currentTimeMillis() - startMs) < 8000L) {
			float t = tick * 0.14f;
			int idx = 0;
			for (int y = 0; y < VIDEO_H; y++) {
				float ny = (float) y / VIDEO_H;
				for (int x = 0; x < VIDEO_W; x++) {
					float nx = (float) x / VIDEO_W;
					double wave = Math.sin(nx * 10.0 + t) * Math.cos(ny * 6.0 - t * 0.7);
					int bar = (x / 10) % 16;
					double barH = 0.25 + 0.55 * Math.abs(Math.sin(t * 1.4 + bar * 0.6));
					boolean inBar = (1.0f - ny) < barH && (x % 10) < 7;
					int r = (int) Math.max(12, Math.min(255, 34 + 60 * (0.5 + 0.5 * wave) + (inBar ? 90 : 0)));
					int g = (int) Math.max(18, Math.min(255, 48 + 90 * nx + (inBar ? 110 : 0)));
					int b = (int) Math.max(36, Math.min(255, 96 + 110 * (1.0f - ny) + (inBar ? 60 : 0)));
					frame[idx++] = (byte) r;
					frame[idx++] = (byte) g;
					frame[idx++] = (byte) b;
					frame[idx++] = (byte) 255;
				}
			}
			latestVideoFrame.set(frame.clone());
			tick++;
			try {
				Thread.sleep(66L);
			} catch (InterruptedException e) {
				break;
			}
		}
	}

	@Nullable
	private static String findTool(String winName, String unixName) {
		String localAppData = System.getenv("LOCALAPPDATA");
		if (localAppData != null) {
			Path root = Path.of(localAppData, "ffmpeg");
			if (Files.isDirectory(root)) {
				try (Stream<Path> walk = Files.walk(root, 4)) {
					Path found = walk.filter(Files::isRegularFile)
							.filter(p -> p.getFileName().toString().equalsIgnoreCase(winName))
							.findFirst()
							.orElse(null);
					if (found != null) {
						return found.toAbsolutePath().toString();
					}
				} catch (Throwable ignored) {
				}
			}
		}
		return System.getProperty("os.name", "").toLowerCase().contains("win") ? winName : unixName;
	}

	@Override
	public void close() {
		skipMediaShare();
		com.daffacandi.claritystream.client.music.audio.DonationTtsEngine.get().close();
		mediaExecutor.shutdownNow();
		videoExecutor.shutdownNow();
		stopServer();
		tunnelExecutor.shutdownNow();
		activeAlertRef.set(null);
		synchronized (history) {
			history.clear();
		}
		historyRef.set(List.of());
	}
}
