package com.aibuilder.hud;

import com.aibuilder.ai.CloudProxyClient;
import com.aibuilder.blueprint.Blueprint;
import com.aibuilder.blueprint.BlueprintManager;
import com.aibuilder.config.ModConfig;
import com.aibuilder.render.HologramRenderer;
import com.aibuilder.render.OreScanner;
import com.aibuilder.ui.AiFont;
import com.aibuilder.ui.AiMiniHudOverlay;
import com.aibuilder.ui.AiTheme;
import com.aibuilder.ui.AiUiFx;
import com.aibuilder.ui.ClaritySessionController;
import net.fabricmc.fabric.api.client.rendering.v1.HudRenderCallback;
import net.minecraft.client.Camera;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.Style;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3fc;

import java.util.List;

public final class MiningHudOverlay {
	public static final Style CLEAN_FONT = AiFont.regularStyle();

	private static final long TOAST_IN_MS = 220L;
	private static final long TOAST_OUT_MS = 260L;

	private static volatile String toastText = null;
	private static volatile long toastStartMs = 0L;

	private MiningHudOverlay() {
	}

	public static void register() {
		HudRenderCallback.EVENT.register(MiningHudOverlay::onRenderHud);
	}

	public static void showToast(String text) {
		if (text == null || text.isBlank()) return;
		toastText = text;
		toastStartMs = System.currentTimeMillis();
	}

	public static void clearToast() {
		toastText = null;
		toastStartMs = 0L;
	}

	private static void onRenderHud(GuiGraphics g, DeltaTracker tracker) {
		ModConfig cfg = ModConfig.get();
		if (!cfg.enabled) {
			return;
		}
		Minecraft mc = Minecraft.getInstance();
		if (mc.player == null || mc.level == null || mc.getDebugOverlay().showDebugScreen()) {
			return;
		}

		if (cfg.showHudPill && ModConfig.isSingleplayerAllowed()) {
			renderCompactPill(g, mc);
		}

		if (ModConfig.isSingleplayerAllowed() && ClaritySessionController.isMiningVisualActive() && OreScanner.hasTarget() && mc.screen == null) {
			renderFinderProjection(g, mc);
		}

		if (ModConfig.isSingleplayerAllowed() && ClaritySessionController.isBuildVisualActive() && mc.screen == null) {
			String wrong = HologramRenderer.getCrosshairWrongLabel();
			if (wrong != null) {
				String norm = AiFont.normalizeText(wrong);
				int cw = AiFont.width(mc.font, norm) + 14;
				int ch = 16;
				int cx = Math.max(8, Math.min(g.guiWidth() - cw - 8, (g.guiWidth() - cw) / 2));
				int cy = g.guiHeight() / 2 + 12;
				AiUiFx.drawGlassPanel(g, cx, cy, cw, ch, 6, 0xCC280A0A, 0x55FCA5A5);
				AiFont.drawCentered(g, mc.font, norm, cx + cw / 2, cy + (ch - mc.font.lineHeight) / 2 + 1, 0xFFFCA5A5);
			}
		}

		// Render toast LAST so it stays on top Z-order and dodges AiMiniHudOverlay
		if (toastText != null && mc.screen == null) {
			renderToastCard(g, mc);
		}
	}

