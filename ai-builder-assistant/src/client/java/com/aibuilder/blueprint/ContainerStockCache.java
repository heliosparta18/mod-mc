package com.aibuilder.blueprint;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.inventory.ShulkerBoxMenu;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;

import java.util.HashMap;
import java.util.Map;

/**
 * Passive client-side cache of containers the player has opened in this session
 * (Chest / Barrel / Shulker Box). Sends zero extra packets; clears on world change.
 */
public final class ContainerStockCache {
	private static final Map<BlockPos, Map<String, Integer>> CACHE = new HashMap<>();
	private static BlockPos lastLookedContainer = null;

	private ContainerStockCache() {}

	public static void clear() {
		CACHE.clear();
		lastLookedContainer = null;
	}

	public static void tick(Minecraft mc) {
		if (mc.level == null || mc.player == null) {
			if (!CACHE.isEmpty()) clear();
			return;
		}
		if (mc.hitResult instanceof BlockHitResult bhr && bhr.getType() == HitResult.Type.BLOCK && mc.screen == null) {
			lastLookedContainer = bhr.getBlockPos();
		}
		// Prune destroyed or distant containers (> 24 blocks)
		CACHE.entrySet().removeIf(e ->
				e.getKey().distSqr(mc.player.blockPosition()) > 24 * 24 || mc.level.getBlockState(e.getKey()).isAir());

		if (mc.screen instanceof AbstractContainerScreen<?> cs && lastLookedContainer != null) {
			AbstractContainerMenu menu = cs.getMenu();
			if (menu instanceof ChestMenu || menu instanceof ShulkerBoxMenu) {
				int containerSlots = Math.max(0, menu.slots.size() - 36);
				Map<String, Integer> counts = new HashMap<>();
				for (int i = 0; i < containerSlots; i++) {
					Slot s = menu.slots.get(i);
					ItemStack st = s.getItem();
					if (!st.isEmpty()) {
						String id = BuiltInRegistries.ITEM.getKey(st.getItem()).toString();
						counts.merge(id, st.getCount(), Integer::sum);
					}
				}
				CACHE.put(lastLookedContainer, counts);
			}
		}
	}

	public static int countInOpenedContainers(String itemId) {
		if (itemId == null || CACHE.isEmpty()) return 0;
		int sum = 0;
		for (Map<String, Integer> m : CACHE.values()) {
			sum += m.getOrDefault(itemId, 0);
		}
		return sum;
	}

	public static int cachedContainerCount() {
		return CACHE.size();
	}
}
