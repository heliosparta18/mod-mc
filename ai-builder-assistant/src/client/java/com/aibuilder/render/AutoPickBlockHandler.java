package com.aibuilder.render;

import com.aibuilder.blueprint.Blueprint;
import com.aibuilder.blueprint.BlueprintManager;
import com.aibuilder.config.ModConfig;
import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;

public final class AutoPickBlockHandler {
	private AutoPickBlockHandler() {
	}

	public static void register() {
		UseBlockCallback.EVENT.register((player, world, hand, hitResult) -> {
			if (!world.isClientSide()) return InteractionResult.PASS;
			ModConfig cfg = ModConfig.get();
			if (!cfg.enabled || !cfg.enableAutoPickBlock || !ModConfig.isSingleplayerAllowed()) {
				return InteractionResult.PASS;
			}
			if (cfg.autoPickIgnoreWhenSneaking && player.isShiftKeyDown()) return InteractionResult.PASS;

			Blueprint bp = BlueprintManager.getActive();
			if (bp == null || !BlueprintManager.isVisible()) return InteractionResult.PASS;

			BlockPos placePos = hitResult.getBlockPos().relative(hitResult.getDirection());
			BlockPos anchor = BlueprintManager.getAnchor();
			int rot = BlueprintManager.getRotation();
			boolean mirror = BlueprintManager.isMirrored();
			boolean layerOnly = BlueprintManager.isLayerOnly();
			int curLayer = BlueprintManager.getCurrentLayer();

			for (Blueprint.BlockEntry entry : bp.blocks) {
				if (layerOnly && entry.dy() != curLayer) continue;
				BlockPos targetPos = anchor.offset(entry.transformedOffset(rot, mirror, bp.size));
				if (targetPos.equals(placePos)) {
					selectMatchingHotbar(Minecraft.getInstance(), entry.state().getBlock());
					break;
				}
			}
			return InteractionResult.PASS;
		});
	}

	private static void selectMatchingHotbar(Minecraft mc, Block targetBlock) {
		if (mc.player == null) return;
		Inventory inv = mc.player.getInventory();
		Item targetItem = targetBlock.asItem();
		for (int i = 0; i < 9; i++) {
			ItemStack st = inv.getItem(i);
			if (!st.isEmpty() && ((st.getItem() instanceof BlockItem bi && bi.getBlock() == targetBlock) || st.getItem() == targetItem)) {
				inv.setSelectedSlot(i);
				return;
			}
		}
		if (mc.gameMode != null) {
			for (int i = 9; i < 36; i++) {
				ItemStack st = inv.getItem(i);
				if (!st.isEmpty() && ((st.getItem() instanceof BlockItem bi && bi.getBlock() == targetBlock) || st.getItem() == targetItem)) {
					mc.gameMode.handleInventoryMouseClick(0, i, inv.getSelectedSlot(), ClickType.SWAP, mc.player);
					return;
				}
			}
		}
	}
}
