package com.daffacandi.liquidglass.client.music.render;

import com.daffacandi.liquidglass.client.config.GlassConfig;
import com.daffacandi.liquidglass.client.music.audio.HybridMusicProvider;
import com.daffacandi.liquidglass.client.music.audio.MusicProvider;
import com.daffacandi.liquidglass.client.music.audio.OnlineMusicProvider;
import com.daffacandi.liquidglass.client.music.core.HudState;
import com.daffacandi.liquidglass.client.music.core.LiveChatManager;
import com.daffacandi.liquidglass.client.music.core.MusicConfig;
import com.daffacandi.liquidglass.client.music.core.MusicManager;
import com.daffacandi.liquidglass.client.music.core.SociaBuzzManager;
import com.daffacandi.liquidglass.client.music.core.TrackState;
import com.daffacandi.liquidglass.client.render.GlassAnimator;
import com.daffacandi.liquidglass.client.render.GlassRenderer;
import com.daffacandi.liquidglass.client.screen.LiquidGlassConfigScreen;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import org.lwjgl.glfw.GLFW;

import java.util.List;

/**
 * 2-column Liquid Glass Music Hub inspired by modern Apple-style glassmorphism:
 * - Header: mini art + track title/artist + More Settings + Close
 * - Left column: Tab bar (Online / Lokal), Search toggle + song list (PP + Title + Artist),
 *   and bottom-left Wave Visualizer + Style / Volume / Lyrics pills
 * - Right column: Large rounded Album Art, Title/Artist, Seek bar with elapsed/remaining time,
 *   and Prev / Circular Play-Pause / Next controls.
 */
public final class MusicExpandedScreen extends Screen {
	private static final int MAX_PANEL_W = 412;
	private static final int PANEL_H = 248;
	private static final int ROW_H = 24;
	private static final int MAX_ROWS = 4;

	private int panelW() {
		return Math.max(300, Math.min(MAX_PANEL_W, width - 16));
	}

	private int leftW(int pw) {
		return Math.round((pw - 30) * 0.565f);
	}

	private int rightW(int pw) {
		return pw - 30 - leftW(pw);
	}

	private int panelW = MAX_PANEL_W;
	private int leftW = 216;
	private int rightW = 166;
	private float openAnim = 0.0f;
	private final float[] smoothedWaves = new float[14];
	private boolean draggingSeek = false;
	private int draggingEqIndex = -1;
	private int playlistScroll = 0;

	private enum TabMode {
		ONLINE, LOCAL, AUDIO_EQ, STYLE, LIVE_CHAT, SOCIABUZZ
	}

	private static final int[] LETTER_COLORS = {
			0x00000000, 0xFFFFFFFF, 0xFFEF4444, 0xFFF97316, 0xFFFACC15,
			0xFF4ADE80, 0xFF2DD4BF, 0xFF60A5FA, 0xFFA78BFA, 0xFFF472B6
	};

	private EditBox searchBox;
	private boolean searchVisible = false;
	private EditBox volBox;
	private boolean editingVolume = false;
	private EditBox chatBox;
	private TabMode activeTab = TabMode.ONLINE;
	private boolean searching = false;
	private String searchStatus = "";
	private long copiedUntilMs = 0L;
	private List<OnlineMusicProvider.SearchResult> onlineResults = List.of();

	public MusicExpandedScreen() {
		super(Component.literal("Clarity Music Player"));
	}

	@Override
	protected void init() {
		super.init();
		panelW = panelW();
		leftW = leftW(panelW);
		rightW = rightW(panelW);
		panelW = panelW(); leftW = leftW(panelW); rightW = rightW(panelW);
		int px = (width - panelW) / 2;
		int py = panelTop();
		searchBox = new EditBox(font, px + 16, py + 58, leftW - 44, 12, Component.literal("Search"));
		searchBox.setBordered(false);
		searchBox.setMaxLength(100);
		searchBox.setHint(Component.literal("Cari lagu di YouTube..."));
		searchBox.setVisible(searchVisible);
		addRenderableWidget(searchBox);

		int leftX = px + 12;
		int waveCardY = py + PANEL_H - 64;
		int pillY = waveCardY + 31;
		int pillW = (leftW - 20) / 3;
		volBox = new EditBox(font, leftX + 14 + pillW, pillY + 3, pillW - 8, 10, Component.literal("Volume"));
		volBox.setBordered(false);
		volBox.setTextColor(0xFF141820);
		volBox.setMaxLength(3);
		volBox.setFilter(s -> s.matches("\\d{0,3}"));
		volBox.setVisible(editingVolume);
		addRenderableWidget(volBox);

		chatBox = new EditBox(font, leftX + 6, py + 95, leftW - 12, 12, Component.literal("Stream Channel"));
		chatBox.setBordered(false);
		chatBox.setMaxLength(120);
		chatBox.setValue(MusicConfig.get().chatTarget);
		chatBox.setHint(Component.literal("Twitch channel / YT Video ID..."));
		chatBox.setVisible(activeTab == TabMode.LIVE_CHAT);
		addRenderableWidget(chatBox);

		if (onlineResults.isEmpty() && MusicManager.get().provider() instanceof HybridMusicProvider hybrid) {
			List<OnlineMusicProvider.SearchResult> preloaded = hybrid.onlineResults();
			if (!preloaded.isEmpty()) {
				onlineResults = preloaded;
			}
		}
	}

	private int panelTop() {
		return Math.max(42, (height - PANEL_H) / 2);
	}

	@Override
	public boolean isPauseScreen() {
		return false;
	}

	@Override
	public void onClose() {
		if (MusicManager.get().hudState() == HudState.EXPANDED_OVERLAY) {
			MusicManager.get().setHudState(HudState.COMPACT_HUD);
		}
		super.onClose();
	}

	@Override
	public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
		MusicManager manager = MusicManager.get();
		if (manager.hudState() == HudState.DISABLED) {
			onClose();
			return;
		}

		GlassAnimator.tickFrame();
		openAnim = GlassAnimator.step(openAnim, 1.0f, 16.0f);

		GlassConfig glassCfg = GlassConfig.get();
		MusicGlassRenderer renderer = manager.renderer();
		renderer.beginFrame(g, glassCfg);

		panelW = panelW(); leftW = leftW(panelW); rightW = rightW(panelW);
		int px = (width - panelW) / 2;
		int py = panelTop();
		renderer.renderPanel(g, px, py, panelW, PANEL_H, openAnim, 16.0f, glassCfg);

		TrackState state = manager.currentState();
		float[] rawWaves = manager.waveLevels();
		for (int i = 0; i < smoothedWaves.length; i++) {
			float raw = rawWaves[i % rawWaves.length];
			float target = state.playing() ? Math.max(0.14f, raw) : 0.14f;
			smoothedWaves[i] = GlassAnimator.step(smoothedWaves[i], target, 18.0f);
		}

		int titleColor = renderer.palette().primaryTextArgb;
		int subColor = renderer.palette().secondaryTextArgb;

