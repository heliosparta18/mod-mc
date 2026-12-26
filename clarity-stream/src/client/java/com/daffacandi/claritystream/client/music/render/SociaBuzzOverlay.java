package com.daffacandi.claritystream.client.music.render;

import com.daffacandi.claritystream.ClarityStreamMod;
import com.daffacandi.claritystream.client.config.GlassConfig;
import com.daffacandi.claritystream.client.music.core.MusicConfig;
import com.daffacandi.claritystream.client.music.core.MusicManager;
import com.daffacandi.claritystream.client.music.core.SociaBuzzManager;
import com.daffacandi.claritystream.client.render.GlassAnimator;
import com.daffacandi.claritystream.client.render.GlassRenderer;
import com.mojang.blaze3d.platform.NativeImage;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.phys.HitResult;
import org.jetbrains.annotations.Nullable;

import java.text.NumberFormat;
import java.util.Locale;

/**
 * Renders 3 independent SociaBuzz HUD widgets (completely decoupled from Music Dynamic Island):
 * 1. Alert Card (RIGHT / LEFT / CENTER, gradient banner, word-wrapped message, no duplication)
 * 2. MediaShare 16:9 Player (WTHIT/Jade collision guard, progress bar, single info block under video)
 * 3. Donation Goal Bar (Bottom-Right near hotbar, count-up animation, gradient fill)
 * Plus optional mini "MEDIA SHARE: ON" badge.
 */
public final class SociaBuzzOverlay {
	private static final Identifier VIDEO_TEX_ID = ClarityStreamMod.id("music/mediashare_video");
	private static final boolean TOOLTIP_MOD_LOADED = FabricLoader.getInstance().isModLoaded("wthit")
			|| FabricLoader.getInstance().isModLoaded("jade")
			|| FabricLoader.getInstance().isModLoaded("waila");
	private static final NumberFormat ID_NUM = NumberFormat.getIntegerInstance(Locale.GERMANY);

	private static float alertAlpha = 0.0f;
	private static float mediaAlpha = 0.0f;
	private static float goalAlpha = 0.0f;
	private static float displayGoal = 0.0f;
	@Nullable
	private static NativeImage videoImage;
	@Nullable
	private static DynamicTexture videoTexture;
	private static boolean hasFrame = false;

	private SociaBuzzOverlay() {
	}

	public static void render(GuiGraphics g, DeltaTracker deltaTracker) {
		Minecraft mc = Minecraft.getInstance();
		if (mc.options.hideGui) {
			alertAlpha = 0.0f;
			mediaAlpha = 0.0f;
			goalAlpha = 0.0f;
			return;
		}
		SociaBuzzManager sb = SociaBuzzManager.get();
		MusicConfig mCfg = MusicConfig.get();
		GlassConfig glassCfg = GlassConfig.get();
		MusicGlassRenderer renderer = MusicManager.get().renderer();
		Font font = mc.font;
		ClarityGradientTheme.GradientPreset grad = ClarityGradientTheme.activePreset();

		int screenW = g.guiWidth();
		int screenH = g.guiHeight();
		boolean tooltipLikelyActive = TOOLTIP_MOD_LOADED && mc.hitResult != null && mc.hitResult.getType() != HitResult.Type.MISS;

		// Optional mini status badge (default: Top-Right clean text, avoids FPS counter at Top-Left)
		if (mCfg.mediaBadgeEnabled && sb.isMediaShareEnabled() && !mc.gui.getDebugOverlay().showDebugScreen()) {
			String badge = sb.isQueuePaused() ? "MEDIA SHARE PAUSED" : "MEDIA SHARE ON";
			int textW = font.width(badge);
			int bx = switch (mCfg.mediaBadgePosition) {
				case TOP_LEFT -> 10;
				case TOP_RIGHT, BOTTOM_RIGHT -> Math.max(10, screenW - textW - 18);
			};
			int by = mCfg.mediaBadgePosition == MusicConfig.BadgePosition.BOTTOM_RIGHT
					? Math.max(10, screenH - 22) : 10;
			int dotCol = sb.isQueuePaused() ? 0xFFFACC15 : 0xFF4ADE80;
			if (mCfg.mediaBadgeStyle == MusicConfig.BadgeStyle.GLASS_PILL) {
				GlassRenderer.renderGlassPanelWithColor(g, bx - 6, by - 3, textW + 18, 14, 7.0f, 0xB80B0E14, 0.2f);
			}
			g.fill(bx, by + 2, bx + 4, by + 6, dotCol);
			g.drawString(font, ClarityFont.text(badge), bx + 7, by, 0xFFF8FAFC, true);
		}

		// Poll video frame when MediaShare is running
		boolean mediaActive = sb.isMediaPlaying();
		if (!mediaActive) {
			hasFrame = false;
		} else {
			byte[] frame = sb.pollVideoFrame();
			if (frame != null) {
				uploadVideoFrame(mc, frame);
				hasFrame = true;
			}
		}

		SociaBuzzManager.DonationAlert alert = sb.activeAlert();
		boolean showMediaCard = sb.isHudEnabled() && mediaActive && hasFrame;
		// Avoid duplicate text: when MediaShare card is visible, donation info renders ONCE under the video
		boolean showAlertCard = sb.isHudEnabled() && alert != null && !showMediaCard;

		alertAlpha = GlassAnimator.step(alertAlpha, showAlertCard ? 1.0f : 0.0f, 12.0f);
		mediaAlpha = GlassAnimator.step(mediaAlpha, showMediaCard ? 1.0f : 0.0f, 12.0f);
		goalAlpha = GlassAnimator.step(goalAlpha, mCfg.goalEnabled ? 1.0f : 0.0f, 10.0f);

		if (alertAlpha > 0.02f && alert != null) {
			renderAlertCard(g, font, renderer, glassCfg, mCfg, grad, alert, screenW, screenH, tooltipLikelyActive);
		}

		if (mediaAlpha > 0.02f && hasFrame) {
			renderMediaShareCard(g, font, renderer, glassCfg, mCfg, grad, sb, alert, screenW, tooltipLikelyActive);
		}

		if (goalAlpha > 0.02f) {
			renderGoalBar(g, font, renderer, glassCfg, mCfg, grad, screenW, screenH);
		}
	}

