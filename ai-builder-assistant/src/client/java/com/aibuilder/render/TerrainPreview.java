package com.aibuilder.render;

import com.aibuilder.blueprint.Blueprint;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.ShapeRenderer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.Shapes;

public final class TerrainPreview {
	private TerrainPreview() {
	}

	public static void renderOutlines(Minecraft mc, PoseStack pose, VertexConsumer lines, Vec3 cam,
									  Blueprint bp, BlockPos anchor, int rot, int maxDistSq) {
		if (mc.level == null || mc.player == null || bp == null) return;
		int[] rSize = bp.rotatedSize(rot);
		BlockPos playerPos = mc.player.blockPosition();
		int count = 0;

		for (int dx = 0; dx < rSize[0] && count < 400; dx++) {
			for (int dz = 0; dz < rSize[2] && count < 400; dz++) {
				BlockPos ground = anchor.offset(dx, 0, dz);
				if (ground.distSqr(playerPos) > maxDistSq) continue;

				BlockState atGround = mc.level.getBlockState(ground);
				if (!atGround.isAir() && !atGround.canBeReplaced() && !matchesGroundBlueprint(bp, anchor, rot, ground, atGround)) {
					ShapeRenderer.renderShape(pose, lines, Shapes.block(),
							ground.getX() - cam.x, ground.getY() - cam.y, ground.getZ() - cam.z,
							0x99FF8822, 1.4f);
					count++;
				}

				BlockPos below = ground.below();
				BlockState atBelow = mc.level.getBlockState(below);
				if (atBelow.isAir() || atBelow.liquid() || atBelow.canBeReplaced()) {
					ShapeRenderer.renderShape(pose, lines, Shapes.block(),
							below.getX() - cam.x, below.getY() - cam.y, below.getZ() - cam.z,
							0x9938BDF8, 1.4f);
					count++;
				}
			}
		}
	}

	private static boolean matchesGroundBlueprint(Blueprint bp, BlockPos anchor, int rot, BlockPos worldPos, BlockState existing) {
		for (Blueprint.BlockEntry e : bp.blocks) {
			if (e.dy() != 0) continue;
			if (anchor.offset(e.transformedOffset(rot, false, bp.size)).equals(worldPos)) {
				return existing.getBlock() == e.state().getBlock();
			}
		}
		return false;
	}
}
