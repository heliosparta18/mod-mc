package com.daffacandi.musicsociabuzz.client.music.render;

import com.daffacandi.musicsociabuzz.MusicSociaBuzzMod;
import com.daffacandi.musicsociabuzz.client.config.GlassConfig;
import com.daffacandi.musicsociabuzz.client.music.core.MusicConfig;
import com.daffacandi.musicsociabuzz.client.music.core.MusicManager;
import com.daffacandi.musicsociabuzz.client.music.core.SociaBuzzManager;
import com.daffacandi.musicsociabuzz.client.render.GlassAnimator;
import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.Identifier;
import org.jetbrains.annotations.Nullable;

/**
 * Renders the Liquid Glass SociaBuzz donation alert toast and live Media Share video player.
 */
public final class SociaBuzzOverlay {
	private static final Identifier VIDEO_TEX_ID = MusicSociaBuzzMod.id("music/mediashare_video");

	private static float animatedAlpha = 0.0f;
	@Nullable
	private static NativeImage videoImage;
	@Nullable
	private static DynamicTexture videoTexture;
	private static boolean hasFrame = false;

	private SociaBuzzOverlay() {
	}

	public static void render(GuiGraphics g, DeltaTracker deltaTracker) {
		SociaBuzzManager sb = SociaBuzzManager.get();
		if (!sb.isHudEnabled()) {
			animatedAlpha = 0.0f;
			return;
		}
		Minecraft mc = Minecraft.getInstance();
		SociaBuzzManager.DonationAlert alert = sb.activeAlert();
		boolean mediaActive = sb.isMediaPlaying();
		if (!mediaActive) {
			hasFrame = false;
		}

		float target = ((alert != null || mediaActive) && !mc.options.hideGui) ? 1.0f : 0.0f;
		animatedAlpha = GlassAnimator.step(animatedAlpha, target, 10.0f);
		if (animatedAlpha <= 0.01f) {
			return;
		}

		byte[] frame = sb.pollVideoFrame();
		if (frame != null) {
			uploadVideoFrame(mc, frame);
			hasFrame = true;
		}

		Font font = mc.font;
		GlassConfig glassCfg = GlassConfig.get();
		MusicGlassRenderer renderer = MusicManager.get().renderer();
		MusicConfig mCfg = MusicConfig.get();
		int alertY = mCfg.showLyrics ? 36 : 12;
		int alertH = 0;

		if (alert != null) {
			String title = alert.amountText() + " dari " + alert.supporter();
			String msg = alert.message();
			int maxW = Math.min(280, g.guiWidth() - 32);
			title = trim(font, title, maxW - 20);
			msg = trim(font, msg, maxW - 20);

			int boxW = Math.max(150, Math.min(maxW, Math.max(font.width(title), font.width(msg)) + 26));
			alertH = msg.isEmpty() ? 24 : 36;
			int px = (g.guiWidth() - boxW) / 2;

			renderer.renderPanel(g, px, alertY, boxW, alertH, animatedAlpha * 0.95f, 10.0f, glassCfg);
			g.drawString(font, title, px + (boxW - font.width(title)) / 2, alertY + 7, withAlpha(0xFF4ADE80, animatedAlpha), true);
			if (!msg.isEmpty()) {
				g.drawString(font, msg, px + (boxW - font.width(msg)) / 2, alertY + 20, withAlpha(0xFFF8FAFC, animatedAlpha), false);
			}
		}

		if (mediaActive && hasFrame) {
			int vw = Math.round(SociaBuzzManager.VIDEO_W * mCfg.mediaScale);
			int vh = Math.round(SociaBuzzManager.VIDEO_H * mCfg.mediaScale);
			int boxW = vw + 14;
			String header = alert != null ? (alert.amountText() + " dari " + alert.supporter()) : "MediaShare Live";
			String msg = alert != null ? alert.message() : "";
			String videoTitle = sb.activeMediaTitle();

			int textH = 14 + (msg.isEmpty() ? 0 : 11) + (videoTitle.isEmpty() ? 0 : 11);
			int boxH = vh + 12 + textH;
			int mediaY = alert != null ? alertY + alertH + 6 : alertY;
			int px = switch (mCfg.mediaPosition) {
				case TOP_LEFT -> 12;
				case TOP_RIGHT -> Math.max(12, g.guiWidth() - boxW - 12);
				case TOP_CENTER -> (g.guiWidth() - boxW) / 2;
			};

			renderer.renderPanel(g, px, mediaY, boxW, boxH, animatedAlpha * 0.95f, 12.0f, glassCfg);
			renderer.renderRoundedTexture(g, VIDEO_TEX_ID, px + 7, mediaY + 6, vw, vh, 8.0f, animatedAlpha);

			int ty = mediaY + vh + 11;
			String hTrim = trim(font, header, boxW - 16);
			g.drawString(font, hTrim, px + (boxW - font.width(hTrim)) / 2, ty, withAlpha(0xFFFACC15, animatedAlpha), true);
			ty += 11;
			if (!msg.isEmpty()) {
				String mTrim = trim(font, msg, boxW - 16);
				g.drawString(font, mTrim, px + (boxW - font.width(mTrim)) / 2, ty, withAlpha(0xFFF8FAFC, animatedAlpha), false);
				ty += 11;
			}
			if (!videoTitle.isEmpty()) {
				String vTrim = trim(font, videoTitle, boxW - 16);
				g.drawString(font, vTrim, px + 8, ty, withAlpha(0xFF94A3B8, animatedAlpha), false);
			}
		}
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
