package com.aibuilder.render;

import com.aibuilder.blueprint.Blueprint;
import com.aibuilder.blueprint.BlueprintManager;
import com.aibuilder.config.ModConfig;
import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.platform.DepthTestFunction;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.fabricmc.fabric.api.client.rendering.v1.world.WorldRenderContext;
import net.fabricmc.fabric.api.client.rendering.v1.world.WorldRenderEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.renderer.ShapeRenderer;
import net.minecraft.client.renderer.block.BlockRenderDispatcher;
import net.minecraft.client.renderer.rendertype.RenderSetup;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.Property;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.List;

public final class HologramRenderer {
	private static final Logger LOGGER = LoggerFactory.getLogger("ai-builder-assistant");
	private static final int MAX_RENDERED_BLOCKS = 2000;

	private static final RenderPipeline FINDER_PIPELINE = RenderPipelines.register(
			RenderPipeline.builder(RenderPipelines.LINES_SNIPPET)
					.withLocation(Identifier.fromNamespaceAndPath("ai-builder-assistant", "pipeline/finder_lines"))
					.withDepthTestFunction(DepthTestFunction.NO_DEPTH_TEST)
					.withDepthWrite(false)
					.build()
	);
	private static final RenderType FINDER_LINES = RenderType.create(
			"aibuilder_finder_lines",
			RenderSetup.builder(FINDER_PIPELINE).createRenderSetup()
	);

	private static volatile boolean circuitBroken = false;
	private static volatile String crosshairWrongLabel = null;

	private record RenderItem(BlockPos pos, BlockState state, boolean wrongBlock, boolean needsSupport) {
	}

	private HologramRenderer() {
	}

	public static void resetCircuitBreaker() {
		circuitBroken = false;
	}

	public static String getCrosshairWrongLabel() {
		return crosshairWrongLabel;
	}

	public static void panicReset() {
		circuitBroken = false;
		crosshairWrongLabel = null;
		OreScanner.clear();
		if (BlueprintManager.isVisible()) {
			BlueprintManager.toggleVisible();
		}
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

		try {
			PoseStack pose = ctx.matrices();
			MultiBufferSource consumers = ctx.consumers();
			Vec3 cam = ctx.worldState().cameraRenderState.pos;
			crosshairWrongLabel = null;

			if (!circuitBroken && cfg.enableLocalHologram) {
				var pinned = BlueprintManager.getPinned();
				if (!pinned.isEmpty()) {
					for (BlueprintManager.PinnedBlueprint p : pinned) {
						if (p.blueprint != null && p.visible) {
							renderBlueprint(mc, pose, consumers, cam, cfg, p.blueprint, p.anchor, p.rotation, p.mirrored, p.layerOnly, p.currentLayer);
						}
					}
				} else {
					Blueprint bp = BlueprintManager.getActive();
					if (bp != null && BlueprintManager.isVisible()) {
						renderBlueprint(mc, pose, consumers, cam, cfg, bp,
								BlueprintManager.getAnchor(), BlueprintManager.getRotation(), BlueprintManager.isMirrored(),
								BlueprintManager.isLayerOnly(), BlueprintManager.getCurrentLayer());
					}
				}
			}

			if (OreScanner.hasTarget() && !OreScanner.getCachedPositions().isEmpty()) {
				renderFinderPass(pose, consumers, cam);
			}
		} catch (Throwable t) {
			ModConfig.lastError = t.getClass().getSimpleName() + ": " + t.getMessage();
			if (!circuitBroken) {
				circuitBroken = true;
				LOGGER.error("[AI Builder] Render hologram dihentikan sementara karena error:", t);
				if (mc.player != null) {
					mc.player.displayClientMessage(
							Component.literal("§c[AI Builder] Render hologram dimatikan sementara (error render). Ketik /ai panic untuk reset."),
							false);
				}
			}
		}
	}

