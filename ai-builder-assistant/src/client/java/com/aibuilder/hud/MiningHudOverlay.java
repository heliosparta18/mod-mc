package com.aibuilder.hud;

import com.aibuilder.ai.CloudProxyClient;
import com.aibuilder.blueprint.Blueprint;
import com.aibuilder.blueprint.BlueprintManager;
import com.aibuilder.config.ModConfig;
import com.aibuilder.render.HologramRenderer;
import com.aibuilder.render.OreScanner;
import net.fabricmc.fabric.api.client.rendering.v1.HudRenderCallback;
import net.minecraft.client.Camera;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.FontDescription;
import net.minecraft.network.chat.Style;
import net.minecraft.resources.Identifier;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3fc;

import java.util.List;

public final class MiningHudOverlay {
	public static final Style CLEAN_FONT = Style.EMPTY.withFont(
			new FontDescription.Resource(Identifier.fromNamespaceAndPath("ai-builder-assistant", "clean_sans")));

	private static final long TOAST_DURATION_MS = 6000L;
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

		if (ModConfig.isSingleplayerAllowed() && OreScanner.hasTarget() && mc.screen == null) {
			renderFinderProjection(g, mc);
		}

		if (toastText != null && mc.screen == null) {
			renderToastCard(g, mc);
		}

		if (ModConfig.isSingleplayerAllowed() && mc.screen == null) {
			String wrong = HologramRenderer.getCrosshairWrongLabel();
			if (wrong != null) {
				Component wc = Component.literal(wrong).withStyle(CLEAN_FONT);
				int cw = mc.font.width(wc) + 12;
				int cx = (g.guiWidth() - cw) / 2;
				int cy = g.guiHeight() / 2 + 12;
				GlassUiHelper.drawRoundedBox(g, cx, cy, cw, 15, 5.0f, 0xB8280A0A, 0.35f);
				g.drawString(mc.font, wc, cx + 6, cy + 4, 0xFFFCA5A5, false);
			}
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
			slideY = (1.0f - ease) * 10.0f;
		} else if (elapsed > durationMs - outMs) {
			float t = (elapsed - (durationMs - outMs)) / (float) outMs;
			float easeIn = t * t * t;
			alpha = 1.0f - easeIn;
			slideY = easeIn * 10.0f;
		} else {
			alpha = 1.0f;
			slideY = 0.0f;
		}

		int sw = g.guiWidth();
		int sh = g.guiHeight();
		float tScale = cfg.toastPopupScale * (cfg.autoScaleTextWithPopup ? GlassStyle.fontScale() : 1.0f);
		int maxCardW = Math.min(Math.round(320 * cfg.toastPopupScale), (int) Math.floor(sw * 0.65f));
		int innerW = Math.max(80, Math.round((maxCardW - 18) / Math.max(0.8f, tScale)));

		Component comp = Component.literal(toastText).withStyle(CLEAN_FONT);
		List<FormattedCharSequence> wrapped = mc.font.split(comp, innerW);
		int visibleLines = Math.min(3, wrapped.size());
		boolean truncated = wrapped.size() > 3;

		int textW = 0;
		for (int i = 0; i < visibleLines; i++) {
			textW = Math.max(textW, mc.font.width(wrapped.get(i)));
		}
		Component hint = Component.literal("[K] Buka Chat").withStyle(CLEAN_FONT);
		if (truncated) {
			textW = Math.max(textW, mc.font.width(hint) + 16);
		}

		int cardW = Math.min(maxCardW, Math.max(120, Math.round(textW * tScale) + 18));
		int cardH = Math.round((visibleLines * 10 + (truncated ? 22 : 12)) * tScale);
		int cardX = switch (cfg.toastPosition) {
			case "Kanan Bawah", "Kanan Atas" -> sw - cardW - 10;
			default -> (sw - cardW) / 2;
		};
		int cardY = switch (cfg.toastPosition) {
			case "Kanan Atas" -> Math.round(10 + slideY);
			case "Kanan Bawah" -> Math.round(sh - 16 - cardH + slideY);
			default -> Math.round(sh - 56 - cardH + slideY);
		};

		GlassUiHelper.drawGlassPanel(g, cardX, cardY, cardW, cardH, cfg.cornerRadius, alpha,
				cfg.themeSurfaceArgb(1.0f), cfg.glassBorderOpacity, !cfg.lowEffectsMode);
		g.enableScissor(cardX + 4, cardY + 4, cardX + cardW - 4, cardY + cardH - 4);
		g.pose().pushMatrix();
		g.pose().translate(cardX + 9, cardY + 6);
		g.pose().scale(tScale, tScale);

