package com.daffacandi.claritystream.client.music.render;

import com.daffacandi.claritystream.client.music.core.HudState;
import com.daffacandi.claritystream.client.music.core.LyricsManager;
import com.daffacandi.claritystream.client.music.core.MusicConfig;
import com.daffacandi.claritystream.client.music.core.MusicManager;
import com.daffacandi.claritystream.client.music.core.ShuffleDeck;
import com.daffacandi.claritystream.client.music.core.TrackState;
import com.daffacandi.claritystream.client.render.GlassRenderer;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;

import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.List;

/**
 * Interactive Dynamic Island locked permanently to solid black (#000000).
 * Not affected by any theme preset. Supports Compact mode & spring-bounced Expanded mode.
 */
public final class DynamicIslandOverlay {
	private static final int ISLAND_BLACK = 0xFF000000;
	private static final int TEXT_WHITE = 0xFFFFFFFF;
	private static final int TEXT_MUTED = 0xFF9CA3AF;
	private static final DateTimeFormatter CLOCK_FMT = DateTimeFormatter.ofPattern("HH:mm");

	private static volatile boolean manuallyExpanded = false;
	private static volatile long autoExpandUntilMs = 0L;
	private static String lastTrackId = "";

	// Damped spring state for slide + overshoot bounce (0 = compact, 1 = expanded)
	private static float springPos = 0.0f;
	private static float springVel = 0.0f;
	private static float compactWidthAnim = 118.0f;
	private static float curTitleR = 255.0f, curTitleG = 255.0f, curTitleB = 255.0f;
	private static String lastDisplayText = "";
	private static String prevDisplayText = "";
	private static long textTransitionStartMs = 0L;
	private static final long TEXT_TRANSITION_MS = 240L;
	private static long lastNs = System.nanoTime();

	private DynamicIslandOverlay() {}

	public static void triggerTrackChangeExpand() {
		autoExpandUntilMs = System.currentTimeMillis() + 4500L;
	}

	public static void toggleExpanded() {
		manuallyExpanded = !manuallyExpanded;
	}

	public static void setExpanded(boolean expanded) {
		manuallyExpanded = expanded;
		if (!expanded) autoExpandUntilMs = 0L;
	}

	public static boolean isExpanded() {
		return manuallyExpanded || System.currentTimeMillis() < autoExpandUntilMs;
	}

	/**
	 * Handles mouse clicks on Dynamic Island when any Screen with cursor is open.
	 */
	public static boolean handleClick(double mx, double my, int screenW) {
		MusicManager manager = MusicManager.get();
		if (manager.hudState() == HudState.DISABLED) return false;
		var provider = manager.provider();
		if (provider == null) return false;

		boolean expanded = isExpanded();
		int w = Math.min(screenW - 24, expanded ? 344 : Math.round(compactWidthAnim));
		int h = expanded ? 82 : 20;
		int x = (screenW - w) / 2;
		int y = 0;
		if (mx < x || mx > x + w || my < y || my > y + h) return false;

		if (!expanded) {
			toggleExpanded();
			return true;
		}
		int pad = 10;
		int artSize = h - pad * 2;
		int midX = x + pad + artSize + 10;
		int rightColW = 108;
		int leftColW = Math.max(80, (x + w - pad) - midX - rightColW - 10);
		int icx = midX + leftColW / 2;
		int iy = (y + pad) + artSize - 13;
		if (my >= iy - 4 && my <= iy + 15) {
			if (mx >= icx - 28 && mx <= icx - 10) {
				provider.previous();
				return true;
			}
			if (mx >= icx - 9 && mx <= icx + 9) {
				provider.togglePlayPause();
				return true;
			}
			if (mx >= icx + 10 && mx <= icx + 28) {
				provider.next();
				return true;
			}
		}
		toggleExpanded();
		return true;
	}

