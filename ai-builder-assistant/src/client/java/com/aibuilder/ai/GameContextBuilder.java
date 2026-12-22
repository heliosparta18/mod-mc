package com.aibuilder.ai;

import com.aibuilder.blueprint.Blueprint;
import com.aibuilder.blueprint.BlueprintManager;
import com.aibuilder.render.OreScanner;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;

import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.stream.Collectors;

public final class GameContextBuilder {
	private GameContextBuilder() {
	}

	public static String buildSnapshot() {
		Minecraft mc = Minecraft.getInstance();
		if (mc.player == null || mc.level == null) {
			return "Pemain tidak berada di dalam dunia.";
		}

		BlockPos pos = mc.player.blockPosition();
		Direction dir = mc.player.getDirection();
		String dim = mc.level.dimension().identifier().toString();
		String biome = mc.level.getBiome(pos).unwrapKey()
				.map(k -> k.identifier().toString())
				.orElse("unknown");
		boolean isDay = (mc.level.getDayTime() % 24000L) < 12000L;
		String weather = mc.level.isThundering() ? "thunder" : (mc.level.isRaining() ? "rain" : "clear");

		String mainHand = itemLabel(mc.player.getMainHandItem());
		String offHand = itemLabel(mc.player.getOffhandItem());

		Map<String, Integer> counts = new LinkedHashMap<>();
		Inventory inv = mc.player.getInventory();
		for (int i = 0; i < inv.getContainerSize(); i++) {
			ItemStack stack = inv.getItem(i);
			if (stack.isEmpty()) continue;
			String id = BuiltInRegistries.ITEM.getKey(stack.getItem()).getPath();
			counts.merge(id, stack.getCount(), Integer::sum);
		}
		String topItems = counts.entrySet().stream()
				.sorted(Map.Entry.comparingByValue(Comparator.reverseOrder()))
				.limit(10)
				.map(e -> e.getKey() + "x" + e.getValue())
				.collect(Collectors.joining(", "));
		if (topItems.isEmpty()) topItems = "kosong";

		Blueprint bp = BlueprintManager.getActive();
		String hologramInfo = bp == null ? "tidak ada"
				: String.format("%s (size %dx%dx%d, anchor %s, progress %d%%)",
				bp.name, bp.size[0], bp.size[1], bp.size[2],
				BlueprintManager.getAnchor().toShortString(),
				BlueprintManager.getProgressPercent());

		return String.format(
				"Dimensi: %s | Bioma: %s | XYZ: %d,%d,%d | Hadap: %s | Waktu: %s | Cuaca: %s | HP: %.0f/20 | Lapar: %d/20 | XP Lv: %d | MainHand: %s | OffHand: %s | Top Inventory: [%s] | Hologram Aktif: %s | Scan Ore: %s",
				dim, biome, pos.getX(), pos.getY(), pos.getZ(), dir.getName().toUpperCase(),
				isDay ? "siang" : "malam", weather,
				mc.player.getHealth(), mc.player.getFoodData().getFoodLevel(), mc.player.experienceLevel,
				mainHand, offHand, topItems, hologramInfo, OreScanner.summaryForContext()
		);
	}

	private static String itemLabel(ItemStack stack) {
		if (stack.isEmpty()) return "kosong";
		return BuiltInRegistries.ITEM.getKey(stack.getItem()).getPath() + "x" + stack.getCount();
	}
}
