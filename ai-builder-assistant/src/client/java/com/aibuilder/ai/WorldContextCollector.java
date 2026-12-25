package com.aibuilder.ai;

import com.aibuilder.blueprint.Blueprint;
import com.aibuilder.blueprint.BlueprintManager;
import com.google.gson.JsonObject;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;

import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

public final class WorldContextCollector {
	private WorldContextCollector() {
	}

	public static JsonObject collectSnapshot() {
		Minecraft mc = Minecraft.getInstance();
		JsonObject ctx = new JsonObject();
		if (mc.player == null || mc.level == null) {
			ctx.addProperty("dimension", "unknown");
			return ctx;
		}

		BlockPos pos = mc.player.blockPosition();
		String dim = mc.level.dimension().identifier().toString();
		String biome = mc.level.getBiome(pos).unwrapKey()
				.map(k -> k.identifier().getPath())
				.orElse("unknown");
		String timeOfDay = (mc.level.getDayTime() % 24000L) >= 12000L ? "night" : "day";

		ctx.addProperty("y", pos.getY());
		ctx.addProperty("dimension", dim);
		ctx.addProperty("biome", biome);
		ctx.addProperty("time_of_day", timeOfDay);
		ctx.addProperty("health_and_hunger",
				String.format("HP %.0f/20, Hunger %d/20", mc.player.getHealth(), mc.player.getFoodData().getFoodLevel()));
		ctx.addProperty("hardcore", mc.level.getLevelData().isHardcore());

		ItemStack held = mc.player.getMainHandItem();
		String heldStr = "empty";
		if (!held.isEmpty()) {
			String itemPath = BuiltInRegistries.ITEM.getKey(held.getItem()).getPath();
			if (held.isDamageableItem()) {
				int rem = held.getMaxDamage() - held.getDamageValue();
				heldStr = itemPath + " (" + rem + "/" + held.getMaxDamage() + " dur)";
			} else {
				heldStr = itemPath + "x" + held.getCount();
			}
		}
		ctx.addProperty("held_item_and_durability", heldStr);

		String targetBlock = "none";
		if (mc.hitResult instanceof BlockHitResult bhr && bhr.getType() == HitResult.Type.BLOCK) {
			targetBlock = BuiltInRegistries.BLOCK.getKey(mc.level.getBlockState(bhr.getBlockPos()).getBlock()).getPath();
		}
		ctx.addProperty("crosshair_target_block", targetBlock);

		Map<String, Integer> counts = new LinkedHashMap<>();
		Inventory inv = mc.player.getInventory();
		for (int i = 0; i < inv.getContainerSize(); i++) {
			ItemStack st = inv.getItem(i);
			if (st.isEmpty()) continue;
			String id = BuiltInRegistries.ITEM.getKey(st.getItem()).getPath();
			counts.merge(id, st.getCount(), Integer::sum);
		}
		String topItems = counts.entrySet().stream()
				.sorted(Map.Entry.comparingByValue(Comparator.reverseOrder()))
				.limit(8)
				.map(e -> e.getKey() + "x" + e.getValue())
				.collect(Collectors.joining(", "));
		ctx.addProperty("inventory_summary_top_items", topItems.isEmpty() ? "empty" : topItems);

		Blueprint bp = BlueprintManager.getActive();
		if (bp != null) {
			List<BlueprintManager.MaterialLine> mats = BlueprintManager.calculateMaterials();
			String missing = mats.stream()
					.filter(m -> m.missing() > 0)
					.limit(4)
					.map(m -> m.displayName() + "(-" + m.missing() + ")")
					.collect(Collectors.joining(", "));
			ctx.addProperty("active_blueprint_and_missing_materials",
					bp.name + " " + BlueprintManager.getProgressPercent() + "% | Kurang: " + (missing.isEmpty() ? "lengkap" : missing));
		} else {
			ctx.addProperty("active_blueprint_and_missing_materials", "none");
		}
		return ctx;
	}
}
