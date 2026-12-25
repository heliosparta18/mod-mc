package com.daffacandi.claritystream.client.music.render;

import com.daffacandi.claritystream.client.music.audio.BubbleSfxEngine;
import com.daffacandi.claritystream.client.music.audio.MusicProvider;
import com.daffacandi.claritystream.client.music.core.MusicConfig;
import com.daffacandi.claritystream.client.music.core.TrackState;
import com.daffacandi.claritystream.client.render.GlassRenderer;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;

import java.util.Random;

/**
 * Floating Bottom 44-Bar Interactive Waveform Player Dock (rendered below Main Window).
 * Auto-hidden on Settings tab. All colors flow from DynamicColorResolver (SOLID / EQ / RGB).
 */
public final class FloatingWaveformDock {
	public static final int DOCK_H = 32;
	private static final int BARS = 44;

	private String lastTrackId = "";
	private final float[] baseHeights = new float[BARS];
	private boolean draggingSeek = false;
	private int waveX, waveY, waveW;

	public boolean isDragging() {
		return draggingSeek;
	}

	private void ensurePattern(String trackId) {
		String id = trackId == null ? "" : trackId;
		if (id.equals(lastTrackId)) return;
		lastTrackId = id;
		Random rnd = new Random(id.isEmpty() ? 42L : id.hashCode());
		for (int i = 0; i < BARS; i++) {
			float envelope = 0.45f + 0.55f * (float) Math.sin((float) i / (BARS - 1) * Math.PI);
			baseHeights[i] = Math.max(0.18f, Math.min(1.0f, (0.28f + rnd.nextFloat() * 0.72f) * envelope));
		}
	}

	public void render(GuiGraphics g, Font font, MusicGlassRenderer renderer,
					   TrackState state, float[] spectrum,
					   int mainX, int mainY, int mainW, int mainH, int screenH,
					   int mx, int my, float alpha) {
		ensurePattern(state.trackId());
		int dockW = Math.min(440, mainW);
		int dockX = mainX + (mainW - dockW) / 2;
		int dockY = Math.min(screenH - DOCK_H - 4, mainY + mainH + Math.round(6 + (1.0f - alpha) * 14));

		ClarityThemeConfig tc = ClarityThemeConfig.get();
		int winBg = DynamicColorResolver.resolve(tc.windowGlass, 0.5f, spectrum);
		int brdCol = DynamicColorResolver.resolve(tc.cardBorder, 0.5f, spectrum);
		int accCol = DynamicColorResolver.resolve(tc.accentAndControls, 0.5f, spectrum);

		GlassRenderer.renderGlassPanelWithColor(g, dockX - 1, dockY - 1, dockW + 2, DOCK_H + 2, 16.0f,
				ClarityTheme.withAlpha(brdCol, alpha * 0.85f), 0.0f);
		GlassRenderer.renderGlassPanelWithColor(g, dockX, dockY, dockW, DOCK_H, 15.0f,
				ClarityTheme.withAlpha(winBg, alpha * 0.94f), 0.30f * alpha);

		// Left: Mini cover + Transport (|<  Play  >|)
		renderer.renderAlbumArt(g, state.albumArtTexture(), dockX + 8, dockY + 6, 20, 5.0f, alpha);
		int ctrlX = dockX + 34;
		g.drawString(font, "|<", ctrlX, dockY + 12,
				inside(mx, my, ctrlX - 2, dockY + 6, 14, 20) ? 0xFFFFFFFF : 0xFFCBD5E1, false);
		int playX = ctrlX + 16;
		int playSize = 18;
		boolean playHov = inside(mx, my, playX, dockY + 7, playSize, playSize);
		GlassRenderer.renderGlassPanelWithColor(g, playX, dockY + 7, playSize, playSize, 9.0f,
				ClarityTheme.withAlpha(playHov ? 0xFFFFFFFF : accCol, alpha), 0.1f * alpha);
		String pGlyph = state.playing() ? "||" : "▶";
		g.drawString(font, pGlyph, playX + (playSize - font.width(pGlyph)) / 2, dockY + 12, 0xFF0D1017, false);
		int nextX = playX + 22;
		g.drawString(font, ">|", nextX, dockY + 12,
				inside(mx, my, nextX - 2, dockY + 6, 14, 20) ? 0xFFFFFFFF : 0xFFCBD5E1, false);

		// Right: Timestamp + Lyrics pill
		MusicConfig mCfg = MusicConfig.get();
		String timeStr = formatTime(state.positionMs()) + "/" + formatTime(state.durationMs());
		int lyrW = 30;
		int lyrX = dockX + dockW - lyrW - 8;
		int timeW = font.width(timeStr);
		int timeX = lyrX - timeW - 8;
		g.drawString(font, timeStr, timeX, dockY + 12, 0xFF94A3B8, false);
		boolean lyrHov = inside(mx, my, lyrX, dockY + 8, lyrW, 16);
		GlassRenderer.renderGlassPanelWithColor(g, lyrX, dockY + 8, lyrW, 16, 8.0f,
				ClarityTheme.withAlpha(mCfg.showLyrics ? ((0x44 << 24) | (accCol & 0x00FFFFFF)) : (lyrHov ? 0x33FFFFFF : 0x18FFFFFF), alpha), 0.0f);
		g.drawString(font, "Lyr", lyrX + (lyrW - font.width("Lyr")) / 2, dockY + 12,
				mCfg.showLyrics ? 0xFFFFFFFF : 0xFF94A3B8, false);

		// Center: 44-Bar Interactive Waveform Scrubber
		waveX = nextX + 18;
		waveY = dockY + 6;
		waveW = Math.max(40, timeX - waveX - 8);
		float prog = Math.max(0.0f, Math.min(1.0f, state.progress()));
		int barCount = Math.min(BARS, Math.max(16, waveW / 3));
		int step = Math.max(2, waveW / barCount);
		int barW = Math.max(1, step - 1);
		int maxH = 19;

		for (int i = 0; i < barCount; i++) {
			float ratio = (float) i / (float) Math.max(1, barCount - 1);
			int specIdx = spectrum.length > 0 ? Math.min(spectrum.length - 1, (i * spectrum.length) / barCount) : 0;
			float live = state.playing() && spectrum.length > 0 ? (0.45f + 0.85f * spectrum[specIdx]) : 0.65f;
			int bh = Math.max(3, Math.min(maxH, Math.round(baseHeights[i % BARS] * maxH * live)));
			int bx = waveX + i * step;
			int by = waveY + (maxH - bh) / 2;
			boolean played = ratio <= prog;
			int col = played
					? ClarityTheme.withAlpha(DynamicColorResolver.resolveBar(tc.waveformAndVisualizer, i, barCount, spectrum), alpha)
					: ClarityTheme.withAlpha(0x38FFFFFF, alpha);
			g.fill(bx, by, bx + barW, by + bh, col);
		}
	}

