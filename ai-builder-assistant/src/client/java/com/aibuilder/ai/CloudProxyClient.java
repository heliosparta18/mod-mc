package com.aibuilder.ai;

import com.aibuilder.config.ModConfig;
import com.aibuilder.hud.UiSounds;
import com.aibuilder.local.MiningGuideAndEstimator;
import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.client.Minecraft;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

public final class CloudProxyClient {
	private static final Gson GSON = new Gson();
	private static final HttpClient HTTP = HttpClient.newBuilder()
			.connectTimeout(Duration.ofSeconds(10))
			.build();
	private static final ExecutorService POOL = Executors.newSingleThreadExecutor(r -> {
		Thread t = new Thread(r, "aibuilder-cloud-proxy");
		t.setDaemon(true);
		return t;
	});

	private static final String ON_429 = "Jatah ngobrol hari ini abis, lanjut besok ya—fitur bangunan & mining masih jalan normal!";
	private static final String ON_OFFLINE = "Lagi offline nih, tapi fitur blueprint & panduan mining tetap bisa dipakai.";

	private static volatile int lastRemaining = -1;
	private static volatile boolean quotaExhausted = false;
	private static volatile LocalDate quotaDateUtc = LocalDate.now(ZoneOffset.UTC);
	private static final AtomicBoolean IN_FLIGHT = new AtomicBoolean(false);

	public record ProxyResult(String reply, int remaining, boolean ok) {
	}

	private CloudProxyClient() {
	}

	public static int getLastRemaining() {
		return lastRemaining;
	}

	public static boolean isQuotaExhausted() {
		LocalDate today = LocalDate.now(ZoneOffset.UTC);
		if (!today.equals(quotaDateUtc)) {
			quotaDateUtc = today;
			quotaExhausted = false;
			lastRemaining = -1;
		}
		return quotaExhausted;
	}

	public static String getQuotaResetCountdown() {
		ZonedDateTime nowUtc = ZonedDateTime.now(ZoneOffset.UTC);
		ZonedDateTime nextMidnight = nowUtc.toLocalDate().plusDays(1).atStartOfDay(ZoneOffset.UTC);
		Duration d = Duration.between(nowUtc, nextMidnight);
		return String.format("%02dj %02dm", d.toHours(), d.toMinutesPart());
	}

	public static CompletableFuture<ProxyResult> chatAsync(String message) {
		if (!IN_FLIGHT.compareAndSet(false, true)) {
			return CompletableFuture.completedFuture(new ProxyResult(
					"Masih memproses pertanyaan sebelumnya, tunggu sebentar...", lastRemaining, false));
		}
		ModConfig cfg = ModConfig.get();
		String url = cfg.chatProxyUrl;
		if (url == null || url.isBlank() || url.contains("<URL_WORKER_KAMU>")
				|| (!url.startsWith("http://") && !url.startsWith("https://"))) {
			IN_FLIGHT.set(false);
			quotaExhausted = true;
			String offlineGreeting = MiningGuideAndEstimator.matchOfflineGreeting(message);
			return CompletableFuture.completedFuture(new ProxyResult(
					offlineGreeting != null ? offlineGreeting : ON_OFFLINE, -1, false));
		}

		Minecraft mc = Minecraft.getInstance();
		String uuid = mc.player != null ? mc.player.getStringUUID() : mc.getUser().getProfileId().toString();
		JsonObject worldContext = cfg.enableWorldContext ? WorldContextCollector.collectSnapshot() : new JsonObject();

		List<ChatMemory.Message> snap = ChatMemory.get().snapshot();
		JsonArray historyArr = new JsonArray();
		int ctxLimit = Math.max(0, cfg.multiTurnContextCount);
		int endIdx = snap.size();
		if (endIdx > 0 && snap.get(endIdx - 1).isUser() && snap.get(endIdx - 1).content().equals(message)) {
			endIdx--;
		}
		int start = Math.max(0, endIdx - ctxLimit);
		for (int i = start; i < endIdx; i++) {
			ChatMemory.Message m = snap.get(i);
			if ("SYSTEM".equals(m.role())) continue;
			JsonObject item = new JsonObject();
			item.addProperty("role", m.isUser() ? "user" : "assistant");
			item.addProperty("content", m.content());
			historyArr.add(item);
		}

		JsonObject payload = new JsonObject();
		payload.addProperty("uuid", uuid);
		payload.addProperty("message", message);
		payload.add("worldContext", worldContext);
		payload.add("history", historyArr);
		String json = GSON.toJson(payload);

		return CompletableFuture.supplyAsync(() -> {
			try {
				HttpRequest req = HttpRequest.newBuilder(URI.create(url))
						.timeout(Duration.ofSeconds(10))
						.header("Content-Type", "application/json")
						.POST(HttpRequest.BodyPublishers.ofString(json, StandardCharsets.UTF_8))
						.build();

				HttpResponse<String> resp = HTTP.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
				int code = resp.statusCode();
				if (code == 429) {
					lastRemaining = 0;
					quotaExhausted = true;
					quotaDateUtc = LocalDate.now(ZoneOffset.UTC);
					mc.execute(UiSounds::playQuotaExhausted);
					return new ProxyResult(ON_429, 0, false);
				}
				if (code < 200 || code >= 300) {
					ModConfig.lastError = "Worker HTTP " + code + ": " + resp.body();
					String fallback = MiningGuideAndEstimator.matchOfflineGreeting(message);
					return new ProxyResult(fallback != null ? fallback : ON_OFFLINE, lastRemaining, false);
				}
				JsonObject body = JsonParser.parseString(resp.body()).getAsJsonObject();
				String reply = body.has("reply") ? body.get("reply").getAsString() : ON_OFFLINE;
				int remaining = body.has("remaining") ? body.get("remaining").getAsInt() : -1;
				if (remaining >= 0) {
					lastRemaining = remaining;
					quotaExhausted = remaining <= 0;
					quotaDateUtc = LocalDate.now(ZoneOffset.UTC);
					if (quotaExhausted) {
						mc.execute(UiSounds::playQuotaExhausted);
					}
				}
				return new ProxyResult(reply, remaining, true);
			} catch (Exception e) {
				ModConfig.lastError = "Worker network error: " + e.getMessage();
				String fallback = MiningGuideAndEstimator.matchOfflineGreeting(message);
				return new ProxyResult(fallback != null ? fallback : ON_OFFLINE, lastRemaining, false);
			} finally {
				IN_FLIGHT.set(false);
			}
		}, POOL);
	}

	public static void shutdown() {
		POOL.shutdownNow();
	}
}
