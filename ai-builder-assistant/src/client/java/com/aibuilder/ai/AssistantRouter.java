package com.aibuilder.ai;

import com.aibuilder.blueprint.Blueprint;
import com.aibuilder.blueprint.BlueprintLoader;
import com.aibuilder.blueprint.BlueprintManager;
import com.aibuilder.blueprint.BlueprintRegistry;
import com.aibuilder.blueprint.ParametricBlueprintGenerator;
import com.aibuilder.config.ModConfig;
import com.aibuilder.config.WorldStorageManager;
import com.aibuilder.local.KeywordIntentParser;
import com.aibuilder.local.MiningGuideAndEstimator;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import org.jetbrains.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Locale;
import java.util.concurrent.CompletableFuture;

public final class AssistantRouter {
	private static final Logger LOGGER = LoggerFactory.getLogger("ai-builder-assistant");
	public record RouteResult(
			String text,
			String sourceTag,
			@Nullable String blueprintId,
			boolean fromCloud
	) {
	}

	private AssistantRouter() {
	}

	public static CompletableFuture<RouteResult> handleInput(String input) {
		KeywordIntentParser.Intent intent = KeywordIntentParser.classify(input);
		ModConfig cfg = ModConfig.get();
		if (cfg.enableDebugLogs) {
			LOGGER.info("[AI Router] intent={} input={}", intent, input);
		}

		if (intent == KeywordIntentParser.Intent.GREETING) {
			return CompletableFuture.completedFuture(new RouteResult(
					MiningGuideAndEstimator.answerGreeting(input), "LOCAL_CHAT", null, false));
		}

		if (intent == KeywordIntentParser.Intent.ABOUT_AI) {
			return CompletableFuture.completedFuture(new RouteResult(
					MiningGuideAndEstimator.answerAboutAi(input), "LOCAL_CHAT", null, false));
		}

		if (intent == KeywordIntentParser.Intent.WAYPOINT) {
			return CompletableFuture.completedFuture(handleWaypoint(input, cfg));
		}

		if (intent == KeywordIntentParser.Intent.LAYER_CONTROL) {
			return CompletableFuture.completedFuture(handleLayerControl(input));
		}

		if (intent == KeywordIntentParser.Intent.BLUEPRINT) {
			if (!ModConfig.isSingleplayerAllowed() || !cfg.enableLocalHologram) {
				return CompletableFuture.completedFuture(new RouteResult(
						"Hologram preview dinonaktifkan di Multiplayer (atau dimatikan di config).",
						"ERROR", null, false));
			}
			BlueprintLoader.LoadedBlueprint matched = BlueprintRegistry.fuzzyMatch(input);
			Blueprint bp = matched != null ? matched.blueprint() : ParametricBlueprintGenerator.generateFromText(input);
			String displayTitle = matched != null ? matched.name() : bp.name;

			Minecraft mc = Minecraft.getInstance();
			BlockPos anchor = mc.player != null
					? mc.player.blockPosition().relative(mc.player.getDirection(), 3)
					: BlockPos.ZERO;
			mc.execute(() -> {
				BlueprintManager.save(bp);
				BlueprintManager.setActive(bp, anchor);
			});
			String msg = String.format("Blueprint '%s' (%dx%dx%d, %d blok) dipasang di %s!",
					displayTitle, bp.size[0], bp.size[1], bp.size[2], bp.blocks.size(), anchor.toShortString());
			return CompletableFuture.completedFuture(new RouteResult(msg, "LOCAL_BUILD", bp.name, false));
		}

		if (intent == KeywordIntentParser.Intent.MINING) {
			if (!cfg.enableMiningGuide) {
				return CompletableFuture.completedFuture(new RouteResult("Panduan mining dimatikan di config.", "ERROR", null, false));
			}
			String ans = MiningGuideAndEstimator.answerMining(input);
			return CompletableFuture.completedFuture(new RouteResult(ans, "LOCAL_FINDER", null, false));
		}

		if (intent == KeywordIntentParser.Intent.CRAFTING) {
			String ans = MiningGuideAndEstimator.answerCraftingOrMaterials(input);
			Blueprint active = BlueprintManager.getActive();
			return CompletableFuture.completedFuture(new RouteResult(ans, "LOCAL_BUILD", active != null ? active.name : null, false));
		}

		if (CloudProxyClient.isQuotaExhausted()) {
			return CompletableFuture.completedFuture(new RouteResult(
					"Kuota ngobrol hari ini habis (reset " + CloudProxyClient.getQuotaResetCountdown()
							+ "). Perintah build rumah & World Finder tetap aktif gratis!",
					"ERROR", null, false));
		}

		return CloudProxyClient.chatAsync(input).thenApply(res -> {
			String txt = res.remaining() >= 0
					? res.reply() + " (Sisa kuota: " + res.remaining() + "/20)"
					: res.reply();
			return new RouteResult(txt, res.ok() ? "CLOUD" : "ERROR", null, true);
		});
	}

