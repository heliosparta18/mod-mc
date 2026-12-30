package com.aibuilder.render.hologram;

import com.aibuilder.blueprint.Blueprint;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Analog of Litematica's SchematicPlacement: holds anchor origin, BlockRotation,
 * BlockMirror, LayerRange, and bounding box size for an active Blueprint preview.
 */
public final class HologramPlacement {
	private final Blueprint blueprint;
	private BlockPos origin;
	private Rotation rotation = Rotation.NONE;
	private Mirror mirror = Mirror.NONE;
	private final LayerRange layerRange = new LayerRange();
	private int revision = 1;

	public HologramPlacement(Blueprint blueprint, BlockPos origin) {
		this.blueprint = blueprint;
		this.origin = origin;
	}

	public Blueprint getBlueprint() {
		return blueprint;
	}

	public BlockPos getOrigin() {
		return origin;
	}

	public void setOrigin(BlockPos origin) {
		if (origin != null && !origin.equals(this.origin)) {
			this.origin = origin;
			this.revision++;
		}
	}

	public Rotation getRotation() {
		return rotation;
	}

	public void setRotation(Rotation rotation) {
		if (rotation != null && rotation != this.rotation) {
			this.rotation = rotation;
			this.revision++;
		}
	}

	public void setRotationDeg(int deg) {
		int norm = ((deg % 360) + 360) % 360;
		setRotation(switch (norm) {
			case 90 -> Rotation.CLOCKWISE_90;
			case 180 -> Rotation.CLOCKWISE_180;
			case 270 -> Rotation.COUNTERCLOCKWISE_90;
			default -> Rotation.NONE;
		});
	}

	public void rotate90() {
		setRotation(rotation.getRotated(Rotation.CLOCKWISE_90));
	}

	public Mirror getMirror() {
		return mirror;
	}

	public void setMirror(Mirror mirror) {
		if (mirror != null && mirror != this.mirror) {
			this.mirror = mirror;
			this.revision++;
		}
	}

	public void cycleMirror() {
		setMirror(switch (mirror) {
			case NONE -> Mirror.LEFT_RIGHT;
			case LEFT_RIGHT -> Mirror.FRONT_BACK;
			case FRONT_BACK -> Mirror.NONE;
		});
	}

	public LayerRange getLayerRange() {
		return layerRange;
	}

	public void markDirty() {
		this.revision++;
	}

	public int getRevision() {
		return revision;
	}

	public int[] getRotatedSize() {
		int sx = blueprint.size[0];
		int sy = blueprint.size[1];
		int sz = blueprint.size[2];
		return (rotation == Rotation.CLOCKWISE_90 || rotation == Rotation.COUNTERCLOCKWISE_90)
				? new int[]{sz, sy, sx}
				: new int[]{sx, sy, sz};
	}

	public BlockPos toWorldPos(int dx, int dy, int dz) {
		int sx = blueprint.size[0];
		int sz = blueprint.size[2];
		int x = dx;
		int z = dz;
		if (mirror == Mirror.LEFT_RIGHT) {
			x = sx - 1 - x;
		} else if (mirror == Mirror.FRONT_BACK) {
			z = sz - 1 - z;
		}
		return switch (rotation) {
			case CLOCKWISE_90 -> origin.offset(sz - 1 - z, dy, x);
			case CLOCKWISE_180 -> origin.offset(sx - 1 - x, dy, sz - 1 - z);
			case COUNTERCLOCKWISE_90 -> origin.offset(z, dy, sx - 1 - x);
			default -> origin.offset(x, dy, z);
		};
	}

	public BlockState transformState(BlockState state) {
		if (state == null) return null;
		BlockState s = mirror == Mirror.NONE ? state : state.mirror(mirror);
		return rotation == Rotation.NONE ? s : s.rotate(rotation);
	}
}