	public static void render(GuiGraphics g, DeltaTracker deltaTracker) {
		MusicManager manager = MusicManager.get();
		if (manager.hudState() == HudState.DISABLED) return;

		Minecraft mc = Minecraft.getInstance();
		if (mc.font == null) return;

		TrackState track = manager.currentState();
		String curId = track.hasTrack() ? track.title() + "|" + track.artist() : "";
		if (!curId.isEmpty() && !curId.equals(lastTrackId)) {
			lastTrackId = curId;
			triggerTrackChangeExpand();
		}

		long nowNs = System.nanoTime();
		float dt = Math.max(0.001f, Math.min(0.05f, (nowNs - lastNs) / 1_000_000_000.0f));
		lastNs = nowNs;

		float target = isExpanded() ? 1.0f : 0.0f;
		// Damped spring with gentle overshoot bounce on expand
		float stiffness = target > 0.5f ? 210.0f : 260.0f;
		float damping = target > 0.5f ? 15.5f : 24.0f;
		float force = (target - springPos) * stiffness - springVel * damping;
		springVel += force * dt;
		springPos += springVel * dt;
		float e = Math.max(-0.08f, Math.min(1.12f, springPos));
		float vis = Math.max(0.0f, Math.min(1.0f, e));

		int screenW = g.guiWidth();
		Font font = mc.font;
		MusicGlassRenderer renderer = manager.renderer();

		// Resolve display text: synced lyric line when showLyricsInIsland is ON, else track title
		String compactText = track.hasTrack() ? track.title() : "";
		if (track.hasTrack() && MusicConfig.get().showLyricsInIsland) {
			LyricsManager.ActiveLyric activeLyric = LyricsManager.get().resolve(track);
			if (activeLyric != null && activeLyric.current() != null && !activeLyric.current().isBlank()) {
				compactText = activeLyric.current();
			}
		}
		if (!compactText.equals(lastDisplayText)) {
			prevDisplayText = lastDisplayText;
			lastDisplayText = compactText;
			textTransitionStartMs = System.currentTimeMillis();
		}

		// Fluid frame-rate independent auto-resize (96px .. 72% scaledWidth), symmetrically centered
		int minCompactW = Math.min(screenW - 24, 96);
		int maxCompactW = Math.min(screenW - 24, Math.max(96, Math.round(screenW * 0.72f)));
		int barAreaW = 5 * 2 + 4 * 2; // 18px waveform bars
		int rawNeededW = compactText.isEmpty()
				? minCompactW
				: (10 + 12 + 7 + ClarityFont.width(font, compactText) + 8 + barAreaW + 10);
		float targetCompactW = Math.max(minCompactW, Math.min(maxCompactW, rawNeededW));
		float speed = (targetCompactW > compactWidthAnim) ? 14.0f : 10.0f;
		float factor = 1.0f - (float) Math.exp(-speed * dt);
		compactWidthAnim += (targetCompactW - compactWidthAnim) * factor;

		int compactW = Math.round(compactWidthAnim);
		int compactH = 20;
		int expandedW = Math.min(screenW - 24, 344);
		int expandedH = 82;

		// Smoothly lerp title/waveform color toward active cover's dominant color
		int domRgb = PosterColorExtractor.getDominantRgb(track.albumArtTexture());
		float tr = (domRgb >>> 16) & 0xFF;
		float tg = (domRgb >>> 8) & 0xFF;
		float tb = domRgb & 0xFF;
		curTitleR += (tr - curTitleR) * Math.min(1.0f, dt * 6.0f);
		curTitleG += (tg - curTitleG) * Math.min(1.0f, dt * 6.0f);
		curTitleB += (tb - curTitleB) * Math.min(1.0f, dt * 6.0f);

		int curW = Math.round(compactW + (expandedW - compactW) * e);
		int curH = Math.round(compactH + (expandedH - compactH) * e);
		int x = (screenW - curW) / 2;
		// Flush against very top edge (y = 0) like a real MacBook Notch Dynamic Island
		int y = 0;
		int r = Math.min(curH / 2, Math.round(9 + 7 * vis));

		// Solid black (#000000) permanently — flat top corners + rounded bottom corners
		GlassRenderer.renderGlassPanelWithColor(g, x, y - r, curW, curH + r, r, ISLAND_BLACK, 0.0f);
		g.fill(x, 0, x + curW, Math.max(4, curH - r), ISLAND_BLACK);
		// Subtle top edge flare ears (minimal concave silhouette hint)
		g.fill(x - 1, 0, x, 3, 0x66000000);
		g.fill(x + curW, 0, x + curW + 1, 3, 0x66000000);

		g.enableScissor(x + 2, 0, x + curW - 2, curH - 1);
		try {
			if (vis < 0.35f) {
				renderCompact(g, font, renderer, track, x, y, curW, curH);
			} else {
				renderExpanded(g, font, renderer, track, x, y, curW, curH);
			}
		} finally {
			g.disableScissor();
		}
	}