	private static RouteResult handleWaypoint(String input, ModConfig cfg) {
		Minecraft mc = Minecraft.getInstance();
		if (mc.player == null || mc.level == null) {
			return new RouteResult("Masuk ke world dulu untuk atur waypoint.", "ERROR", null, false);
		}
		String low = input.toLowerCase(Locale.ROOT);
		if (low.contains("list") || low.contains("daftar")) {
			if (cfg.waypoints.isEmpty()) {
				return new RouteResult("Belum ada waypoint tersimpan.", "LOCAL_FINDER", null, false);
			}
			StringBuilder sb = new StringBuilder("Waypoint: ");
			for (int i = 0; i < cfg.waypoints.size(); i++) {
				ModConfig.Waypoint w = cfg.waypoints.get(i);
				if (i > 0) sb.append(", ");
				sb.append(w.name).append(" (").append(w.x).append(",").append(w.y).append(",").append(w.z).append(")");
			}
			return new RouteResult(sb.toString(), "LOCAL_FINDER", null, false);
		}
		if (low.contains("hapus") || low.contains("remove") || low.contains("delete")) {
			String target = cfg.activeWaypoint;
			boolean removed = cfg.waypoints.removeIf(w -> low.contains(w.name.toLowerCase(Locale.ROOT)) || w.name.equalsIgnoreCase(target));
			if (removed) {
				cfg.activeWaypoint = cfg.waypoints.isEmpty() ? "" : cfg.waypoints.get(0).name;
				cfg.save();
				WorldStorageManager.saveWaypoints();
				return new RouteResult("Waypoint dihapus.", "LOCAL_FINDER", null, false);
			}
			return new RouteResult("Waypoint tidak ditemukan.", "LOCAL_FINDER", null, false);
		}

		String name = low.contains("base") || low.contains("rumah") || low.contains("markas")
				? "base"
				: "wp-" + (cfg.waypoints.size() + 1);
		BlockPos pos = mc.player.blockPosition();
		String dim = mc.level.dimension().identifier().toString();
		mc.execute(() -> {
			cfg.waypoints.removeIf(w -> w.name.equalsIgnoreCase(name));
			cfg.waypoints.add(new ModConfig.Waypoint(name, dim, pos.getX(), pos.getY(), pos.getZ()));
			cfg.activeWaypoint = name;
			cfg.save();
			WorldStorageManager.saveWaypoints();
		});
		return new RouteResult("Waypoint '" + name + "' disimpan di " + pos.getX() + ", " + pos.getY() + ", " + pos.getZ() + ".", "LOCAL_FINDER", null, false);
	}

	private static RouteResult handleLayerControl(String input) {
		Blueprint active = BlueprintManager.getActive();
		if (active == null) {
			return new RouteResult("Belum ada blueprint aktif. Buat atau pilih blueprint dulu.", "ERROR", null, false);
		}
		String low = input.toLowerCase(Locale.ROOT);
		Minecraft mc = Minecraft.getInstance();
		if (low.contains("putar") || low.contains("rotate") || low.contains("90")) {
			mc.execute(BlueprintManager::rotate90);
			int nextRot = (BlueprintManager.getRotation() + 90) % 360;
			return new RouteResult("Hologram diputar ke " + nextRot + "°.", "LOCAL_BUILD", active.name, false);
		}
		if (low.contains("lock") || low.contains("kunci")) {
			boolean nextLock = !BlueprintManager.isLocked();
			mc.execute(BlueprintManager::toggleLocked);
			return new RouteResult(nextLock ? "Posisi hologram dikunci." : "Kunci hologram dibuka.", "LOCAL_BUILD", active.name, false);
		}
		if (low.contains("all") || low.contains("semua") || low.contains("mode layer")) {
			boolean nextMode = !BlueprintManager.isLayerOnly();
			mc.execute(BlueprintManager::toggleLayerMode);
			return new RouteResult(nextMode ? "Mode per-layer aktif (Y=" + BlueprintManager.getCurrentLayer() + ")." : "Menampilkan semua layer.", "LOCAL_BUILD", active.name, false);
		}
		if (low.contains("prev") || low.contains("turun") || low.contains("bawah") || low.contains("sebelum")) {
			mc.execute(BlueprintManager::prevLayer);
			return new RouteResult("Turun ke layer sebelumnya.", "LOCAL_BUILD", active.name, false);
		}
		if (low.contains("geser") || low.contains("nudge")) {
			int dx = low.contains("timur") || low.contains("kanan") ? 1 : (low.contains("barat") || low.contains("kiri") ? -1 : 0);
			int dz = low.contains("selatan") || low.contains("mundur") ? 1 : (low.contains("utara") || low.contains("maju") ? -1 : 0);
			int dy = low.contains("atas") ? 1 : (low.contains("bawah") ? -1 : 0);
			if (dx == 0 && dy == 0 && dz == 0) dx = 1;
			final int fdx = dx, fdy = dy, fdz = dz;
			mc.execute(() -> BlueprintManager.nudge(fdx, fdy, fdz));
			return new RouteResult("Hologram digeser (" + dx + "," + dy + "," + dz + ").", "LOCAL_BUILD", active.name, false);
		}
		mc.execute(BlueprintManager::nextLayer);
		return new RouteResult("Naik ke layer berikutnya.", "LOCAL_BUILD", active.name, false);
	}
}
