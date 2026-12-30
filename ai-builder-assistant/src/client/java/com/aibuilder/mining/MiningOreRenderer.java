package com.aibuilder.mining;

import com.aibuilder.config.ModConfig;
import com.aibuilder.ui.AiSounds;
import com.aibuilder.ui.AiTheme;
import com.aibuilder.ui.AiUiConfig;
import com.aibuilder.ui.ClaritySessionController;
import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.platform.DepthTestFunction;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.fabricmc.fabric.api.client.rendering.v1.world.WorldRenderContext;
import net.fabricmc.fabric.api.client.rendering.v1.world.WorldRenderEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.renderer.ShapeRenderer;
import net.minecraft.client.renderer.rendertype.RenderSetup;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.joml.Matrix4f;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Singleplayer-only, non-transparent through-wall Ore Highlighter with:
 * - Bounded horizontal/vertical scan from AiUiConfig (never scans down to bedrock)
 * - 26-neighbor BFS Vein Grouping
 * - 6-neighbor Lava adjacency warning
 * - Session mined ore counter (reset on world change/disconnect)
 * - Crisp wireframe outline + tracer line to focused or nearest target
 */
public final class MiningOreRenderer {
	public record OreSpec(String id, String label, int colorRgb, Item iconItem, Set<String> blockIds) {
		public int argb(int alpha) { return (alpha << 24) | (colorRgb & 0x00FFFFFF); }
	}

	public record FoundOre(BlockPos pos, OreSpec spec, double distSq, boolean nearLava) {
		public double dist() { return Math.sqrt(distSq); }
	}

	public record OreVein(OreSpec spec, BlockPos nearestPos, int count, double distSq, boolean nearLava) {
		public double dist() { return Math.sqrt(distSq); }
	}

	public static final List<OreSpec> ORES = List.of(
			new OreSpec("diamond", "Diamond", 0x4CE6F5, Items.DIAMOND, Set.of("diamond_ore", "deepslate_diamond_ore")),
			new OreSpec("ancient_debris", "Ancient Debris", 0xFF8C42, Items.ANCIENT_DEBRIS, Set.of("ancient_debris")),
			new OreSpec("emerald", "Emerald", 0x5EE3A1, Items.EMERALD, Set.of("emerald_ore", "deepslate_emerald_ore")),
			new OreSpec("gold", "Gold", 0xF5C542, Items.RAW_GOLD, Set.of("gold_ore", "deepslate_gold_ore", "nether_gold_ore")),
			new OreSpec("iron", "Iron", 0xD8C3A5, Items.RAW_IRON, Set.of("iron_ore", "deepslate_iron_ore")),
			new OreSpec("lapis", "Lapis Lazuli", 0x4A7CFF, Items.LAPIS_LAZULI, Set.of("lapis_ore", "deepslate_lapis_ore")),
			new OreSpec("redstone", "Redstone", 0xF05454, Items.REDSTONE, Set.of("redstone_ore", "deepslate_redstone_ore")),
			new OreSpec("coal", "Coal", 0x7A828C, Items.COAL, Set.of("coal_ore", "deepslate_coal_ore")),
			new OreSpec("copper", "Copper", 0xE08A5E, Items.RAW_COPPER, Set.of("copper_ore", "deepslate_copper_ore"))
	);

	private static final RenderPipeline ORE_LINE_PIPELINE = RenderPipelines.register(
			RenderPipeline.builder(RenderPipelines.LINES_SNIPPET)
					.withLocation(Identifier.fromNamespaceAndPath("ai-builder-assistant", "pipeline/ore_lines"))
					.withDepthTestFunction(DepthTestFunction.NO_DEPTH_TEST)
					.withDepthWrite(false)
					.build()
	);
	private static final RenderType ORE_LINES = RenderType.create(
			"aibuilder_ore_lines",
			RenderSetup.builder(ORE_LINE_PIPELINE).createRenderSetup()
	);
	private static final VoxelShape UNIT_BOX = Shapes.create(0.01, 0.01, 0.01, 0.99, 0.99, 0.99);

