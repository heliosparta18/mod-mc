package com.aibuilder.render.hologram;

import com.aibuilder.config.ModConfig;
import com.aibuilder.hud.MiningHudOverlay;
import com.aibuilder.ui.AiUiConfig;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;

/**
 * Keybind-triggered Quick Pick Block for the ghost hologram block under crosshair.
 * Checks both the aimed block position (WRONG_STATE) and adjacent face position (MISSING).
 */
public final class HologramPickBlock {
	private HologramPickBlock() {}

	public static void trigger(Minecraft mc) {
		if (!ModConfig.isSingleplayerAllowed() || mc.player == null || mc.level == null) return;
		if (!(mc.hitResult instanceof BlockHitResult bhr) || bhr.getType() != HitResult.Type.BLOCK) {
			toast("Arahkan crosshair ke ghost block hologram.");
			return;
		}
		BlockPos posA = bhr.getBlockPos();
		BlockPos posB = posA.relative(bhr.getDirection());

		BlockState expected = SchematicWorldRenderer.getExpectedAt(posB);
		if (expected == null || !mc.level.getBlockState(posB).isAir()) {
			expected = SchematicWorldRenderer.getExpectedAt(posA);
		}
		if (expected == null) {
			toast("Tidak ada ghost block di crosshair.");
			return;
		}

		Block target = expected.getBlock();
		Item targetItem = target.asItem();
		Inventory inv = mc.player.getInventory();

		// Hotbar first
		for (int i = 0; i < 9; i++) {
			ItemStack st = inv.getItem(i);
			if (!st.isEmpty() && ((st.getItem() instanceof BlockItem bi && bi.getBlock() == target) || st.getItem() == targetItem)) {
				inv.setSelectedSlot(i);
				toast("Pilih: " + target.getName().getString());
				return;
			}
		}
		// Main inventory swap into selected hotbar slot
		if (mc.gameMode != null) {
			for (int i = 9; i < 36; i++) {
				ItemStack st = inv.getItem(i);
				if (!st.isEmpty() && ((st.getItem() instanceof BlockItem bi && bi.getBlock() == target) || st.getItem() == targetItem)) {
					mc.gameMode.handleInventoryMouseClick(0, i, inv.getSelectedSlot(), ClickType.SWAP, mc.player);
					toast("Tarik: " + target.getName().getString());
					return;
				}
			}
		}
		toast("Stok habis: " + target.getName().getString());
	}

	private static void toast(String msg) {
		if (AiUiConfig.get().toastEnabled) {
			MiningHudOverlay.showToast(msg);
		}
	}
}
