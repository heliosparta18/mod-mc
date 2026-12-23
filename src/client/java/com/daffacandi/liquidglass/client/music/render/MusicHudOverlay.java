package com.daffacandi.liquidglass.client.music.render;

import com.daffacandi.liquidglass.client.config.GlassConfig;
import com.daffacandi.liquidglass.client.music.core.HudState;
import com.daffacandi.liquidglass.client.music.core.LyricsManager;
import com.daffacandi.liquidglass.client.music.core.MusicConfig;
import com.daffacandi.liquidglass.client.music.core.MusicManager;
import com.daffacandi.liquidglass.client.music.core.TrackState;
import com.daffacandi.liquidglass.client.render.GlassAnimator;
import com.daffacandi.liquidglass.client.render.GlassRenderer;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;

import java.util.Locale;

/**
 * Renders the compact corner music widget (Vinyl+Wave or Minimal PP+Title+Artist)
 * and optional top-screen Dynamic Island karaoke lyrics with frame-rate independent damping.
 */
public final class MusicHudOverlay {
	private static final int VINYL_W = 216;
	private static final int VINYL_H = 54;
	private static final int MINIMAL_W = 186;
	private static final int MINIMAL_H = 42;
	private static final int DISC_SIZE = 38;
	private static final int MINIMAL_ART_SIZE = 28;
	private static final float MARQUEE_SPEED_PX = 22.0f;
	private static final int MARQUEE_GAP_PX = 28;
	private static final float SPIN_RAD_PER_SEC = 1.65f;

	private static float animatedAlpha = 0.0f;
	private static float marqueeOffsetPx = 0.0f;
	private static float vinylAngleRad = 0.0f;
	private static float spinSpeed = 0.0f;
	private static final float[] smoothedWaves = new float[12];
	private static String lastMarqueeTrackId = "";

	private MusicHudOverlay() {
	}

	public static void render(GuiGraphics g, DeltaTracker deltaTracker) {
		MusicManager manager = MusicManager.get();
		HudState state = manager.hudState();
		if (state == HudState.DISABLED) {
			animatedAlpha = 0.0f;
			return;
		}
		if (state == HudState.EXPANDED_OVERLAY) {
			animatedAlpha = 0.0f;
			return;
		}

		Minecraft mc = Minecraft.getInstance();
		MusicConfig musicCfg = MusicConfig.get();

		float targetAlpha = resolveContextAlpha(mc, musicCfg);
		GlassAnimator.tickFrame();
		animatedAlpha = GlassAnimator.step(animatedAlpha, targetAlpha, 12.0f);
		if (animatedAlpha <= 0.01f) {
			return;
		}

		TrackState track = manager.currentState();
		float[] rawWaves = manager.waveLevels();
		for (int i = 0; i < smoothedWaves.length; i++) {
			float target = track.playing() ? rawWaves[i] : 0.12f;
			smoothedWaves[i] = GlassAnimator.step(smoothedWaves[i], target, 18.0f);
		}

		GlassConfig glassCfg = GlassConfig.get();
		MusicGlassRenderer renderer = manager.renderer();
		renderer.beginFrame(g, glassCfg);

		int screenW = g.guiWidth();
		int screenH = g.guiHeight();
		Font font = mc.font;

		if (musicCfg.hudStyle == MusicConfig.HudStyle.MINIMAL_CARD) {
			renderMinimalCard(g, font, renderer, track, musicCfg, glassCfg, screenW, screenH);
		} else {
			renderVinylWaveCard(g, font, renderer, manager, track, musicCfg, glassCfg, screenW, screenH);
		}

		if (musicCfg.showLyrics && track.hasTrack()) {
			renderTopKaraokeLyrics(g, font, renderer, track, musicCfg, glassCfg, screenW);
		}
	}

	private static void renderMinimalCard(GuiGraphics g, Font font, MusicGlassRenderer renderer, TrackState track,
										  MusicConfig musicCfg, GlassConfig glassCfg, int screenW, int screenH) {
		int x = computePanelX(screenW, MINIMAL_W, musicCfg);
		int y = computePanelY(screenH, MINIMAL_H, musicCfg);
		renderer.renderPanel(g, x, y, MINIMAL_W, MINIMAL_H, animatedAlpha, 10.0f, glassCfg);

		int artX = x + 7;
		int artY = y + (MINIMAL_H - MINIMAL_ART_SIZE) / 2;
		renderer.renderAlbumArt(g, track.albumArtTexture(), artX, artY, MINIMAL_ART_SIZE, 6.0f, animatedAlpha);

		int textX = artX + MINIMAL_ART_SIZE + 8;
		int textMaxW = MINIMAL_W - (textX - x) - 8;
		int titleColor = withAlpha(renderer.palette().primaryTextArgb, animatedAlpha);
		int artistColor = withAlpha(renderer.palette().secondaryTextArgb, animatedAlpha);

		drawMarqueeText(g, font, track.trackId(), track.title(), textX, y + 10, textMaxW, titleColor);

		String artistLine = (track.playing() ? "▶ " : "⏸ ") + track.artist();
		if (font.width(artistLine) > textMaxW) {
			artistLine = font.plainSubstrByWidth(artistLine, Math.max(4, textMaxW - 6)) + "...";
		}
		g.drawString(font, artistLine, textX, y + 23, artistColor, false);
	}

