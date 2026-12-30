package com.aibuilder.render;

import com.aibuilder.blueprint.Blueprint;
import com.aibuilder.blueprint.BlueprintManager;
import com.aibuilder.config.ModConfig;
import com.aibuilder.render.hologram.SchematicWorldRenderer;
import com.aibuilder.ui.ClaritySessionController;
import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.platform.DepthTestFunction;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.fabricmc.fabric.api.client.rendering.v1.world.WorldRenderContext;
import net.fabricmc.fabric.api.client.rendering.v1.world.WorldRenderEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.renderer.ShapeRenderer;
import net.minecraft.client.renderer.rendertype.RenderSetup;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.List;

public final class HologramRenderer {
	private static final Logger LOGGER = LoggerFactory.getLogger("ai-builder-assistant");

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
		SchematicWorldRenderer.clearAll();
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

			if (!circuitBroken && cfg.enableLocalHologram && ClaritySessionController.isBuildVisualActive()) {
				var pinned = BlueprintManager.getPinned();
				if (!pinned.isEmpty()) {
					for (BlueprintManager.PinnedBlueprint p : pinned) {
						if (p.blueprint != null && p.visible) {
							SchematicWorldRenderer.render(mc, pose, consumers, cam,
									p.blueprint, p.anchor, p.rotation, p.mirrored, p.layerOnly, p.currentLayer, cfg.renderDistance);
						}
					}
				} else {
					Blueprint bp = BlueprintManager.getActive();
					if (bp != null && BlueprintManager.isVisible()) {
						SchematicWorldRenderer.render(mc, pose, consumers, cam, bp,
								BlueprintManager.getAnchor(), BlueprintManager.getRotation(), BlueprintManager.isMirrored(),
								BlueprintManager.isLayerOnly(), BlueprintManager.getCurrentLayer(), cfg.renderDistance);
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
}