		int ty = 0;
		int textCol = GlassStyle.textPrimary(alpha);
		for (int i = 0; i < visibleLines; i++) {
			g.drawString(mc.font, wrapped.get(i), 0, ty, textCol, true);
			ty += 10;
		}
		if (truncated) {
			g.drawString(mc.font, Component.literal("...  ").append(hint).withStyle(CLEAN_FONT),
					0, ty + 1, GlassStyle.accentArgb(alpha), false);
		}

		g.pose().popMatrix();
		g.disableScissor();
	}

	private static void renderCompactPill(GuiGraphics g, Minecraft mc) {
		ModConfig cfg = ModConfig.get();
		String pillText = null;
		int pillAccent = 0xFFE4E4E7;

		BlockPos target = OreScanner.getClosest();
		if (OreScanner.hasTarget()) {
			if (target != null) {
				double dist = Math.sqrt(target.distToCenterSqr(mc.player.getX(), mc.player.getY(), mc.player.getZ()));
				pillText = String.format("Finder: %s • %.0fm", OreScanner.getTargetKey(), dist);
			} else {
				pillText = "Finder: " + OreScanner.getTargetKey() + " (tidak ditemukan)";
			}
			pillAccent = 0xFF38BDF8;
		} else {
			Blueprint bp = BlueprintManager.getActive();
			if (bp != null && BlueprintManager.isVisible() && cfg.showBuildProgressPill) {
				pillText = String.format("Progres: %d%% (%d/%d)",
						BlueprintManager.getProgressPercent(),
						BlueprintManager.getPlacedCount(),
						BlueprintManager.getTotalCount());
				pillAccent = 0xFFE4E4E7;
			} else if (!cfg.autoHideHudWhenIdle && cfg.showHudPill) {
				if (CloudProxyClient.isQuotaExhausted()) {
					pillText = "AI Kuota Habis • Build/Finder [K]";
					pillAccent = 0xFFF87171;
				} else if (CloudProxyClient.getLastRemaining() >= 0) {
					pillText = "AI Kuota: " + CloudProxyClient.getLastRemaining() + "/20";
					pillAccent = 0xFFA1A1AA;
				}
			}
		}

		if (pillText == null) {
			return;
		}

		Component comp = Component.literal(pillText).withStyle(CLEAN_FONT);
		int w = mc.font.width(comp) + 16;
		GlassUiHelper.drawRoundedBox(g, 8, 8, w, 16, Math.min(8.0f, GlassStyle.cornerRadius()),
				GlassStyle.surfaceArgb(0.95f), GlassStyle.borderAlpha(1.0f));
		GlassUiHelper.drawRoundedBox(g, 11, 11, 3, 10, 1.5f, pillAccent, 0.0f);
		g.drawString(mc.font, comp, 17, 12, GlassStyle.textPrimary(1.0f), true);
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

		String heightArrow = dy > 1.5 ? " ↑" : (dy < -1.5 ? " ↓" : "");
		String labelText = String.format("%s • %.0fm%s", OreScanner.getTargetKey(), dist, heightArrow);

		if (offscreen) {
			if (!ModConfig.get().finderShowOffscreenArrow) return;
			int cx = Math.max(28, Math.min(sw - 28, sx));
			int cy = Math.max(28, Math.min(sh - 28, sy));
			String dirArrow = cx <= 32 ? "◀ " : (cx >= sw - 32 ? " ▶" : (cy <= 32 ? "▲ " : "▼ "));
			Component comp = Component.literal(dirArrow + labelText).withStyle(CLEAN_FONT);
			int bw = mc.font.width(comp) + 10;
			int bx = Math.max(8, Math.min(sw - bw - 8, cx - bw / 2));
			int by = Math.max(8, Math.min(sh - 18, cy - 8));
			GlassUiHelper.drawRoundedBox(g, bx, by, bw, 16, 6.0f, GlassStyle.surfaceArgb(0.95f), GlassStyle.borderAlpha(1.2f));
			g.drawString(mc.font, comp, bx + 5, by + 4, GlassStyle.accentArgb(1.0f), true);
		} else {
			Component comp = Component.literal(labelText).withStyle(CLEAN_FONT);
			int bw = mc.font.width(comp) + 10;
			int bx = sx - bw / 2;
			int by = sy - 10;
			GlassUiHelper.drawRoundedBox(g, bx, by, bw, 16, 6.0f, 0x99121216, 0.30f);
			g.drawString(mc.font, comp, bx + 5, by + 4, 0xFFF5F5F7, false);
		}
	}
}
