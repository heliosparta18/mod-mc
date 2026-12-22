package com.aibuilder.hud;

import com.aibuilder.AiBuilderClient;
import com.aibuilder.blueprint.Blueprint;
import com.aibuilder.blueprint.BlueprintManager;
import com.aibuilder.config.ModConfig;
import com.aibuilder.render.OreScanner;
import net.fabricmc.fabric.api.client.rendering.v1.HudRenderCallback;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.Level;

import java.util.ArrayList;
import java.util.List;

public final class MiningHudOverlay {
	private MiningHudOverlay() {
	}

	public static void register() {
		HudRenderCallback.EVENT.register(MiningHudOverlay::onRenderHud);
	}

	private static void onRenderHud(GuiGraphics g, DeltaTracker tracker) {
		ModConfig cfg = ModConfig.get();
		if (!cfg.enabled || !cfg.showMiningHelper || !ModConfig.isSingleplayerAllowed()) {
			return;
		}
		Minecraft mc = Minecraft.getInstance();
		if (mc.player == null || mc.level == null || mc.getDebugOverlay().showDebugScreen()) {
			return;
		}

		BlockPos pos = mc.player.blockPosition();
		Direction dir = mc.player.getDirection();
		String facing = switch (dir) {
			case NORTH -> "N";
			case SOUTH -> "S";
			case EAST -> "E";
			case WEST -> "W";
			default -> dir.getName().toUpperCase();
		};
		String biome = mc.level.getBiome(pos).unwrapKey()
				.map(k -> k.identifier().getPath().replace('_', ' '))
				.orElse("unknown");

		String dimId = mc.level.dimension().identifier().toString();
		String oreHint;
		if (mc.level.dimension() == Level.NETHER) {
			oreHint = "Nether: Ancient Debris Y=15";
		} else if (mc.level.dimension() == Level.END) {
			oreHint = "End Dimension";
		} else {
			oreHint = "Coal Y=95 | Iron Y=15/232 | Gold Y=-16 | Dia Y=-59";
		}

		List<String> lines = new ArrayList<>();
		List<Integer> colors = new ArrayList<>();
		lines.add(String.format("XYZ: %d / %d / %d [%s] (%s)", pos.getX(), pos.getY(), pos.getZ(), facing, biome));
		colors.add(0xFFFFFFFF);
		lines.add(oreHint);
		colors.add(0xFF9BE7FF);

		ModConfig.Waypoint tracked = findActiveWaypoint(cfg, dimId);
		if (tracked != null) {
			if (dimId.equals(tracked.dimension)) {
				double dist = Math.sqrt(pos.distToCenterSqr(tracked.x + 0.5, tracked.y + 0.5, tracked.z + 0.5));
				lines.add(String.format("WP [%s]: %d,%d,%d (%.0fm)", tracked.name, tracked.x, tracked.y, tracked.z, dist));
			} else {
				lines.add(String.format("WP [%s]: dimensi lain", tracked.name));
			}
			colors.add(0xFFFFD580);
		}

		Blueprint bp = BlueprintManager.getActive();
		if (bp != null) {
			String vis = BlueprintManager.isVisible() ? "ON" : "OFF";
			lines.add(String.format("Hologram: %s [%s] %d/%d (%d%%)",
					bp.name, vis, BlueprintManager.getPlacedCount(),
					BlueprintManager.getTotalCount(), BlueprintManager.getProgressPercent()));
			colors.add(0xFFA5F3A0);
		}

		if (OreScanner.hasTarget()) {
			var ores = OreScanner.getCachedPositions();
			String distStr = ores.isEmpty() ? "-"
					: String.format("%.0fm", Math.sqrt(ores.get(0).distSqr(pos)));
			lines.add("Ore Scan [" + OreScanner.getTargetKey() + "]: " + ores.size() + " (terdekat " + distStr + ")");
			colors.add(0xFF66EEFF);
		}

		if (AiBuilderClient.isAiChatMode()) {
			lines.add("AI Chat Mode: ON (ketik langsung di chat)");
			colors.add(0xFFFF88FF);
		}

		int maxW = 0;
		for (String line : lines) {
			maxW = Math.max(maxW, mc.font.width(line));
		}

		int boxW = maxW + 12;
		int boxH = lines.size() * 11 + 8;
		g.fill(6, 6, 6 + boxW, 6 + boxH, 0x8810141C);

		int y = 10;
		for (int i = 0; i < lines.size(); i++) {
			g.drawString(mc.font, lines.get(i), 12, y, colors.get(i), true);
			y += 11;
		}
	}

	private static ModConfig.Waypoint findActiveWaypoint(ModConfig cfg, String dimId) {
		if (cfg.activeWaypoint == null || cfg.activeWaypoint.isBlank()) {
			return null;
		}
		for (ModConfig.Waypoint wp : cfg.waypoints) {
			if (wp.name.equalsIgnoreCase(cfg.activeWaypoint)) {
				return wp;
			}
		}
		return null;
	}
}