	public boolean mouseClicked(double mx, double my, int mainX, int mainY, int mainW, int mainH, int screenH,
								TrackState state, MusicProvider provider) {
		int dockW = Math.min(440, mainW);
		int dockX = mainX + (mainW - dockW) / 2;
		int dockY = Math.min(screenH - DOCK_H - 4, mainY + mainH + 6);
		if (!inside(mx, my, dockX, dockY, dockW, DOCK_H)) {
			return false;
		}
		int ctrlX = dockX + 34;
		int playX = ctrlX + 16;
		int nextX = playX + 22;
		int lyrW = 30;
		int lyrX = dockX + dockW - lyrW - 8;

		if (inside(mx, my, ctrlX - 2, dockY + 4, 14, 24)) {
			provider.previous();
			BubbleSfxEngine.get().play(BubbleSfxEngine.SoundType.CLICK);
			return true;
		}
		if (inside(mx, my, playX, dockY + 5, 18, 22)) {
			provider.togglePlayPause();
			BubbleSfxEngine.get().play(BubbleSfxEngine.SoundType.CLICK);
			return true;
		}
		if (inside(mx, my, nextX - 2, dockY + 4, 14, 24)) {
			provider.next();
			BubbleSfxEngine.get().play(BubbleSfxEngine.SoundType.CLICK);
			return true;
		}
		if (inside(mx, my, lyrX, dockY + 6, lyrW, 20)) {
			MusicConfig cfg = MusicConfig.get();
			cfg.showLyrics = !cfg.showLyrics;
			cfg.save();
			BubbleSfxEngine.get().play(cfg.showLyrics ? BubbleSfxEngine.SoundType.TOGGLE_ON : BubbleSfxEngine.SoundType.TOGGLE_OFF);
			return true;
		}
		if (waveW > 0 && inside(mx, my, waveX, dockY + 2, waveW, DOCK_H - 4)) {
			draggingSeek = true;
			seekAt(mx, state, provider);
			BubbleSfxEngine.get().play(BubbleSfxEngine.SoundType.CLICK);
			return true;
		}
		return true;
	}

	public boolean mouseDragged(double mx, TrackState state, MusicProvider provider) {
		if (!draggingSeek) return false;
		seekAt(mx, state, provider);
		return true;
	}

	public void mouseReleased() {
		draggingSeek = false;
	}

	private void seekAt(double mx, TrackState state, MusicProvider provider) {
		if (state.durationMs() <= 0L || waveW <= 0) return;
		float ratio = (float) Math.max(0.0, Math.min(1.0, (mx - waveX) / waveW));
		provider.seekTo((long) (state.durationMs() * ratio));
	}

	private static String formatTime(long ms) {
		long sec = Math.max(0L, ms / 1000L);
		return (sec / 60L) + ":" + ((sec % 60L) < 10 ? "0" : "") + (sec % 60L);
	}

	private static boolean inside(double mx, double my, int x, int y, int w, int h) {
		return mx >= x && mx <= x + w && my >= y && my <= y + h;
	}
}