	private static void renderBlueprint(Minecraft mc, PoseStack pose, MultiBufferSource consumers, Vec3 cam,
										ModConfig cfg, Blueprint bp, BlockPos anchor, int rot, boolean mirror,
										boolean layerOnly, int curLayer) {
		int maxDistSq = cfg.renderDistance * cfg.renderDistance;
		BlockPos playerPos = mc.player.blockPosition();
		BlockPos lookPos = (mc.hitResult instanceof BlockHitResult bhr && bhr.getType() == HitResult.Type.BLOCK)
				? bhr.getBlockPos() : null;

		List<Blueprint.BlockEntry> entries = bp.blocks;
		List<RenderItem> missing = new ArrayList<>();
		List<RenderItem> wrong = new ArrayList<>();

		int maxBlocks = cfg.hologramMaxRenderedBlocks;
		for (int i = 0; i < entries.size() && (missing.size() + wrong.size()) < maxBlocks; i++) {
			Blueprint.BlockEntry entry = entries.get(i);
			if (layerOnly && entry.dy() != curLayer) {
				continue;
			}
			BlockState target = Blueprint.transformState(entry.state(), rot, mirror);
			if (target == null || target.isAir()) {
				continue;
			}
			BlockPos worldPos = anchor.offset(entry.transformedOffset(rot, mirror, bp.size));
			if (worldPos.distSqr(playerPos) > maxDistSq) {
				continue;
			}
			BlockState existing = mc.level.getBlockState(worldPos);
			boolean sameBlock = existing.getBlock() == target.getBlock();
			boolean sameState = sameBlock && statesMatchKeyProps(existing, target);
			if (sameState && cfg.hideCompletedBlocks) {
				continue;
			}
			if (existing.isAir() || existing.canBeReplaced()) {
				boolean supportMissing = needsSupport(entry.blockId()) && mc.level.getBlockState(worldPos.below()).isAir();
				missing.add(new RenderItem(worldPos, target, false, supportMissing));
			} else if (cfg.showWrongBlockHighlight) {
				wrong.add(new RenderItem(worldPos, target, true, false));
				if (worldPos.equals(lookPos)) {
					crosshairWrongLabel = (sameBlock ? "Salah arah: " : "Salah blok: ")
							+ target.getBlock().getName().getString();
				}
			}
		}

		// Pass 1: Ghost blocks (dedicated translucentMovingBlock RenderType)
		if (!missing.isEmpty()) {
			BlockRenderDispatcher dispatcher = mc.getBlockRenderer();
			int alphaInt = Math.max(20, Math.min(245, Math.round(cfg.hologramOpacity * 255.0f)));
			MultiBufferSource ghostSource = rt -> new AlphaVertexConsumer(
					consumers.getBuffer(RenderTypes.translucentMovingBlock()), alphaInt);

			for (RenderItem item : missing) {
				pose.pushPose();
				pose.translate(item.pos.getX() - cam.x, item.pos.getY() - cam.y, item.pos.getZ() - cam.z);
				dispatcher.renderSingleBlock(item.state, pose, ghostSource, LightTexture.FULL_BRIGHT, OverlayTexture.NO_OVERLAY);
				pose.popPose();
			}
		}

		// Pass 2: Outlines (single uninterrupted RenderTypes.lines() pass)
		VertexConsumer lineConsumer = consumers.getBuffer(RenderTypes.lines());
		int[] rSize = bp.rotatedSize(rot);
		VoxelShape boundsBox = Shapes.create(0.0, 0.0, 0.0, rSize[0], rSize[1], rSize[2]);
		ShapeRenderer.renderShape(pose, lineConsumer, boundsBox,
				anchor.getX() - cam.x, anchor.getY() - cam.y, anchor.getZ() - cam.z,
				0x8833CCFF, 1.5f);

		for (RenderItem item : missing) {
			int col = (cfg.showSupportOrder && item.needsSupport) ? 0xBBFFAA22 : 0x5588EEFF;
			ShapeRenderer.renderShape(pose, lineConsumer, Shapes.block(),
					item.pos.getX() - cam.x, item.pos.getY() - cam.y, item.pos.getZ() - cam.z,
					col, item.needsSupport ? 1.8f : 1.2f);
		}
		for (RenderItem item : wrong) {
			ShapeRenderer.renderShape(pose, lineConsumer, Shapes.block(),
					item.pos.getX() - cam.x, item.pos.getY() - cam.y, item.pos.getZ() - cam.z,
					0xCCFF3333, 2.5f);
		}
		if (cfg.showTerrainPreview) {
			TerrainPreview.renderOutlines(mc, pose, lineConsumer, cam, bp, anchor, rot, maxDistSq);
		}
	}

	private static boolean statesMatchKeyProps(BlockState existing, BlockState target) {
		Property<?>[] keys = {
				BlockStateProperties.HORIZONTAL_FACING, BlockStateProperties.FACING,
				BlockStateProperties.HALF, BlockStateProperties.AXIS, BlockStateProperties.STAIRS_SHAPE
		};
		for (Property<?> p : keys) {
			if (target.hasProperty(p) && existing.hasProperty(p)) {
				if (!existing.getValue(p).equals(target.getValue(p))) {
					return false;
				}
			}
		}
		return true;
	}

	private static boolean needsSupport(String blockId) {
		if (blockId == null) return false;
		return blockId.contains("door") || blockId.contains("lantern") || blockId.contains("torch")
				|| blockId.contains("carpet") || blockId.contains("sand") || blockId.contains("gravel")
				|| blockId.contains("rail") || blockId.contains("redstone");
	}

	private static void renderFinderPass(PoseStack pose, MultiBufferSource consumers, Vec3 cam) {
		VertexConsumer xray = consumers.getBuffer(FINDER_LINES);
		int oreColor = OreScanner.getColor();
		List<BlockPos> list = OreScanner.getCachedPositions();
		for (int i = 0; i < list.size(); i++) {
			BlockPos orePos = list.get(i);
			double ox = orePos.getX() - cam.x;
			double oy = orePos.getY() - cam.y;
			double oz = orePos.getZ() - cam.z;
			ShapeRenderer.renderShape(pose, xray, Shapes.block(), ox, oy, oz, oreColor, i == 0 ? 3.0f : 1.6f);
			if (i == 0) {
				VoxelShape beam = Shapes.create(0.45, -1.5, 0.45, 0.55, 2.5, 0.55);
				ShapeRenderer.renderShape(pose, xray, beam, ox, oy, oz, 0x8838BDF8, 2.0f);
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