	private static final List<FoundOre> FOUND = new ArrayList<>();
	private static final List<OreVein> VEINS = new ArrayList<>();
	private static BlockPos lastScanOrigin = null;
	private static int tickCounter = 0;
	private static BlockPos focusedPos = null;
	private static String focusedLabel = null;
	private static int focusedColorRgb = 0x4CE6F5;
	private static int sessionMinedCount = 0;

	private MiningOreRenderer() {}

	public static void register() {
		WorldRenderEvents.BEFORE_TRANSLUCENT.register(MiningOreRenderer::onRenderWorld);
	}

	public static void clear() {
		FOUND.clear();
		VEINS.clear();
		lastScanOrigin = null;
		tickCounter = 0;
		focusedPos = null;
		focusedLabel = null;
		sessionMinedCount = 0;
	}

	public static void forceRescan() {
		lastScanOrigin = null;
		tickCounter = 9999;
	}

	public static int getSessionMinedCount() { return sessionMinedCount; }
	public static void setFocus(BlockPos pos, String label, int colorRgb) { focusedPos = pos; focusedLabel = label; focusedColorRgb = colorRgb; }
	public static void clearFocus() { focusedPos = null; focusedLabel = null; }
	public static BlockPos getFocusedPos() { return focusedPos; }
	public static List<FoundOre> getFoundSnapshot() { return List.copyOf(FOUND); }
	public static List<OreVein> getVeinsSnapshot() { return List.copyOf(VEINS); }

	public static FoundOre getPrimaryTarget() {
		if (focusedPos != null) {
			for (FoundOre f : FOUND) {
				if (f.pos.equals(focusedPos)) return f;
			}
			Minecraft mc = Minecraft.getInstance();
			if (mc.player != null) {
				double d2 = mc.player.blockPosition().distSqr(focusedPos);
				return new FoundOre(focusedPos, new OreSpec("pin", focusedLabel == null ? "Pin" : focusedLabel, focusedColorRgb, Items.COMPASS, Set.of()), d2, false);
			}
		}
		return FOUND.isEmpty() ? null : FOUND.get(0);
	}

	public static void tick(Minecraft mc) {
		AiUiConfig cfg = AiUiConfig.get();
		if (!cfg.miningEnabled || !ClaritySessionController.isMiningVisualActive() || !ModConfig.isSingleplayerAllowed() || mc.level == null || mc.player == null) {
			if (!FOUND.isEmpty() || !VEINS.isEmpty()) {
				FOUND.clear();
				VEINS.clear();
			}
			return;
		}
		// Count & remove mined ores immediately
		if (!FOUND.isEmpty()) {
			int before = FOUND.size();
			FOUND.removeIf(f -> {
				BlockState bs = mc.level.getBlockState(f.pos);
				if (!matchesSpec(bs.getBlock(), f.spec)) {
					if (bs.isAir()) {
						sessionMinedCount++;
						ClaritySessionController.touchMining();
					}
					return true;
				}
				return false;
			});
			if (FOUND.size() != before) rebuildVeins();
			if (focusedPos != null && mc.level.getBlockState(focusedPos).isAir()) clearFocus();
		}

		tickCounter++;
		BlockPos pPos = mc.player.blockPosition();
		boolean movedFar = lastScanOrigin == null || pPos.distSqr(lastScanOrigin) >= 16.0;
		if (!movedFar && tickCounter < cfg.miningScanIntervalTicks) return;

		tickCounter = 0;
		lastScanOrigin = pPos;
		runBoundedScan(mc.level, pPos, cfg);
	}