		// 1. Top Header Bar
		renderer.renderAlbumArt(g, state.albumArtTexture(), px + 12, py + 9, 18, 4.0f, openAnim);
		String headerText = state.title() + " · " + state.artist();
		g.drawString(font, trimText(headerText, panelW - 148), px + 36, py + 10, titleColor, false);
		g.drawString(font, state.playing() ? "♪ • • •" : "⏸ • • •", px + 36, py + 20, subColor, false);

		int moreBtnX = px + panelW - 102;
		int closeBtnX = px + panelW - 24;
		GlassRenderer.renderGlassButton(g, font, moreBtnX, py + 10, 74, 16, Component.literal("More Settings"),
				inside(mouseX, mouseY, moreBtnX, py + 10, 74, 16), true, glassCfg, openAnim);
		GlassRenderer.renderGlassButton(g, font, closeBtnX, py + 10, 16, 16, Component.literal("x"),
				inside(mouseX, mouseY, closeBtnX, py + 10, 16, 16), true, glassCfg, openAnim);

		// 2. Tabs Row (Online / Lokal / EQ / Style / Chat / SociaBuzz)
		int tabY = py + 32;
		renderPillTab(g, px + 12, tabY, 42, 16, "Online", activeTab == TabMode.ONLINE, inside(mouseX, mouseY, px + 12, tabY, 42, 16), openAnim);
		renderPillTab(g, px + 58, tabY, 38, 16, "Lokal", activeTab == TabMode.LOCAL, inside(mouseX, mouseY, px + 58, tabY, 38, 16), openAnim);
		renderPillTab(g, px + 100, tabY, 30, 16, "EQ", activeTab == TabMode.AUDIO_EQ, inside(mouseX, mouseY, px + 100, tabY, 30, 16), openAnim);
		renderPillTab(g, px + 134, tabY, 36, 16, "Style", activeTab == TabMode.STYLE, inside(mouseX, mouseY, px + 134, tabY, 36, 16), openAnim);
		renderPillTab(g, px + 174, tabY, 38, 16, "Chat", activeTab == TabMode.LIVE_CHAT, inside(mouseX, mouseY, px + 174, tabY, 38, 16), openAnim);
		renderPillTab(g, px + 216, tabY, 56, 16, "SociaBuzz", activeTab == TabMode.SOCIABUZZ, inside(mouseX, mouseY, px + 216, tabY, 56, 16), openAnim);

		// 3. Left Column: Queue / Recommendations / EQ / Style / Live Chat / SociaBuzz
		int leftX = px + 12;
		int bodyY = py + 54;

		if (activeTab == TabMode.AUDIO_EQ) {
			super.render(g, mouseX, mouseY, partialTick);
			renderEqLeftPanel(g, renderer, leftX, bodyY, titleColor, subColor);
		} else if (activeTab == TabMode.STYLE) {
			super.render(g, mouseX, mouseY, partialTick);
			renderStyleLeftPanel(g, leftX, bodyY, mouseX, mouseY, titleColor, subColor);
		} else if (activeTab == TabMode.LIVE_CHAT) {
			renderLiveChatLeftPanel(g, leftX, bodyY, mouseX, mouseY, titleColor, subColor);
			super.render(g, mouseX, mouseY, partialTick);
		} else if (activeTab == TabMode.SOCIABUZZ) {
			super.render(g, mouseX, mouseY, partialTick);
			renderSociaBuzzLeftPanel(g, leftX, bodyY, mouseX, mouseY, titleColor, subColor);
		} else {
			// Search header or inline search bar
			if (searchVisible) {
				GlassRenderer.renderGlassPanelWithColor(g, leftX, bodyY, leftW - 22, 16, 6.0f, 0x48101622, 0.45f * openAnim);
				super.render(g, mouseX, mouseY, partialTick);
				GlassRenderer.renderGlassButton(g, font, leftX + leftW - 18, bodyY, 18, 16,
						Component.literal(searching ? ".." : "Go"),
						inside(mouseX, mouseY, leftX + leftW - 18, bodyY, 18, 16), !searching, glassCfg, openAnim);
			} else {
				super.render(g, mouseX, mouseY, partialTick);
				String sectionTitle = activeTab == TabMode.ONLINE ? "REKOMENDASI ONLINE" : "ANTREAN LOKAL";
				g.drawString(font, sectionTitle, leftX + 2, bodyY + 4, subColor, false);
				boolean hoverSearch = inside(mouseX, mouseY, leftX + leftW - 18, bodyY, 18, 16);
				GlassRenderer.renderGlassPanelWithColor(g, leftX + leftW - 18, bodyY, 18, 16, 9.0f,
						hoverSearch ? 0x55FFFFFF : 0x30FFFFFF, 0.35f * openAnim);
				g.drawString(font, "Q", leftX + leftW - 12, bodyY + 4, titleColor, false);
			}

			if (onlineResults.isEmpty() && !searching && manager.provider() instanceof HybridMusicProvider hybrid) {
				List<OnlineMusicProvider.SearchResult> preloaded = hybrid.onlineResults();
				if (!preloaded.isEmpty()) {
					onlineResults = preloaded;
				}
			}

			int listY = bodyY + 21;
			if (activeTab == TabMode.ONLINE) {
				if (onlineResults.isEmpty()) {
					String msg = searchStatus.isEmpty() ? "Memuat rekomendasi lagu..." : searchStatus;
					g.drawString(font, trimText(msg, leftW - 8), leftX + 2, listY + 14, subColor, false);
				} else {
					HybridMusicProvider hybrid = (manager.provider() instanceof HybridMusicProvider h) ? h : null;
					for (int i = 0; i < MAX_ROWS; i++) {
						int idx = playlistScroll + i;
						if (idx >= onlineResults.size()) break;
						int rowY = listY + i * ROW_H;
						OnlineMusicProvider.SearchResult r = onlineResults.get(idx);
						boolean active = state.trackId().equals("yt:" + r.id());
						boolean hovered = inside(mouseX, mouseY, leftX, rowY, leftW, ROW_H - 2);
						int bg = active ? 0x55FFFFFF : (hovered ? 0x32FFFFFF : 0x16FFFFFF);
						GlassRenderer.renderGlassPanelWithColor(g, leftX, rowY, leftW, ROW_H - 2, 6.0f, bg, 0.20f * openAnim);

						Identifier thumb = hybrid != null ? hybrid.onlineThumbnail(r.id()) : null;
						renderer.renderAlbumArt(g, thumb, leftX + 3, rowY + 2, 18, 4.0f, openAnim);
						g.drawString(font, trimText((active ? "▶ " : "") + r.title(), leftW - 28), leftX + 25, rowY + 2, titleColor, false);
						g.drawString(font, trimText(r.artist(), leftW - 28), leftX + 25, rowY + 12, subColor, false);
					}
				}
			} else {
				List<TrackState.TrackSummary> playlist = (manager.provider() instanceof HybridMusicProvider hybrid)
						? hybrid.localPlaylist()
						: state.playlist();
				int localIdx = (manager.provider() instanceof HybridMusicProvider hybrid)
						? hybrid.localTrackIndex()
						: state.trackIndex();
				if (playlist.isEmpty()) {
					g.drawString(font, "Antrean kosong", leftX + 2, listY + 14, titleColor, false);
					g.drawString(font, "Tambahkan .ogg/.wav ke clarity-music", leftX + 2, listY + 26, subColor, false);
				} else {
					for (int i = 0; i < MAX_ROWS; i++) {
						int idx = playlistScroll + i;
						if (idx >= playlist.size()) break;
						int rowY = listY + i * ROW_H;
						TrackState.TrackSummary item = playlist.get(idx);
						boolean active = idx == localIdx && !state.trackId().startsWith("yt:");
						boolean hovered = inside(mouseX, mouseY, leftX, rowY, leftW, ROW_H - 2);
						int bg = active ? 0x55FFFFFF : (hovered ? 0x32FFFFFF : 0x16FFFFFF);
						GlassRenderer.renderGlassPanelWithColor(g, leftX, rowY, leftW, ROW_H - 2, 6.0f, bg, 0.20f * openAnim);

						renderer.renderAlbumArt(g, active ? state.albumArtTexture() : null, leftX + 3, rowY + 2, 18, 4.0f, openAnim);
						g.drawString(font, trimText((active ? "▶ " : "") + item.title(), leftW - 28), leftX + 25, rowY + 2, titleColor, false);
						g.drawString(font, trimText(item.artist(), leftW - 28), leftX + 25, rowY + 12, subColor, false);
					}
				}
			}
		}