	private static void renderToastCard(GuiGraphics g, Minecraft mc) {
		ModConfig cfg = ModConfig.get();
		long durationMs = cfg.toastDurationSeconds * 1000L;
		long elapsed = System.currentTimeMillis() - toastStartMs;
		if (elapsed >= durationMs) {
			toastText = null;
			return;
		}

		float alpha;
		float slideY;
		long inMs = GlassStyle.animDurationMs(TOAST_IN_MS);
		long outMs = GlassStyle.animDurationMs(TOAST_OUT_MS);
		if (elapsed < inMs) {
			float ease = GlassUiHelper.easeOutCubic(elapsed / (float) inMs);
			alpha = ease;
			slideY = (1.0f - ease) * 8.0f;
		} else if (elapsed > durationMs - outMs) {
			float t = (elapsed - (durationMs - outMs)) / (float) outMs;
			float easeIn = t * t * t;
			alpha = 1.0f - easeIn;
			slideY = easeIn * 8.0f;
		} else {
			alpha = 1.0f;
			slideY = 0.0f;
		}

		int sw = g.guiWidth();
		int sh = g.guiHeight();
		int safeMargin = 8;
		float tScale = Math.max(0.75f, cfg.toastPopupScale);
		int maxCardW = Math.max(96, Math.min(Math.round(300 * cfg.toastPopupScale), sw - safeMargin * 2));
		int padX = 10;
		int padY = 6;
		int innerW = Math.max(64, Math.round((maxCardW - padX * 2) / tScale));

		Component comp = AiFont.text(toastText);
		List<FormattedCharSequence> wrapped = mc.font.split(comp, innerW);
		int visibleLines = Math.min(3, wrapped.size());
		boolean truncated = wrapped.size() > 3;

		int textW = 0;
		for (int i = 0; i < visibleLines; i++) {
			textW = Math.max(textW, mc.font.width(wrapped.get(i)));
		}
		String hintStr = "[K] Buka Chat";
		if (truncated) {
			textW = Math.max(textW, AiFont.width(mc.font, "... " + hintStr));
		}

		int lineH = 11;
		int cardW = Math.min(maxCardW, Math.max(100, Math.round(textW * tScale) + padX * 2));
		int cardH = Math.round((visibleLines * lineH + (truncated ? 12 : 0)) * tScale) + padY * 2;
		int cardX = switch (cfg.toastPosition) {
			case "Kanan Bawah", "Kanan Atas" -> sw - cardW - safeMargin;
			default -> (sw - cardW) / 2;
		};
		cardX = Math.max(safeMargin, Math.min(sw - cardW - safeMargin, cardX));

		int cardY = switch (cfg.toastPosition) {
			case "Kanan Atas" -> Math.round(safeMargin + slideY);
			case "Kanan Bawah" -> Math.round(sh - 16 - cardH + slideY);
			default -> Math.round(sh - 56 - cardH + slideY);
		};

		// Coordinate dynamically with AiMiniHudOverlay bounds (10px safe gap)
		int[] mini = AiMiniHudOverlay.getBounds();
		if (mini != null) {
			boolean xOverlap = cardX < mini[0] + mini[2] + 6 && cardX + cardW > mini[0] - 6;
			boolean yOverlap = cardY < mini[1] + mini[3] + 6 && cardY + cardH > mini[1] - 6;
			if (xOverlap && yOverlap) {
				if (mini[1] < sh / 2) {
					cardY = mini[1] + mini[3] + 10;
				} else {
					cardY = mini[1] - cardH - 10;
				}
			}
		}
		cardY = Math.max(safeMargin, Math.min(sh - cardH - safeMargin, cardY));

		AiUiFx.drawGlassPanel(g, cardX, cardY, cardW, cardH, 9,
				AiTheme.withAlpha(AiTheme.panelMain(), alpha),
				AiTheme.withAlpha(AiTheme.BORDER_HAIRLINE, alpha));

		g.enableScissor(cardX + padX - 2, cardY + padY - 1, cardX + cardW - padX + 2, cardY + cardH - padY + 1);
		g.pose().pushMatrix();
		g.pose().translate(cardX + padX, cardY + padY);
		g.pose().scale(tScale, tScale);

		int ty = 0;
		int textCol = AiTheme.withAlpha(AiTheme.TEXT_PRIMARY, alpha);
		for (int i = 0; i < visibleLines; i++) {
			g.drawString(mc.font, wrapped.get(i), 0, ty, textCol, false);
			ty += lineH;
		}
		if (truncated) {
			AiFont.draw(g, mc.font, "... " + hintStr, 0, ty + 1, AiTheme.withAlpha(AiTheme.accent(), alpha));
		}

		g.pose().popMatrix();
		g.disableScissor();
	}

	private static void renderCompactPill(GuiGraphics g, Minecraft mc) {
		ModConfig cfg = ModConfig.get();
		String pillText = null;
		int pillAccent = AiTheme.accent();

		BlockPos target = OreScanner.getClosest();
		if (ClaritySessionController.isMiningVisualActive() && OreScanner.hasTarget()) {
			if (target != null) {
				double dist = Math.sqrt(target.distToCenterSqr(mc.player.getX(), mc.player.getY(), mc.player.getZ()));
				pillText = String.format("Finder: %s • %.0fm", OreScanner.getTargetKey(), dist);
			} else {
				pillText = "Finder: " + OreScanner.getTargetKey() + " (tidak ditemukan)";
			}
			pillAccent = 0xFF4CE6F5;
		} else {
			Blueprint bp = BlueprintManager.getActive();
			if (ClaritySessionController.isBuildVisualActive() && bp != null && BlueprintManager.isVisible() && cfg.showBuildProgressPill) {
				pillText = String.format("Progres: %d%% (%d/%d)",
						BlueprintManager.getProgressPercent(),
						BlueprintManager.getPlacedCount(),
						BlueprintManager.getTotalCount());
				pillAccent = AiTheme.accent();
			} else if (ClaritySessionController.isMasterOn() && !cfg.autoHideHudWhenIdle && cfg.showHudPill) {
				if (CloudProxyClient.isQuotaExhausted()) {
					pillText = "AI Kuota Habis • [K]";
					pillAccent = AiTheme.STATUS_ERROR;
				} else if (CloudProxyClient.getLastRemaining() >= 0) {
					pillText = "AI Kuota: " + CloudProxyClient.getLastRemaining() + "/20";
					pillAccent = AiTheme.TEXT_SECONDARY;
				}
			}
		}

		if (pillText == null) {
			return;
		}

		String clean = AiFont.normalizeText(pillText);
		int h = 18;
		int w = Math.min(g.guiWidth() - 16, AiFont.width(mc.font, clean) + 20);
		int x = 8;
		int y = 8;
		AiUiFx.drawGlassPanel(g, x, y, w, h, 8, AiTheme.panelMain(), AiTheme.BORDER_HAIRLINE);
		AiUiFx.drawRoundedRect(g, x + 5, y + 4, 2, h - 8, 1, pillAccent);
		AiFont.draw(g, mc.font, AiFont.ellipsize(mc.font, clean, w - 18),
				x + 12, y + (h - mc.font.lineHeight) / 2 + 1, AiTheme.TEXT_PRIMARY);
	}

