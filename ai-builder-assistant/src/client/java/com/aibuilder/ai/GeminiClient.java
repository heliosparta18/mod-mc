package com.aibuilder.ai;

import com.aibuilder.blueprint.BlueprintManager;
import com.aibuilder.config.ModConfig;
import com.aibuilder.render.OreScanner;
import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

public final class GeminiClient {
	private static final Gson GSON = new Gson();
	private static final HttpClient HTTP = HttpClient.newBuilder()
			.connectTimeout(Duration.ofSeconds(10))
			.build();
	private static final ExecutorService EXECUTOR = Executors.newSingleThreadExecutor(r -> {
		Thread t = new Thread(r, "ai-builder-gemini");
		t.setDaemon(true);
		return t;
	});
	private static final AtomicBoolean IN_FLIGHT = new AtomicBoolean(false);
	private static volatile CompletableFuture<?> activeTask;

	private GeminiClient() {
	}

	public static boolean isBusy() {
		return IN_FLIGHT.get();
	}

	public static void cancelActive() {
		CompletableFuture<?> f = activeTask;
		if (f != null) {
			f.cancel(true);
		}
		IN_FLIGHT.set(false);
	}

	public static void shutdown() {
		cancelActive();
		EXECUTOR.shutdownNow();
	}

	public static void askAsync(String userPrompt) {
		ModConfig cfg = ModConfig.get();
		if (cfg.geminiApiKey == null || cfg.geminiApiKey.isBlank()) {
			sendChat("§c[AI] API key kosong. Isi §fgeminiApiKey §cdi §fconfig/ai-builder-assistant.json§c.");
			return;
		}
		if (!IN_FLIGHT.compareAndSet(false, true)) {
			sendChat("§e[AI] Masih memproses permintaan sebelumnya, tunggu sebentar...");
			return;
		}

		Minecraft mc = Minecraft.getInstance();
		if (mc.player != null) {
			mc.player.displayClientMessage(Component.literal("§b[AI] Berpikir..."), true);
		}
		sendChat("§7[Kamu] §f" + userPrompt);
		OreScanner.detectFromPrompt(userPrompt);

		String contextSnapshot = GameContextBuilder.buildSnapshot();
		String model = cfg.geminiModel;
		String apiKey = cfg.geminiApiKey;
		var history = ChatMemory.get().snapshot();

		activeTask = CompletableFuture.runAsync(() -> {
			try {
				if (!ModConfig.isSingleplayerAllowed()) {
					return;
				}
				String payload = buildPayload(contextSnapshot, history, userPrompt);
				String encodedModel = URLEncoder.encode(model, StandardCharsets.UTF_8);
				String encodedKey = URLEncoder.encode(apiKey, StandardCharsets.UTF_8);
				URI uri = URI.create("https://generativelanguage.googleapis.com/v1beta/models/"
						+ encodedModel + ":generateContent?key=" + encodedKey);

				HttpRequest req = HttpRequest.newBuilder(uri)
						.timeout(Duration.ofSeconds(30))
						.header("Content-Type", "application/json")
						.POST(HttpRequest.BodyPublishers.ofString(payload, StandardCharsets.UTF_8))
						.build();

				HttpResponse<String> resp = HTTP.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
				if (!ModConfig.isSingleplayerAllowed()) {
					return;
				}

				int code = resp.statusCode();
				if (code == 400) {
					sendChat("§c[AI] Request ditolak (400). Periksa nama model: §f" + model);
					return;
				}
				if (code == 401 || code == 403) {
					sendChat("§c[AI] API key tidak valid atau akses ditolak (" + code + ").");
					return;
				}
				if (code == 429) {
					sendChat("§e[AI] Rate limit tercapai (429). Tunggu sebentar lalu coba lagi.");
					return;
				}
				if (code < 200 || code >= 300) {
					sendChat("§c[AI] Gagal menghubungi Gemini (HTTP " + code + ").");
					return;
				}

				String text = extractCandidateText(resp.body());
				ResponseParser.ParsedResult parsed = ResponseParser.parse(text);

				ChatMemory.get().add("user", userPrompt);
				ChatMemory.get().add("model", parsed.chatText());

				mc.execute(() -> {
					if (!ModConfig.isSingleplayerAllowed()) {
						return;
					}
					if (!parsed.chatText().isBlank()) {
						for (String line : parsed.chatText().split("\\R")) {
							if (!line.isBlank()) {
								sendChatDirect("§a[AI] §f" + line);
							}
						}
					}
					if (parsed.blueprintFailed()) {
						sendChatDirect("§e[AI] Blueprint dari AI gagal diparse, hanya menampilkan pesan.");
					} else if (parsed.blueprint() != null && mc.player != null) {
						BlockPos anchor = mc.player.blockPosition().relative(mc.player.getDirection(), 3);
						BlueprintManager.save(parsed.blueprint());
						BlueprintManager.setActive(parsed.blueprint(), anchor);
						String msg = "§b[AI Builder] Blueprint §f" + parsed.blueprint().name
								+ " §7(" + parsed.blueprint().blocks.size() + " blok) aktif di " + anchor.toShortString();
						if (parsed.skippedBlocks() > 0) {
							msg += " §e(" + parsed.skippedBlocks() + " blok tidak valid dilewati)";
						}
						sendChatDirect(msg);
					}
				});
			} catch (Exception e) {
				if (ModConfig.isSingleplayerAllowed()) {
					sendChat("§c[AI] Koneksi gagal atau timeout. Periksa internet Anda.");
				}
			} finally {
				IN_FLIGHT.set(false);
			}
		}, EXECUTOR);
	}