	private static void renderVinylWaveCard(GuiGraphics g, Font font, MusicGlassRenderer renderer, MusicManager manager,
											TrackState track, MusicConfig musicCfg, GlassConfig glassCfg,
											int screenW, int screenH) {
		float targetSpin = track.playing() ? SPIN_RAD_PER_SEC : 0.0f;
		spinSpeed = GlassAnimator.step(spinSpeed, targetSpin, 6.0f);
		vinylAngleRad = (vinylAngleRad + spinSpeed * GlassAnimator.dt()) % (float) (Math.PI * 2.0);

		int x = computePanelX(screenW, VINYL_W, musicCfg);
		int y = computePanelY(screenH, VINYL_H, musicCfg);
		renderer.renderPanel(g, x, y, VINYL_W, VINYL_H, animatedAlpha, 14.0f, glassCfg);

		int discX = x + 8;
		int discY = y + (VINYL_H - DISC_SIZE) / 2;
		renderer.renderVinylDisc(g, track.albumArtTexture(), discX, discY, DISC_SIZE, vinylAngleRad, animatedAlpha);

		int textX = discX + DISC_SIZE + 10;
		int textMaxW = VINYL_W - (textX - x) - 10;
		int titleColor = withAlpha(renderer.palette().primaryTextArgb, animatedAlpha);
		int artistColor = withAlpha(renderer.palette().secondaryTextArgb, animatedAlpha);

		drawMarqueeText(g, font, track.trackId(), track.title(), textX, y + 7, textMaxW, titleColor);

		String artistLine = (track.playing() ? "▶ " : "⏸ ") + track.artist();
		if (font.width(artistLine) > textMaxW) {
			artistLine = font.plainSubstrByWidth(artistLine, Math.max(4, textMaxW - 6)) + "...";
		}
		g.drawString(font, artistLine, textX, y + 18, artistColor, false);

		renderer.renderWaveBars(g, textX, y + 29, textMaxW, 11, smoothedWaves, animatedAlpha);
		renderer.renderProgressBar(g, textX, y + VINYL_H - 7, textMaxW, 3, track.progress(), animatedAlpha);
	}

	private static void renderTopKaraokeLyrics(GuiGraphics g, Font font, MusicGlassRenderer renderer,
											   TrackState track, MusicConfig musicCfg, GlassConfig glassCfg, int screenW) {
		LyricsManager.ActiveLyric lyric = LyricsManager.get().resolve(track);
		int maxTextW = Math.min(340, screenW - 84);
		String raw = lyric.current().isEmpty() ? lyric.next() : lyric.current();
		if (raw.isEmpty() && LyricsManager.get().isLoading(track.trackId())) {
			raw = "♪ " + track.title();
		}
		String formatted = musicCfg.lyricAllCaps ? raw.toUpperCase(Locale.ROOT) : raw;
		String cur = trimLyric(font, formatted, maxTextW);
		if (cur.isEmpty()) {
			return;
		}

		int curW = font.width(cur);
		int artSize = 16;
		int eqW = 14;
		int pillH = 22;
		int pillW = Math.max(110, Math.min(screenW - 24, artSize + 10 + curW + 10 + eqW + 8));
		int px = (screenW - pillW) / 2;
		int py = 8;

		float beatPulse = musicCfg.lyricGlowBeat ? Math.min(1.0f, 0.35f + smoothedWaves[0] * 0.65f) : 0.45f;
		int accentRgb;
		if (musicCfg.lyricColor == 0) {
			float hue = (System.currentTimeMillis() % 4000L) / 4000.0f;
			accentRgb = java.awt.Color.HSBtoRGB(hue, 0.78f, 1.0f) & 0x00FFFFFF;
		} else {
			accentRgb = (musicCfg.lyricColor & 0x00FFFFFF);
			if (accentRgb == 0) {
				accentRgb = 0xFFFFFF;
			}
		}

		// Match Liquid Glass art style from GlassRenderer/GlassConfig
		renderer.renderPanel(g, px, py, pillW, pillH, animatedAlpha * 0.92f, pillH * 0.5f, glassCfg);

		// Left: circular song PP
		renderer.renderAlbumArt(g, track.albumArtTexture(), px + 4, py + 3, artSize, artSize * 0.5f, animatedAlpha);

		// Center: lyric with Shadow (Off/Soft/Strong), Letter Color, and Left-to-Right sweep
		int textX = px + 4 + artSize + 7;
		int textY = py + 7;
		int baseColor = withAlpha(0x88CBD5E1, animatedAlpha);
		int sweepColor = withAlpha(0xFF000000 | accentRgb, animatedAlpha);
		boolean dropShadow = musicCfg.lyricShadow != MusicConfig.ShadowMode.OFF;

		if (musicCfg.lyricShadow == MusicConfig.ShadowMode.STRONG) {
			g.drawString(font, cur, textX + 1, textY + 1, withAlpha(0xAA000000, animatedAlpha), false);
		}
		g.drawString(font, cur, textX, textY, baseColor, dropShadow);

		int fillW = Math.max(0, Math.min(curW, Math.round(curW * lyric.lineProgress())));
		if (fillW > 0) {
			int glowX = textX + Math.max(0, fillW - 14);
			int glowW = Math.min(18, Math.max(4, curW - Math.max(0, fillW - 14)));
			int glowAlpha = Math.round((musicCfg.lyricGlowBeat ? (40 + 85 * beatPulse) : 55) * animatedAlpha);
			int glowColor = (glowAlpha << 24) | (accentRgb == 0xFFFFFF ? 0x8B5CF6 : accentRgb);
			GlassRenderer.renderGlassPanelWithColor(g, glowX, py + 4, glowW, 14, 5.0f, glowColor, 0.0f);

			g.enableScissor(textX, textY - 1, textX + fillW, textY + 10);
			if (musicCfg.lyricShadow == MusicConfig.ShadowMode.STRONG) {
				g.drawString(font, cur, textX + 1, textY + 1, withAlpha(0xCC000000, animatedAlpha), false);
			}
			g.drawString(font, cur, textX, textY, sweepColor, dropShadow);
			g.disableScissor();
		}

		// Right: 4-bar mini equalizer
		int eqX = px + pillW - eqW - 7;
		int barAccent = (accentRgb == 0xFFFFFF) ? 0x8B5CF6 : accentRgb;
		for (int b = 0; b < 4; b++) {
			float lv = Math.max(0.22f, smoothedWaves[b]);
			int bh = Math.max(3, Math.round(10 * lv));
			int bx = eqX + b * 3;
			int by = py + (pillH - bh) / 2;
			int barCol = b < 2 ? withAlpha(0xF0FFFFFF, animatedAlpha) : withAlpha(0xE0000000 | barAccent, animatedAlpha);
			GlassRenderer.renderGlassPanelWithColor(g, bx, by, 2, bh, 1.0f, barCol, 0.0f);
		}
	}