	private static void renderCompact(GuiGraphics g, Font font, MusicGlassRenderer renderer,
									  TrackState track, int x, int y, int w, int h) {
		// Minimalist MacBook Notch: Left = tiny cover | Middle = poster-colored title | Right = 5 live bars
		int artSize = 12;
		int artX = x + 10;
		int artY = y + (h - artSize) / 2;
		renderer.renderAlbumArt(g, track.albumArtTexture(), artX, artY, artSize, 3.0f, 1.0f);

		int accentCol = 0xFF000000
				| (Math.max(0, Math.min(255, Math.round(curTitleR))) << 16)
				| (Math.max(0, Math.min(255, Math.round(curTitleG))) << 8)
				| Math.max(0, Math.min(255, Math.round(curTitleB)));

		float[] waves = MusicManager.get().waveLevels();
		int barCount = 5;
		int barW = 2;
		int gap = 2;
		int totalBarsW = barCount * barW + (barCount - 1) * gap;
		int startX = x + w - 10 - totalBarsW;
		int midY = y + h / 2;

		if (track.hasTrack()) {
			int titleX = artX + artSize + 7;
			int maxTitleW = Math.max(8, startX - titleX - 8);
			int baseY = y + (h - 8) / 2;
			long elapsed = System.currentTimeMillis() - textTransitionStartMs;
			float rawT = Math.max(0.0f, Math.min(1.0f, elapsed / (float) TEXT_TRANSITION_MS));
			// Smooth easeOutCubic curve for organic liquid morph feel
			float t = 1.0f - (float) Math.pow(1.0 - rawT, 3.0);
			int rgb = accentCol & 0x00FFFFFF;

			g.enableScissor(titleX - 2, y + 1, startX - 2, y + h - 1);
			// Outgoing line: scales down gently, glides upward, dissolves out
			if (rawT < 1.0f && !prevDisplayText.isEmpty()) {
				int prevA = Math.round((1.0f - t) * (1.0f - t) * 255.0f);
				if (prevA > 4) {
					String oldTrim = trimEllipsis(font, prevDisplayText, maxTitleW);
					float oldScale = 1.0f - 0.12f * t;
					float oldCx = titleX + ClarityFont.width(font, oldTrim) * 0.5f;
					float oldCy = baseY + 4.0f - t * 5.0f;
					g.pose().pushMatrix();
					g.pose().translate(oldCx, oldCy);
					g.pose().scale(oldScale, oldScale);
					g.pose().translate(-oldCx, -oldCy);
					g.drawString(font, ClarityFont.text(oldTrim), titleX, Math.round(oldCy - 4.0f), (prevA << 24) | rgb, false);
					g.pose().popMatrix();
				}
			}
			// Incoming line: morphs in from 0.90 -> 1.0 scale, glides up from +5px, sharpens in
			int curA = Math.round((rawT < 1.0f ? t : 1.0f) * 255.0f);
			String trimmed = trimEllipsis(font, lastDisplayText, maxTitleW);
			if (!trimmed.isEmpty() && curA > 4) {
				float curScale = rawT < 1.0f ? (0.90f + 0.10f * t) : 1.0f;
				float curCx = titleX + ClarityFont.width(font, trimmed) * 0.5f;
				float curCy = baseY + 4.0f + (1.0f - t) * 5.0f;
				g.pose().pushMatrix();
				g.pose().translate(curCx, curCy);
				g.pose().scale(curScale, curScale);
				g.pose().translate(-curCx, -curCy);
				g.drawString(font, ClarityFont.text(trimmed), titleX, Math.round(curCy - 4.0f), (curA << 24) | rgb, false);
				g.pose().popMatrix();
			}
			g.disableScissor();
		}

		long now = System.currentTimeMillis();
		for (int i = 0; i < barCount; i++) {
			float lv = track.playing()
					? Math.max(0.22f, Math.min(1.0f, (waves != null && waves.length > i ? waves[i * 2 % waves.length] : 0.4f)
					+ 0.25f * (float) Math.abs(Math.sin(now * 0.006 + i * 1.1))))
					: 0.16f;
			int bh = Math.max(2, Math.round(10.0f * lv));
			int bx = startX + i * (barW + gap);
			int by = midY - bh / 2;
			GlassRenderer.renderGlassPanelWithColor(g, bx, by, barW, bh, 1.0f, accentCol, 0.0f);
		}
	}

