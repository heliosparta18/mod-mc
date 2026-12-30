package com.aibuilder.render.hologram;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.ShapeRenderer;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

import java.util.List;

/**
 * Clean Litematica-style overlay renderer:
 * - Subtle outer placement bounding box (no noisy per-block cyan cage on MISSING blocks).
 * - Crisp active layer plane rim when using SINGLE_LAYER / ALL_BELOW / ALL_ABOVE.
 * - Verifier wireframes ONLY on mistakes: WRONG_STATE (orange), WRONG_BLOCK (red), EXTRA_BLOCK (yellow).
 */
public final class SchematicOverlayRenderer {
	public static final int COLOR_BOUNDS = 0xAA16FFFF;     // Litematica cyan enclosing box
	public static final int COLOR_ORIGIN = 0xEEFF9010;     // Litematica orange origin anchor
	public static final int COLOR_LAYER_PLANE = 0xAA8FD3FF;
	public static final int COLOR_WRONG_STATE = 0xDDF5B951; // Amber
	public static final int COLOR_WRONG_BLOCK = 0xDDF06C6C; // Coral red
	public static final int COLOR_EXTRA_BLOCK = 0xBBC77DFF; // Soft magenta
	private static final double EXPAND = 0.002;
	private static final VoxelShape EXPANDED_BLOCK = Shapes.create(-EXPAND, -EXPAND, -EXPAND, 1.0 + EXPAND, 1.0 + EXPAND, 1.0 + EXPAND);

	private SchematicOverlayRenderer() {}

	public static void renderOverlays(
			PoseStack pose,
			MultiBufferSource consumers,
			Vec3 cam,
			HologramPlacement placement,
			List<SchematicWorldRenderer.RenderEntry> missing,
			List<SchematicWorldRenderer.RenderEntry> wrongState,
			List<SchematicWorldRenderer.RenderEntry> wrongBlock,
			List<BlockPos> extraBlocks,
			boolean showVerifier,
			boolean showExtra,
			boolean showBoundingBox
	) {
		VertexConsumer lines = consumers.getBuffer(RenderTypes.lines());

		BlockPos origin = placement.getOrigin();
		int[] rSize = placement.getRotatedSize();
		double ox = origin.getX() - cam.x;
		double oy = origin.getY() - cam.y;
		double oz = origin.getZ() - cam.z;

		// Thin, clean outer placement bounding box + orange origin anchor outline
		if (showBoundingBox) {
			VoxelShape boundsBox = Shapes.create(-EXPAND, -EXPAND, -EXPAND, rSize[0] + EXPAND, rSize[1] + EXPAND, rSize[2] + EXPAND);
			ShapeRenderer.renderShape(pose, lines, boundsBox, ox, oy, oz, COLOR_BOUNDS, 1.25f);
			ShapeRenderer.renderShape(pose, lines, EXPANDED_BLOCK, ox, oy, oz, COLOR_ORIGIN, 2.0f);
		}

		// Active layer plane rim when layer filter is active
		LayerRange range = placement.getLayerRange();
		if (range.getMode() != LayerRange.Mode.ALL) {
			double ly = Math.max(0, Math.min(rSize[1] - 1, range.getActiveY()));
			VoxelShape plane = Shapes.create(0.0, ly, 0.0, rSize[0], ly + 0.02, rSize[2]);
			ShapeRenderer.renderShape(pose, lines, plane, ox, oy, oz, COLOR_LAYER_PLANE, 1.6f);
		}

		if (!showVerifier) return;

		// Only highlight actual mistakes with anti-Z-fight expand (no cyan cage spam on MISSING blocks)
		for (SchematicWorldRenderer.RenderEntry e : wrongState) {
			ShapeRenderer.renderShape(pose, lines, EXPANDED_BLOCK,
					e.pos().getX() - cam.x, e.pos().getY() - cam.y, e.pos().getZ() - cam.z,
					COLOR_WRONG_STATE, 2.2f);
		}
		for (SchematicWorldRenderer.RenderEntry e : wrongBlock) {
			ShapeRenderer.renderShape(pose, lines, EXPANDED_BLOCK,
					e.pos().getX() - cam.x, e.pos().getY() - cam.y, e.pos().getZ() - cam.z,
					COLOR_WRONG_BLOCK, 2.4f);
		}
		if (showExtra) {
			for (BlockPos p : extraBlocks) {
				ShapeRenderer.renderShape(pose, lines, EXPANDED_BLOCK,
						p.getX() - cam.x, p.getY() - cam.y, p.getZ() - cam.z,
						COLOR_EXTRA_BLOCK, 1.8f);
			}
		}
	}
}
