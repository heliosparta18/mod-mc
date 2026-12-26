package com.daffacandi.claritystream.client.music.render;

import com.daffacandi.claritystream.client.config.GlassConfig;
import com.daffacandi.claritystream.client.music.core.HudState;
import com.daffacandi.claritystream.client.music.core.LyricsManager;
import com.daffacandi.claritystream.client.music.core.MusicConfig;
import com.daffacandi.claritystream.client.music.core.MusicManager;
import com.daffacandi.claritystream.client.music.core.TrackState;
import com.daffacandi.claritystream.client.render.GlassAnimator;
import com.daffacandi.claritystream.client.render.GlassRenderer;
import net.minecraft.ChatFormatting;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.FontDescription;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.resources.Identifier;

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

	private static long lastPlayingMs = System.currentTimeMillis();
	private static float animatedAlpha = 0.0f;
	private static float marqueeOffsetPx = 0.0f;
	private static float vinylAngleRad = 0.0f;
	private static float spinSpeed = 0.0f;
	private static final float[] smoothedWaves = new float[12];
	private static String lastMarqueeTrackId = "";
	private static String lastLyricLine = "";
	private static float smoothedLyricProg = 0.0f;
	private static String lastCapsuleLine = "";
	private static long capsuleLineStartMs = 0L;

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

		TrackState track = manager.currentState();
		if (track.playing()) {
			lastPlayingMs = System.currentTimeMillis();
		}
		boolean idleTooLong = !track.playing() && (System.currentTimeMillis() - lastPlayingMs > 30_000L);
		float targetAlpha = idleTooLong ? 0.0f : resolveContextAlpha(mc, musicCfg);
		float targetAlphaChk = targetAlpha;
		GlassAnimator.tickFrame();
		animatedAlpha = GlassAnimator.step(animatedAlpha, targetAlphaChk, 12.0f);
		if (animatedAlpha <= 0.01f) {
			return;
		}
		float[] rawWaves = manager.waveLevels();
		for (int i = 0; i < smoothedWaves.length; i++) {
			float target = track.playing() ? rawWaves[i] : 0.12f;
			smoothedWaves[i] = GlassAnimator.step(smoothedWaves[i], target, 18.0f);
		}

		GlassConfig glassCfg = GlassConfig.get();
		MusicGlassRenderer renderer = manager.renderer();
		renderer.beginFrame(g, glassCfg, false);

		int screenW = g.guiWidth();
		int screenH = g.guiHeight();
		Font font = mc.font;

		if (musicCfg.showNowPlayingHud) {
			float scale = Math.max(0.5f, Math.min(1.6f, musicCfg.hudScale));
			if (musicCfg.hudStyle == MusicConfig.HudStyle.MINIMAL_CARD) {
				int x = computePanelX(screenW, Math.round(MINIMAL_W * scale), musicCfg);
				int y = computePanelY(screenH, Math.round(MINIMAL_H * scale), musicCfg);
				renderScaled(g, x, y, scale, () -> renderMinimalCard(g, font, renderer, track, musicCfg, glassCfg, x, y));
			} else {
				int x = computePanelX(screenW, Math.round(VINYL_W * scale), musicCfg);
				int y = computePanelY(screenH, Math.round(VINYL_H * scale), musicCfg);
				renderScaled(g, x, y, scale, () -> renderVinylWaveCard(g, font, renderer, manager, track, musicCfg, glassCfg, x, y));
			}
		}

		// Secondary top lyrics pill removed so Dynamic Island stays minimalist & unobstructed
	}

	private static void renderState1DualPill(GuiGraphics g, Font font, MusicGlassRenderer renderer,
											 TrackState track, MusicConfig musicCfg, int screenW) {
		ClarityThemeConfig tc = ClarityThemeConfig.get();
		int bgBase = DynamicColorResolver.resolve(tc.windowGlass, 0.5f, smoothedWaves);
		int brdCol = DynamicColorResolver.resolve(tc.cardBorder, 0.5f, smoothedWaves);
		int accCol = DynamicColorResolver.resolve(tc.accentAndControls, 0.5f, smoothedWaves);
		int txtPrimary = DynamicColorResolver.resolve(tc.primaryText, 0.5f, smoothedWaves);

		String timeStr = java.time.LocalTime.now().format(java.time.format.DateTimeFormatter.ofPattern("HH:mm"));
		int pillH = 22;
		int clockW = font.width(timeStr) + 18;
		int mediaW = 148;
		int gap = 5;
		int totalW = clockW + gap + mediaW;
		int startX = (screenW - totalW) / 2;
		int y = 6;

		// Left: Clock Pill (HH:mm + status activity dot)
		GlassRenderer.renderGlassPanelWithColor(g, startX - 1, y - 1, clockW + 2, pillH + 2, 12.0f,
				ClarityTheme.withAlpha(brdCol, animatedAlpha), 0.0f);
		GlassRenderer.renderGlassPanelWithColor(g, startX, y, clockW, pillH, 11.0f,
				ClarityTheme.withAlpha(bgBase, animatedAlpha * 0.94f), 0.25f * animatedAlpha);
		g.fill(startX + 7, y + 1, startX + clockW - 7, y + 2, ClarityTheme.withAlpha(0x38FFFFFF, animatedAlpha));
		int dotCol = track.playing() ? 0xFF4ADE80 : 0xFF94A3B8;
		g.fill(startX + 6, y + 9, startX + 10, y + 13, ClarityTheme.withAlpha(dotCol, animatedAlpha));
		g.drawString(font, ClarityFont.text(timeStr), startX + 13, y + 7, ClarityTheme.withAlpha(txtPrimary, animatedAlpha), false);

		// Right: Media Pill (Cover + Title + Artist + circular Play/Pause + Next)
		int mx = startX + clockW + gap;
		GlassRenderer.renderGlassPanelWithColor(g, mx - 1, y - 1, mediaW + 2, pillH + 2, 12.0f,
				ClarityTheme.withAlpha(brdCol, animatedAlpha), 0.0f);
		GlassRenderer.renderGlassPanelWithColor(g, mx, y, mediaW, pillH, 11.0f,
				ClarityTheme.withAlpha(bgBase, animatedAlpha * 0.94f), 0.25f * animatedAlpha);
		g.fill(mx + 8, y + 1, mx + mediaW - 8, y + 2, ClarityTheme.withAlpha(0x38FFFFFF, animatedAlpha));

		renderer.renderAlbumArt(g, track.albumArtTexture(), mx + 4, y + 3, 16, 5.0f, animatedAlpha);
		String title = track.hasTrack() ? trimLyric(font, track.title(), 80) : "Not Playing";
		String artist = track.hasTrack() ? trimLyric(font, track.artist(), 80) : "Paused";
		g.drawString(font, ClarityFont.text(title), mx + 24, y + 3, ClarityTheme.withAlpha(txtPrimary, animatedAlpha), false);
		g.drawString(font, ClarityFont.text(artist), mx + 24, y + 12, ClarityTheme.withAlpha(0xFF94A3B8, animatedAlpha), false);

		// Circular Play/Pause button + Next glyph
		int btnX = mx + mediaW - 30;
		GlassRenderer.renderGlassPanelWithColor(g, btnX, y + 4, 14, 14, 7.0f,
				ClarityTheme.withAlpha(track.playing() ? 0xFFFFFFFF : accCol, animatedAlpha), 0.0f);
		String glyph = track.playing() ? "||" : "▶";
		g.drawString(font, ClarityFont.text(glyph), btnX + (14 - font.width(glyph)) / 2, y + 7, 0xFF0B0E14, false);
		g.drawString(font, ClarityFont.text(">|"), mx + mediaW - 13, y + 7, ClarityTheme.withAlpha(txtPrimary, animatedAlpha), false);
	}

	private static void renderScaled(GuiGraphics g, int x, int y, float scale, Runnable draw) {
		if (Math.abs(scale - 1.0f) < 0.01f) {
			draw.run();
			return;
		}
		g.pose().pushMatrix();
		g.pose().translate(x, y);
		g.pose().scale(scale, scale);
		g.pose().translate(-x, -y);
		try {
			draw.run();
		} finally {
			g.pose().popMatrix();
		}
	}

	private static void renderMinimalCard(GuiGraphics g, Font font, MusicGlassRenderer renderer, TrackState track,
										  MusicConfig musicCfg, GlassConfig glassCfg, int x, int y) {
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
		g.drawString(font, ClarityFont.text(artistLine), textX, y + 23, artistColor, false);
	}

	private static void renderVinylWaveCard(GuiGraphics g, Font font, MusicGlassRenderer renderer, MusicManager manager,
											TrackState track, MusicConfig musicCfg, GlassConfig glassCfg,
											int x, int y) {
		float targetSpin = track.playing() ? SPIN_RAD_PER_SEC : 0.0f;
		spinSpeed = GlassAnimator.step(spinSpeed, targetSpin, 6.0f);
		vinylAngleRad = (vinylAngleRad + spinSpeed * GlassAnimator.dt()) % (float) (Math.PI * 2.0);

		renderer.renderPanel(g, x, y, VINYL_W, VINYL_H, animatedAlpha, 14.0f, glassCfg);

		int artX = x + 8;
		int artY = y + (VINYL_H - DISC_SIZE) / 2;
		float artCx = artX + DISC_SIZE * 0.5f;
		float artCy = artY + DISC_SIZE * 0.5f;
		// Centered circular frame + rotating album art (spins only while playing, pauses at last angle)
		GlassRenderer.renderGlassPanelWithColor(g, artX - 1, artY - 1, DISC_SIZE + 2, DISC_SIZE + 2, (DISC_SIZE + 2) * 0.5f,
				withAlpha(0x44FFFFFF, animatedAlpha), 0.0f);
		g.pose().pushMatrix();
		g.pose().translate(artCx, artCy);
		g.pose().rotate(vinylAngleRad);
		g.pose().translate(-artCx, -artCy);
		try {
			renderer.renderAlbumArt(g, track.albumArtTexture(), artX, artY, DISC_SIZE, DISC_SIZE * 0.5f, animatedAlpha);
		} finally {
			g.pose().popMatrix();
		}

		int textX = artX + DISC_SIZE + 10;
		int textMaxW = VINYL_W - (textX - x) - 10;
		int titleColor = withAlpha(renderer.palette().primaryTextArgb, animatedAlpha);
		int artistColor = withAlpha(renderer.palette().secondaryTextArgb, animatedAlpha);

		g.enableScissor(textX, y + 4, textX + textMaxW, y + VINYL_H - 4);
		try {
			String safeTitle = trimLyric(font, track.hasTrack() ? track.title() : "No Track Playing", textMaxW);
			g.drawString(font, ClarityFont.text(safeTitle), textX, y + 7, titleColor, true);

			String artistLine = (track.playing() ? "▶ " : "⏸ ") + (track.hasTrack() ? track.artist() : "Clarity Stream");
			g.drawString(font, ClarityFont.text(trimLyric(font, artistLine, textMaxW)), textX, y + 18, artistColor, true);
		} finally {
			g.disableScissor();
		}

		// Samsung One UI-style 3-layer solid wave (NO gradients, NO dots)
		int waveBaseRgb = PosterColorExtractor.getDominantRgb(track.albumArtTexture());
		SamsungWaveRenderer.render(g, textX, y + VINYL_H - 9, textMaxW, 13, track.progress(), waveBaseRgb, track.playing(), animatedAlpha, false);
	}

	private static void renderTopKaraokeLyrics(GuiGraphics g, Font font, MusicGlassRenderer renderer,
											   TrackState track, MusicConfig musicCfg, GlassConfig glassCfg, int screenW) {
		LyricsManager.ActiveLyric lyric = LyricsManager.get().resolve(track);
		String raw = lyric.current().isEmpty() ? lyric.next() : lyric.current();
		if (raw.isEmpty() && LyricsManager.get().isLoading(track.trackId())) {
			raw = "♪ " + track.title();
		}
		String formatted = musicCfg.lyricAllCaps ? raw.toUpperCase(Locale.ROOT) : raw;
		if (formatted.isEmpty()) {
			return;
		}
		if (!formatted.equals(lastLyricLine)) {
			lastLyricLine = formatted;
			smoothedLyricProg = 0.0f;
		}
		if (!formatted.equals(lastCapsuleLine)) {
			lastCapsuleLine = formatted;
			capsuleLineStartMs = System.currentTimeMillis();
		}
		smoothedLyricProg = GlassAnimator.step(smoothedLyricProg, lyric.lineProgress(), 22.0f);

		MutableComponent styledComp = applyLyricFontStyle(formatted, musicCfg.lyricFont);
		int fullTextW = font.width(styledComp);
		int artSize = 16;
		int eqW = 14;
		int pillH = 22;
		int maxHudWidth = Math.min(210, Math.round(screenW * 0.34f));
		int pillW = Math.max(110, Math.min(maxHudWidth, artSize + 10 + fullTextW + 10 + eqW + 8));
		int maxTextW = Math.max(36, pillW - artSize - eqW - 22);
		int px = switch (musicCfg.lyricAnchor) {
			case TOP_LEFT -> 12;
			case TOP_RIGHT -> Math.max(12, screenW - pillW - 12);
			case TOP_CENTER -> (screenW - pillW) / 2;
		};
		int safeMinY = musicCfg.lyricAnchor == MusicConfig.LyricAnchor.TOP_CENTER ? 34 : 4;
		int py = Math.max(safeMinY, Math.min(160, musicCfg.lyricOffsetY));

		float beatPulse = musicCfg.lyricGlowBeat ? Math.min(1.0f, 0.35f + smoothedWaves[0] * 0.65f) : 0.45f;
		int accentRgb;
		ClarityThemeConfig tc = ClarityThemeConfig.get();
		if (tc.dynamicEngineEnabled) {
			accentRgb = DynamicColorResolver.resolve(tc.lyricsAndHud, 0.5f, smoothedWaves) & 0x00FFFFFF;
		} else if (musicCfg.targetGrad(3).enabled) {
			accentRgb = ClarityGradientTheme.sample(ClarityGradientTheme.forTarget(3), 0.5f, musicCfg.gradientSpeed, true) & 0x00FFFFFF;
		} else if (musicCfg.lyricColor == 0) {
			float hue = (System.currentTimeMillis() % 4000L) / 4000.0f;
			accentRgb = hsvToRgb(hue, 0.78f, 1.0f) & 0x00FFFFFF;
		} else {
			accentRgb = (musicCfg.lyricColor & 0x00FFFFFF);
			if (accentRgb == 0) {
				accentRgb = 0xFFFFFF;
			}
		}

		// Ultra-clean Dynamic Island pill (#BF0B0E14 + 1px #1FFFFFFF hairline)
		GlassRenderer.renderGlassPanelWithColor(g, px - 1, py - 1, pillW + 2, pillH + 2, (pillH + 2) * 0.5f,
				ClarityTheme.withAlpha(ClarityTheme.HUD_PILL_BORDER, animatedAlpha), 0.0f);
		GlassRenderer.renderGlassPanelWithColor(g, px, py, pillW, pillH, pillH * 0.5f,
				ClarityTheme.withAlpha(ClarityTheme.HUD_PILL_BG, animatedAlpha * musicCfg.lyricBgOpacity), 0.25f * animatedAlpha);
		// Micro progress bar (1.5px) at the bottom inner edge in accent color
		int progW = Math.max(0, Math.round((pillW - 24) * Math.max(0.0f, Math.min(1.0f, track.progress()))));
		if (progW > 0) {
			g.fill(px + 12, py + pillH - 2, px + 12 + progW, py + pillH - 1,
					ClarityTheme.withAlpha(0xFF000000 | accentRgb, animatedAlpha));
		}

		// Left: circular song PP
		renderer.renderAlbumArt(g, track.albumArtTexture(), px + 4, py + 3, artSize, artSize * 0.5f, animatedAlpha);

		// Center: lyric with scissor marquee (1.5s pause at start & end) + L->R sweep
		int textX = px + 4 + artSize + 7;
		int textY = py + 7;
		int baseColor = withAlpha(0x88CBD5E1, animatedAlpha);
		int sweepColor = withAlpha(0xFF000000 | accentRgb, animatedAlpha);

		int scrollOffset = computeMarqueeOffset(fullTextW, maxTextW);
		int drawX = textX - scrollOffset;

		g.enableScissor(textX, py + 2, textX + maxTextW, py + pillH - 2);
		drawStyledLyric(g, font, styledComp, drawX, textY, baseColor, accentRgb, musicCfg.lyricShadow, animatedAlpha);

		int fillW = Math.max(0, Math.min(fullTextW, Math.round(fullTextW * smoothedLyricProg)));
		if (fillW > 0) {
			int visibleFillRight = Math.min(textX + maxTextW, drawX + fillW);
			if (visibleFillRight > textX) {
				int glowX = Math.max(textX, visibleFillRight - 12);
				int glowW = Math.min(14, Math.max(4, textX + maxTextW - glowX));
				int glowAlpha = Math.round((musicCfg.lyricGlowBeat ? (40 + 85 * beatPulse) : 55) * animatedAlpha);
				int glowColor = (glowAlpha << 24) | (accentRgb == 0xFFFFFF ? 0x8B5CF6 : accentRgb);
				GlassRenderer.renderGlassPanelWithColor(g, glowX, py + 4, glowW, 14, 5.0f, glowColor, 0.0f);

				g.enableScissor(textX, textY - 1, visibleFillRight, textY + 10);
				drawStyledLyric(g, font, styledComp, drawX, textY, sweepColor, accentRgb, musicCfg.lyricShadow, animatedAlpha);
				g.disableScissor();
			}
		}
		g.disableScissor();

		// Right: buffering / error / 4-bar mini equalizer state indicator
		int eqX = px + pillW - eqW - 7;
		boolean isBuffering = (MusicManager.get().provider() instanceof com.daffacandi.claritystream.client.music.audio.HybridMusicProvider h) && h.isBuffering();
		if (track.errorMessage() != null && !track.errorMessage().isBlank()) {
			g.drawString(font, ClarityFont.text("!"), eqX + 4, py + 7, withAlpha(0xFFF87171, animatedAlpha), true);
		} else if (isBuffering) {
			int pulseIdx = (int) ((System.currentTimeMillis() / 180L) % 4L);
			for (int b = 0; b < 4; b++) {
				int bh = b == pulseIdx ? 9 : 4;
				int bx = eqX + b * 3;
				int by = py + (pillH - bh) / 2;
				GlassRenderer.renderGlassPanelWithColor(g, bx, by, 2, bh, 1.0f, withAlpha(0xCCFACC15, animatedAlpha), 0.0f);
			}
		} else {
			int barAccent = (accentRgb == 0xFFFFFF) ? 0x8B5CF6 : accentRgb;
			for (int b = 0; b < 4; b++) {
				float lv = track.playing() ? Math.max(0.22f, smoothedWaves[b]) : 0.18f;
				int bh = Math.max(3, Math.round(10 * lv));
				int bx = eqX + b * 3;
				int by = py + (pillH - bh) / 2;
				int barCol = b < 2 ? withAlpha(0xF0FFFFFF, animatedAlpha) : withAlpha(0xE0000000 | barAccent, animatedAlpha);
				GlassRenderer.renderGlassPanelWithColor(g, bx, by, 2, bh, 1.0f, barCol, 0.0f);
			}
		}
	}

	private static int computeMarqueeOffset(int textW, int maxW) {
		if (textW <= maxW) {
			return 0;
		}
		int overflow = textW - maxW;
		long elapsed = Math.max(0L, System.currentTimeMillis() - capsuleLineStartMs);
		long pauseMs = 1500L;
		long travelMs = Math.max(800L, Math.round((overflow / 28.0f) * 1000.0f));
		long cycle = pauseMs + travelMs + pauseMs;
		long phase = elapsed % cycle;
		if (phase < pauseMs) {
			return 0;
		}
		if (phase < pauseMs + travelMs) {
			float t = (float) (phase - pauseMs) / (float) travelMs;
			return Math.round(overflow * t);
		}
		return overflow;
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
			g.drawString(font, ClarityFont.text(text), x, y, color, false);
			return;
		}

		int loopSpan = textW + MARQUEE_GAP_PX;
		marqueeOffsetPx = (marqueeOffsetPx + MARQUEE_SPEED_PX * GlassAnimator.dt()) % loopSpan;

		int scrollX = x - Math.round(marqueeOffsetPx);
		g.enableScissor(x, y - 1, x + maxW, y + 10);
		try {
			g.drawString(font, ClarityFont.text(text), scrollX, y, color, false);
			g.drawString(font, ClarityFont.text(text), scrollX + loopSpan, y, color, false);
		} finally {
			g.disableScissor();
		}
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

	private static void drawStyledLyric(GuiGraphics g, Font font, Component comp, int x, int y,
										int color, int accentRgb, MusicConfig.ShadowMode mode, float alpha) {
		MusicConfig.ShadowMode safe = mode != null ? mode : MusicConfig.ShadowMode.SOFT;
		switch (safe) {
			case OFF -> g.drawString(font, comp, x, y, color, false);
			case SOFT -> g.drawString(font, comp, x, y, color, true);
			case STRONG -> {
				g.drawString(font, comp, x + 1, y + 1, withAlpha(0xCC000000, alpha), false);
				g.drawString(font, comp, x, y, color, true);
			}
			case OUTLINE -> {
				int out = withAlpha(0xDD080A0F, alpha);
				g.drawString(font, comp, x - 1, y, out, false);
				g.drawString(font, comp, x + 1, y, out, false);
				g.drawString(font, comp, x, y - 1, out, false);
				g.drawString(font, comp, x, y + 1, out, false);
				g.drawString(font, comp, x, y, color, false);
			}
			case NEON -> {
				int halo = withAlpha(0x55000000 | accentRgb, alpha);
				g.drawString(font, comp, x - 1, y, halo, false);
				g.drawString(font, comp, x + 1, y, halo, false);
				g.drawString(font, comp, x, y - 1, halo, false);
				g.drawString(font, comp, x, y + 1, halo, false);
				g.drawString(font, comp, x, y, color, true);
			}
		}
	}

	private static MutableComponent applyLyricFontStyle(String text, String fontName) {
		MutableComponent comp = Component.literal(text);
		if (fontName == null) {
			return comp;
		}
		return switch (fontName) {
			case "Bold", "Pixel Retro" -> comp.withStyle(ChatFormatting.BOLD);
			case "Italic" -> comp.withStyle(ChatFormatting.ITALIC);
			case "Bold Italic" -> comp.withStyle(ChatFormatting.BOLD, ChatFormatting.ITALIC);
			case "Uniform" -> comp.withStyle(s -> s.withFont(new FontDescription.Resource(Identifier.withDefaultNamespace("uniform"))));
			case "Illager" -> comp.withStyle(s -> s.withFont(new FontDescription.Resource(Identifier.withDefaultNamespace("illageralt"))));
			case "Modern Sans" -> comp.withStyle(s -> s.withFont(new FontDescription.Resource(Identifier.withDefaultNamespace("uniform"))).withBold(true));
			case "Rounded" -> comp.withStyle(s -> s.withFont(new FontDescription.Resource(Identifier.withDefaultNamespace("uniform"))).withItalic(true));
			default -> comp;
		};
	}

	private static int hsvToRgb(float h, float s, float v) {
		float c = v * s;
		float hp = (h % 1.0f) * 6.0f;
		float x = c * (1.0f - Math.abs((hp % 2.0f) - 1.0f));
		float r = 0.0f, g = 0.0f, b = 0.0f;
		if (hp < 1.0f) { r = c; g = x; }
		else if (hp < 2.0f) { r = x; g = c; }
		else if (hp < 3.0f) { g = c; b = x; }
		else if (hp < 4.0f) { g = x; b = c; }
		else if (hp < 5.0f) { r = x; b = c; }
		else { r = c; b = x; }
		float m = v - c;
		int ri = Math.round((r + m) * 255.0f) & 0xFF;
		int gi = Math.round((g + m) * 255.0f) & 0xFF;
		int bi = Math.round((b + m) * 255.0f) & 0xFF;
		return 0xFF000000 | (ri << 16) | (gi << 8) | bi;
	}

	private static int withAlpha(int argb, float alpha) {
		int a = Math.max(0, Math.min(255, Math.round(((argb >>> 24) & 0xFF) * alpha)));
		return (a << 24) | (argb & 0x00FFFFFF);
	}
}
