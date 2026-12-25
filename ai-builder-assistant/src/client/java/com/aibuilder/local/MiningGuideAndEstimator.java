package com.aibuilder.local;

import com.aibuilder.blueprint.Blueprint;
import com.aibuilder.blueprint.BlueprintManager;
import com.aibuilder.render.OreScanner;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.client.Minecraft;

import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;

public final class MiningGuideAndEstimator {
	private static final Map<String, JsonObject> ORES = new LinkedHashMap<>();
	private static final List<String> GREETING_KEYS = new ArrayList<>();
	private static final List<String> GREETING_RESPONSES = new ArrayList<>();
	private static final Random RNG = new Random();
	private static boolean loaded = false;

	private MiningGuideAndEstimator() {
	}

	private static void ensureLoaded() {
		if (loaded) return;
		loaded = true;
		loadOres();
		loadGreetings();
	}

	private static void loadOres() {
		try (InputStream is = MiningGuideAndEstimator.class.getResourceAsStream("/assets/ai-builder-assistant/data/ores.json")) {
			if (is == null) return;
			JsonObject root = JsonParser.parseReader(new InputStreamReader(is, StandardCharsets.UTF_8)).getAsJsonObject();
			for (Map.Entry<String, JsonElement> e : root.entrySet()) {
				if (e.getValue().isJsonObject()) {
					ORES.put(e.getKey(), e.getValue().getAsJsonObject());
				}
			}
		} catch (Exception ignored) {
		}
	}

	private static void loadGreetings() {
		try (InputStream is = MiningGuideAndEstimator.class.getResourceAsStream("/assets/ai-builder-assistant/data/greetings.json")) {
			if (is == null) return;
			JsonObject root = JsonParser.parseReader(new InputStreamReader(is, StandardCharsets.UTF_8)).getAsJsonObject();
			if (root.has("keywords")) {
				for (JsonElement el : root.getAsJsonArray("keywords")) {
					GREETING_KEYS.add(el.getAsString().toLowerCase(Locale.ROOT));
				}
			}
			if (root.has("responses")) {
				for (JsonElement el : root.getAsJsonArray("responses")) {
					GREETING_RESPONSES.add(el.getAsString());
				}
			}
		} catch (Exception ignored) {
		}
	}

	public static String answerGreeting(String query) {
		Minecraft mc = Minecraft.getInstance();
		String yStr = mc.player != null ? " (Y=" + mc.player.blockPosition().getY() + ")" : "";
		return "Halo! Clarity AI di sini" + yStr + ". Mau cari ore, pasang blueprint, atau tanya soal dunia kamu?";
	}

	public static String answerAboutAi(String query) {
		String q = query == null ? "" : query.toLowerCase(Locale.ROOT);
		if (q.contains("hotkey") || q.contains("tombol")) {
			return "Hotkey Clarity AI: [K] Dashboard, [R] Putar 90°, [PageUp/Down] Layer, [H] Hide/Show Hologram, [J] Pindah Anchor, [U] Undo.";
		}
		if (q.contains("command") || q.contains("perintah")) {
			return "Command Clarity AI: /ai blueprint, /ai finder, /ai settings, /ai f <ore>, /ai l+ / l-, /ai r, /ai mat, /ai save <nama>, /ai panic.";
		}
		if (q.contains("kuota") || q.contains("token")) {
			return "Blueprint, World Finder, Waypoint, Checklist, sapaan & info mod 100% lokal (0 kuota). Kuota 20/hari hanya terpakai saat konsultasi strategi ke Clarity AI.";
		}
		return "Aku Clarity AI, asisten Minecraft lokal-first! Ketik 'buatkan rumah' untuk hologram bangunan, 'cari diamond' untuk World Finder, atau cek Tools, Notes, dan Settings di sidebar kiri.";
	}

	public static String answerMining(String query) {
		ensureLoaded();
		String q = query.toLowerCase(Locale.ROOT);
		OreScanner.detectFromPrompt(q);

		String key = null;
		if (q.contains("diamond") || q.contains("berlian")) key = "diamond";
		else if (q.contains("iron") || q.contains("besi")) key = "iron";
		else if (q.contains("coal") || q.contains("batubara")) key = "coal";
		else if (q.contains("gold") || q.contains("emas")) key = "gold";
		else if (q.contains("netherite") || q.contains("debris")) key = "netherite";
		else if (q.contains("copper") || q.contains("tembaga")) key = "copper";
		else if (q.contains("redstone")) key = "redstone";
		else if (q.contains("lapis")) key = "lapis";
		else if (q.contains("emerald") || q.contains("zamrud")) key = "emerald";

		if (key == null || !ORES.containsKey(key)) {
			return "Panduan Y Optimal: Diamond -59 | Iron 16/232 | Gold -16 | Coal 95 | Netherite 15.";
		}
		JsonObject o = ORES.get(key);
		int optY = o.get("optimal_y").getAsInt();
		JsonArray rng = o.getAsJsonArray("range_y");
		String tool = o.get("min_tool").getAsString().replace('_', ' ');
		String note = o.get("note").getAsString();
		String extra = OreScanner.hasTarget() && !OreScanner.getCachedPositions().isEmpty()
				? " (" + OreScanner.getCachedPositions().size() + " blok terdeteksi di sekitar!)"
				: "";
		return String.format("%s optimal di Y=%d (rentang %d..%d, min %s). %s%s",
				key.toUpperCase(Locale.ROOT), optY, rng.get(0).getAsInt(), rng.get(1).getAsInt(), tool, note, extra);
	}

	public static String answerCraftingOrMaterials(String query) {
		Blueprint bp = BlueprintManager.getActive();
		if (bp != null) {
			List<BlueprintManager.MaterialLine> mats = BlueprintManager.calculateMaterials();
			int missingTotal = mats.stream().mapToInt(BlueprintManager.MaterialLine::missing).sum();
			return "Blueprint '" + bp.name + "' butuh " + mats.size() + " jenis bahan ("
					+ (missingTotal == 0 ? "semua lengkap di inventory!" : "kurang " + missingTotal + " blok. Klik Hitung Bahan.");
		}
		String q = query.toLowerCase(Locale.ROOT);
		if (q.contains("pickaxe") || q.contains("beliung")) return "Resep Pickaxe: 3 material di baris atas + 2 Stick di tengah.";
		if (q.contains("furnace") || q.contains("tungku")) return "Resep Furnace: 8 Cobblestone mengelilingi slot tengah.";
		if (q.contains("chest") || q.contains("peti")) return "Resep Chest: 8 Planks mengelilingi slot tengah.";
		if (q.contains("bed") || q.contains("kasur")) return "Resep Bed: 3 Wool di atas + 3 Planks di bawah.";
		return "Belum ada blueprint aktif. Ketik misalnya 'rumah kayu kecil' lalu klik Hitung Bahan!";
	}

	public static String matchOfflineGreeting(String message) {
		ensureLoaded();
		String m = message.toLowerCase(Locale.ROOT).trim();
		boolean matched = GREETING_KEYS.stream().anyMatch(k -> m.equals(k) || m.startsWith(k + " "));
		if (!matched || GREETING_RESPONSES.isEmpty()) {
			return null;
		}
		Minecraft mc = Minecraft.getInstance();
		int y = mc.player != null ? mc.player.blockPosition().getY() : 64;
		String tpl = GREETING_RESPONSES.get(RNG.nextInt(GREETING_RESPONSES.size()));
		return tpl.replace("{y}", String.valueOf(y));
	}
}
