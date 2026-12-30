package com.aibuilder.render.hologram;

import com.aibuilder.blueprint.Blueprint;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.block.BlockRenderDispatcher;
import net.minecraft.client.renderer.block.model.BlockModelPart;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.EntityBlock;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.Property;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Full native Litematica-style renderer:
 * - 16x16x16 section cache with pre-collected BlockModelParts & dirty flags.
 * - Separate SOLID -> CUTOUT -> back-to-front sorted TRANSLUCENT render passes.
 * - Virtual face culling (optional translucentInnerSides toggle).
 * - BlockEntity fallback rendering (chests, beds, signs, banners, skulls).
 * - Live Verifier summary grouped by status & block type.
 */
public final class SchematicWorldRenderer {
	public enum LayerKind { SOLID, CUTOUT, TRANSLUCENT }
	public record RenderEntry(BlockPos pos, BlockState expected, boolean occluded, LayerKind layer,
							  List<BlockModelPart> parts, boolean isBlockEntity) {}

	public record VerifierSummary(int matched, int missing, int wrongState, int wrongBlock, int extra,
								  Map<String, Integer> missingByBlock) {}

	private static final class CachedSection {
		final List<RenderEntry> missing = new ArrayList<>();
		final List<RenderEntry> wrongState = new ArrayList<>();
		final List<RenderEntry> wrongBlock = new ArrayList<>();
		final List<BlockPos> extra = new ArrayList<>();
		int matchedCount = 0;
		boolean dirty = true;
		long lastRebuildMs = 0L;
	}

	private static final SchematicWorld SCHEMATIC_WORLD = new SchematicWorld();
	private static final Map<SectionPos, CachedSection> SECTIONS = new HashMap<>();

	private static HologramPlacement activePlacement;
	private static Blueprint lastBp;
	private static BlockPos lastOrigin;
	private static int lastRotDeg;
	private static boolean lastMirrored;
	private static boolean lastLayerOnly;
	private static int lastLayerY;

	private static float ghostAlpha = 0.46f;
	private static boolean verifierEnabled = true;
	private static boolean showExtraBlocks = false;
	private static boolean showBoundingBox = true;
	private static boolean translucentInnerSides = false;
	private static boolean manualLayerOverride = false;

	private SchematicWorldRenderer() {}

	public static HologramPlacement getPlacement() { return activePlacement; }
	public static BlockState getExpectedAt(BlockPos pos) { return SCHEMATIC_WORLD.getBlocks().get(pos); }
	public static float getGhostAlpha() { return ghostAlpha; }
	public static void setGhostAlpha(float alpha) { ghostAlpha = Math.max(0.10f, Math.min(1.0f, alpha)); }
	public static boolean isVerifierEnabled() { return verifierEnabled; }
	public static void setVerifierEnabled(boolean enabled) { verifierEnabled = enabled; }
	public static boolean isShowExtraBlocks() { return showExtraBlocks; }
	public static void setShowExtraBlocks(boolean show) { showExtraBlocks = show; markAllDirty(); }
	public static boolean isShowBoundingBox() { return showBoundingBox; }
	public static void setShowBoundingBox(boolean show) { showBoundingBox = show; }
	public static boolean isTranslucentInnerSides() { return translucentInnerSides; }
	public static void setTranslucentInnerSides(boolean show) { translucentInnerSides = show; markAllDirty(); }

	public static void setLayerOverride(LayerRange.Mode mode, int y) {
		manualLayerOverride = true;
		if (activePlacement != null) {
			LayerRange r = activePlacement.getLayerRange();
			switch (mode) {
				case ALL -> r.setAll();
				case SINGLE_LAYER -> r.setSingleLayer(y);
				case ALL_BELOW -> r.setAllBelow(y);
				case ALL_ABOVE -> r.setAllAbove(y);
			}
			markAllDirty();
		}
	}

	public static void markAllDirty() {
		for (CachedSection s : SECTIONS.values()) s.dirty = true;
	}

	public static void clearAll() {
		SECTIONS.clear();
		SCHEMATIC_WORLD.clear();
		activePlacement = null;
		lastBp = null;
		lastOrigin = null;
		manualLayerOverride = false;
	}