	private static String buildPayload(String contextSnapshot, java.util.List<ChatMemory.Message> history, String userPrompt) {
		String sysText = """
				Kamu adalah asisten AI Minecraft 1.21.11 di dalam game (mode singleplayer).
				Jawab dalam Bahasa Indonesia yang santai, natural, dan ringkas (2-4 kalimat untuk obrolan biasa agar rapi di chat).
				Kuasai mekanik Minecraft 1.21.11 (resep crafting, ketinggian ore, enchant, farm, redstone, tips survival).
				Jika pemain meminta dibuatkan bangunan/struktur, balas dengan penjelasan singkat PLUS tepat satu fenced code block ```blueprint ... ``` berformat JSON valid:
				{"name":"string_snake_case","size":[int_x,int_y,int_z],"blocks":[[dx,dy,dz,"minecraft:block_id"]]}
				Batasi ukuran maksimal 32x32x32 atau 2000 blok dan gunakan hanya block ID vanilla yang valid.
				Konteks pemain saat ini: """ + contextSnapshot;

		JsonObject sysInstruction = new JsonObject();
		JsonArray sysParts = new JsonArray();
		JsonObject sysPart = new JsonObject();
		sysPart.addProperty("text", sysText);
		sysParts.add(sysPart);
		sysInstruction.add("parts", sysParts);

		JsonArray contents = new JsonArray();
		for (ChatMemory.Message msg : history) {
			contents.add(makeContent(msg.role(), msg.text()));
		}
		contents.add(makeContent("user", userPrompt));

		JsonObject root = new JsonObject();
		root.add("systemInstruction", sysInstruction);
		root.add("contents", contents);
		return GSON.toJson(root);
	}

	private static JsonObject makeContent(String role, String text) {
		JsonObject obj = new JsonObject();
		obj.addProperty("role", "model".equals(role) ? "model" : "user");
		JsonArray parts = new JsonArray();
		JsonObject p = new JsonObject();
		p.addProperty("text", text);
		parts.add(p);
		obj.add("parts", parts);
		return obj;
	}

	private static String extractCandidateText(String body) {
		JsonObject root = JsonParser.parseString(body).getAsJsonObject();
		JsonArray candidates = root.getAsJsonArray("candidates");
		if (candidates == null || candidates.isEmpty()) {
			return "";
		}
		JsonObject content = candidates.get(0).getAsJsonObject().getAsJsonObject("content");
		if (content == null) {
			return "";
		}
		JsonArray parts = content.getAsJsonArray("parts");
		if (parts == null || parts.isEmpty()) {
			return "";
		}
		StringBuilder sb = new StringBuilder();
		for (var el : parts) {
			JsonObject part = el.getAsJsonObject();
			if (part.has("text")) {
				sb.append(part.get("text").getAsString());
			}
		}
		return sb.toString();
	}

	private static void sendChat(String text) {
		Minecraft mc = Minecraft.getInstance();
		mc.execute(() -> sendChatDirect(text));
	}

	private static void sendChatDirect(String text) {
		Minecraft mc = Minecraft.getInstance();
		if (mc.player != null) {
			mc.player.displayClientMessage(Component.literal(text), false);
		}
	}
}
