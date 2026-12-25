package com.aibuilder.blueprint;

import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.level.block.state.BlockState;

import java.util.ArrayList;
import java.util.List;

public final class BlueprintExporter {
	private static BlockPos pos1 = null;
	private static BlockPos pos2 = null;

	private BlueprintExporter() {
	}

	public static void setPos1(BlockPos p) {
		pos1 = p;
	}

	public static void setPos2(BlockPos p) {
		pos2 = p;
	}

	public static BlockPos getPos1() {
		return pos1;
	}

	public static BlockPos getPos2() {
		return pos2;
	}

	public static String saveFromWorld(Minecraft mc, String rawName) {
		if (mc.level == null) return "Masuk ke world dulu.";
		if (pos1 == null || pos2 == null) return "Set /ai pos1 dan /ai pos2 dulu.";
		String name = rawName.trim().toLowerCase().replaceAll("[^a-z0-9_-]", "_");
		if (name.isEmpty()) return "Nama blueprint tidak valid.";

		int minX = Math.min(pos1.getX(), pos2.getX());
		int minY = Math.min(pos1.getY(), pos2.getY());
		int minZ = Math.min(pos1.getZ(), pos2.getZ());
		int sx = Math.abs(pos1.getX() - pos2.getX()) + 1;
		int sy = Math.abs(pos1.getY() - pos2.getY()) + 1;
		int sz = Math.abs(pos1.getZ() - pos2.getZ()) + 1;

		if (sx > 32 || sy > 32 || sz > 32) {
			return "Ukuran area maksimal 32x32x32 (saat ini " + sx + "x" + sy + "x" + sz + ").";
		}

		List<Blueprint.BlockEntry> entries = new ArrayList<>();
		for (int dy = 0; dy < sy; dy++) {
			for (int dz = 0; dz < sz; dz++) {
				for (int dx = 0; dx < sx; dx++) {
					BlockPos wp = new BlockPos(minX + dx, minY + dy, minZ + dz);
					BlockState st = mc.level.getBlockState(wp);
					if (st.isAir()) continue;
					String id = BuiltInRegistries.BLOCK.getKey(st.getBlock()).toString();
					entries.add(new Blueprint.BlockEntry(dx, dy, dz, id, st));
					if (entries.size() >= 2000) break;
				}
				if (entries.size() >= 2000) break;
			}
			if (entries.size() >= 2000) break;
		}

		if (entries.isEmpty()) return "Area seleksi kosong (hanya udara).";

		Blueprint bp = new Blueprint(name, new int[]{sx, sy, sz}, entries);
		BlueprintManager.save(bp);
		BlueprintRegistry.reload();
		return "Blueprint '" + name + "' disimpan (" + sx + "x" + sy + "x" + sz + ", " + entries.size() + " blok).";
	}
}