	private static void renderFinderProjection(GuiGraphics g, Minecraft mc) {
		BlockPos target = OreScanner.getClosest();
		if (target == null) {
			return;
		}

		Camera cam = mc.gameRenderer.getMainCamera();
		Vec3 camPos = cam.position();
		double dx = (target.getX() + 0.5) - camPos.x;
		double dy = (target.getY() + 0.5) - camPos.y;
		double dz = (target.getZ() + 0.5) - camPos.z;
		double dist = Math.sqrt(dx * dx + dy * dy + dz * dz);

		Vector3fc fwd = cam.forwardVector();
		Vector3fc left = cam.leftVector();
		Vector3fc up = cam.upVector();

		double zCam = dx * fwd.x() + dy * fwd.y() + dz * fwd.z();
		double xCam = -(dx * left.x() + dy * left.y() + dz * left.z());
		double yCam = dx * up.x() + dy * up.y() + dz * up.z();

		int sw = g.guiWidth();
		int sh = g.guiHeight();
		float fovRad = (float) Math.toRadians(mc.options.fov().get());
		float tanHalf = (float) Math.tan(fovRad * 0.5f);
		float aspect = (float) sw / Math.max(1, sh);

		int sx;
		int sy;
		boolean offscreen = zCam <= 0.1;
		if (!offscreen) {
			double ndcX = xCam / (zCam * tanHalf * aspect);
			double ndcY = yCam / (zCam * tanHalf);
			sx = (int) ((ndcX * 0.5 + 0.5) * sw);
			sy = (int) ((0.5 - ndcY * 0.5) * sh);
			if (sx < 24 || sx > sw - 24 || sy < 24 || sy > sh - 24) {
				offscreen = true;
			}
		} else {
			if (!ModConfig.get().finderShowOffscreenArrow) return;
			double angle = Math.atan2(-yCam, xCam);
			sx = (int) (sw * 0.5 + Math.cos(angle) * (sw * 0.45));
			sy = (int) (sh * 0.5 + Math.sin(angle) * (sh * 0.42));
		}

		String heightArrow = dy > 1.5 ? " ^" : (dy < -1.5 ? " v" : "");
		String labelText = AiFont.normalizeText(String.format("%s • %.0fm%s", OreScanner.getTargetKey(), dist, heightArrow));
		int bh = 17;

		if (offscreen) {
			if (!ModConfig.get().finderShowOffscreenArrow) return;
			int cx = Math.max(28, Math.min(sw - 28, sx));
			int cy = Math.max(28, Math.min(sh - 28, sy));
			String dirArrow = cx <= 32 ? "< " : (cx >= sw - 32 ? " >" : (cy <= 32 ? "^ " : "v "));
			String full = dirArrow + labelText;
			int bw = AiFont.width(mc.font, full) + 12;
			int bx = Math.max(8, Math.min(sw - bw - 8, cx - bw / 2));
			int by = Math.max(8, Math.min(sh - bh - 8, cy - bh / 2));
			AiUiFx.drawGlassPanel(g, bx, by, bw, bh, 7, AiTheme.panelMain(), AiTheme.borderActive());
			AiFont.drawCentered(g, mc.font, full, bx + bw / 2, by + (bh - mc.font.lineHeight) / 2 + 1, AiTheme.accent());
		} else {
			int bw = AiFont.width(mc.font, labelText) + 12;
			int bx = Math.max(8, Math.min(sw - bw - 8, sx - bw / 2));
			int by = Math.max(8, Math.min(sh - bh - 8, sy - bh / 2));
			AiUiFx.drawGlassPanel(g, bx, by, bw, bh, 7, AiTheme.withAlpha(AiTheme.panelMain(), 0.85f), AiTheme.BORDER_HAIRLINE);
			AiFont.drawCentered(g, mc.font, labelText, bx + bw / 2, by + (bh - mc.font.lineHeight) / 2 + 1, AiTheme.TEXT_PRIMARY);
		}
	}
}