	private static void renderAlertCard(GuiGraphics g, Font font, MusicGlassRenderer renderer, GlassConfig glassCfg,
										MusicConfig mCfg, ClarityGradientTheme.GradientPreset grad,
										SociaBuzzManager.DonationAlert alert, int screenW, int screenH,
										boolean tooltipLikelyActive) {
		int maxW = Math.min(200, Math.max(130, screenW / 3));
		String banner = (mCfg.alertBannerText == null || mCfg.alertBannerText.isBlank()) ? "NEW DONATION!" : mCfg.alertBannerText;
		String amountLine = alert.amountText() + " dari " + alert.supporter();
		amountLine = trim(font, amountLine, maxW - 16);

		var msgLines = (alert.message() == null || alert.message().isBlank())
				? java.util.List.<net.minecraft.util.FormattedCharSequence>of()
				: font.split(Component.literal(alert.message()), maxW - 18);
		int lineCount = Math.min(3, msgLines.size());

		int boxW = Math.max(146, Math.min(maxW, Math.max(font.width(banner) + 22, font.width(amountLine) + 22)));
		int boxH = 34 + (lineCount * 10) + (lineCount > 0 ? 4 : 0);

		int px = switch (mCfg.alertPosition) {
			case LEFT -> 12;
			case CENTER -> (screenW - boxW) / 2;
			case RIGHT -> Math.max(12, screenW - boxW - 12);
		};
		int py = mCfg.alertPosition == MusicConfig.AlertPosition.CENTER
				? (tooltipLikelyActive ? 48 : 34)
				: Math.max(46, (screenH - boxH) / 2 - 16);

		renderer.renderPanel(g, px, py, boxW, boxH, alertAlpha * 0.94f, 10.0f, glassCfg);
		g.enableScissor(px + 2, py + 2, px + boxW - 2, py + boxH - 2);
		try {
			// Gradient accent banner strip on top
			GradientRenderer.fillHorizontalGradient(g, px + 6, py + 5, boxW - 12, 12, grad, mCfg.gradientSpeed, alertAlpha * 0.9f);
			g.drawString(font, ClarityFont.text(banner), px + (boxW - font.width(banner)) / 2, py + 7, withAlpha(0xFFFFFFFF, alertAlpha), true);
			g.drawString(font, ClarityFont.text(amountLine), px + (boxW - font.width(amountLine)) / 2, py + 21, withAlpha(0xFF4ADE80, alertAlpha), true);
			for (int i = 0; i < lineCount; i++) {
				int lw = font.width(msgLines.get(i));
				g.drawString(font, msgLines.get(i), px + (boxW - lw) / 2, py + 33 + i * 10, withAlpha(0xFFF8FAFC, alertAlpha), true);
			}
		} finally {
			g.disableScissor();
		}
	}

