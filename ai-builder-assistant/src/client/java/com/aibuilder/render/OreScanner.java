package com.aibuilder.render;

import com.aibuilder.config.ModConfig;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Set;

public final class OreScanner {
	private static String targetKey = "";
	private static List<BlockPos> cachedPositions = Collections.emptyList();

	private OreScanner() {
	}

	public static boolean hasTarget() {
		return targetKey != null && !targetKey.isEmpty();
	}

	public static String getTargetKey() {
		return targetKey;
	}

	public static List<BlockPos> getCachedPositions() {
		return cachedPositions;
	}

	public static void clear() {
		targetKey = "";
		cachedPositions = Collections.emptyList();
	}

	public static void setTarget(String key) {
		if (key == null || key.isBlank() || key.equalsIgnoreCase("clear") || key.equalsIgnoreCase("off")) {
			clear();
			return;
		}
		targetKey = key.toLowerCase(Locale.ROOT);
		scanNow();
	}

	public static void detectFromPrompt(String prompt) {
		if (prompt == null) return;
		String p = prompt.toLowerCase(Locale.ROOT);
		if (p.contains("stop scan") || p.contains("matikan scan") || p.contains("hapus scan")) {
			clear();
			return;
		}
		if (p.contains("diamond") || p.contains("berlian")) setTarget("diamond");
		else if (p.contains("iron") || p.contains("besi")) setTarget("iron");
		else if (p.contains("coal") || p.contains("batubara") || p.contains("batu bara")) setTarget("coal");
		else if (p.contains("gold") || p.contains("emas")) setTarget("gold");
		else if (p.contains("emerald") || p.contains("zamrud")) setTarget("emerald");
		else if (p.contains("redstone")) setTarget("redstone");
		else if (p.contains("lapis")) setTarget("lapis");
		else if (p.contains("copper") || p.contains("tembaga")) setTarget("copper");
		else if (p.contains("debris") || p.contains("netherite")) setTarget("debris");
	}

	public static void scanNow() {
		if (!hasTarget() || !ModConfig.isSingleplayerAllowed()) {
			cachedPositions = Collections.emptyList();
			return;
		}
		Minecraft mc = Minecraft.getInstance();
		if (mc.level == null || mc.player == null) {
			cachedPositions = Collections.emptyList();
			return;
		}
		Set<Block> targets = blocksForKey(targetKey);
		if (targets.isEmpty()) {
			cachedPositions = Collections.emptyList();
			return;
		}

		BlockPos center = mc.player.blockPosition();
		int r = Math.min(ModConfig.get().renderDistance, 24);
		int minY = Math.max(mc.level.getMinY(), center.getY() - r);
		int maxY = Math.min(mc.level.getMaxY() - 1, center.getY() + r);

		List<BlockPos> found = new ArrayList<>();
		BlockPos.MutableBlockPos cursor = new BlockPos.MutableBlockPos();
		for (int x = center.getX() - r; x <= center.getX() + r; x++) {
			for (int z = center.getZ() - r; z <= center.getZ() + r; z++) {
				for (int y = minY; y <= maxY; y++) {
					cursor.set(x, y, z);
					if (targets.contains(mc.level.getBlockState(cursor).getBlock())) {
						found.add(cursor.immutable());
					}
				}
			}
		}
		found.sort(Comparator.comparingDouble(p -> p.distSqr(center)));
		if (found.size() > 64) {
			found = new ArrayList<>(found.subList(0, 64));
		}
		cachedPositions = found;
	}

	public static int getColor() {
		return switch (targetKey) {
			case "diamond" -> 0xEE33EEFF;
			case "iron" -> 0xEED8AF93;
			case "coal" -> 0xEE666666;
			case "gold" -> 0xEEFFD700;
			case "emerald" -> 0xEE33FF66;
			case "redstone" -> 0xEEFF3333;
			case "lapis" -> 0xEE3366FF;
			case "copper" -> 0xEEE07040;
			case "debris" -> 0xEEB84A27;
			default -> 0xEEFFFFFF;
		};
	}

	public static String summaryForContext() {
		if (!hasTarget()) {
			return "tidak ada scan aktif";
		}
		Minecraft mc = Minecraft.getInstance();
		if (mc.player == null || cachedPositions.isEmpty()) {
			return targetKey + " tidak ditemukan dalam radius 24 blok";
		}
		BlockPos playerPos = mc.player.blockPosition();
		StringBuilder sb = new StringBuilder(targetKey).append(" (").append(cachedPositions.size()).append(" ditemukan, terdekat: ");
		int limit = Math.min(3, cachedPositions.size());
		for (int i = 0; i < limit; i++) {
			BlockPos p = cachedPositions.get(i);
			double d = Math.sqrt(p.distSqr(playerPos));
			if (i > 0) sb.append(", ");
			sb.append(p.getX()).append(",").append(p.getY()).append(",").append(p.getZ())
					.append(String.format(" (%.0fm)", d));
		}
		sb.append(")");
		return sb.toString();
	}

	private static Set<Block> blocksForKey(String key) {
		return switch (key) {
			case "diamond" -> Set.of(Blocks.DIAMOND_ORE, Blocks.DEEPSLATE_DIAMOND_ORE);
			case "iron" -> Set.of(Blocks.IRON_ORE, Blocks.DEEPSLATE_IRON_ORE);
			case "coal" -> Set.of(Blocks.COAL_ORE, Blocks.DEEPSLATE_COAL_ORE);
			case "gold" -> Set.of(Blocks.GOLD_ORE, Blocks.DEEPSLATE_GOLD_ORE, Blocks.NETHER_GOLD_ORE);
			case "emerald" -> Set.of(Blocks.EMERALD_ORE, Blocks.DEEPSLATE_EMERALD_ORE);
			case "redstone" -> Set.of(Blocks.REDSTONE_ORE, Blocks.DEEPSLATE_REDSTONE_ORE);
			case "lapis" -> Set.of(Blocks.LAPIS_ORE, Blocks.DEEPSLATE_LAPIS_ORE);
			case "copper" -> Set.of(Blocks.COPPER_ORE, Blocks.DEEPSLATE_COPPER_ORE);
			case "debris" -> Set.of(Blocks.ANCIENT_DEBRIS);
			default -> Set.of();
		};
	}
}
