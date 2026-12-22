package com.aibuilder.blueprint;

import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

public class Blueprint {
	public String name;
	public int[] size;
	public List<BlockEntry> blocks;

	public record BlockEntry(int dx, int dy, int dz, String blockId, BlockState state) {
		public BlockPos rotatedOffset(int rotationDeg, int[] size) {
			int rot = ((rotationDeg % 360) + 360) % 360;
			int sx = size != null && size.length >= 3 ? size[0] : 1;
			int sz = size != null && size.length >= 3 ? size[2] : 1;
			return switch (rot) {
				case 90 -> new BlockPos(sz - 1 - dz, dy, dx);
				case 180 -> new BlockPos(sx - 1 - dx, dy, sz - 1 - dz);
				case 270 -> new BlockPos(dz, dy, sx - 1 - dx);
				default -> new BlockPos(dx, dy, dz);
			};
		}
	}

	public Blueprint(String name, int[] size, List<BlockEntry> blocks) {
		this.name = name;
		this.size = size;
		this.blocks = blocks != null ? blocks : new ArrayList<>();
	}

	public int[] rotatedSize(int rotationDeg) {
		int rot = ((rotationDeg % 360) + 360) % 360;
		if (rot == 90 || rot == 270) {
			return new int[]{size[2], size[1], size[0]};
		}
		return new int[]{size[0], size[1], size[2]};
	}

	public static Optional<BlockState> tryResolveState(String blockId) {
		try {
			Identifier id = Identifier.parse(blockId);
			var holder = BuiltInRegistries.BLOCK.get(id);
			if (holder.isPresent()) {
				Block block = holder.get().value();
				return Optional.of(block.defaultBlockState());
			}
		} catch (Exception ignored) {
		}
		return Optional.empty();
	}
}