	private static void renderMediaShareCard(GuiGraphics g, Font font, MusicGlassRenderer renderer, GlassConfig glassCfg,
											 MusicConfig mCfg, ClarityGradientTheme.GradientPreset grad,
											 SociaBuzzManager sb, @Nullable SociaBuzzManager.DonationAlert alert,
											 int screenW, boolean tooltipLikelyActive) {
		int vw = Math.round(SociaBuzzManager.VIDEO_W * mCfg.mediaScale);
		int vh = Math.round(SociaBuzzManager.VIDEO_H * mCfg.mediaScale);
		int boxW = vw + 14;
		String header = alert != null ? (alert.amountText() + " dari " + alert.supporter()) : "MediaShare Live";
		String msg = alert != null ? alert.message() : "";
		String videoTitle = sb.activeMediaTitle();

		int textH = 14 + (msg.isEmpty() ? 0 : 11) + (videoTitle.isEmpty() ? 0 : 11);
		int boxH = vh + 14 + textH;
		int px = switch (mCfg.mediaPosition) {
			case TOP_LEFT -> 12;
			case TOP_RIGHT -> Math.max(12, screenW - boxW - 12);
			case TOP_CENTER -> (screenW - boxW) / 2;
		};
		int mediaY = (mCfg.mediaPosition == MusicConfig.MediaPosition.TOP_CENTER)
				? (tooltipLikelyActive ? 50 : 38)
				: 26;

		renderer.renderPanel(g, px, mediaY, boxW, boxH, mediaAlpha * 0.95f, 12.0f, glassCfg);
		renderer.renderRoundedTexture(g, VIDEO_TEX_ID, px + 7, mediaY + 6, vw, vh, 8.0f, mediaAlpha);

		// Thin video progress bar right under the 16:9 frame
		int barY = mediaY + vh + 7;
		g.fill(px + 7, barY, px + 7 + vw, barY + 2, withAlpha(0x55FFFFFF, mediaAlpha));
		int fillW = Math.round(vw * sb.mediaProgress());
		if (fillW > 0) {
			GradientRenderer.fillHorizontalGradient(g, px + 7, barY, fillW, 2, grad, mCfg.gradientSpeed, mediaAlpha);
		}

		// Single clean info block (NEVER duplicated in Dynamic Island or Alert Card)
		g.enableScissor(px + 4, barY + 2, px + boxW - 4, mediaY + boxH - 2);
		try {
			int ty = barY + 5;
			String hTrim = trim(font, header, boxW - 16);
			g.drawString(font, ClarityFont.text(hTrim), px + (boxW - font.width(hTrim)) / 2, ty, withAlpha(0xFFFACC15, mediaAlpha), true);
			ty += 11;
			if (!msg.isEmpty()) {
				String mTrim = trim(font, msg, boxW - 16);
				g.drawString(font, ClarityFont.text(mTrim), px + (boxW - font.width(mTrim)) / 2, ty, withAlpha(0xFFF8FAFC, mediaAlpha), true);
				ty += 11;
			}
			if (!videoTitle.isEmpty()) {
				String vTrim = trim(font, videoTitle, boxW - 16);
				g.drawString(font, ClarityFont.text(vTrim), px + (boxW - font.width(vTrim)) / 2, ty, withAlpha(0xFFF8FAFC, mediaAlpha), true);
			}
		} finally {
			g.disableScissor();
		}
	}

