package com.aibuilder.blueprint;

import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.Property;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

public class Blueprint {
	public String name;
	public int[] size;
	public List<BlockEntry> blocks;

	public record BlockEntry(int dx, int dy, int dz, String blockId, BlockState state) {
		public BlockPos rotatedOffset(int rotationDeg, int[] size) {
			return transformedOffset(rotationDeg, false, size);
		}

		public BlockPos transformedOffset(int rotationDeg, boolean mirror, int[] size) {
			int rot = ((rotationDeg % 360) + 360) % 360;
			int sx = size != null && size.length >= 3 ? size[0] : 1;
			int sz = size != null && size.length >= 3 ? size[2] : 1;
			int x = mirror ? (sx - 1 - dx) : dx;
			return switch (rot) {
				case 90 -> new BlockPos(sz - 1 - dz, dy, x);
				case 180 -> new BlockPos(sx - 1 - x, dy, sz - 1 - dz);
				case 270 -> new BlockPos(dz, dy, sx - 1 - x);
				default -> new BlockPos(x, dy, dz);
			};
		}
	}

	public Blueprint(String name, int[] size, List<BlockEntry> blocks) {
		this.name = name;
		int sx = size != null && size.length >= 3 ? Math.max(1, Math.min(128, size[0])) : 1;
		int sy = size != null && size.length >= 3 ? Math.max(1, Math.min(128, size[1])) : 1;
		int sz = size != null && size.length >= 3 ? Math.max(1, Math.min(128, size[2])) : 1;
		this.size = new int[]{sx, sy, sz};
		if (blocks == null) {
			this.blocks = List.of();
		} else if (blocks.size() > 25000) {
			this.blocks = List.copyOf(blocks.subList(0, 25000));
		} else {
			this.blocks = List.copyOf(blocks);
		}
	}

	public int[] rotatedSize(int rotationDeg) {
		int rot = ((rotationDeg % 360) + 360) % 360;
		if (rot == 90 || rot == 270) {
			return new int[]{size[2], size[1], size[0]};
		}
		return new int[]{size[0], size[1], size[2]};
	}

	public static BlockState transformState(BlockState state, int rotationDeg, boolean mirror) {
		if (state == null) return null;
		BlockState s = mirror ? state.mirror(Mirror.LEFT_RIGHT) : state;
		int rot = ((rotationDeg % 360) + 360) % 360;
		Rotation r = switch (rot) {
			case 90 -> Rotation.CLOCKWISE_90;
			case 180 -> Rotation.CLOCKWISE_180;
			case 270 -> Rotation.COUNTERCLOCKWISE_90;
			default -> Rotation.NONE;
		};
		return r == Rotation.NONE ? s : s.rotate(r);
	}

	@SuppressWarnings({"unchecked", "rawtypes"})
	public static Optional<BlockState> tryResolveState(String blockId) {
		if (blockId == null || blockId.isBlank()) return Optional.empty();
		try {
			int bracket = blockId.indexOf('[');
			String base = bracket >= 0 ? blockId.substring(0, bracket) : blockId;
			Identifier id = Identifier.parse(base.trim());
			var holder = BuiltInRegistries.BLOCK.get(id);
			if (holder.isPresent()) {
				Block block = holder.get().value();
				BlockState state = block.defaultBlockState();
				if (bracket >= 0 && blockId.endsWith("]")) {
					String props = blockId.substring(bracket + 1, blockId.length() - 1);
					for (String kv : props.split(",")) {
						String[] pair = kv.split("=", 2);
						if (pair.length == 2) {
							Property prop = block.getStateDefinition().getProperty(pair[0].trim());
							if (prop != null) {
								Optional val = prop.getValue(pair[1].trim());
								if (val.isPresent()) {
									state = state.setValue(prop, (Comparable) val.get());
								}
							}
						}
					}
				}
				return Optional.of(state);
			}
		} catch (Exception ignored) {
		}
		return Optional.empty();
	}
}
