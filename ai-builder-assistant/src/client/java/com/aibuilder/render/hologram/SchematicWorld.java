package com.aibuilder.render.hologram;

import com.aibuilder.blueprint.Blueprint;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.BlockAndTintGetter;
import net.minecraft.world.level.ColorResolver;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.lighting.LevelLightEngine;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.level.material.Fluids;
import org.jetbrains.annotations.Nullable;

import java.util.HashMap;
import java.util.Map;

/**
 * Analog of Litematica's WorldSchematic: a lightweight client-side virtual BlockAndTintGetter
 * storing transformed blueprint BlockStates for neighbor checks, face culling, and tint queries
 * without modifying the real Minecraft world.
 */
public final class SchematicWorld implements BlockAndTintGetter {
	private final Map<BlockPos, BlockState> blocks = new HashMap<>();
	private final Map<BlockPos, Integer> localY = new HashMap<>();
	private @Nullable ClientLevel hostLevel;
	private BlockPos minPos = BlockPos.ZERO;
	private BlockPos maxPos = BlockPos.ZERO;

	public void rebuild(HologramPlacement placement, @Nullable ClientLevel hostLevel) {
		this.hostLevel = hostLevel;
		this.blocks.clear();
		this.localY.clear();
		if (placement == null || placement.getBlueprint() == null) return;

		Blueprint bp = placement.getBlueprint();
		int[] rs = placement.getRotatedSize();
		this.minPos = placement.getOrigin();
		this.maxPos = placement.getOrigin().offset(rs[0] - 1, rs[1] - 1, rs[2] - 1);

		for (Blueprint.BlockEntry entry : bp.blocks) {
			BlockState state = placement.transformState(entry.state());
			if (state == null || state.isAir()) continue;
			BlockPos wp = placement.toWorldPos(entry.dx(), entry.dy(), entry.dz()).immutable();
			blocks.put(wp, state);
			localY.put(wp, entry.dy());
		}
	}

	public void clear() {
		blocks.clear();
		localY.clear();
		hostLevel = null;
	}

	public Map<BlockPos, BlockState> getBlocks() {
		return blocks;
	}

	public int getLocalY(BlockPos worldPos) {
		return localY.getOrDefault(worldPos, 0);
	}

	public BlockPos getMinPos() {
		return minPos;
	}

	public BlockPos getMaxPos() {
		return maxPos;
	}

	/**
	 * Virtual face culling: returns true if a full opaque cube is completely occluded on all 6 sides
	 * by neighboring full opaque cubes within the active LayerRange.
	 */
	public boolean isFullyOccluded(BlockPos pos, BlockState state, LayerRange range) {
		if (!state.isSolidRender()) return false;
		for (Direction dir : Direction.values()) {
			BlockPos nbPos = pos.relative(dir);
			BlockState nb = blocks.get(nbPos);
			if (nb == null || !range.isVisible(getLocalY(nbPos)) || !nb.isSolidRender()) {
				return false;
			}
		}
		return true;
	}

	@Override
	public float getShade(Direction direction, boolean shade) {
		return hostLevel != null ? hostLevel.getShade(direction, shade) : 1.0f;
	}

	@Override
	public LevelLightEngine getLightEngine() {
		return hostLevel != null ? hostLevel.getLightEngine() : null;
	}

	@Override
	public int getBlockTint(BlockPos pos, ColorResolver colorResolver) {
		return hostLevel != null ? hostLevel.getBlockTint(pos, colorResolver) : 0xFFFFFF;
	}

	@Override
	public @Nullable BlockEntity getBlockEntity(BlockPos pos) {
		return null;
	}

	@Override
	public BlockState getBlockState(BlockPos pos) {
		return blocks.getOrDefault(pos, Blocks.AIR.defaultBlockState());
	}

	@Override
	public FluidState getFluidState(BlockPos pos) {
		BlockState st = blocks.get(pos);
		return st != null ? st.getFluidState() : Fluids.EMPTY.defaultFluidState();
	}

	@Override
	public int getHeight() {
		return hostLevel != null ? hostLevel.getHeight() : 384;
	}

	@Override
	public int getMinY() {
		return hostLevel != null ? hostLevel.getMinY() : -64;
	}
}
