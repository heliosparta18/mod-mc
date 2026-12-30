package com.aibuilder.ui;

import com.aibuilder.blueprint.Blueprint;
import com.aibuilder.blueprint.BlueprintManager;
import com.aibuilder.config.ModConfig;
import com.aibuilder.mining.MiningOreRenderer;
import com.aibuilder.render.hologram.HologramPlacement;
import com.aibuilder.render.hologram.LayerRange;
import com.aibuilder.render.hologram.SchematicWorldRenderer;
import net.fabricmc.fabric.api.client.rendering.v1.HudRenderCallback;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;

/**
 * Rounded frosted glass Mini HUD pill (Build + Mining), Crosshair Inspector,
 * and calm rounded toast notification with exposed bounds for overlap prevention.
 */
public final class AiMiniHudOverlay {
	private static String toastText = null;
	private static long toastStartMs = 0L;
	private static final long TOAST_DURATION_MS = 2800L;

	private static boolean lastVisible = false;
	private static int lastX = 0, lastY = 0, lastW = 0, lastH = 0;

	private AiMiniHudOverlay() {}

	public static void register() {
		HudRenderCallback.EVENT.register(AiMiniHudOverlay::render);
	}

	public static void showToast(String msg) {
		if (msg == null || msg.isBlank() || !AiUiConfig.get().toastEnabled) return;
		toastText = msg;
		toastStartMs = System.currentTimeMillis();
		AiSounds.toast();
	}

	public static void clearToast() {
		toastText = null;
		toastStartMs = 0L;
	}

	public static boolean isVisible() {
		return lastVisible;
	}

	/** Returns [x, y, width, height] in scaled GUI coordinates, or null if hidden. */
	public static int[] getBounds() {
		return lastVisible ? new int[]{lastX, lastY, lastW, lastH} : null;
	}

	public static int getBottomY() {
		return lastVisible ? lastY + lastH : 0;
	}