	private static void runBoundedScan(ClientLevel level, BlockPos origin, AiUiConfig cfg) {
		List<OreSpec> active = new ArrayList<>();
		for (OreSpec s : ORES) {
			if (cfg.selectedOres.contains(s.id)) active.add(s);
		}
		if (active.isEmpty()) {
			FOUND.clear();
			VEINS.clear();
			return;
		}

		int hr = cfg.miningHorizontalRadius;
		int minX = origin.getX() - hr;
		int maxX = origin.getX() + hr;
		int minZ = origin.getZ() - hr;
		int maxZ = origin.getZ() + hr;
		int minY = Math.max(level.getMinY(), origin.getY() - cfg.miningDepthDown);
		int maxY = Math.min(level.getMaxY() - 1, origin.getY() + cfg.miningHeightUp);

		List<FoundOre> results = new ArrayList<>();
		BlockPos.MutableBlockPos mpos = new BlockPos.MutableBlockPos();
		boolean checkLava = cfg.miningLavaWarning;

		for (int x = minX; x <= maxX; x++) {
			for (int z = minZ; z <= maxZ; z++) {
				for (int y = minY; y <= maxY; y++) {
					mpos.set(x, y, z);
					BlockState bs = level.getBlockState(mpos);
					if (bs.isAir()) continue;
					Block b = bs.getBlock();
					if (b == Blocks.STONE || b == Blocks.DEEPSLATE || b == Blocks.DIRT || b == Blocks.GRASS_BLOCK
							|| b == Blocks.NETHERRACK || b == Blocks.BEDROCK || b == Blocks.GRANITE
							|| b == Blocks.DIORITE || b == Blocks.ANDESITE || b == Blocks.TUFF || b == Blocks.GRAVEL) {
						continue;
					}
					String path = BuiltInRegistries.BLOCK.getKey(b).getPath();
					OreSpec hit = null;
					for (OreSpec s : active) {
						if (s.blockIds.contains(path)) { hit = s; break; }
					}
					if (hit == null) continue;
					BlockPos imm = mpos.immutable();
					boolean lava = checkLava && isAdjacentToLava(level, imm);
					results.add(new FoundOre(imm, hit, origin.distSqr(imm), lava));
				}
			}
		}

		results.sort(Comparator.comparingDouble(FoundOre::distSq));
		int cap = Math.max(1, cfg.miningMaxRenderedOres);
		FOUND.clear();
		for (int i = 0; i < Math.min(cap, results.size()); i++) {
			FoundOre fo = results.get(i);
			FOUND.add(fo);
			if (fo.nearLava && cfg.miningLavaWarning) AiSounds.miningLavaWarning();
			if ("diamond".equals(fo.spec.id) || "ancient_debris".equals(fo.spec.id) || "emerald".equals(fo.spec.id)) {
				AiSounds.miningRareVein();
			}
		}
		rebuildVeins();
	}

	private static void rebuildVeins() {
		VEINS.clear();
		if (FOUND.isEmpty()) return;

		Map<BlockPos, FoundOre> byPos = new HashMap<>(FOUND.size() * 2);
		for (FoundOre f : FOUND) byPos.put(f.pos, f);
		Set<BlockPos> visited = new HashSet<>();

		for (FoundOre start : FOUND) {
			if (!visited.add(start.pos)) continue;
			Deque<FoundOre> q = new ArrayDeque<>();
			q.add(start);
			int count = 0;
			boolean lava = false;
			FoundOre nearest = start;

			while (!q.isEmpty()) {
				FoundOre cur = q.poll();
				count++;
				if (cur.nearLava) lava = true;
				if (cur.distSq < nearest.distSq) nearest = cur;
				for (int dx = -1; dx <= 1; dx++) {
					for (int dy = -1; dy <= 1; dy++) {
						for (int dz = -1; dz <= 1; dz++) {
							if (dx == 0 && dy == 0 && dz == 0) continue;
							BlockPos np = cur.pos.offset(dx, dy, dz);
							FoundOre next = byPos.get(np);
							if (next != null && next.spec.id.equals(start.spec.id) && visited.add(np)) {
								q.add(next);
							}
						}
					}
				}
			}
			VEINS.add(new OreVein(start.spec, nearest.pos, count, nearest.distSq, lava));
		}
		VEINS.sort(Comparator.comparingDouble(OreVein::distSq));
	}

	private static boolean matchesSpec(Block b, OreSpec spec) {
		if (spec == null || spec.blockIds.isEmpty()) return false;
		return spec.blockIds.contains(BuiltInRegistries.BLOCK.getKey(b).getPath());
	}

	private static boolean isAdjacentToLava(ClientLevel level, BlockPos pos) {
		for (Direction d : Direction.values()) {
			BlockState ns = level.getBlockState(pos.relative(d));
			if (ns.is(Blocks.LAVA) || ns.getFluidState().is(Fluids.LAVA) || ns.getFluidState().is(Fluids.FLOWING_LAVA)) {
				return true;
			}
		}
		return false;
	}

