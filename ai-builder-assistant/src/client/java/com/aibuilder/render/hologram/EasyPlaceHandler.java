package com.aibuilder.render.hologram;

import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Toggleable Easy Place Mode (analog of Litematica's Easy Place):
 * When enabled and the player right-clicks near a MISSING hologram block,
 * automatically selects the matching block from the player's hotbar if available.
 */
public final class EasyPlaceHandler {
	private static boolean enabled = false;

	private EasyPlaceHandler() {}

	public static boolean isEnabled() {
		return enabled;
	}

	public static void setEnabled(boolean value) {
		enabled = value;
	}

	public static void register() {
		UseBlockCallback.EVENT.register((player, world, hand, hitResult) -> {
			if (!enabled || !world.isClientSide() || hand != InteractionHand.MAIN_HAND) {
				return InteractionResult.PASS;
			}
			HologramPlacement placement = SchematicWorldRenderer.getPlacement();
			if (placement == null) return InteractionResult.PASS;

			BlockPos targetPos = hitResult.getBlockPos().relative(hitResult.getDirection());
			BlockState expected = SchematicWorldRenderer.getExpectedAt(targetPos);
			if (expected == null || expected.isAir()) return InteractionResult.PASS;

			BlockState actual = world.getBlockState(targetPos);
			if (!actual.isAir() && !actual.canBeReplaced()) return InteractionResult.PASS;

			Block wanted = expected.getBlock();
			Minecraft mc = Minecraft.getInstance();
			if (mc.player == null) return InteractionResult.PASS;
			Inventory inv = mc.player.getInventory();
			for (int slot = 0; slot < 9; slot++) {
				ItemStack st = inv.getItem(slot);
				if (st.getItem() instanceof BlockItem bi && bi.getBlock() == wanted) {
					inv.setSelectedSlot(slot);
					break;
				}
			}
			return InteractionResult.PASS;
		});
	}
}