	private static void render(GuiGraphics g, DeltaTracker deltaTracker) {
		lastVisible = false;
		AiUiConfig cfg = AiUiConfig.get();
		Minecraft mc = Minecraft.getInstance();
		if (mc.level == null || mc.player == null || mc.options.hideGui) return;
		if (cfg.hudHideOnF3 && mc.getDebugOverlay().showDebugScreen()) return;
		Font font = mc.font;
		int sw = g.guiWidth();
		int sh = g.guiHeight();

		if (!(mc.screen instanceof AiBuilderScreen)) {
			boolean buildActive = ClaritySessionController.isBuildVisualActive();
			boolean miningActive = ClaritySessionController.isMiningVisualActive();
			if (buildActive && cfg.crosshairInspector && BlueprintManager.getActive() != null && BlueprintManager.isVisible()) {
				renderCrosshairInspector(g, mc, font, sw, sh);
			}

			if (cfg.miniHudEnabled) {
				Blueprint bp = BlueprintManager.getActive();
				boolean showBuild = buildActive && bp != null && BlueprintManager.isVisible() && (cfg.hudShowBuildProgress || cfg.hudShowLayer);
				MiningOreRenderer.FoundOre ore = (miningActive && cfg.miningEnabled && cfg.hudShowOreArrow && ModConfig.isSingleplayerAllowed())
						? MiningOreRenderer.getPrimaryTarget() : null;
				boolean showMine = ore != null;
				if (showBuild || showMine) {
					int w = 160;
					int h = 10 + (showBuild ? 28 : 0) + (showMine ? 24 : 0) + (showBuild && showMine ? 6 : 0);
					float s = cfg.miniHudScale;
					int drawW = Math.round(w * s);
					int drawH = Math.round(h * s);

					int x = cfg.hudCustomX >= 0 ? Math.max(8, Math.min(sw - drawW - 8, cfg.hudCustomX)) : switch (cfg.miniHudCorner) {
						case "TOP_LEFT", "BOTTOM_LEFT" -> 8;
						default -> sw - drawW - 8;
					};
					int y = cfg.hudCustomY >= 0 ? Math.max(8, Math.min(sh - drawH - 8, cfg.hudCustomY)) : switch (cfg.miniHudCorner) {
						case "BOTTOM_LEFT", "BOTTOM_RIGHT" -> sh - drawH - 34;
						default -> 8;
					};

					lastVisible = true;
					lastX = x;
					lastY = y;
					lastW = drawW;
					lastH = drawH;

					g.pose().pushMatrix();
					g.pose().translate(x, y);
					g.pose().scale(s, s);

					int accent = AiTheme.accent();
					AiUiFx.drawGlassPanel(g, 0, 0, w, h, 10, AiTheme.panelMain(), AiTheme.BORDER_HAIRLINE);

					int cy = 7;
					if (showBuild) {
						var summary = SchematicWorldRenderer.getVerifierSummary();
						int total = summary.matched() + summary.missing() + summary.wrongState() + summary.wrongBlock();
						float pct = total > 0 ? Math.min(1.0f, summary.matched() / (float) total) : 0.0f;

						String title = AiFont.ellipsize(font, bp.name == null ? "Blueprint" : bp.name, 106);
						AiFont.drawBold(g, font, title, 9, cy, AiTheme.TEXT_PRIMARY);
						if (cfg.hudShowLayer) {
							HologramPlacement pl = SchematicWorldRenderer.getPlacement();
							String layerText = (pl != null && pl.getLayerRange().getMode() != LayerRange.Mode.ALL)
									? "Y:" + pl.getLayerRange().getActiveY() : "ALL";
							AiFont.draw(g, font, layerText, w - 9 - AiFont.width(font, layerText), cy, AiTheme.TEXT_SECONDARY);
						}
						if (cfg.hudShowBuildProgress) {
							int barW = w - 46;
							AiUiFx.drawRoundedRect(g, 9, cy + 14, barW, 4, 2, 0x2AFFFFFF);
							int fillW = Math.round(barW * pct);
							if (fillW >= 3) {
								AiUiFx.drawRoundedRect(g, 9, cy + 14, fillW, 4, 2, pct >= 0.999f ? AiTheme.STATUS_READY : accent);
							}
							String pctText = Math.round(pct * 100.0f) + "%";
							AiFont.draw(g, font, pctText, w - 9 - AiFont.width(font, pctText), cy + 11,
									pct >= 0.999f ? AiTheme.STATUS_READY : AiTheme.TEXT_SECONDARY);
						}
						cy += 28;
					}

					if (showBuild && showMine) {
						g.fill(9, cy, w - 9, cy + 1, AiTheme.BORDER_HAIRLINE);
						cy += 6;
					}

					if (showMine) {
						int dist = (int) Math.round(ore.dist());
						int dy = ore.pos().getY() - mc.player.blockPosition().getY();
						boolean lava = ore.nearLava() && cfg.miningLavaWarning;
						int oCol = lava ? AiTheme.LAVA_WARN : ore.spec().argb(255);

						// Solid rounded ore indicator (no Unicode glyph □)
						AiUiFx.drawRoundedRect(g, 9, cy + 2, 6, 6, 2, oCol);
						AiFont.draw(g, font, AiFont.ellipsize(font, ore.spec().label(), 80), 20, cy, AiTheme.TEXT_PRIMARY);
						String right = dist + "m";
						AiFont.draw(g, font, right, w - 9 - AiFont.width(font, right), cy, AiTheme.TEXT_SECONDARY);

						// Keep depth/direction arrow in its exact original bottom-row slot before "8b"
						if (dy == 0) {
							AiFont.draw(g, font, "selevel", 20, cy + 10, AiTheme.TEXT_MUTED);
						} else {
							drawDepthArrow(g, 11, cy + 11, dy > 0, oCol);
							AiFont.draw(g, font, Math.abs(dy) + "b", 20, cy + 10, AiTheme.TEXT_MUTED);
						}
						if (lava) {
							int lw = AiFont.width(font, "LAVA") + 8;
							AiUiFx.drawRoundedRect(g, w - 9 - lw, cy + 9, lw, 10, 4, AiTheme.withAlpha(AiTheme.LAVA_WARN, 0.22f));
							AiFont.drawCentered(g, font, "LAVA", w - 9 - lw / 2, cy + 10, AiTheme.LAVA_WARN);
						}
					}

					g.pose().popMatrix();
				}
			}
		}

		// Toast rendered LAST so it always stays on top Z-order
		renderToast(g, font, sw, sh);
	}