	private static void renderExpanded(GuiGraphics g, Font font, MusicGlassRenderer renderer,
									   TrackState track, int x, int y, int w, int h) {
		int pad = 10;
		int artSize = h - pad * 2;
		int artX = x + pad;
		int artY = y + pad;
		renderer.renderAlbumArt(g, track.albumArtTexture(), artX, artY, artSize, 10.0f, 1.0f);

		int midX = artX + artSize + 10;
		int rightColW = 108;
		int leftColW = Math.max(80, (x + w - pad) - midX - rightColW - 10);
		int rightX = midX + leftColW + 10;

		// Left: Title, Artist, Progress bar, Controls
		String title = track.hasTrack() ? track.title() : "Tidak ada lagu";
		String artist = track.hasTrack() ? track.artist() : "Buka player [N]";
		g.drawString(font, ClarityFont.text(trimEllipsis(font, title, leftColW)), midX, artY + 4, TEXT_WHITE, false);
		g.drawString(font, ClarityFont.text(trimEllipsis(font, artist, leftColW)), midX, artY + 16, TEXT_MUTED, false);

		// Progress bar
		long pos = track.positionMs();
		long dur = Math.max(1L, track.durationMs());
		float prog = Math.max(0.0f, Math.min(1.0f, pos / (float) dur));
		int barY = artY + 32;
		GlassRenderer.renderGlassPanelWithColor(g, midX, barY, leftColW, 3, 1.5f, 0x33FFFFFF, 0.0f);
		GlassRenderer.renderGlassPanelWithColor(g, midX, barY, Math.max(3, Math.round(leftColW * prog)), 3, 1.5f, TEXT_WHITE, 0.0f);
		String timeL = fmtMs(pos);
		String timeR = fmtMs(track.durationMs());
		g.drawString(font, ClarityFont.text(timeL), midX, barY + 6, TEXT_MUTED, false);
		g.drawString(font, ClarityFont.text(timeR), midX + leftColW - font.width(timeR), barY + 6, TEXT_MUTED, false);

		// Controls row: crisp anti-aliased PNG icons (skip back, play/pause, skip forward)
		int iSize = 11;
		int iy = artY + artSize - 13;
		int icx = midX + leftColW / 2;
		ClarityFont.drawIcon(g, ClarityFont.ICON_SKIP_BACK, icx - 24, iy, iSize, TEXT_WHITE);
		ClarityFont.drawIcon(g, track.playing() ? ClarityFont.ICON_PAUSE : ClarityFont.ICON_PLAY, icx - iSize / 2, iy, iSize, TEXT_WHITE);
		ClarityFont.drawIcon(g, ClarityFont.ICON_SKIP_FORWARD, icx + 13, iy, iSize, TEXT_WHITE);

		// Divider
		g.fill(rightX - 5, artY + 2, rightX - 4, artY + artSize - 2, 0x24FFFFFF);

		// Right: Up next / quick status
		MusicConfig cfg = MusicConfig.get();
		g.drawString(font, ClarityFont.text("Berikutnya"), rightX, artY + 2, TEXT_MUTED, false);
		List<MusicConfig.SavedTrack> next = cfg.playHistory;
		int ny = artY + 15;
		if (next != null && !next.isEmpty()) {
			int count = 0;
			for (int i = 0; i < next.size() && count < 2; i++) {
				MusicConfig.SavedTrack st = next.get(i);
				if (st == null || st.title == null || st.title.isBlank()) continue;
				if (st.title.equals(track.title())) continue;
				g.drawString(font, ClarityFont.text(trimEllipsis(font, (count + 1) + ". " + st.title, rightColW - 4)), rightX, ny, TEXT_WHITE, false);
				ny += 11;
				count++;
			}
		} else {
			g.drawString(font, ClarityFont.text("-"), rightX, ny, TEXT_MUTED, false);
		}
		String flags = (cfg.shuffleEnabled ? "SHF " : "") + "RPT:" + cfg.repeatMode.name() + (cfg.showLyrics ? " · LYR" : "");
		g.drawString(font, ClarityFont.text(trimEllipsis(font, flags, rightColW - 4)), rightX, artY + artSize - 12, 0xFF38BDF8, false);
	}

	private static String trimEllipsis(Font font, String text, int maxW) {
		if (text == null || maxW <= 0) return "";
		if (ClarityFont.width(font, text) <= maxW) return text;
		int ew = ClarityFont.width(font, "...");
		if (maxW <= ew) return "";
		return font.plainSubstrByWidth(text, maxW - ew).stripTrailing() + "...";
	}

	private static String fmtMs(long ms) {
		long s = Math.max(0L, ms / 1000L);
		return String.format("%d:%02d", s / 60L, s % 60L);
	}
}
