package com.daffacandi.claritystream.client.music.render;

import com.daffacandi.claritystream.client.music.core.HudState;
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

		int compactW = Math.min(screenW - 24, 198);
		int compactH = 22;
		int expandedW = Math.min(screenW - 24, 344);
		int expandedH = 82;

		int curW = Math.round(compactW + (expandedW - compactW) * e);
		int curH = Math.round(compactH + (expandedH - compactH) * e);
		int x = (screenW - curW) / 2;
		int y = Math.round(5 + (e > 0 ? e * 4.0f : 0.0f));
		int r = Math.min(curH / 2, Math.round(11 + 7 * vis));

		// Solid black (#000000) permanently — never follows theme
		GlassRenderer.renderGlassPanelWithColor(g, x - 1, y - 1, curW + 2, curH + 2, r + 1, 0x22FFFFFF, 0.0f);
		GlassRenderer.renderGlassPanelWithColor(g, x, y, curW, curH, r, ISLAND_BLACK, 0.0f);

		g.enableScissor(x + 2, y + 2, x + curW - 2, y + curH - 2);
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
		String clock = LocalTime.now().format(CLOCK_FMT);
		int cy = y + (h - 8) / 2;
		g.drawString(font, ClarityFont.text(clock), x + 10, cy, TEXT_WHITE, false);
		int divX = x + 14 + ClarityFont.width(font, clock);
		g.fill(divX, y + 5, divX + 1, y + h - 5, 0x33FFFFFF);

		// Tiny cover placeholder / album art
		int artX = divX + 6;
		int artSize = 12;
		renderer.renderAlbumArt(g, track.albumArtTexture(), artX, y + (h - artSize) / 2, artSize, 3.0f, 1.0f);

		// Minimalist compact right control: crisp PNG Play/Pause icon
		int pSize = 10;
		int playX = x + w - 8 - pSize;
		int playY = y + (h - pSize) / 2;
		ClarityFont.drawIcon(g, track.playing() ? ClarityFont.ICON_PAUSE : ClarityFont.ICON_PLAY, playX, playY, pSize, TEXT_WHITE);

		int titleX = artX + artSize + 6;
		int maxTitleW = Math.max(20, playX - titleX - 6);
		String raw = track.hasTrack() ? track.title() : "Clarity Stream";
		g.drawString(font, ClarityFont.text(trimEllipsis(font, raw, maxTitleW)), titleX, cy, TEXT_WHITE, false);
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
