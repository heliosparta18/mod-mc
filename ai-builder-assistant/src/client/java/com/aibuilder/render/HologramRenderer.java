package com.aibuilder.render;

import com.aibuilder.blueprint.Blueprint;
import com.aibuilder.blueprint.BlueprintManager;
import com.aibuilder.config.ModConfig;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.fabricmc.fabric.api.client.rendering.v1.world.WorldRenderContext;
import net.fabricmc.fabric.api.client.rendering.v1.world.WorldRenderEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.ShapeRenderer;
import net.minecraft.client.renderer.block.BlockRenderDispatcher;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

public final class HologramRenderer {
	private HologramRenderer() {
	}

	public static void register() {
		WorldRenderEvents.BEFORE_TRANSLUCENT.register(HologramRenderer::onRenderWorld);
	}

	private static void onRenderWorld(WorldRenderContext ctx) {
		ModConfig cfg = ModConfig.get();
		if (!cfg.enabled || !ModConfig.isSingleplayerAllowed()) {
			return;
		}
		Minecraft mc = Minecraft.getInstance();
		if (mc.level == null || mc.player == null) {
			return;
		}

		PoseStack pose = ctx.matrices();
		MultiBufferSource consumers = ctx.consumers();
		Vec3 cam = ctx.worldState().cameraRenderState.pos;
		VertexConsumer lineConsumer = consumers.getBuffer(RenderTypes.lines());

		if (OreScanner.hasTarget()) {
			int oreColor = OreScanner.getColor();
			for (BlockPos orePos : OreScanner.getCachedPositions()) {
				ShapeRenderer.renderShape(pose, lineConsumer, Shapes.block(),
						orePos.getX() - cam.x, orePos.getY() - cam.y, orePos.getZ() - cam.z,
						oreColor, 2.2f);
			}
		}

		Blueprint bp = BlueprintManager.getActive();
		if (bp == null || !BlueprintManager.isVisible()) {
			return;
		}

		BlockPos anchor = BlueprintManager.getAnchor();
		int rot = BlueprintManager.getRotation();
		int maxDistSq = cfg.renderDistance * cfg.renderDistance;

		BlockRenderDispatcher dispatcher = mc.getBlockRenderer();
		int alphaInt = Math.max(20, Math.min(245, Math.round(cfg.hologramOpacity * 255.0f)));
		MultiBufferSource ghostSource = rt -> new AlphaVertexConsumer(
				consumers.getBuffer(RenderTypes.translucentMovingBlock()), alphaInt);

		int[] rSize = bp.rotatedSize(rot);
		VoxelShape boundsBox = Shapes.create(0.0, 0.0, 0.0, rSize[0], rSize[1], rSize[2]);
		ShapeRenderer.renderShape(pose, lineConsumer, boundsBox,
				anchor.getX() - cam.x, anchor.getY() - cam.y, anchor.getZ() - cam.z,
				0x8833CCFF, 1.5f);

		for (Blueprint.BlockEntry entry : bp.blocks) {
			BlockPos worldPos = anchor.offset(entry.rotatedOffset(rot, bp.size));
			if (worldPos.distSqr(mc.player.blockPosition()) > maxDistSq) {
				continue;
			}
			BlockState existing = mc.level.getBlockState(worldPos);
			BlockState target = entry.state();
			if (existing.getBlock() == target.getBlock()) {
				continue;
			}

			double rx = worldPos.getX() - cam.x;
			double ry = worldPos.getY() - cam.y;
			double rz = worldPos.getZ() - cam.z;

			if (existing.isAir() || existing.canBeReplaced()) {
				pose.pushPose();
				pose.translate(rx, ry, rz);
				dispatcher.renderSingleBlock(target, pose, ghostSource, LightTexture.FULL_BRIGHT, OverlayTexture.NO_OVERLAY);
				pose.popPose();
				ShapeRenderer.renderShape(pose, lineConsumer, Shapes.block(), rx, ry, rz, 0x5588EEFF, 1.2f);
			} else if (cfg.showWrongBlockHighlight) {
				ShapeRenderer.renderShape(pose, lineConsumer, Shapes.block(), rx, ry, rz, 0xCCFF3333, 2.5f);
			}
		}
	}

	private static final class AlphaVertexConsumer implements VertexConsumer {
		private final VertexConsumer delegate;
		private final int alpha;

		AlphaVertexConsumer(VertexConsumer delegate, int alpha) {
			this.delegate = delegate;
			this.alpha = alpha;
		}

		@Override
		public VertexConsumer addVertex(float x, float y, float z) {
			return delegate.addVertex(x, y, z);
		}

		@Override
		public VertexConsumer setColor(int r, int g, int b, int a) {
			return delegate.setColor(r, g, b, (a * alpha) / 255);
		}

		@Override
		public VertexConsumer setColor(int argb) {
			int a = (argb >>> 24) & 0xFF;
			int scaled = (a * alpha) / 255;
			return delegate.setColor((scaled << 24) | (argb & 0x00FFFFFF));
		}

		@Override
		public VertexConsumer setUv(float u, float v) {
			return delegate.setUv(u, v);
		}

		@Override
		public VertexConsumer setUv1(int u, int v) {
			return delegate.setUv1(u, v);
		}

		@Override
		public VertexConsumer setUv2(int u, int v) {
			return delegate.setUv2(u, v);
		}

		@Override
		public VertexConsumer setNormal(float x, float y, float z) {
			return delegate.setNormal(x, y, z);
		}

		@Override
		public VertexConsumer setLineWidth(float width) {
			return delegate.setLineWidth(width);
		}
	}
}
