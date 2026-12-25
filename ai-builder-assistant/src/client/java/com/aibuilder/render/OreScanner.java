package com.aibuilder.render;

import com.aibuilder.config.ModConfig;
import com.aibuilder.hud.UiSounds;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

public final class OreScanner {
	private static final int MAX_RESULTS = 12;
	private static String targetKey = "";
	private static Set<Block> targetBlocks = Collections.emptySet();
	private static List<BlockPos> cachedPositions = Collections.emptyList();
	private static long lastScanMs = 0L;

	private OreScanner() {
	}

	public static boolean hasTarget() {
		return targetKey != null && !targetKey.isEmpty() && !targetBlocks.isEmpty();
	}

	public static String getTargetKey() {
		return targetKey;
	}

	public static List<BlockPos> getCachedPositions() {
		return cachedPositions;
	}

	public static BlockPos getClosest() {
		return cachedPositions.isEmpty() ? null : cachedPositions.get(0);
	}

	public static void clear() {
		targetKey = "";
		targetBlocks = Collections.emptySet();
		cachedPositions = Collections.emptyList();
	}

	public static boolean setTarget(String key) {
		if (key == null || key.isBlank() || key.equalsIgnoreCase("clear") || key.equalsIgnoreCase("off")) {
			clear();
			return false;
		}
		String norm = key.trim().toLowerCase(Locale.ROOT);
		Set<Block> blocks = blocksForKey(norm);
		if (blocks.isEmpty()) {
			return false;
		}
		targetKey = norm;
		targetBlocks = blocks;
		lastScanMs = 0L;
		scanNow(true);
		if (!cachedPositions.isEmpty()) {
			UiSounds.playFinderLock();
		}
		return true;
	}

	public static void detectFromPrompt(String prompt) {
		if (prompt == null) return;
		String p = prompt.toLowerCase(Locale.ROOT);
		if (p.contains("stop scan") || p.contains("matikan scan") || p.contains("hapus scan")) {
			clear();
			return;
		}
		if (p.contains("diamond_block") || p.contains("diamond block")) setTarget("diamond_block");
		else if (p.contains("diamond") || p.contains("berlian")) setTarget("diamond");
		else if (p.contains("iron") || p.contains("besi")) setTarget("iron");
		else if (p.contains("coal") || p.contains("batubara") || p.contains("batu bara")) setTarget("coal");
		else if (p.contains("gold") || p.contains("emas")) setTarget("gold");
		else if (p.contains("emerald") || p.contains("zamrud")) setTarget("emerald");
		else if (p.contains("redstone")) setTarget("redstone");
		else if (p.contains("lapis")) setTarget("lapis");
		else if (p.contains("copper") || p.contains("tembaga")) setTarget("copper");
		else if (p.contains("debris") || p.contains("netherite")) setTarget("netherite");
	}

	public static void tickCheck() {
		if (!hasTarget() || !ModConfig.isSingleplayerAllowed()) {
			if (!cachedPositions.isEmpty()) cachedPositions = Collections.emptyList();
			return;
		}
		Minecraft mc = Minecraft.getInstance();
		if (mc.level == null || mc.player == null) return;

		BlockPos playerPos = mc.player.blockPosition();
		if (!cachedPositions.isEmpty()) {
			BlockPos closest = cachedPositions.get(0);
			double distSq = playerPos.distToCenterSqr(closest.getX() + 0.5, closest.getY() + 0.5, closest.getZ() + 0.5);
			boolean broken = !targetBlocks.contains(mc.level.getBlockState(closest).getBlock());
			double clearDist = ModConfig.get().finderClearDistance;
			if (broken || distSq <= clearDist * clearDist) {
				List<BlockPos> updated = new ArrayList<>(cachedPositions);
				updated.remove(0);
				cachedPositions = updated;
				if (cachedPositions.isEmpty()) {
					scanNow(true);
				}
				return;
			}
		}

		long now = System.currentTimeMillis();
		if (now - lastScanMs >= 3000L) {
			scanNow(false);
		}
	}