	public static VerifierSummary getVerifierSummary() {
		int matched = 0, miss = 0, wState = 0, wBlock = 0, extra = 0;
		Map<String, Integer> missBy = new HashMap<>();
		for (CachedSection sec : SECTIONS.values()) {
			matched += sec.matchedCount;
			miss += sec.missing.size();
			wState += sec.wrongState.size();
			wBlock += sec.wrongBlock.size();
			extra += sec.extra.size();
			for (RenderEntry r : sec.missing) {
				String name = r.expected.getBlock().getName().getString();
				missBy.merge(name, 1, Integer::sum);
			}
		}
		return new VerifierSummary(matched, miss, wState, wBlock, extra, missBy);
	}

	public static void syncPlacement(Blueprint bp, BlockPos origin, int rotDeg, boolean mirrored,
									 boolean layerOnly, int curLayer, ClientLevel level) {
		boolean changed = (bp != lastBp) || !origin.equals(lastOrigin)
				|| rotDeg != lastRotDeg || mirrored != lastMirrored;
		if (changed || activePlacement == null) {
			activePlacement = new HologramPlacement(bp, origin);
			activePlacement.setRotationDeg(rotDeg);
			activePlacement.setMirror(mirrored ? Mirror.LEFT_RIGHT : Mirror.NONE);
			lastBp = bp;
			lastOrigin = origin;
			lastRotDeg = rotDeg;
			lastMirrored = mirrored;
			SCHEMATIC_WORLD.rebuild(activePlacement, level);
			SECTIONS.clear();
			for (BlockPos wp : SCHEMATIC_WORLD.getBlocks().keySet()) {
				SECTIONS.computeIfAbsent(SectionPos.of(wp), k -> new CachedSection());
			}
			manualLayerOverride = false;
		}
		if (!manualLayerOverride && (layerOnly != lastLayerOnly || curLayer != lastLayerY)) {
			lastLayerOnly = layerOnly;
			lastLayerY = curLayer;
			if (layerOnly) activePlacement.getLayerRange().setSingleLayer(curLayer);
			else activePlacement.getLayerRange().setAll();
			markAllDirty();
		}
	}

	public static void render(Minecraft mc, PoseStack pose, MultiBufferSource consumers, Vec3 cam,
							  Blueprint bp, BlockPos origin, int rotDeg, boolean mirrored,
							  boolean layerOnly, int curLayer, int maxDistBlocks) {
		if (mc.level == null || bp == null) return;
		syncPlacement(bp, origin, rotDeg, mirrored, layerOnly, curLayer, mc.level);
		if (activePlacement == null) return;

		int maxDistSq = maxDistBlocks * maxDistBlocks;
		BlockPos playerPos = mc.player != null ? mc.player.blockPosition() : origin;
		long now = System.currentTimeMillis();
		BlockRenderDispatcher dispatcher = mc.getBlockRenderer();

		List<RenderEntry> solidPass = new ArrayList<>();
		List<RenderEntry> cutoutPass = new ArrayList<>();
		List<RenderEntry> translucentPass = new ArrayList<>();
		List<RenderEntry> allMissing = new ArrayList<>();
		List<RenderEntry> allWrongState = new ArrayList<>();
		List<RenderEntry> allWrongBlock = new ArrayList<>();
		List<BlockPos> allExtra = new ArrayList<>();

		for (var entry : SECTIONS.entrySet()) {
			SectionPos sp = entry.getKey();
			CachedSection sec = entry.getValue();
			if (sec.dirty || (now - sec.lastRebuildMs) > 400L) {
				rebuildSection(mc.level, dispatcher, sp, sec);
				sec.dirty = false;
				sec.lastRebuildMs = now;
			}
			for (RenderEntry r : sec.missing) {
				if (r.pos.distSqr(playerPos) > maxDistSq) continue;
				allMissing.add(r);
				if (!translucentInnerSides && r.occluded) continue;
				switch (r.layer) {
					case SOLID -> solidPass.add(r);
					case CUTOUT -> cutoutPass.add(r);
					case TRANSLUCENT -> translucentPass.add(r);
				}
			}
			for (RenderEntry r : sec.wrongState) {
				if (r.pos.distSqr(playerPos) > maxDistSq) continue;
				allWrongState.add(r);
				translucentPass.add(r);
			}
			for (RenderEntry r : sec.wrongBlock) {
				if (r.pos.distSqr(playerPos) <= maxDistSq) allWrongBlock.add(r);
			}
			if (showExtraBlocks) {
				for (BlockPos p : sec.extra) {
					if (p.distSqr(playerPos) <= maxDistSq) allExtra.add(p);
				}
			}
		}

		// Sort translucent pass strictly back-to-front by camera distance
		translucentPass.sort((a, b) -> Double.compare(
				b.pos.distToCenterSqr(cam.x, cam.y, cam.z),
				a.pos.distToCenterSqr(cam.x, cam.y, cam.z)));

		int alphaInt = Math.max(20, Math.min(245, Math.round(ghostAlpha * 255.0f)));
		VertexConsumer ghostVc = new AlphaVertexConsumer(
				consumers.getBuffer(RenderTypes.translucentMovingBlock()), alphaInt);
		MultiBufferSource beFallbackSrc = rt -> new AlphaVertexConsumer(
				consumers.getBuffer(RenderTypes.translucentMovingBlock()), alphaInt);

		// Strict multi-layer order: SOLID -> CUTOUT -> TRANSLUCENT
		drawLayer(dispatcher, solidPass, cam, pose, ghostVc, beFallbackSrc);
		drawLayer(dispatcher, cutoutPass, cam, pose, ghostVc, beFallbackSrc);
		drawLayer(dispatcher, translucentPass, cam, pose, ghostVc, beFallbackSrc);

		// Bounding box + origin marker + verifier wireframes
		SchematicOverlayRenderer.renderOverlays(pose, consumers, cam, activePlacement,
				allMissing, allWrongState, allWrongBlock, allExtra, verifierEnabled, showExtraBlocks, showBoundingBox);
	}