		// Bottom-Left Wave + Quick Pill Controls Card
		int waveCardY = py + PANEL_H - 64;
		GlassRenderer.renderGlassPanelWithColor(g, leftX, waveCardY, leftW, 52, 12.0f, withAlpha(0x26FFFFFF, openAnim), 0.35f * openAnim);
		renderBubbleWave(g, leftX + 12, waveCardY + 8, leftW - 24, 18, smoothedWaves, openAnim);

		MusicConfig mCfg = MusicConfig.get();
		int pillY = waveCardY + 31;
		int pillW = (leftW - 20) / 3;
		String styleText = mCfg.hudStyle == MusicConfig.HudStyle.MINIMAL_CARD ? "Minimal" : "Vinyl";
		String volText = "Vol " + Math.round(mCfg.volume * 100) + "%";
		String lyrText = mCfg.showLyrics ? "Lyrics:ON" : "Lyrics:OFF";

		renderWhitePill(g, leftX + 6, pillY, pillW, 14, styleText, inside(mouseX, mouseY, leftX + 6, pillY, pillW, 14), openAnim);
		if (editingVolume) {
			GlassRenderer.renderGlassPanelWithColor(g, leftX + 10 + pillW, pillY, pillW, 14, 7.0f, 0xFFFFFFFF, 0.55f * openAnim);
			volBox.render(g, mouseX, mouseY, partialTick);
		} else {
			renderWhitePill(g, leftX + 10 + pillW, pillY, pillW, 14, volText, inside(mouseX, mouseY, leftX + 10 + pillW, pillY, pillW, 14), openAnim);
		}
		renderWhitePill(g, leftX + 14 + pillW * 2, pillY, pillW, 14, lyrText, inside(mouseX, mouseY, leftX + 14 + pillW * 2, pillY, pillW, 14), openAnim);

		// 4. Right Column: Audio Effects (if Audio EQ tab) OR Large Cover Art + Transport
		int rightX = px + panelW - rightW - 12;
		int rightH = PANEL_H - 66;
		GlassRenderer.renderGlassPanelWithColor(g, rightX, bodyY, rightW, rightH, 12.0f, withAlpha(0x20FFFFFF, openAnim), 0.35f * openAnim);

		if (activeTab == TabMode.AUDIO_EQ) {
			renderEqRightPanel(g, renderer, rightX, bodyY, rightH, mouseX, mouseY, titleColor, subColor);
			return;
		}
		if (activeTab == TabMode.STYLE) {
			renderStyleRightPanel(g, rightX, bodyY, mouseX, mouseY, titleColor, subColor);
			return;
		}
		if (activeTab == TabMode.LIVE_CHAT) {
			renderLiveChatRightPanel(g, rightX, bodyY, titleColor, subColor);
			return;
		}
		if (activeTab == TabMode.SOCIABUZZ) {
			renderSociaBuzzRightPanel(g, rightX, bodyY, titleColor, subColor);
			return;
		}

		int coverSize = 104;
		int coverX = rightX + (rightW - coverSize) / 2;
		int coverY = bodyY + 8;
		renderer.renderAlbumArt(g, state.albumArtTexture(), coverX, coverY, coverSize, 10.0f, openAnim);

		int metaY = coverY + coverSize + 7;
		g.drawString(font, trimText(state.title(), rightW - 36), rightX + 10, metaY, titleColor, false);
		g.drawString(font, trimText(state.artist(), rightW - 18), rightX + 10, metaY + 10, subColor, false);
		// Mini 4-bar equalizer icon on the right of title
		for (int b = 0; b < 4; b++) {
			int bh = Math.max(2, Math.round(8 * smoothedWaves[b]));
			GlassRenderer.renderGlassPanelWithColor(g, rightX + rightW - 22 + b * 3, metaY + 8 - bh, 2, bh, 1.0f,
					withAlpha(titleColor, openAnim), 0.0f);
		}

		// Seek Bar + Elapsed / Remaining Time
		int seekX = rightX + 10;
		int seekY = metaY + 23;
		int seekW = rightW - 20;
		renderer.renderProgressBar(g, seekX, seekY, seekW, 3, state.progress(), openAnim);

		String elapsed = formatTime(state.positionMs());
		String remaining = state.durationMs() > 0L
				? "-" + formatTime(Math.max(0L, state.durationMs() - state.positionMs()))
				: "0:00";
		g.drawString(font, elapsed, seekX, seekY + 5, subColor, false);
		g.drawString(font, remaining, seekX + seekW - font.width(remaining), seekY + 5, subColor, false);

		// Transport Controls: |<  (Play/Pause)  >|
		int ctrlY = bodyY + rightH - 24;
		int centerX = rightX + rightW / 2;

		int playSize = 20;
		int playX = centerX - playSize / 2;
		boolean playHover = inside(mouseX, mouseY, playX, ctrlY, playSize, playSize);
		GlassRenderer.renderGlassPanelWithColor(g, playX, ctrlY, playSize, playSize, playSize * 0.5f,
				playHover ? 0xFFFFFFFF : 0xEAFFFFFF, 0.5f * openAnim);
		String playGlyph = state.playing() ? "||" : "▶";
		g.drawString(font, playGlyph, playX + (playSize - font.width(playGlyph)) / 2, ctrlY + 6, 0xFF141820, false);