	public static void scanNow(boolean force) {
		if (!hasTarget() || !ModConfig.isSingleplayerAllowed()) {
			cachedPositions = Collections.emptyList();
			return;
		}
		long now = System.currentTimeMillis();
		if (!force && now - lastScanMs < 2500L) {
			return;
		}
		lastScanMs = now;

		Minecraft mc = Minecraft.getInstance();
		if (mc.level == null || mc.player == null) {
			cachedPositions = Collections.emptyList();
			return;
		}

		BlockPos center = mc.player.blockPosition();
		ChunkPos centerChunk = new ChunkPos(center);
		int chunkRad = ModConfig.get().finderMaxChunkRadius;
		int minY = mc.level.getMinY();
		int maxY = mc.level.getMaxY();

		List<BlockPos> found = new ArrayList<>();
		for (int cx = centerChunk.x - chunkRad; cx <= centerChunk.x + chunkRad; cx++) {
			for (int cz = centerChunk.z - chunkRad; cz <= centerChunk.z + chunkRad; cz++) {
				LevelChunk chunk = mc.level.getChunkSource().getChunkNow(cx, cz);
				if (chunk == null) continue;
				LevelChunkSection[] sections = chunk.getSections();
				int baseX = cx << 4;
				int baseZ = cz << 4;
				for (int sIdx = 0; sIdx < sections.length; sIdx++) {
					LevelChunkSection sec = sections[sIdx];
					if (sec == null || sec.hasOnlyAir()) continue;
					if (!sec.maybeHas(st -> targetBlocks.contains(st.getBlock()))) continue;
					int baseY = minY + (sIdx << 4);
					if (baseY >= maxY) continue;
					for (int ly = 0; ly < 16; ly++) {
						for (int lz = 0; lz < 16; lz++) {
							for (int lx = 0; lx < 16; lx++) {
								if (targetBlocks.contains(sec.getBlockState(lx, ly, lz).getBlock())) {
									found.add(new BlockPos(baseX + lx, baseY + ly, baseZ + lz));
								}
							}
						}
					}
				}
			}
		}

		found.sort(Comparator.comparingDouble(p -> p.distSqr(center)));
		int maxRes = ModConfig.get().finderMaxCachedTargets;
		if (found.size() > maxRes) {
			found = new ArrayList<>(found.subList(0, maxRes));
		}
		cachedPositions = found;
	}

	public static int getColor() {
		return 0xFF38BDF8;
	}

	public static String summaryForContext() {
		if (!hasTarget()) return "tidak ada scan aktif";
		Minecraft mc = Minecraft.getInstance();
		if (mc.player == null || cachedPositions.isEmpty()) {
			return targetKey + " tidak ditemukan di chunk terdekat";
		}
		BlockPos p = cachedPositions.get(0);
		double d = Math.sqrt(p.distSqr(mc.player.blockPosition()));
		return String.format("%s (%d ditemukan, terdekat %d,%d,%d %.0fm)",
				targetKey, cachedPositions.size(), p.getX(), p.getY(), p.getZ(), d);
	}

	private static Set<Block> blocksForKey(String key) {
		return switch (key) {
			case "diamond", "diamond_ore" -> Set.of(Blocks.DIAMOND_ORE, Blocks.DEEPSLATE_DIAMOND_ORE);
			case "diamond_block" -> Set.of(Blocks.DIAMOND_BLOCK);
			case "iron", "iron_ore" -> Set.of(Blocks.IRON_ORE, Blocks.DEEPSLATE_IRON_ORE);
			case "coal", "coal_ore" -> Set.of(Blocks.COAL_ORE, Blocks.DEEPSLATE_COAL_ORE);
			case "gold", "gold_ore" -> Set.of(Blocks.GOLD_ORE, Blocks.DEEPSLATE_GOLD_ORE, Blocks.NETHER_GOLD_ORE);
			case "emerald", "emerald_ore" -> Set.of(Blocks.EMERALD_ORE, Blocks.DEEPSLATE_EMERALD_ORE);
			case "redstone", "redstone_ore" -> Set.of(Blocks.REDSTONE_ORE, Blocks.DEEPSLATE_REDSTONE_ORE);
			case "lapis", "lapis_ore" -> Set.of(Blocks.LAPIS_ORE, Blocks.DEEPSLATE_LAPIS_ORE);
			case "copper", "copper_ore" -> Set.of(Blocks.COPPER_ORE, Blocks.DEEPSLATE_COPPER_ORE);
			case "netherite", "debris", "ancient_debris" -> Set.of(Blocks.ANCIENT_DEBRIS);
			default -> {
				Set<Block> custom = new HashSet<>();
				try {
					Identifier id = key.contains(":") ? Identifier.parse(key) : Identifier.withDefaultNamespace(key);
					BuiltInRegistries.BLOCK.get(id).ifPresent(h -> {
						if (h.value() != Blocks.AIR) custom.add(h.value());
					});
				} catch (Exception ignored) {
				}
				yield custom;
			}
		};
	}
}