	private static void renderGoalBar(GuiGraphics g, Font font, MusicGlassRenderer renderer, GlassConfig glassCfg,
									  MusicConfig mCfg, ClarityGradientTheme.GradientPreset grad,
									  int screenW, int screenH) {
		displayGoal = GlassAnimator.step(displayGoal, (float) mCfg.goalCurrent, 8.0f);
		long target = Math.max(1000L, mCfg.goalTarget);
		float pct = Math.max(0.0f, Math.min(1.0f, displayGoal / (float) target));
		String pctStr = String.format(Locale.ROOT, "%.1f%%", pct * 100.0f);
		String numLine = ID_NUM.format(Math.round(displayGoal)) + " / " + ID_NUM.format(target) + " (" + pctStr + ")";

		int barW = 148;
		int boxH = 34;
		int px = switch (mCfg.goalPosition) {
			case BOTTOM_LEFT -> 12;
			case RIGHT_HOTBAR -> Math.min(screenW - barW - 14, (screenW / 2) + 98);
			case TOP_RIGHT, BOTTOM_RIGHT -> Math.max(12, screenW - barW - 14);
		};
		int py = switch (mCfg.goalPosition) {
			case TOP_RIGHT -> 28;
			case RIGHT_HOTBAR -> Math.max(10, screenH - 40);
			case BOTTOM_LEFT, BOTTOM_RIGHT -> Math.max(10, screenH - boxH - 12);
		};

		// Minimalist dark glass capsule with solid 1px hairline border (NO gradients)
		GlassRenderer.renderGlassPanelWithColor(g, px - 6, py - 5, barW + 12, boxH + 8, 9.0f,
				withAlpha(0x33FFFFFF, goalAlpha), 0.0f);
		GlassRenderer.renderGlassPanelWithColor(g, px - 5, py - 4, barW + 10, boxH + 6, 8.0f,
				withAlpha(0xC80E121A, goalAlpha), 0.25f * goalAlpha);

		String title = trim(font, mCfg.goalTitle, barW - 36);
		g.drawString(font, ClarityFont.text(title), px, py + 1, withAlpha(0xFFF8FAFC, goalAlpha), false);
		g.drawString(font, ClarityFont.text(pctStr), px + barW - font.width(pctStr), py + 1, withAlpha(0xFF38BDF8, goalAlpha), false);

		// Flat solid progress bar (NO green-yellow gradient)
		int trackY = py + 13;
		GlassRenderer.renderGlassPanelWithColor(g, px, trackY, barW, 4, 2.0f,
				withAlpha(0x33FFFFFF, goalAlpha), 0.0f);
		int fillW = Math.round(barW * pct);
		if (fillW > 0) {
			GlassRenderer.renderGlassPanelWithColor(g, px, trackY, Math.max(4, fillW), 4, 2.0f,
					withAlpha(0xFF38BDF8, goalAlpha), 0.0f);
		}
		String numOnly = ID_NUM.format(Math.round(displayGoal)) + " / " + ID_NUM.format(target);
		String numTrim = trim(font, numOnly, barW);
		g.drawString(font, ClarityFont.text(numTrim), px, trackY + 8, withAlpha(0xFFCBD5E1, goalAlpha), false);
	}

	private static void uploadVideoFrame(Minecraft mc, byte[] rgba) {
		int w = SociaBuzzManager.VIDEO_W;
		int h = SociaBuzzManager.VIDEO_H;
		if (videoImage == null || videoTexture == null) {
			videoImage = new NativeImage(w, h, false);
			videoTexture = new DynamicTexture(() -> "clarity_mediashare_video", videoImage);
			mc.getTextureManager().register(VIDEO_TEX_ID, videoTexture);
		}
		int idx = 0;
		for (int y = 0; y < h; y++) {
			for (int x = 0; x < w; x++) {
				int r = rgba[idx++] & 0xFF;
				int g = rgba[idx++] & 0xFF;
				int b = rgba[idx++] & 0xFF;
				int a = rgba[idx++] & 0xFF;
				int abgr = (a << 24) | (b << 16) | (g << 8) | r;
				videoImage.setPixelABGR(x, y, abgr);
			}
		}
		videoTexture.upload();
	}

	public static void close() {
		hasFrame = false;
		if (videoTexture != null) {
			videoTexture.close();
			videoTexture = null;
		}
		if (videoImage != null) {
			videoImage.close();
			videoImage = null;
		}
	}

	private static String trim(Font font, String s, int maxW) {
		if (s == null || s.isEmpty() || font.width(s) <= maxW) {
			return s == null ? "" : s;
		}
		return font.plainSubstrByWidth(s, Math.max(4, maxW - 6)) + "...";
	}

	private static int withAlpha(int argb, float alpha) {
		int a = Math.max(0, Math.min(255, Math.round(((argb >>> 24) & 0xFF) * alpha)));
		return (a << 24) | (argb & 0x00FFFFFF);
	}
}