	private static void renderCrosshairInspector(GuiGraphics g, Minecraft mc, Font font, int sw, int sh) {
		if (!(mc.hitResult instanceof BlockHitResult bhr) || bhr.getType() != HitResult.Type.BLOCK) return;
		BlockPos posA = bhr.getBlockPos();
		BlockPos posB = posA.relative(bhr.getDirection());

		BlockPos targetPos = posB;
		BlockState expected = SchematicWorldRenderer.getExpectedAt(posB);
		if (expected == null || !mc.level.getBlockState(posB).isAir()) {
			targetPos = posA;
			expected = SchematicWorldRenderer.getExpectedAt(posA);
		}
		if (expected == null) return;

		BlockState actual = mc.level.getBlockState(targetPos);
		String status;
		int statusCol;
		if (actual.isAir() || actual.canBeReplaced()) {
			status = "MISSING";
			statusCol = AiTheme.accent();
		} else if (actual.getBlock() == expected.getBlock()) {
			status = "PUTAR ARAH";
			statusCol = AiTheme.STATUS_WARN;
		} else {
			return;
		}

		StringBuilder props = new StringBuilder();
		if (expected.hasProperty(BlockStateProperties.HORIZONTAL_FACING)) {
			props.append(" • ").append(expected.getValue(BlockStateProperties.HORIZONTAL_FACING).getName());
		}
		if (expected.hasProperty(BlockStateProperties.HALF)) {
			props.append(" • ").append(expected.getValue(BlockStateProperties.HALF).getSerializedName());
		}
		if (expected.hasProperty(BlockStateProperties.SLAB_TYPE)) {
			props.append(" • ").append(expected.getValue(BlockStateProperties.SLAB_TYPE).getSerializedName());
		}

		String line = expected.getBlock().getName().getString() + props;
		int tw = Math.max(AiFont.width(font, line), AiFont.width(font, status)) + 16;
		int x = Math.max(8, Math.min(sw - tw - 8, (sw - tw) / 2));
		int y = sh / 2 + 16;
		AiUiFx.drawGlassPanel(g, x, y, tw, 24, 7, AiTheme.withAlpha(AiTheme.panelMain(), 0.85f), AiTheme.BORDER_HAIRLINE);
		AiFont.drawCentered(g, font, line, x + tw / 2, y + 4, AiTheme.TEXT_PRIMARY);
		AiFont.drawCentered(g, font, status, x + tw / 2, y + 13, statusCol);
	}

	private static void renderToast(GuiGraphics g, Font font, int sw, int sh) {
		if (toastText == null) return;
		long elapsed = System.currentTimeMillis() - toastStartMs;
		if (elapsed > TOAST_DURATION_MS) { toastText = null; return; }
		float alpha = 1.0f;
		if (elapsed < 160L) alpha = elapsed / 160.0f;
		else if (elapsed > TOAST_DURATION_MS - 260L) alpha = (TOAST_DURATION_MS - elapsed) / 260.0f;
		alpha = Math.max(0.0f, Math.min(1.0f, alpha));

		int maxW = Math.max(80, Math.min(240, sw - 16));
		String t = AiFont.ellipsize(font, toastText, maxW - 20);
		int tw = Math.min(maxW, AiFont.width(font, t) + 20);
		int th = 20;
		int x = Math.max(8, Math.min(sw - tw - 8, (sw - tw) / 2));
		int y = sh - 62 - Math.round((1.0f - alpha) * 4.0f);
		if (lastVisible && rectsOverlap(x, y, tw, th, lastX, lastY, lastW, lastH)) {
			y = Math.max(8, lastY - th - 8);
		}
		AiUiFx.drawGlassPanel(g, x, y, tw, th, 9,
				AiTheme.withAlpha(AiTheme.panelMain(), alpha),
				AiTheme.withAlpha(AiTheme.BORDER_HAIRLINE, alpha));
		AiFont.drawCentered(g, font, t, x + tw / 2, y + (th - font.lineHeight) / 2 + 1,
				AiTheme.withAlpha(AiTheme.TEXT_PRIMARY, alpha));
	}

	private static void drawDepthArrow(GuiGraphics g, int x, int y, boolean up, int col) {
		// Crisp 5x5 pixel arrow drawn with primitives (never depends on font atlas)
		g.fill(x + 2, y, x + 3, y + 5, col);
		if (up) {
			g.fill(x + 1, y + 1, x + 4, y + 2, col);
			g.fill(x, y + 2, x + 5, y + 3, col);
		} else {
			g.fill(x + 1, y + 3, x + 4, y + 4, col);
			g.fill(x, y + 2, x + 5, y + 3, col);
		}
	}

	private static boolean rectsOverlap(int ax, int ay, int aw, int ah, int bx, int by, int bw, int bh) {
		return ax < bx + bw && ax + aw > bx && ay < by + bh && ay + ah > by;
	}
}
