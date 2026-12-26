package com.daffacandi.claritystream.client.music.render;

import com.daffacandi.claritystream.client.music.audio.BubbleSfxEngine;
import com.daffacandi.claritystream.client.music.audio.MusicProvider;
import com.daffacandi.claritystream.client.music.core.MusicConfig;
import com.daffacandi.claritystream.client.music.core.ShuffleDeck;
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

	private boolean draggingSeek = false;
	private int waveX, waveY, waveW;
	private float preMuteVolume = 0.75f;
	private String toastText = "";
	private long toastUntilMs = 0L;

	public void showToast(String msg) {
		this.toastText = msg == null ? "" : msg;
		this.toastUntilMs = System.currentTimeMillis() + 1500L;
	}

	public boolean isDragging() {
		return draggingSeek;
	}

	public void render(GuiGraphics g, Font font, MusicGlassRenderer renderer,
					   TrackState state, float[] spectrum,
					   int mainX, int mainY, int mainW, int mainH, int screenH,
					   int mx, int my, float alpha) {
		int dockW = Math.min(440, mainW);
		int dockX = mainX + (mainW - dockW) / 2;
		int dockY = Math.min(mainY + mainH + 10, screenH - DOCK_H - 14) + Math.round((1.0f - alpha) * 14);
		if (dockY + DOCK_H > screenH - 10) {
			dockY = screenH - DOCK_H - 10;
		}

		ClarityThemeConfig tc = ClarityThemeConfig.get();
		int winBg = DynamicColorResolver.resolve(tc.windowGlass, 0.5f, spectrum);
		int brdCol = DynamicColorResolver.resolve(tc.cardBorder, 0.5f, spectrum);
		int accCol = DynamicColorResolver.resolve(tc.accentAndControls, 0.5f, spectrum);

		if (tc.isRgbAmbient()) {
			GlassRenderer.renderGlassPanelWithColor(g, dockX - 3, dockY - 3, dockW + 6, DOCK_H + 6, 18.0f,
					ClarityThemeConfig.sampleRgbAccent(0.08f, alpha * 0.20f), 0.0f);
		}
		GlassRenderer.renderGlassPanelWithColor(g, dockX - 1, dockY - 1, dockW + 2, DOCK_H + 2, 16.0f,
				ClarityTheme.withAlpha(brdCol, alpha * 0.85f), 0.0f);
		GlassRenderer.renderGlassPanelWithColor(g, dockX, dockY, dockW, DOCK_H, 15.0f,
				ClarityTheme.withAlpha(winBg, alpha * 0.94f), 0.30f * alpha);

		// Left: Mini cover + Precision geometric Transport icons (Skip Back / Play-Pause / Skip Forward)
		renderer.renderAlbumArt(g, state.albumArtTexture(), dockX + 8, dockY + 6, 20, 5.0f, alpha);
		int ctrlX = dockX + 34;
		int prevCol = inside(mx, my, ctrlX - 2, dockY + 6, 14, 20) ? 0xFFFFFFFF : 0xFFCBD5E1;
		drawSkipIcon(g, ctrlX + 5, dockY + 16, true, ClarityTheme.withAlpha(prevCol, alpha));
		int playX = ctrlX + 16;
		int playSize = 18;
		boolean playHov = inside(mx, my, playX, dockY + 7, playSize, playSize);
		GlassRenderer.renderGlassPanelWithColor(g, playX, dockY + 7, playSize, playSize, 9.0f,
				ClarityTheme.withAlpha(playHov ? 0xFFFFFFFF : accCol, alpha), 0.1f * alpha);
		drawPlayPauseIcon(g, playX + playSize / 2, dockY + 16, state.playing(), ClarityTheme.withAlpha(0xFF0D1017, alpha));
		int nextX = playX + 22;
		int nextCol = inside(mx, my, nextX - 2, dockY + 6, 14, 20) ? 0xFFFFFFFF : 0xFFCBD5E1;
		drawSkipIcon(g, nextX + 5, dockY + 16, false, ClarityTheme.withAlpha(nextCol, alpha));

		// Right: Timestamp + Lyrics pill + ... (Dynamic Island toggle)
		MusicConfig mCfg = MusicConfig.get();
		String timeStr = formatTime(state.positionMs()) + "/" + formatTime(state.durationMs());
		int moreW = 20;
		int moreX = dockX + dockW - moreW - 6;
		boolean moreHov = inside(mx, my, moreX, dockY + 8, moreW, 16);
		GlassRenderer.renderGlassPanelWithColor(g, moreX, dockY + 8, moreW, 16, 8.0f,
				ClarityTheme.withAlpha(DynamicIslandOverlay.isExpanded() ? 0x44FFFFFF : (moreHov ? 0x33FFFFFF : 0x18FFFFFF), alpha), 0.0f);
		g.drawString(font, ClarityFont.text("..."), moreX + (moreW - font.width("...")) / 2, dockY + 12,
				DynamicIslandOverlay.isExpanded() ? 0xFFFFFFFF : 0xFFCBD5E1, false);
		// Manual volume controls (-  pct%  +) replacing removed volume keybinds
		int volPct = Math.round(mCfg.volume * 100.0f);
		int volPlusX = moreX - 15;
		int volValW = font.width("100%");
		int volMinusX = volPlusX - volValW - 14;
		boolean vmHov = inside(mx, my, volMinusX, dockY + 8, 12, 16);
		boolean vpHov = inside(mx, my, volPlusX, dockY + 8, 12, 16);
		g.drawString(font, ClarityFont.text("-"), volMinusX + 3, dockY + 12, vmHov ? 0xFFFFFFFF : 0xFF94A3B8, false);
		String volStr = volPct + "%";
		g.drawString(font, ClarityFont.text(volStr), volMinusX + 12 + (volValW - font.width(volStr)) / 2, dockY + 12, 0xFFE2E8F0, false);
		g.drawString(font, ClarityFont.text("+"), volPlusX + 3, dockY + 12, vpHov ? 0xFFFFFFFF : 0xFF94A3B8, false);
		int lyrW = 26;
		int lyrX = volMinusX - lyrW - 4;
		int shfW = 26;
		int shfX = lyrX - shfW - 4;
		int timeW = font.width(timeStr);
		int timeX = shfX - timeW - 6;
		g.drawString(font, ClarityFont.text(timeStr), timeX, dockY + 12, 0xFF94A3B8, false);
		boolean shfHov = inside(mx, my, shfX, dockY + 8, shfW, 16);
		GlassRenderer.renderGlassPanelWithColor(g, shfX, dockY + 8, shfW, 16, 8.0f,
				ClarityTheme.withAlpha(mCfg.shuffleEnabled ? ((0x44 << 24) | (accCol & 0x00FFFFFF)) : (shfHov ? 0x33FFFFFF : 0x18FFFFFF), alpha), 0.0f);
		g.drawString(font, ClarityFont.text("Shf"), shfX + (shfW - ClarityFont.width(font, "Shf")) / 2, dockY + 12,
				mCfg.shuffleEnabled ? 0xFFFFFFFF : 0xFF94A3B8, false);
		boolean lyrHov = inside(mx, my, lyrX, dockY + 8, lyrW, 16);
		GlassRenderer.renderGlassPanelWithColor(g, lyrX, dockY + 8, lyrW, 16, 8.0f,
				ClarityTheme.withAlpha(mCfg.showLyrics ? ((0x44 << 24) | (accCol & 0x00FFFFFF)) : (lyrHov ? 0x33FFFFFF : 0x18FFFFFF), alpha), 0.0f);
		g.drawString(font, ClarityFont.text("Lyr"), lyrX + (lyrW - font.width("Lyr")) / 2, dockY + 12,
				mCfg.showLyrics ? 0xFFFFFFFF : 0xFF94A3B8, false);

		// Center: Samsung One UI-style 3-layer solid wave progress scrubber (NO gradients)
		waveX = nextX + 18;
		waveY = dockY + 6;
		waveW = Math.max(40, timeX - waveX - 8);
		float prog = Math.max(0.0f, Math.min(1.0f, state.progress()));
		int waveBaseRgb = PosterColorExtractor.getDominantRgb(state.albumArtTexture());
		SamsungWaveRenderer.render(g, waveX, dockY + 21, waveW, 13, prog, waveBaseRgb, state.playing(), alpha, true);
		// Micro-toast feedback above dock (1.5s)
		if (!toastText.isEmpty() && System.currentTimeMillis() < toastUntilMs) {
			int tw = ClarityFont.width(font, toastText) + 14;
			int tx = dockX + (dockW - tw) / 2;
			int ty = dockY - 18;
			GlassRenderer.renderGlassPanelWithColor(g, tx, ty, tw, 14, 7.0f, ClarityTheme.withAlpha(0xDD0B0E14, alpha), 0.0f);
			g.drawString(font, ClarityFont.text(toastText), tx + 7, ty + 3, ClarityTheme.withAlpha(0xFFF8FAFC, alpha), false);
		}
		// Hover timestamp preview pill above wave scrubber
		if (state.durationMs() > 0L && waveW > 0 && inside(mx, my, waveX, dockY + 2, waveW, DOCK_H - 4)) {
			float hRatio = Math.max(0.0f, Math.min(1.0f, (mx - waveX) / (float) waveW));
			String hTime = formatTime((long) (state.durationMs() * hRatio));
			int tipW = ClarityFont.width(font, hTime) + 10;
			int tipX = Math.max(dockX, Math.min(dockX + dockW - tipW, mx - tipW / 2));
			int tipY = dockY - 16;
			GlassRenderer.renderGlassPanelWithColor(g, tipX, tipY, tipW, 13, 6.5f, ClarityTheme.withAlpha(0xDD0B0E14, alpha), 0.0f);
			g.drawString(font, ClarityFont.text(hTime), tipX + 5, tipY + 3, ClarityTheme.withAlpha(0xFFF8FAFC, alpha), false);
		}
	}

	public boolean mouseClicked(double mx, double my, int mainX, int mainY, int mainW, int mainH, int screenH,
								TrackState state, MusicProvider provider) {
		int dockW = Math.min(440, mainW);
		int dockX = mainX + (mainW - dockW) / 2;
		int dockY = Math.min(mainY + mainH + 10, screenH - DOCK_H - 14);
		if (dockY + DOCK_H > screenH - 10) {
			dockY = screenH - DOCK_H - 10;
		}
		if (!inside(mx, my, dockX, dockY, dockW, DOCK_H)) {
			return false;
		}
		int ctrlX = dockX + 34;
		int playX = ctrlX + 16;
		int nextX = playX + 22;
		int moreW = 20;
		int moreX = dockX + dockW - moreW - 6;
		int volPlusX = moreX - 15;
		int volValW = net.minecraft.client.Minecraft.getInstance().font.width("100%");
		int volMinusX = volPlusX - volValW - 14;
		int lyrW = 26;
		int lyrX = volMinusX - lyrW - 4;
		int shfW = 26;
		int shfX = lyrX - shfW - 4;

		if (inside(mx, my, volMinusX + 12, dockY + 6, volValW, 20)) {
			MusicConfig cfg = MusicConfig.get();
			if (cfg.volume > 0.01f) {
				preMuteVolume = cfg.volume;
				com.daffacandi.claritystream.client.music.core.MusicManager.get().setVolume(0.0f);
				showToast("Audio: Mute");
			} else {
				com.daffacandi.claritystream.client.music.core.MusicManager.get().setVolume(Math.max(0.15f, preMuteVolume));
				showToast("Audio: " + Math.round(Math.max(0.15f, preMuteVolume) * 100) + "%");
			}
			BubbleSfxEngine.get().play(BubbleSfxEngine.SoundType.CLICK);
			return true;
		}
		if (inside(mx, my, shfX, dockY + 6, shfW, 20)) {
			MusicConfig cfg = MusicConfig.get();
			cfg.shuffleEnabled = !cfg.shuffleEnabled;
			cfg.save();
			showToast(cfg.shuffleEnabled ? "Shuffle: Random Hits ON" : "Shuffle: OFF");
			BubbleSfxEngine.get().play(cfg.shuffleEnabled ? BubbleSfxEngine.SoundType.TOGGLE_ON : BubbleSfxEngine.SoundType.TOGGLE_OFF);
			return true;
		}

		if (inside(mx, my, volMinusX, dockY + 6, 12, 20)) {
			com.daffacandi.claritystream.client.music.core.MusicManager.get().adjustVolume(-0.05f);
			BubbleSfxEngine.get().play(BubbleSfxEngine.SoundType.CLICK);
			return true;
		}
		if (inside(mx, my, volPlusX, dockY + 6, 12, 20)) {
			com.daffacandi.claritystream.client.music.core.MusicManager.get().adjustVolume(0.05f);
			BubbleSfxEngine.get().play(BubbleSfxEngine.SoundType.CLICK);
			return true;
		}

		if (inside(mx, my, ctrlX - 2, dockY + 4, 14, 24)) {
			if (!ShuffleDeck.allowAction("prev", 180L)) return true;
			provider.previous();
			BubbleSfxEngine.get().play(BubbleSfxEngine.SoundType.CLICK);
			return true;
		}
		if (inside(mx, my, playX, dockY + 5, 18, 22)) {
			if (!ShuffleDeck.allowAction("play", 160L)) return true;
			provider.togglePlayPause();
			BubbleSfxEngine.get().play(BubbleSfxEngine.SoundType.CLICK);
			return true;
		}
		if (inside(mx, my, nextX - 2, dockY + 4, 14, 24)) {
			if (!ShuffleDeck.allowAction("next", 180L)) return true;
			provider.next();
			BubbleSfxEngine.get().play(BubbleSfxEngine.SoundType.CLICK);
			return true;
		}
		if (inside(mx, my, moreX, dockY + 6, moreW, 20)) {
			DynamicIslandOverlay.toggleExpanded();
			BubbleSfxEngine.get().play(BubbleSfxEngine.SoundType.CLICK);
			return true;
		}
		if (inside(mx, my, lyrX, dockY + 6, lyrW, 20)) {
			MusicConfig cfg = MusicConfig.get();
			cfg.showLyrics = !cfg.showLyrics;
			cfg.save();
			showToast(cfg.showLyrics ? "Lirik: ON" : "Lirik: OFF");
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

	private static void drawPlayPauseIcon(GuiGraphics g, int cx, int cy, boolean playing, int color) {
		int s = 10;
		ClarityFont.drawIcon(g, playing ? ClarityFont.ICON_PAUSE : ClarityFont.ICON_PLAY, cx - s / 2, cy - s / 2, s, color);
	}

	private static void drawSkipIcon(GuiGraphics g, int cx, int cy, boolean isBack, int color) {
		int s = 10;
		ClarityFont.drawIcon(g, isBack ? ClarityFont.ICON_SKIP_BACK : ClarityFont.ICON_SKIP_FORWARD, cx - s / 2, cy - s / 2, s, color);
	}

	private static String formatTime(long ms) {
		long sec = Math.max(0L, ms / 1000L);
		return (sec / 60L) + ":" + ((sec % 60L) < 10 ? "0" : "") + (sec % 60L);
	}

	private static boolean inside(double mx, double my, int x, int y, int w, int h) {
		return mx >= x && mx <= x + w && my >= y && my <= y + h;
	}
}