	private static void drawLayer(BlockRenderDispatcher dispatcher, List<RenderEntry> list,
								  Vec3 cam, PoseStack pose, VertexConsumer vc, MultiBufferSource beFallbackSrc) {
		for (RenderEntry e : list) {
			pose.pushPose();
			pose.translate(e.pos.getX() - cam.x, e.pos.getY() - cam.y, e.pos.getZ() - cam.z);
			if (e.parts.isEmpty() || e.isBlockEntity) {
				dispatcher.renderSingleBlock(e.expected, pose, beFallbackSrc, LightTexture.FULL_BRIGHT, OverlayTexture.NO_OVERLAY);
			} else {
				dispatcher.renderBatched(e.expected, e.pos, SCHEMATIC_WORLD, pose, vc, !translucentInnerSides, e.parts);
			}
			pose.popPose();
		}
	}

	private static void rebuildSection(ClientLevel level, BlockRenderDispatcher dispatcher, SectionPos sp, CachedSection sec) {
		sec.missing.clear();
		sec.wrongState.clear();
		sec.wrongBlock.clear();
		sec.extra.clear();
		sec.matchedCount = 0;
		if (activePlacement == null) return;
		LayerRange range = activePlacement.getLayerRange();
		RandomSource rand = RandomSource.create();

		for (var e : SCHEMATIC_WORLD.getBlocks().entrySet()) {
			BlockPos pos = e.getKey();
			if (!SectionPos.of(pos).equals(sp)) continue;
			int dy = SCHEMATIC_WORLD.getLocalY(pos);
			if (!range.isVisible(dy)) continue;

			BlockState expected = e.getValue();
			BlockState actual = level.getBlockState(pos);
			boolean occluded = SCHEMATIC_WORLD.isFullyOccluded(pos, expected, range);

			if (actual.isAir() || actual.canBeReplaced()) {
				rand.setSeed(expected.getSeed(pos));
				List<BlockModelPart> parts = dispatcher.getBlockModel(expected).collectParts(rand);
				boolean isBe = expected.getBlock() instanceof EntityBlock;
				sec.missing.add(new RenderEntry(pos, expected, occluded, classifyLayer(expected.getBlock()), parts, isBe));
			} else if (actual.getBlock() == expected.getBlock()) {
				if (!statesMatchExact(actual, expected)) {
					rand.setSeed(expected.getSeed(pos));
					List<BlockModelPart> parts = dispatcher.getBlockModel(expected).collectParts(rand);
					sec.wrongState.add(new RenderEntry(pos, expected, false, LayerKind.TRANSLUCENT, parts, expected.getBlock() instanceof EntityBlock));
				} else {
					sec.matchedCount++;
				}
			} else {
				sec.wrongBlock.add(new RenderEntry(pos, expected, false, LayerKind.SOLID, List.of(), false));
			}
		}

		if (showExtraBlocks && activePlacement != null) {
			BlockPos min = SCHEMATIC_WORLD.getMinPos();
			BlockPos max = SCHEMATIC_WORLD.getMaxPos();
			int x1 = Math.max(min.getX(), sp.minBlockX()), x2 = Math.min(max.getX(), sp.maxBlockX());
			int y1 = Math.max(min.getY(), sp.minBlockY()), y2 = Math.min(max.getY(), sp.maxBlockY());
			int z1 = Math.max(min.getZ(), sp.minBlockZ()), z2 = Math.min(max.getZ(), sp.maxBlockZ());
			for (int x = x1; x <= x2; x++) {
				for (int y = y1; y <= y2; y++) {
					if (!range.isVisible(y - min.getY())) continue;
					for (int z = z1; z <= z2; z++) {
						BlockPos p = new BlockPos(x, y, z);
						if (SCHEMATIC_WORLD.getBlocks().containsKey(p)) continue;
						BlockState actual = level.getBlockState(p);
						if (!actual.isAir() && !actual.canBeReplaced()) sec.extra.add(p);
					}
				}
			}
		}
	}

