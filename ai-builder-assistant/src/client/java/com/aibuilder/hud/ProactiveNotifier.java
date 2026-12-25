package com.aibuilder.hud;

import com.aibuilder.blueprint.BlueprintManager;
import com.aibuilder.config.DashboardData;
import com.aibuilder.config.ModConfig;
import com.aibuilder.render.OreScanner;
import net.minecraft.client.Minecraft;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.item.ItemStack;

public final class ProactiveNotifier {
	private static final long COOLDOWN_MS = 90_000L;
	private static long lastNotifyMs = 0L;

	private ProactiveNotifier() {
	}

	public static void tick(Minecraft mc) {
		ModConfig cfg = ModConfig.get();
		if (!cfg.enableProactiveTriggers || mc.player == null || mc.level == null || !ModConfig.isSingleplayerAllowed()) {
			return;
		}
		long now = System.currentTimeMillis();
		if (now - lastNotifyMs < cfg.proactiveCooldownSeconds * 1000L) {
			return;
		}

		if (OreScanner.hasTarget()) {
			ItemStack held = mc.player.getMainHandItem();
			if (!held.isEmpty() && held.isDamageableItem() && isPickaxe(held)) {
				int max = held.getMaxDamage();
				int rem = Math.max(0, max - held.getDamageValue());
				if (max > 0 && (rem * 100.0 / max) <= 15.0) {
					lastNotifyMs = now;
					String msg = "Pickaxe kamu tinggal dikit, siapin cadangan sebelum lanjut gali.";
					DashboardData.logProactive(msg);
					MiningHudOverlay.showToast(msg);
					return;
				}
			}
		}

		if (BlueprintManager.getActive() != null && BlueprintManager.isVisible()) {
			int maxDist = cfg.renderDistance + 16;
			if (mc.player.blockPosition().distSqr(BlueprintManager.getAnchor()) <= maxDist * maxDist
					&& BlueprintManager.isCurrentLayerMissingMaterials()) {
				lastNotifyMs = now;
				String msg = "Bahan buat layer aktif belum lengkap. Cek tab Bahan.";
				DashboardData.logProactive(msg);
				MiningHudOverlay.showToast(msg);
			}
		}
	}

	private static boolean isPickaxe(ItemStack stack) {
		if (stack.is(ItemTags.PICKAXES)) {
			return true;
		}
		String path = BuiltInRegistries.ITEM.getKey(stack.getItem()).getPath();
		return path.endsWith("_pickaxe");
	}
}