	private static void onRenderWorld(WorldRenderContext ctx) {
		AiUiConfig cfg = AiUiConfig.get();
		if (!cfg.miningEnabled || !ClaritySessionController.isMiningVisualActive() || !ModConfig.isSingleplayerAllowed()) return;
		Minecraft mc = Minecraft.getInstance();
		if (mc.level == null || mc.player == null) return;
		if (FOUND.isEmpty() && focusedPos == null) return;

		PoseStack pose = ctx.matrices();
		MultiBufferSource consumers = ctx.consumers();
		Vec3 cam = ctx.worldState().cameraRenderState.pos;
		VertexConsumer lines = consumers.getBuffer(ORE_LINES);

		int cap = Math.min(FOUND.size(), cfg.miningMaxRenderedOres);
		for (int i = 0; i < cap; i++) {
			FoundOre fo = FOUND.get(i);
			boolean isFocus = focusedPos != null && fo.pos.equals(focusedPos);
			int col = fo.nearLava && cfg.miningLavaWarning ? AiTheme.LAVA_WARN : fo.spec.argb(isFocus ? 255 : 225);
			ShapeRenderer.renderShape(pose, lines, UNIT_BOX,
					fo.pos.getX() - cam.x, fo.pos.getY() - cam.y, fo.pos.getZ() - cam.z,
					col, isFocus ? 3.2f : (fo.nearLava ? 2.5f : 1.9f));
		}

		FoundOre primary = getPrimaryTarget();
		if (primary != null && focusedPos != null) {
			ShapeRenderer.renderShape(pose, lines, UNIT_BOX,
					focusedPos.getX() - cam.x, focusedPos.getY() - cam.y, focusedPos.getZ() - cam.z,
					primary.spec.argb(255), 3.2f);
		}

		if (cfg.miningTracer && primary != null) {
			Vec3 look = mc.player.getLookAngle();
			float sx = (float) (look.x * 0.6), sy = (float) (look.y * 0.6), sz = (float) (look.z * 0.6);
			float ex = (float) (primary.pos.getX() + 0.5 - cam.x);
			float ey = (float) (primary.pos.getY() + 0.5 - cam.y);
			float ez = (float) (primary.pos.getZ() + 0.5 - cam.z);
			float dx = ex - sx, dy = ey - sy, dz = ez - sz;
			float len = (float) Math.max(0.001, Math.sqrt(dx * dx + dy * dy + dz * dz));
			int tc = primary.nearLava && cfg.miningLavaWarning ? AiTheme.LAVA_WARN : primary.spec.argb(220);
			int r = (tc >>> 16) & 0xFF, g = (tc >>> 8) & 0xFF, b = tc & 0xFF, a = (tc >>> 24) & 0xFF;
			Matrix4f mat = pose.last().pose();
			lines.addVertex(mat, sx, sy, sz).setColor(r, g, b, a).setNormal(pose.last(), dx / len, dy / len, dz / len).setLineWidth(1.6f);
			lines.addVertex(mat, ex, ey, ez).setColor(r, g, b, a).setNormal(pose.last(), dx / len, dy / len, dz / len).setLineWidth(1.6f);
		}
	}

	public static String computeRelativeArrow(Minecraft mc, BlockPos target) {
		if (mc.player == null) return "•";
		double dx = (target.getX() + 0.5) - mc.player.getX();
		double dz = (target.getZ() + 0.5) - mc.player.getZ();
		double targetYaw = Math.toDegrees(Math.atan2(-dx, dz));
		double rel = ((targetYaw - mc.player.getYRot()) % 360.0 + 540.0) % 360.0 - 180.0;
		if (Math.abs(rel) <= 22.5) return "↑";
		if (rel > 22.5 && rel <= 67.5) return "↗";
		if (rel > 67.5 && rel <= 112.5) return "→";
		if (rel > 112.5 && rel <= 157.5) return "↘";
		if (rel < -22.5 && rel >= -67.5) return "↖";
		if (rel < -67.5 && rel >= -112.5) return "←";
		if (rel < -112.5 && rel >= -157.5) return "↙";
		return "↓";
	}
}