	private static LayerKind classifyLayer(Block block) {
		String id = BuiltInRegistries.BLOCK.getKey(block).getPath();
		if (id.contains("glass") || id.contains("ice") || id.contains("slime") || id.contains("honey") || id.contains("water")) {
			return LayerKind.TRANSLUCENT;
		}
		if (id.contains("leaves") || id.contains("fence") || id.contains("wall") || id.contains("bars")
				|| id.contains("door") || id.contains("trapdoor") || id.contains("lantern") || id.contains("torch")
				|| id.contains("crop") || id.contains("flower") || id.contains("sapling") || id.contains("ladder")
				|| id.contains("vine") || id.contains("grass") || id.contains("rail")) {
			return LayerKind.CUTOUT;
		}
		return LayerKind.SOLID;
	}

	private static boolean statesMatchExact(BlockState actual, BlockState expected) {
		Property<?>[] keys = {
				BlockStateProperties.HORIZONTAL_FACING, BlockStateProperties.FACING,
				BlockStateProperties.HALF, BlockStateProperties.AXIS, BlockStateProperties.STAIRS_SHAPE
		};
		for (Property<?> p : keys) {
			if (expected.hasProperty(p) && actual.hasProperty(p)) {
				if (!actual.getValue(p).equals(expected.getValue(p))) return false;
			}
		}
		return true;
	}

	private static final class AlphaVertexConsumer implements VertexConsumer {
		private final VertexConsumer delegate;
		private final int alpha;
		private float lastShade = 1.0f;

		AlphaVertexConsumer(VertexConsumer delegate, int alpha) {
			this.delegate = delegate;
			this.alpha = alpha;
		}

		@Override public VertexConsumer addVertex(float x, float y, float z) { return delegate.addVertex(x, y, z); }
		@Override public VertexConsumer setColor(int r, int g, int b, int a) {
			int sr = Math.min(255, Math.round(r * lastShade * 0.94f));
			int sg = Math.min(255, Math.round(g * lastShade * 0.98f));
			int sb = Math.min(255, Math.round(b * lastShade * 1.04f));
			return delegate.setColor(sr, sg, sb, (a * alpha) / 255);
		}
		@Override public VertexConsumer setColor(int argb) {
			int a = (argb >>> 24) & 0xFF;
			int r = (argb >>> 16) & 0xFF;
			int g = (argb >>> 8) & 0xFF;
			int b = argb & 0xFF;
			return setColor(r, g, b, a);
		}
		@Override public VertexConsumer setUv(float u, float v) { return delegate.setUv(u, v); }
		@Override public VertexConsumer setUv1(int u, int v) { return delegate.setUv1(u, v); }
		@Override public VertexConsumer setUv2(int u, int v) { return delegate.setUv2(u, v); }
		@Override public VertexConsumer setNormal(float x, float y, float z) {
			if (y > 0.5f) lastShade = 1.0f;
			else if (y < -0.5f) lastShade = 0.68f;
			else if (Math.abs(z) > Math.abs(x)) lastShade = 0.88f;
			else lastShade = 0.79f;
			return delegate.setNormal(x, y, z);
		}
		@Override public VertexConsumer setLineWidth(float width) { return delegate.setLineWidth(width); }
	}
}