		int prevX = playX - 24;
		int nextX = playX + playSize + 8;
		g.drawString(font, "|<", prevX, ctrlY + 6, inside(mouseX, mouseY, prevX - 4, ctrlY, 20, 20) ? 0xFFFFFFFF : titleColor, false);
		g.drawString(font, ">|", nextX, ctrlY + 6, inside(mouseX, mouseY, nextX - 4, ctrlY, 20, 20) ? 0xFFFFFFFF : titleColor, false);
	}

	private void renderEqLeftPanel(GuiGraphics g, MusicGlassRenderer renderer, int x, int y, int titleCol, int subCol) {
		MusicConfig cfg = MusicConfig.get();
		g.drawString(font, "EQUALIZER FREKUENSI & PREAMP", x + 2, y + 1, subCol, false);
		drawLabeledSlider(g, renderer, x, y + 14, leftW, "Bass (30-250Hz)", formatDb(cfg.eqBassDb), (cfg.eqBassDb + 12.0f) / 24.0f, titleCol, subCol);
		drawLabeledSlider(g, renderer, x, y + 36, leftW, "Mid (500-2kHz)", formatDb(cfg.eqMidDb), (cfg.eqMidDb + 12.0f) / 24.0f, titleCol, subCol);
		drawLabeledSlider(g, renderer, x, y + 58, leftW, "Treble (4kHz+)", formatDb(cfg.eqTrebleDb), (cfg.eqTrebleDb + 12.0f) / 24.0f, titleCol, subCol);
		drawLabeledSlider(g, renderer, x, y + 80, leftW, "Gain / Preamp", formatDb(cfg.preampDb), (cfg.preampDb + 12.0f) / 24.0f, titleCol, subCol);
		drawLabeledSlider(g, renderer, x, y + 102, leftW, "Balance (L/R)", formatBalance(cfg.balance), (cfg.balance + 1.0f) / 2.0f, titleCol, subCol);
	}

	private void renderEqRightPanel(GuiGraphics g, MusicGlassRenderer renderer, int x, int y, int h,
									int mx, int my, int titleCol, int subCol) {
		MusicConfig cfg = MusicConfig.get();
		int innerW = rightW - 20;
		int ix = x + 10;
		g.drawString(font, "EFEK & TAMBAHAN", ix, y + 10, subCol, false);
		drawLabeledSlider(g, renderer, ix, y + 28, innerW, "Virtualizer 3D", Math.round(cfg.virtualizer * 100) + "%", cfg.virtualizer, titleCol, subCol);
		drawLabeledSlider(g, renderer, ix, y + 56, innerW, "Reverb / Echo", Math.round(cfg.reverb * 100) + "%", cfg.reverb, titleCol, subCol);

		String vocalLabel = cfg.vocalBoost ? "Vocal Booster: ON" : "Vocal Booster: OFF";
		renderWhitePill(g, ix, y + 92, innerW, 18, vocalLabel, inside(mx, my, ix, y + 92, innerW, 18), openAnim);

		renderWhitePill(g, ix, y + h - 28, innerW, 18, "Reset Audio EQ", inside(mx, my, ix, y + h - 28, innerW, 18), openAnim);
	}

	private void renderStyleLeftPanel(GuiGraphics g, int x, int y, int mx, int my, int titleCol, int subCol) {
		MusicConfig cfg = MusicConfig.get();
		g.drawString(font, "LYRIC STYLE & FONT", x + 2, y + 1, subCol, false);

		// Font selector
		g.drawString(font, "Font", x + 2, y + 18, titleCol, false);
		renderPillTab(g, x + 64, y + 15, 68, 15, "Default", "Default".equals(cfg.lyricFont),
				inside(mx, my, x + 64, y + 15, 68, 15), openAnim);
		renderPillTab(g, x + 136, y + 15, 68, 15, "Uniform", "Uniform".equals(cfg.lyricFont),
				inside(mx, my, x + 136, y + 15, 68, 15), openAnim);

		// Shadow selector
		g.drawString(font, "Shadow", x + 2, y + 46, titleCol, false);
		renderPillTab(g, x + 64, y + 43, 44, 15, "Off", cfg.lyricShadow == MusicConfig.ShadowMode.OFF,
				inside(mx, my, x + 64, y + 43, 44, 15), openAnim);
		renderPillTab(g, x + 112, y + 43, 44, 15, "Soft", cfg.lyricShadow == MusicConfig.ShadowMode.SOFT,
				inside(mx, my, x + 112, y + 43, 44, 15), openAnim);
		renderPillTab(g, x + 160, y + 43, 48, 15, "Strong", cfg.lyricShadow == MusicConfig.ShadowMode.STRONG,
				inside(mx, my, x + 160, y + 43, 48, 15), openAnim);

		// All caps toggle
		g.drawString(font, "All caps", x + 2, y + 74, titleCol, false);
		renderPillTab(g, x + 144, y + 71, 64, 15, cfg.lyricAllCaps ? "ON" : "OFF", cfg.lyricAllCaps,
				inside(mx, my, x + 144, y + 71, 64, 15), openAnim);
	}

	private void renderStyleRightPanel(GuiGraphics g, int x, int y, int mx, int my, int titleCol, int subCol) {
		MusicConfig cfg = MusicConfig.get();
		int ix = x + 10;
		int innerW = rightW - 20;
		g.drawString(font, "LOOK", ix, y + 10, subCol, false);
		g.drawString(font, "Letter color", ix, y + 26, titleCol, false);

		// 2 rows of 5 circular color dots
		for (int i = 0; i < LETTER_COLORS.length; i++) {
			int col = i % 5;
			int row = i / 5;
			int dx = ix + col * 24;
			int dy = y + 42 + row * 22;
			int color = LETTER_COLORS[i];
			boolean isRgb = (color == 0);
			boolean selected = isRgb ? (cfg.lyricColor == 0) : ((cfg.lyricColor & 0x00FFFFFF) == (color & 0x00FFFFFF) && cfg.lyricColor != 0);
			boolean hover = inside(mx, my, dx, dy, 16, 16);
			if (selected || hover) {
				GlassRenderer.renderGlassPanelWithColor(g, dx - 2, dy - 2, 20, 20, 10.0f,
						selected ? 0xFFFFFFFF : 0x88FFFFFF, 0.0f);
			}
			int drawCol = isRgb
					? (0xFF000000 | (java.awt.Color.HSBtoRGB((System.currentTimeMillis() % 3000L) / 3000.0f, 0.85f, 1.0f) & 0x00FFFFFF))
					: color;
			GlassRenderer.renderGlassPanelWithColor(g, dx, dy, 16, 16, 8.0f, withAlpha(drawCol, openAnim), 0.35f * openAnim);
			if (isRgb) {
				g.drawString(font, "R", dx + 5, dy + 4, 0xFF141820, false);
			}
		}

		// Glow with the beat toggle
		g.drawString(font, "Glow with the beat", ix, y + 98, titleCol, false);
		renderPillTab(g, ix, y + 112, innerW, 18, cfg.lyricGlowBeat ? "Glow Beat: ON" : "Glow Beat: OFF",
				cfg.lyricGlowBeat, inside(mx, my, ix, y + 112, innerW, 18), openAnim);
	}

	private void renderLiveChatLeftPanel(GuiGraphics g, int x, int y, int mx, int my, int titleCol, int subCol) {
		MusicConfig cfg = MusicConfig.get();
		LiveChatManager chat = LiveChatManager.get();
		g.drawString(font, "STREAM LIVE CHAT & PERF", x + 2, y + 1, subCol, false);

		int thirdW = (leftW - 8) / 3;
		renderPillTab(g, x, y + 14, thirdW, 16, "Twitch", cfg.chatPlatform == MusicConfig.ChatPlatform.TWITCH,
				inside(mx, my, x, y + 14, thirdW, 16), openAnim);
		renderPillTab(g, x + thirdW + 4, y + 14, thirdW, 16, "YouTube", cfg.chatPlatform == MusicConfig.ChatPlatform.YOUTUBE,
				inside(mx, my, x + thirdW + 4, y + 14, thirdW, 16), openAnim);
		renderPillTab(g, x + (thirdW + 4) * 2, y + 14, thirdW, 16, "TikTok", cfg.chatPlatform == MusicConfig.ChatPlatform.TIKTOK,
				inside(mx, my, x + (thirdW + 4) * 2, y + 14, thirdW, 16), openAnim);

		GlassRenderer.renderGlassPanelWithColor(g, x, y + 36, leftW, 18, 6.0f, withAlpha(0x48101622, openAnim), 0.40f * openAnim);

		String connLabel = chat.isConnected() ? "Disconnect" : "Connect";
		renderWhitePill(g, x, y + 60, leftW, 17, connLabel, inside(mx, my, x, y + 60, leftW, 17), openAnim);

		int halfW = (leftW - 6) / 2;
		String hudLabel = cfg.chatEnabled ? "Chat HUD: ON" : "Chat HUD: OFF";
		String perfLabel = cfg.performanceMode ? "Perf: Ultra" : "Perf: Glass";
		renderPillTab(g, x, y + 84, halfW, 17, hudLabel, cfg.chatEnabled, inside(mx, my, x, y + 84, halfW, 17), openAnim);
		renderPillTab(g, x + halfW + 6, y + 84, halfW, 17, perfLabel, cfg.performanceMode,
				inside(mx, my, x + halfW + 6, y + 84, halfW, 17), openAnim);

		g.drawString(font, trimText("Status: " + chat.status(), leftW - 4), x + 2, y + 108, subCol, false);
	}

	private void renderLiveChatRightPanel(GuiGraphics g, int x, int y, int titleCol, int subCol) {
		int ix = x + 10;
		int innerW = rightW - 20;
		g.drawString(font, "LIVE CHAT PREVIEW", ix, y + 10, subCol, false);
		List<LiveChatManager.ChatEntry> msgs = LiveChatManager.get().messages();
		if (msgs.isEmpty()) {
			g.drawString(font, "Belum ada pesan.", ix, y + 30, titleCol, false);
			g.drawString(font, "Isi channel Twitch", ix, y + 44, subCol, false);
			g.drawString(font, "atau YT Video ID,", ix, y + 56, subCol, false);
			g.drawString(font, "lalu klik Connect.", ix, y + 68, subCol, false);
			return;
		}
		int count = Math.min(8, msgs.size());
		int start = msgs.size() - count;
		for (int i = 0; i < count; i++) {
			LiveChatManager.ChatEntry e = msgs.get(start + i);
			String line = e.author() + ": " + e.message();
			g.drawString(font, trimText(line, innerW), ix, y + 26 + i * 16, titleCol, false);
		}
	}

	private void renderSociaBuzzLeftPanel(GuiGraphics g, int x, int y, int mx, int my, int titleCol, int subCol) {
		SociaBuzzManager sb = SociaBuzzManager.get();
		g.drawString(font, "SOCIABUZZ WEBHOOK", x + 2, y + 1, subCol, false);
		g.drawString(font, trimText(sb.webhookUrl(), leftW - 4), x + 2, y + 16, titleCol, false);
		g.drawString(font, "Status: " + sb.status(), x + 2, y + 28, subCol, false);

		int halfW = (leftW - 6) / 2;
		String srvLabel = sb.isListening() ? "Stop Webhook" : "Start Webhook";
		renderWhitePill(g, x, y + 46, halfW, 18, srvLabel, inside(mx, my, x, y + 46, halfW, 18), openAnim);
		String copyLabel = System.currentTimeMillis() < copiedUntilMs ? "Copied!" : "Copy URL";
		renderWhitePill(g, x + halfW + 6, y + 46, halfW, 18, copyLabel, inside(mx, my, x + halfW + 6, y + 46, halfW, 18), openAnim);

		renderPillTab(g, x, y + 70, halfW, 17, "Test Alert", false, inside(mx, my, x, y + 70, halfW, 17), openAnim);
		renderPillTab(g, x + halfW + 6, y + 70, halfW, 17, sb.isHudEnabled() ? "Alert: ON" : "Alert: OFF",
				sb.isHudEnabled(), inside(mx, my, x + halfW + 6, y + 70, halfW, 17), openAnim);

		renderPillTab(g, x, y + 92, halfW, 17, sb.isMediaShareEnabled() ? "MediaShare:ON" : "MediaShare:OFF",
				sb.isMediaShareEnabled(), inside(mx, my, x, y + 92, halfW, 17), openAnim);
		renderPillTab(g, x + halfW + 6, y + 92, halfW, 17, sb.isMediaPlaying() ? "Skip Media" : "Media Idle",
				sb.isMediaPlaying(), inside(mx, my, x + halfW + 6, y + 92, halfW, 17), openAnim);

		renderWhitePill(g, x, y + 113, leftW, 16, "Test MediaShare", inside(mx, my, x, y + 113, leftW, 16), openAnim);
	}

	private void renderSociaBuzzRightPanel(GuiGraphics g, int x, int y, int titleCol, int subCol) {
		int ix = x + 10;
		int innerW = rightW - 20;
		g.drawString(font, "RIWAYAT DONASI", ix, y + 10, subCol, false);
		List<SociaBuzzManager.DonationAlert> list = SociaBuzzManager.get().history();
		if (list.isEmpty()) {
			g.drawString(font, "Belum ada donasi.", ix, y + 30, titleCol, false);
			g.drawString(font, "Klik 'Test Alert'", ix, y + 44, subCol, false);
			g.drawString(font, "untuk cek tampilan.", ix, y + 56, subCol, false);
			return;
		}
		int count = Math.min(8, list.size());
		int start = list.size() - count;
		for (int i = 0; i < count; i++) {
			SociaBuzzManager.DonationAlert d = list.get(start + i);
			String line = d.supporter() + " (" + d.amountText() + ")";
			g.drawString(font, trimText(line, innerW), ix, y + 26 + i * 16, titleCol, false);
		}
	}

	private void drawLabeledSlider(GuiGraphics g, MusicGlassRenderer renderer, int x, int y, int w,
								   String label, String valueText, float norm, int titleCol, int subCol) {
		g.drawString(font, label, x + 2, y, titleCol, false);
		g.drawString(font, valueText, x + w - font.width(valueText) - 2, y, subCol, false);
		renderer.renderProgressBar(g, x + 2, y + 11, w - 4, 4, norm, openAnim);
	}

	private static String formatDb(float db) {
		return (db >= 0.05f ? "+" : "") + String.format("%.1f dB", db);
	}

	private static String formatBalance(float bal) {
		int pct = Math.round(bal * 100);
		if (Math.abs(pct) < 3) return "Center";
		return pct < 0 ? "L " + (-pct) + "%" : "R " + pct + "%";
	}

	private void renderPillTab(GuiGraphics g, int x, int y, int w, int h, String label, boolean active, boolean hover, float alpha) {
		int bg = withAlpha(active ? 0xEEFFFFFF : (hover ? 0x44FFFFFF : 0x20FFFFFF), alpha);
		int textCol = withAlpha(active ? 0xFF141820 : 0xFFF8FAFC, alpha);
		GlassRenderer.renderGlassPanelWithColor(g, x, y, w, h, h * 0.5f, bg, 0.3f * alpha);
		g.drawString(font, label, x + (w - font.width(label)) / 2, y + 4, textCol, false);
	}

	private void renderWhitePill(GuiGraphics g, int x, int y, int w, int h, String label, boolean hover, float alpha) {
		int bg = withAlpha(hover ? 0xFFFFFFFF : 0xDCFFFFFF, alpha);
		GlassRenderer.renderGlassPanelWithColor(g, x, y, w, h, h * 0.5f, bg, 0.35f * alpha);
		String trimmed = trimText(label, w - 6);
		g.drawString(font, trimmed, x + (w - font.width(trimmed)) / 2, y + 3, withAlpha(0xFF141820, alpha), false);
	}

	private static void renderBubbleWave(GuiGraphics g, int x, int y, int w, int h, float[] levels, float alpha) {
		int count = levels.length;
		int gap = 4;
		int dotW = Math.max(4, (w - gap * (count - 1)) / count);
		int col = withAlpha(0xF0FFFFFF, alpha);
		for (int i = 0; i < count; i++) {
			float lv = Math.max(0.14f, Math.min(1.0f, levels[i]));
			int dotH = Math.max(dotW, Math.round(h * lv));
			int bx = x + i * (dotW + gap);
			int by = y + (h - dotH) / 2;
			GlassRenderer.renderGlassPanelWithColor(g, bx, by, dotW, dotH, dotW * 0.5f, col, 0.15f * alpha);
		}
	}

	private void triggerSearch() {
		String q = searchBox.getValue().trim();
		if (q.isEmpty() || searching) {
			return;
		}
		MusicProvider provider = MusicManager.get().provider();
		if (!(provider instanceof HybridMusicProvider hybrid)) {
			return;
		}
		searching = true;
		activeTab = TabMode.ONLINE;
		playlistScroll = 0;
		searchStatus = "Mencari di YouTube...";
		hybrid.searchOnline(q, res -> {
			if (minecraft != null) {
				minecraft.execute(() -> {
					searching = false;
					onlineResults = res;
					searchStatus = res.isEmpty() ? "Lagu tidak ditemukan" : "";
				});
			}
		}, err -> {
			if (minecraft != null) {
				minecraft.execute(() -> {
					searching = false;
					searchStatus = "Error: " + err;
				});
			}
		});
	}

	private void commitVolumeEdit() {
		if (!editingVolume) {
			return;
		}
		editingVolume = false;
		volBox.setVisible(false);
		volBox.setFocused(false);
		String raw = volBox.getValue().trim();
		if (!raw.isEmpty()) {
			try {
				int pct = Math.max(0, Math.min(100, Integer.parseInt(raw)));
				MusicManager.get().setVolume(pct / 100.0f);
			} catch (NumberFormatException ignored) {
			}
		}
	}

	@Override
	public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
		if ((searchVisible || editingVolume || activeTab == TabMode.LIVE_CHAT) && super.mouseClicked(event, doubleClick)) {
			return true;
		}
		if (editingVolume) {
			commitVolumeEdit();
		}
		if (searchBox != null) {
			searchBox.setFocused(false);
		}
		if (chatBox != null) {
			chatBox.setFocused(false);
		}
		if (event.button() != 0) {
			return false;
		}
		double mx = event.x();
		double my = event.y();
		panelW = panelW(); leftW = leftW(panelW); rightW = rightW(panelW);
		int px = (width - panelW) / 2;
		int py = panelTop();

		MusicManager manager = MusicManager.get();
		MusicProvider provider = manager.provider();

		// Header buttons
		if (inside(mx, my, px + panelW - 102, py + 10, 74, 16) && minecraft != null) {
			minecraft.setScreen(new LiquidGlassConfigScreen(this));
			return true;
		}
		if (inside(mx, my, px + panelW - 24, py + 10, 16, 16)) {
			onClose();
			return true;
		}

		// Tabs
		int tabY = py + 32;
		if (inside(mx, my, px + 12, tabY, 42, 16)) {
			activeTab = TabMode.ONLINE;
			if (chatBox != null) chatBox.setVisible(false);
			playlistScroll = 0;
			return true;
		}
		if (inside(mx, my, px + 58, tabY, 38, 16)) {
			activeTab = TabMode.LOCAL;
			searchVisible = false;
			if (searchBox != null) searchBox.setVisible(false);
			if (chatBox != null) chatBox.setVisible(false);
			playlistScroll = 0;
			return true;
		}
		if (inside(mx, my, px + 100, tabY, 30, 16)) {
			activeTab = TabMode.AUDIO_EQ;
			searchVisible = false;
			if (searchBox != null) searchBox.setVisible(false);
			if (chatBox != null) chatBox.setVisible(false);
			return true;
		}
		if (inside(mx, my, px + 134, tabY, 36, 16)) {
			activeTab = TabMode.STYLE;
			searchVisible = false;
			if (searchBox != null) searchBox.setVisible(false);
			if (chatBox != null) chatBox.setVisible(false);
			return true;
		}
		if (inside(mx, my, px + 174, tabY, 38, 16)) {
			activeTab = TabMode.LIVE_CHAT;
			searchVisible = false;
			if (searchBox != null) searchBox.setVisible(false);
			if (chatBox != null) chatBox.setVisible(true);
			return true;
		}
		if (inside(mx, my, px + 216, tabY, 56, 16)) {
			activeTab = TabMode.SOCIABUZZ;
			searchVisible = false;
			if (searchBox != null) searchBox.setVisible(false);
			if (chatBox != null) chatBox.setVisible(false);
			return true;
		}

		int leftX = px + 12;
		int bodyY = py + 54;

		if (activeTab == TabMode.SOCIABUZZ) {
			SociaBuzzManager sb = SociaBuzzManager.get();
			int halfW = (leftW - 6) / 2;
			if (inside(mx, my, leftX, bodyY + 46, halfW, 18)) {
				if (sb.isListening()) {
					sb.stopServer();
				} else {
					sb.startServer();
				}
				return true;
			}
			if (inside(mx, my, leftX + halfW + 6, bodyY + 46, halfW, 18)) {
				if (minecraft != null) {
					minecraft.keyboardHandler.setClipboard(sb.webhookUrl());
					copiedUntilMs = System.currentTimeMillis() + 2000L;
				}
				return true;
			}
			if (inside(mx, my, leftX, bodyY + 70, halfW, 17)) {
				sb.triggerTestAlert();
				return true;
			}
			if (inside(mx, my, leftX + halfW + 6, bodyY + 70, halfW, 17)) {
				sb.toggleHud();
				return true;
			}
			if (inside(mx, my, leftX, bodyY + 92, halfW, 17)) {
				sb.toggleMediaShare();
				return true;
			}
			if (inside(mx, my, leftX + halfW + 6, bodyY + 92, halfW, 17)) {
				sb.skipMediaShare();
				return true;
			}
			if (inside(mx, my, leftX, bodyY + 113, leftW, 16)) {
				sb.triggerTestMediaShare();
				return true;
			}
		} else if (activeTab == TabMode.LIVE_CHAT) {
			MusicConfig cfg = MusicConfig.get();
			int thirdW = (leftW - 8) / 3;
			int halfW = (leftW - 6) / 2;
			if (inside(mx, my, leftX, bodyY + 14, thirdW, 16)) {
				cfg.chatPlatform = MusicConfig.ChatPlatform.TWITCH;
				cfg.save();
				return true;
			}
			if (inside(mx, my, leftX + thirdW + 4, bodyY + 14, thirdW, 16)) {
				cfg.chatPlatform = MusicConfig.ChatPlatform.YOUTUBE;
				cfg.save();
				return true;
			}
			if (inside(mx, my, leftX + (thirdW + 4) * 2, bodyY + 14, thirdW, 16)) {
				cfg.chatPlatform = MusicConfig.ChatPlatform.TIKTOK;
				if (chatBox != null && chatBox.getValue().isBlank()) {
					chatBox.setValue("ws://localhost:21213/");
				}
				cfg.save();
				return true;
			}
			if (inside(mx, my, leftX, bodyY + 60, leftW, 17)) {
				LiveChatManager chat = LiveChatManager.get();
				if (chat.isConnected()) {
					chat.disconnect();
				} else {
					chat.connect(cfg.chatPlatform, chatBox != null ? chatBox.getValue() : cfg.chatTarget);
				}
				return true;
			}
			if (inside(mx, my, leftX, bodyY + 84, halfW, 17)) {
				cfg.chatEnabled = !cfg.chatEnabled;
				cfg.save();
				return true;
			}
			if (inside(mx, my, leftX + halfW + 6, bodyY + 84, halfW, 17)) {
				cfg.performanceMode = !cfg.performanceMode;
				cfg.save();
				return true;
			}
		} else if (activeTab == TabMode.STYLE) {
			MusicConfig cfg = MusicConfig.get();
			if (inside(mx, my, leftX + 64, bodyY + 15, 68, 15)) {
				cfg.lyricFont = "Default";
				cfg.save();
				return true;
			}
			if (inside(mx, my, leftX + 136, bodyY + 15, 68, 15)) {
				cfg.lyricFont = "Uniform";
				cfg.save();
				return true;
			}
			if (inside(mx, my, leftX + 64, bodyY + 43, 44, 15)) {
				cfg.lyricShadow = MusicConfig.ShadowMode.OFF;
				cfg.save();
				return true;
			}
			if (inside(mx, my, leftX + 112, bodyY + 43, 44, 15)) {
				cfg.lyricShadow = MusicConfig.ShadowMode.SOFT;
				cfg.save();
				return true;
			}
			if (inside(mx, my, leftX + 160, bodyY + 43, 48, 15)) {
				cfg.lyricShadow = MusicConfig.ShadowMode.STRONG;
				cfg.save();
				return true;
			}
			if (inside(mx, my, leftX + 144, bodyY + 71, 64, 15)) {
				cfg.lyricAllCaps = !cfg.lyricAllCaps;
				cfg.save();
				return true;
			}

			int rightX = px + panelW - rightW - 12;
			int ix = rightX + 10;
			int innerW = rightW - 20;
			for (int i = 0; i < LETTER_COLORS.length; i++) {
				int col = i % 5;
				int row = i / 5;
				int dx = ix + col * 24;
				int dy = bodyY + 42 + row * 22;
				if (inside(mx, my, dx - 2, dy - 2, 20, 20)) {
					cfg.lyricColor = LETTER_COLORS[i];
					cfg.save();
					return true;
				}
			}
			if (inside(mx, my, ix, bodyY + 112, innerW, 18)) {
				cfg.lyricGlowBeat = !cfg.lyricGlowBeat;
				cfg.save();
				return true;
			}
		} else if (activeTab == TabMode.AUDIO_EQ) {
			for (int i = 0; i < 5; i++) {
				int sy = bodyY + 14 + i * 22;
				if (inside(mx, my, leftX, sy + 8, leftW, 11)) {
					draggingEqIndex = i;
					applyEqDrag(i, mx, leftX + 2, leftW - 4);
					return true;
				}
			}
			int rightX = px + panelW - rightW - 12;
			int rightH = PANEL_H - 66;
			int ix = rightX + 10;
			int innerW = rightW - 20;
			if (inside(mx, my, ix, bodyY + 36, innerW, 11)) {
				draggingEqIndex = 5;
				applyEqDrag(5, mx, ix + 2, innerW - 4);
				return true;
			}
			if (inside(mx, my, ix, bodyY + 64, innerW, 11)) {
				draggingEqIndex = 6;
				applyEqDrag(6, mx, ix + 2, innerW - 4);
				return true;
			}
			if (inside(mx, my, ix, bodyY + 92, innerW, 18)) {
				MusicConfig cfg = MusicConfig.get();
				cfg.vocalBoost = !cfg.vocalBoost;
				cfg.save();
				return true;
			}
			if (inside(mx, my, ix, bodyY + rightH - 28, innerW, 18)) {
				MusicConfig cfg = MusicConfig.get();
				cfg.eqBassDb = 0.0f;
				cfg.eqMidDb = 0.0f;
				cfg.eqTrebleDb = 0.0f;
				cfg.preampDb = 0.0f;
				cfg.balance = 0.0f;
				cfg.virtualizer = 0.0f;
				cfg.reverb = 0.0f;
				cfg.vocalBoost = false;
				cfg.save();
				return true;
			}
		} else {
			// Search icon / Go button
			if (inside(mx, my, leftX + leftW - 18, bodyY, 18, 16)) {
				if (!searchVisible) {
					searchVisible = true;
					searchBox.setVisible(true);
					searchBox.setFocused(true);
				} else {
					triggerSearch();
				}
				return true;
			}

			// Song rows
			int listY = bodyY + 21;
			for (int i = 0; i < MAX_ROWS; i++) {
				int idx = playlistScroll + i;
				int rowY = listY + i * ROW_H;
				if (!inside(mx, my, leftX, rowY, leftW, ROW_H - 2)) {
					continue;
				}
				if (activeTab == TabMode.ONLINE && idx < onlineResults.size() && provider instanceof HybridMusicProvider hybrid) {
					hybrid.playOnlineResult(idx);
					return true;
				}
				if (activeTab == TabMode.LOCAL && provider != null) {
					if (provider instanceof HybridMusicProvider hybrid && idx < hybrid.localPlaylist().size()) {
						hybrid.switchToLocalTrack(idx);
						return true;
					} else if (idx < manager.currentState().playlist().size()) {
						provider.selectTrack(idx);
						return true;
					}
				}
			}
		}

		// Bottom-left quick pills: Style | Vol | Lyrics
		int waveCardY = py + PANEL_H - 64;
		int pillY = waveCardY + 31;
		int pillW = (leftW - 20) / 3;
		if (inside(mx, my, leftX + 6, pillY, pillW, 14)) {
			MusicConfig cfg = MusicConfig.get();
			cfg.hudStyle = (cfg.hudStyle == MusicConfig.HudStyle.VINYL_WAVE)
					? MusicConfig.HudStyle.MINIMAL_CARD
					: MusicConfig.HudStyle.VINYL_WAVE;
			cfg.save();
			return true;
		}
		if (inside(mx, my, leftX + 10 + pillW, pillY, pillW, 14)) {
			editingVolume = true;
			volBox.setValue(String.valueOf(Math.round(MusicConfig.get().volume * 100)));
			volBox.setVisible(true);
			volBox.setFocused(true);
			volBox.moveCursorToEnd(false);
			return true;
		}
		if (inside(mx, my, leftX + 14 + pillW * 2, pillY, pillW, 14)) {
			MusicConfig cfg = MusicConfig.get();
			cfg.showLyrics = !cfg.showLyrics;
			cfg.save();
			return true;
		}

		if (provider == null) {
			return false;
		}

		// Right column Seek & Transport
		int rightX = px + panelW - rightW - 12;
		int rightH = PANEL_H - 66;
		int seekX = rightX + 10;
		int seekY = bodyY + 119;
		int seekW = rightW - 20;
		if (inside(mx, my, seekX, seekY - 4, seekW, 11)) {
			draggingSeek = true;
			applySeekAt(mx, seekX, seekW, manager.currentState(), provider);
			return true;
		}

		int ctrlY = bodyY + rightH - 24;
		int centerX = rightX + rightW / 2;
		int playX = centerX - 10;
		int prevX = playX - 28;
		int nextX = playX + 24;

		if (inside(mx, my, playX, ctrlY, 20, 20)) {
			provider.togglePlayPause();
			return true;
		}
		if (inside(mx, my, prevX, ctrlY, 20, 20)) {
			provider.previous();
			return true;
		}
		if (inside(mx, my, nextX, ctrlY, 20, 20)) {
			provider.next();
			return true;
		}

		return false;
	}

	private static void applyEqDrag(int index, double mx, int barX, int barW) {
		float ratio = (float) Math.max(0.0, Math.min(1.0, (mx - barX) / barW));
		MusicConfig cfg = MusicConfig.get();
		switch (index) {
			case 0 -> cfg.eqBassDb = ratio * 24.0f - 12.0f;
			case 1 -> cfg.eqMidDb = ratio * 24.0f - 12.0f;
			case 2 -> cfg.eqTrebleDb = ratio * 24.0f - 12.0f;
			case 3 -> cfg.preampDb = ratio * 24.0f - 12.0f;
			case 4 -> cfg.balance = ratio * 2.0f - 1.0f;
			case 5 -> cfg.virtualizer = ratio;
			case 6 -> cfg.reverb = ratio;
		}
		cfg.save();
	}

	@Override
	public boolean mouseDragged(MouseButtonEvent event, double dx, double dy) {
		panelW = panelW(); leftW = leftW(panelW); rightW = rightW(panelW);
		int px = (width - panelW) / 2;
		if (draggingEqIndex >= 0) {
			if (draggingEqIndex < 5) {
				applyEqDrag(draggingEqIndex, event.x(), px + 14, leftW - 4);
			} else {
				int rightX = px + panelW - rightW - 12;
				applyEqDrag(draggingEqIndex, event.x(), rightX + 12, rightW - 24);
			}
			return true;
		}
		if (draggingSeek) {
			MusicManager manager = MusicManager.get();
			MusicProvider provider = manager.provider();
			if (provider != null) {
				int rightX = px + panelW - rightW - 12;
				applySeekAt(event.x(), rightX + 10, rightW - 20, manager.currentState(), provider);
				return true;
			}
		}
		return super.mouseDragged(event, dx, dy);
	}

	@Override
	public boolean mouseReleased(MouseButtonEvent event) {
		draggingSeek = false;
		draggingEqIndex = -1;
		return super.mouseReleased(event);
	}

	@Override
	public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
		if (activeTab == TabMode.AUDIO_EQ) {
			return false;
		}
		int localTotal = (MusicManager.get().provider() instanceof HybridMusicProvider hybrid)
				? hybrid.localPlaylist().size()
				: MusicManager.get().currentState().playlist().size();
		int total = activeTab == TabMode.ONLINE ? onlineResults.size() : localTotal;
		int maxScroll = Math.max(0, total - MAX_ROWS);
		if (scrollY < 0) {
			playlistScroll = Math.min(maxScroll, playlistScroll + 1);
		} else if (scrollY > 0) {
			playlistScroll = Math.max(0, playlistScroll - 1);
		}
		return true;
	}

	@Override
	public boolean keyPressed(KeyEvent event) {
		if (editingVolume && volBox != null && volBox.isFocused()) {
			if (event.key() == GLFW.GLFW_KEY_ENTER || event.key() == GLFW.GLFW_KEY_KP_ENTER) {
				commitVolumeEdit();
				return true;
			}
			if (event.key() == GLFW.GLFW_KEY_ESCAPE) {
				editingVolume = false;
				volBox.setVisible(false);
				volBox.setFocused(false);
				return true;
			}
		}
		if (searchVisible && searchBox != null && searchBox.isFocused()) {
			if (event.key() == GLFW.GLFW_KEY_ENTER || event.key() == GLFW.GLFW_KEY_KP_ENTER) {
				triggerSearch();
				return true;
			}
		}
		if (event.key() == GLFW.GLFW_KEY_ESCAPE) {
			onClose();
			return true;
		}
		return super.keyPressed(event);
	}

	private static void applySeekAt(double mx, int barX, int barW, TrackState state, MusicProvider provider) {
		if (state.durationMs() <= 0L) {
			return;
		}
		float ratio = (float) Math.max(0.0, Math.min(1.0, (mx - barX) / barW));
		provider.seekTo((long) (state.durationMs() * ratio));
	}

	private String trimText(String text, int maxW) {
		if (font.width(text) <= maxW) {
			return text;
		}
		return font.plainSubstrByWidth(text, Math.max(4, maxW - font.width("..."))) + "...";
	}

	private static String formatTime(long ms) {
		long totalSec = Math.max(0L, ms / 1000L);
		long min = totalSec / 60L;
		long sec = totalSec % 60L;
		return (min < 10 ? "0" : "") + min + ":" + (sec < 10 ? "0" : "") + sec;
	}

	private static int withAlpha(int argb, float alpha) {
		int a = Math.max(0, Math.min(255, Math.round(((argb >>> 24) & 0xFF) * alpha)));
		return (a << 24) | (argb & 0x00FFFFFF);
	}

	private static boolean inside(double mx, double my, int x, int y, int w, int h) {
		return mx >= x && mx <= x + w && my >= y && my <= y + h;
	}
}