	private static String trimLyric(Font font, String text, int maxW) {
		if (text == null || text.isEmpty()) {
			return "";
		}
		if (font.width(text) <= maxW) {
			return text;
		}
		return font.plainSubstrByWidth(text, Math.max(4, maxW - 6)) + "...";
	}

	private static float resolveContextAlpha(Minecraft mc, MusicConfig cfg) {
		if (mc.options.hideGui) {
			return 0.0f;
		}
		if (cfg.hideInF3 && mc.getDebugOverlay().showDebugScreen()) {
			return 0.0f;
		}
		if (mc.screen != null) {
			return cfg.dimInMenus ? 0.30f : 0.0f;
		}
		return 1.0f;
	}

	private static void drawMarqueeText(GuiGraphics g, Font font, String trackId, String text,
										int x, int y, int maxW, int color) {
		if (!trackId.equals(lastMarqueeTrackId)) {
			lastMarqueeTrackId = trackId;
			marqueeOffsetPx = 0.0f;
		}

		int textW = font.width(text);
		if (textW <= maxW) {
			g.drawString(font, text, x, y, color, false);
			return;
		}

		int loopSpan = textW + MARQUEE_GAP_PX;
		marqueeOffsetPx = (marqueeOffsetPx + MARQUEE_SPEED_PX * GlassAnimator.dt()) % loopSpan;

		int scrollX = x - Math.round(marqueeOffsetPx);
		g.enableScissor(x, y - 1, x + maxW, y + 10);
		g.drawString(font, text, scrollX, y, color, false);
		g.drawString(font, text, scrollX + loopSpan, y, color, false);
		g.disableScissor();
	}

	private static int computePanelX(int screenW, int panelW, MusicConfig cfg) {
		return switch (cfg.corner) {
			case TOP_LEFT, BOTTOM_LEFT -> cfg.offsetX;
			case TOP_RIGHT, BOTTOM_RIGHT -> Math.max(4, screenW - panelW - cfg.offsetX);
		};
	}

	private static int computePanelY(int screenH, int panelH, MusicConfig cfg) {
		return switch (cfg.corner) {
			case TOP_LEFT, TOP_RIGHT -> cfg.offsetY;
			case BOTTOM_LEFT, BOTTOM_RIGHT -> Math.max(4, screenH - panelH - cfg.offsetY);
		};
	}

	private static int withAlpha(int argb, float alpha) {
		int a = Math.max(0, Math.min(255, Math.round(((argb >>> 24) & 0xFF) * alpha)));
		return (a << 24) | (argb & 0x00FFFFFF);
	}
}
