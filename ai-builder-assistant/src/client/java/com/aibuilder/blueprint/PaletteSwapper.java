package com.aibuilder.blueprint;

import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.Property;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

public final class PaletteSwapper {
	private PaletteSwapper() {
	}

	public static Blueprint cycleNext(Blueprint src) {
		if (src == null) return null;
		boolean hasOak = src.blocks.stream().anyMatch(b -> b.blockId().matches(".*(?<![a-z_])oak(?![a-z_]).*|.*:oak_.*"));
		boolean hasSpruce = src.blocks.stream().anyMatch(b -> b.blockId().contains("spruce"));
		boolean hasBirch = src.blocks.stream().anyMatch(b -> b.blockId().contains("birch"));
		if (hasOak) return swapSubstring(src, "oak", "spruce");
		if (hasSpruce) return swapSubstring(src, "spruce", "birch");
		if (hasBirch) return swapSubstring(src, "birch", "oak");
		boolean hasCobble = src.blocks.stream().anyMatch(b -> b.blockId().contains("cobblestone"));
		boolean hasBricks = src.blocks.stream().anyMatch(b -> b.blockId().contains("stone_bricks"));
		if (hasCobble) return swapSubstring(src, "cobblestone", "stone_bricks");
		if (hasBricks) return swapSubstring(src, "stone_bricks", "deepslate_bricks");
		return swapSubstring(src, "deepslate_bricks", "cobblestone");
	}

	public static Blueprint swapPreset(Blueprint src, String preset) {
		if (src == null || preset == null) return src;
		Map<String, String> map = switch (preset.toLowerCase()) {
			case "oak_to_spruce" -> Map.of("oak", "spruce");
			case "spruce_to_birch" -> Map.of("spruce", "birch");
			case "birch_to_oak" -> Map.of("birch", "oak");
			case "cobble_to_bricks" -> Map.of("cobblestone", "stone_bricks");
			case "bricks_to_deepslate" -> Map.of("stone_bricks", "deepslate_bricks");
			case "deepslate_to_cobble" -> Map.of("deepslate_bricks", "cobblestone");
			default -> Map.of();
		};
		if (map.isEmpty()) return src;
		var entry = map.entrySet().iterator().next();
		return swapSubstring(src, entry.getKey(), entry.getValue());
	}

	public static Blueprint swapSubstring(Blueprint src, String from, String to) {
		Pattern pat = Pattern.compile("(?<![a-z_])" + Pattern.quote(from));
		List<Blueprint.BlockEntry> next = new ArrayList<>(src.blocks.size());
		for (Blueprint.BlockEntry e : src.blocks) {
			String id = e.blockId();
			if (pat.matcher(id).find()) {
				String candidateId = pat.matcher(id).replaceAll(to);
				String baseKey = candidateId.contains("[") ? candidateId.substring(0, candidateId.indexOf('[')) : candidateId;
				Identifier rl = Identifier.tryParse(baseKey);
				if (rl != null) {
					Block targetBlock = BuiltInRegistries.BLOCK.getValue(rl);
					if (targetBlock != Blocks.AIR) {
						BlockState newState = copyProperties(e.state(), targetBlock.defaultBlockState());
						next.add(new Blueprint.BlockEntry(e.dx(), e.dy(), e.dz(), candidateId, newState));
						continue;
					}
				}
			}
			next.add(e);
		}
		return new Blueprint(src.name, src.size.clone(), next);
	}

	@SuppressWarnings({"unchecked", "rawtypes"})
	private static BlockState copyProperties(BlockState from, BlockState to) {
		BlockState result = to;
		for (Property prop : from.getProperties()) {
			if (result.hasProperty(prop)) {
				Comparable val = from.getValue(prop);
				result = result.setValue(prop, val);
			}
		}
		return result;
	}
}
