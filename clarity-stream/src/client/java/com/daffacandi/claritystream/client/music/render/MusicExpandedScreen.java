package com.daffacandi.claritystream.client.music.render;

import com.daffacandi.claritystream.client.config.GlassConfig;
import com.daffacandi.claritystream.client.music.audio.BubbleSfxEngine;
import com.daffacandi.claritystream.client.music.audio.HybridMusicProvider;
import com.daffacandi.claritystream.client.music.audio.MusicProvider;
import com.daffacandi.claritystream.client.music.audio.OnlineMusicProvider;
import com.daffacandi.claritystream.client.music.core.HudState;
import com.daffacandi.claritystream.client.music.core.LiveChatManager;
import com.daffacandi.claritystream.client.music.core.MusicConfig;
import com.daffacandi.claritystream.client.music.core.MusicManager;
import com.daffacandi.claritystream.client.music.core.SociaBuzzManager;
import com.daffacandi.claritystream.client.music.core.TrackState;
import com.daffacandi.claritystream.client.render.GlassAnimator;
import com.daffacandi.claritystream.client.render.GlassRenderer;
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
	private static final int MAX_PANEL_W = 490;
	private static final int PANEL_H = 262;
	private static final int ROW_H = 24;
	private static final int MAX_ROWS = 4;

	private int panelW() {
		return Math.max(320, Math.min(MAX_PANEL_W, this.width - 24));
	}

	private int leftW(int pw) {
		return Math.round((pw - ClarityTheme.RAIL_W - 30) * 0.59f);
	}

	private int rightW(int pw) {
		return (pw - ClarityTheme.RAIL_W - 30) - leftW(pw);
	}

	private int panelW = MAX_PANEL_W;
	private int leftW = 216;
	private int rightW = 166;
	private float openAnim = 0.0f;
	private final float[] smoothedWaves = new float[14];
	private boolean draggingSeek = false;
	private boolean showRightLyrics = false;
	private int draggingEqIndex = -1;
	private int playlistScroll = 0;

	private enum TabMode {
		ONLINE, LOCAL, PLAYLIST, AUDIO_EQ, STYLE, LIVE_CHAT, SOCIABUZZ, SETTINGS
	}

	private boolean playlistQueueView = false;
	private String lastQueuedFeedback = "";
	private long queuedFeedbackUntilMs = 0L;
	private String settingsToast = "";
	private long settingsToastUntilMs = 0L;
	private int settingsCat = 0;
	private int settingsCatScroll = 0;
	private int settingsOptScroll = 0;
	private boolean hudDragMode = false;
	private boolean draggingHudNow = false;

	private void updateHudOffsetFromMouse(double mx, double my) {
		MusicConfig mCfg = MusicConfig.get();
		int ox = switch (mCfg.corner) {
			case TOP_LEFT, BOTTOM_LEFT -> (int) Math.round(mx);
			case TOP_RIGHT, BOTTOM_RIGHT -> (int) Math.round(this.width - mx);
		};
		int oy = switch (mCfg.corner) {
			case TOP_LEFT, TOP_RIGHT -> (int) Math.round(my);
			case BOTTOM_LEFT, BOTTOM_RIGHT -> (int) Math.round(this.height - my);
		};
		mCfg.offsetX = Math.max(0, Math.min(600, ox));
		mCfg.offsetY = Math.max(0, Math.min(400, oy));
	}
	private int lastHoveredSettingsCat = -1;
	private final ClarityColorWheelWidget colorWheel = new ClarityColorWheelWidget();
	private final FloatingWaveformDock bottomDock = new FloatingWaveformDock();
	private final int[] wheelStops = new int[3];
	private static final String[] SETTINGS_CATEGORIES = {
			"Tema & Warna", "Kaca & Font", "Animasi", "Bubble SFX",
			"Online", "Lokal", "Playlist", "EQ & DSP",
			"HUD & Lirik", "Live Chat", "SociaBuzz", "Sistem"
	};
	private final UIAnimationEngine anim = new UIAnimationEngine();
	private final UIAnimationEngine.SpringFloat springRailY = new UIAnimationEngine.SpringFloat(0f, 340f, 25f);
	private boolean railSpringInit = false;
	private int lastHoveredRailIdx = -1;
	private long hoveredRailSinceMs = 0L;

	private static final int[] LETTER_COLORS = {
			0x00000000, 0xFFFFFFFF, 0xFFEF4444, 0xFFF97316, 0xFFFACC15, 0xFF4ADE80, 0xFF2DD4BF, 0xFF60A5FA,
			0xFF818CF8, 0xFFA78BFA, 0xFFF472B6, 0xFFFB7185, 0xFF38BDF8, 0xFFA3E635, 0xFFFDE047, 0xFF94A3B8
	};

	private EditBox searchBox;
	private boolean searchVisible = true;
	private EditBox volBox;
	private boolean editingVolume = false;
	private EditBox chatBox;
	private TabMode activeTab = TabMode.ONLINE;
	private String onlineFilter = "yt";
	private boolean isSourceDropdownOpen = false;
	private boolean searching = false;
	private long liveSearchDueMs = 0L;
	private String liveSearchPending = "";
	private int searchSeq = 0;
	private String searchStatus = "";
	private String lastSearchQuery = "";
	private long copiedUntilMs = 0L;
	private int retryBtnX, retryBtnY, retryBtnW, retryBtnH;
	private boolean retryBtnVisible = false;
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
		int px = (width - panelW) / 2;
		int py = panelTop();
		int initLeftX = px + ClarityTheme.RAIL_W + 10;
		int searchBoxW = activeTab == TabMode.ONLINE ? Math.max(60, leftW - 78) : Math.max(60, leftW - 44);
		searchBox = new EditBox(font, initLeftX + 4, py + 28, searchBoxW, 12, Component.literal("Search"));
		searchBox.setBordered(false);
		searchBox.setMaxLength(100);
		searchBox.setHint(ClarityFont.text("Cari lagu..."));
		searchBox.setResponder(q -> {
			playlistScroll = 0;
			if (activeTab == TabMode.ONLINE) {
				liveSearchPending = q == null ? "" : q.trim();
				liveSearchDueMs = liveSearchPending.length() < 3 ? 0L : (System.currentTimeMillis() + 550L);
			}
		});
		searchBox.setVisible(activeTab == TabMode.ONLINE || (activeTab == TabMode.LOCAL && searchVisible));
		addRenderableWidget(searchBox);

		int leftX = px + ClarityTheme.RAIL_W + 10;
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
		chatBox.setValue(MusicConfig.get().currentChatTarget());
		updateChatPlaceholder();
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
		int dockReserve = activeTab == TabMode.SETTINGS ? 0 : 34;
		return Math.max(22, (height - PANEL_H - dockReserve) / 2);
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
	public void removed() {
		colorWheel.close();
		super.removed();
	}

	@Override
	public void renderBackground(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
		// Handled by MusicGlassRenderer.beginFrame to avoid Minecraft's once-per-frame blur crash
	}

	@Override
	public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
		MusicManager manager = MusicManager.get();
		if (manager.hudState() == HudState.DISABLED) {
			onClose();
			return;
		}

		GlassAnimator.tickFrame();
		anim.beginFrame();
		openAnim = GlassAnimator.step(openAnim, 1.0f, 11.5f);
		float morphEase = GlassAnimator.easeIosSpring(openAnim);
		float morphScaleX = 0.28f + 0.72f * morphEase;
		float morphScaleY = 0.14f + 0.86f * morphEase;
		float morphAnchorX = width * 0.5f;
		float morphAnchorY = 10.0f;
		g.pose().pushMatrix();
		g.pose().translate(morphAnchorX, morphAnchorY);
		g.pose().scale(morphScaleX, morphScaleY);
		g.pose().translate(-morphAnchorX, -morphAnchorY);
		try {

		GlassConfig glassCfg = GlassConfig.get();
		MusicGlassRenderer renderer = manager.renderer();
		renderer.beginFrame(g, glassCfg);
		if (activeTab == TabMode.ONLINE && liveSearchDueMs > 0L && System.currentTimeMillis() >= liveSearchDueMs) {
			liveSearchDueMs = 0L;
			if (!liveSearchPending.isBlank() && !liveSearchPending.equals(lastSearchQuery)) {
				triggerSearch();
			}
		}

		panelW = panelW(); leftW = leftW(panelW); rightW = rightW(panelW);
		int px = (width - panelW) / 2;
		int py = panelTop();
		int railW = ClarityTheme.RAIL_W;
		int leftX = px + railW + 10;
		int bodyY = py + 24;
		if (searchBox != null) {
			searchBox.setX(leftX + 4);
			searchBox.setY(bodyY + 4);
			searchBox.setWidth(Math.max(40, leftW - 78));
		}
		if (chatBox != null) {
			chatBox.setX(leftX + 6);
			chatBox.setY(bodyY + 42);
			chatBox.setWidth(Math.max(60, leftW - 12));
		}

		// Obsidian Liquid Glass Window + Hairline Border (live DynamicColorResolver v3 + 2-color Wheel)
		ClarityThemeConfig tc = ClarityThemeConfig.get();
		MusicConfig themeCfg = MusicConfig.get();
		MusicConfig.TargetGrad winGrad = themeCfg.targetGrad(4);
		MusicConfig.TargetGrad brdGrad = themeCfg.targetGrad(1);
		int winBgCol;
		int brdCol;
		if (tc.dynamicEngineEnabled) {
			winBgCol = ClarityTheme.withAlpha(DynamicColorResolver.resolve(tc.windowGlass, 0.4f, smoothedWaves), openAnim);
			brdCol = ClarityTheme.withAlpha(DynamicColorResolver.resolve(tc.cardBorder, 0.5f, smoothedWaves), openAnim);
		} else {
			winBgCol = winGrad.enabled
					? ClarityTheme.withAlpha((Math.round(winGrad.opacity * 230) << 24) | (ClarityGradientTheme.sample(ClarityGradientTheme.forTarget(4), 0.35f, themeCfg.gradientSpeed, true) & 0x00FFFFFF), openAnim)
					: ClarityTheme.withAlpha(ClarityTheme.WINDOW_BG, openAnim);
			brdCol = brdGrad.enabled
					? ClarityTheme.withAlpha((0xCC << 24) | (ClarityGradientTheme.sample(ClarityGradientTheme.forTarget(1), 0.5f, themeCfg.gradientSpeed, true) & 0x00FFFFFF), openAnim)
					: ClarityTheme.withAlpha(ClarityTheme.HAIRLINE, openAnim);
		}
		// Main panel starts after detached left rail gap (12px separation)
		int mainBoxX = px + railW + 2;
		int mainBoxW = panelW - railW - 2;
		GlassRenderer.renderGlassPanelWithColor(g, mainBoxX - 1, py - 1, mainBoxW + 2, PANEL_H + 2,
				ClarityTheme.WINDOW_RADIUS + 1.0f, brdCol, 0.0f);
		GlassRenderer.renderGlassPanelWithColor(g, mainBoxX, py, mainBoxW, PANEL_H,
				ClarityTheme.WINDOW_RADIUS, winBgCol, 0.40f * openAnim);
		// Subtle 1px top specular glass rim on main panel
		g.fill(mainBoxX + 14, py + 1, mainBoxX + mainBoxW - 14, py + 2, ClarityTheme.withAlpha(0x38FFFFFF, openAnim));

		// Detached Left Icon Rail Capsule (separate rounded pill outside main panel)
		int railCapX = px - 8;
		int railCapW = railW - 2;
		float railCapR = railCapW * 0.5f;
		GlassRenderer.renderGlassPanelWithColor(g, railCapX - 1, py - 1, railCapW + 2, PANEL_H + 2,
				railCapR + 1.0f, brdCol, 0.0f);
		GlassRenderer.renderGlassPanelWithColor(g, railCapX, py, railCapW, PANEL_H,
				railCapR, ClarityTheme.withAlpha(ClarityTheme.RAIL_BG, openAnim), 0.30f * openAnim);

		TrackState state = manager.currentState();
		float[] rawWaves = manager.waveLevels();
		for (int i = 0; i < smoothedWaves.length; i++) {
			float raw = rawWaves[i % rawWaves.length];
			float target = state.playing() ? Math.max(0.14f, raw) : 0.14f;
			smoothedWaves[i] = GlassAnimator.step(smoothedWaves[i], target, 18.0f);
		}

		int titleColor = ClarityTheme.TEXT_PRIMARY;
		int subColor = ClarityTheme.TEXT_SECONDARY;

		// 1. Minimal Top Window Header (current section title + Close [×] with red hover)
		String sectionLabel = switch (activeTab) {
			case ONLINE -> "Online Music";
			case LOCAL -> "Local Library";
			case PLAYLIST -> "Playlist & Queue";
			case AUDIO_EQ -> "Equalizer & DSP";
			case STYLE -> "Lyrics & Style";
			case LIVE_CHAT -> "Live Chat";
			case SOCIABUZZ -> "SociaBuzz";
			case SETTINGS -> "Settings";
		};
		ClarityGradientTheme.GradientPreset activeGrad = ClarityGradientTheme.forTarget(2);
		if (MusicConfig.get().gradientTextEnabled) {
			GradientRenderer.drawGradientText(g, font, sectionLabel, leftX + 2, py + 9, activeGrad,
					MusicConfig.get().gradientSpeed, openAnim, false);
		} else {
			g.drawString(font, ClarityFont.text(sectionLabel), leftX + 2, py + 9, titleColor, false);
		}
		if (activeTab != TabMode.SETTINGS) {
			boolean isBuff = (manager.provider() instanceof HybridMusicProvider hBuf) && hBuf.isBuffering();
			int statusDotCol = isBuff ? ClarityTheme.WARNING : (state.playing() ? ClarityTheme.SUCCESS : ClarityTheme.TEXT_MUTED);
			g.fill(leftX + font.width(sectionLabel) + 8, py + 11, leftX + font.width(sectionLabel) + 12, py + 15,
					ClarityTheme.withAlpha(statusDotCol, openAnim));
		}

		int closeBtnX = px + panelW - 22;
		boolean lyrOn = MusicConfig.get().showLyricsInIsland;
		String lyrLabel = lyrOn ? "Lirik: ON" : "Lirik: OFF";
		int lyrW = font.width(lyrLabel) + 12;
		int lyrX = closeBtnX - lyrW - 6;
		boolean lyrHov = inside(mouseX, mouseY, lyrX, py + 6, lyrW, 14);
		GlassRenderer.renderGlassPanelWithColor(g, lyrX, py + 6, lyrW, 14, 5.0f,
				ClarityTheme.withAlpha(lyrOn ? ClarityTheme.ACCENT : (lyrHov ? ClarityTheme.CARD_HOVER : ClarityTheme.CARD_SURFACE), lyrOn ? 0.35f * openAnim : openAnim),
				0.0f);
		g.drawString(font, ClarityFont.text(lyrLabel), lyrX + 6, py + 9, lyrOn ? 0xFFFFFFFF : subColor, false);

		int hr = java.time.LocalTime.now().getHour();
		String greeting = hr < 12 ? "Good Morning" : (hr < 18 ? "Good Afternoon" : "Good Evening");
		g.drawString(font, ClarityFont.text(greeting), lyrX - font.width(greeting) - 8, py + 9, ClarityTheme.withAlpha(subColor, 0.85f * openAnim), false);
		boolean closeHov = inside(mouseX, mouseY, closeBtnX, py + 6, 16, 14);
		GlassRenderer.renderGlassPanelWithColor(g, closeBtnX, py + 6, 16, 14, 5.0f,
				ClarityTheme.withAlpha(closeHov ? ClarityTheme.DANGER : ClarityTheme.CARD_SURFACE, openAnim), 0.0f);
		ClarityFont.drawIcon(g, ClarityFont.ICON_CLOSE, closeBtnX + 4, py + 9, 8, closeHov ? 0xFFFFFFFF : subColor);

		// 2. Left Icon Rail with dynamic spacing (ALL 8 icons fit inside rail) & sliding cyan pill
		TabMode[] railModes = { TabMode.ONLINE, TabMode.LOCAL, TabMode.PLAYLIST, TabMode.AUDIO_EQ, TabMode.STYLE, TabMode.LIVE_CHAT, TabMode.SOCIABUZZ, TabMode.SETTINGS };
		String[] railIcons = { "♪", "⌂", "♥", "≡", "✦", "✉", "★", "⚙" };
		String[] railNames = { "Online Music", "Local Library", "Playlist & Favorit", "Equalizer", "Lyrics & Style", "Live Chat", "SociaBuzz", "Settings" };
		int railSpacing = Math.max(20, Math.min(25, (PANEL_H - 54) / 7));
		int[] railY = new int[railModes.length];
		for (int ri = 0; ri < 7; ri++) {
			railY[ri] = py + 12 + ri * railSpacing;
		}
		railY[7] = py + PANEL_H - 28; // Settings pinned cleanly at bottom
		g.fill(railCapX + 8, railY[7] - 5, railCapX + railCapW - 8, railY[7] - 4, ClarityTheme.withAlpha(ClarityTheme.HAIRLINE_SOFT, openAnim));

		int activeRailIdx = 0;
		for (int ri = 0; ri < railModes.length; ri++) {
			if (activeTab == railModes[ri]) activeRailIdx = ri;
		}
		if (!railSpringInit) {
			springRailY.snap(railY[activeRailIdx]);
			railSpringInit = true;
		}
		float rySpring = springRailY.step(railY[activeRailIdx], anim.dt());
		// Live accent color for rail indicator
		MusicConfig.TargetGrad accGrad = themeCfg.targetGrad(5);
		int railAccent = accGrad.enabled
				? ClarityGradientTheme.sample(ClarityGradientTheme.forTarget(5), 0.5f, themeCfg.gradientSpeed, true)
				: ClarityTheme.ACCENT;
		int railAccentSoft = (0x33 << 24) | (railAccent & 0x00FFFFFF);
		int railPillSize = 24;
		int railPillX = railCapX + (railCapW - railPillSize) / 2;
		GlassRenderer.renderGlassPanelWithColor(g, railPillX, Math.round(rySpring) - 2, railPillSize, railPillSize, railPillSize * 0.5f,
				ClarityTheme.withAlpha(railAccentSoft, openAnim), 0.1f * openAnim);

		int currentHoverIdx = -1;
		boolean cursorInRail = mouseX >= railCapX && mouseX <= railCapX + railCapW && mouseY >= py && mouseY <= py + PANEL_H;
		for (int ri = 0; ri < railModes.length; ri++) {
			boolean sel = activeTab == railModes[ri];
			boolean hov = cursorInRail && inside(mouseX, mouseY, railCapX + 4, railY[ri] - 2, railCapW - 8, railPillSize);
			if (!sel && hov) {
				GlassRenderer.renderGlassPanelWithColor(g, railPillX, railY[ri] - 2, railPillSize, railPillSize, railPillSize * 0.5f,
						ClarityTheme.withAlpha(ClarityTheme.CARD_HOVER, openAnim), 0.0f);
			}
			int navIconSize = 13;
			int navCol = sel ? ClarityTheme.ACCENT : (hov ? ClarityTheme.TEXT_PRIMARY : ClarityTheme.TEXT_SECONDARY);
			ClarityFont.drawIcon(g, ClarityFont.NAV_ICONS[ri],
					railCapX + (railCapW - navIconSize) / 2, railY[ri] + (railPillSize - navIconSize) / 2 - 2,
					navIconSize, navCol);
			if (hov) {
				currentHoverIdx = ri;
			}
		}
		if (currentHoverIdx != lastHoveredRailIdx) {
			lastHoveredRailIdx = currentHoverIdx;
			hoveredRailSinceMs = System.currentTimeMillis();
			if (currentHoverIdx >= 0) {
				BubbleSfxEngine.get().play(BubbleSfxEngine.SoundType.HOVER);
			}
		}
		String hoveredRailTip = null;
		int hoveredRailY = 0;
		if (currentHoverIdx >= 0 && System.currentTimeMillis() - hoveredRailSinceMs >= 180L) {
			hoveredRailTip = railNames[currentHoverIdx];
			hoveredRailY = railY[currentHoverIdx] + 3;
		}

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
		} else if (activeTab == TabMode.SETTINGS) {
			if (searchBox != null) searchBox.setVisible(false);
			super.render(g, mouseX, mouseY, partialTick);
			renderSettingsLeftPanel(g, leftX, bodyY, mouseX, mouseY, titleColor, subColor);
		} else if (activeTab == TabMode.PLAYLIST) {
			if (searchBox != null) searchBox.setVisible(false);
			super.render(g, mouseX, mouseY, partialTick);
			renderPlaylistLeftPanel(g, renderer, manager, leftX, bodyY, py + PANEL_H - 68, mouseX, mouseY, titleColor, subColor);
		} else {
			// Search header or inline search bar
			retryBtnVisible = false;
			if (activeTab == TabMode.ONLINE) {
				int dropW = 46;
				int qW = 22;
				int boxW = Math.max(60, leftW - dropW - qW - 6);
				boolean hasQuery = searchBox != null && !searchBox.getValue().isEmpty();
				if (searchBox != null) {
					searchBox.setVisible(true);
					searchBox.setX(leftX + 4);
					searchBox.setY(bodyY + 4);
					searchBox.setWidth(Math.max(40, boxW - (hasQuery ? 16 : 8)));
				}
				GlassRenderer.renderGlassPanelWithColor(g, leftX, bodyY, boxW, 16, 6.0f, 0x48101622, 0.45f * openAnim);
				super.render(g, mouseX, mouseY, partialTick);
				if (hasQuery) {
					int clearX = leftX + boxW - 12;
					boolean hovClear = inside(mouseX, mouseY, clearX, bodyY + 1, 10, 14);
					ClarityFont.drawIcon(g, ClarityFont.ICON_CLOSE, clearX + 1, bodyY + 4, 8, hovClear ? 0xFFFFFFFF : subColor);
				}
				int dropX = leftX + boxW + 3;
				String dropLabel = switch (onlineFilter) {
					case "yt" -> "YT";
					case "js" -> "JS";
					case "sc" -> "SC";
					case "dz" -> "DZ";
					case "it" -> "IT";
					case "sp" -> "SP";
					case "jm" -> "JM";
					case "au" -> "AU";
					case "bl" -> "BL";
					default -> "All";
				};
				String arrow = isSourceDropdownOpen ? "▴" : "▾";
				renderPillTab(g, dropX, bodyY, dropW, 16, dropLabel + " " + arrow, isSourceDropdownOpen,
						inside(mouseX, mouseY, dropX, bodyY, dropW, 16), openAnim);
				boolean qHov = inside(mouseX, mouseY, leftX + leftW - qW, bodyY, qW, 16);
				GlassRenderer.renderGlassPanelWithColor(g, leftX + leftW - qW, bodyY, qW, 16, 6.0f,
						ClarityTheme.withAlpha(qHov ? ClarityTheme.CARD_HOVER : ClarityTheme.CARD_SURFACE, openAnim), 0.35f * openAnim);
				if (searching) {
					g.drawString(font, ClarityFont.text(".."), leftX + leftW - qW + 7, bodyY + 4, titleColor, false);
				} else {
					ClarityFont.drawIcon(g, ClarityFont.ICON_SEARCH, leftX + leftW - qW + 7, bodyY + 4, 8, titleColor);
				}
			} else if (searchVisible) {
				if (searchBox != null) {
					searchBox.setVisible(true);
					searchBox.setX(leftX + 4);
					searchBox.setY(bodyY + 4);
					searchBox.setWidth(Math.max(40, leftW - 28));
				}
				GlassRenderer.renderGlassPanelWithColor(g, leftX, bodyY, leftW - 22, 16, 6.0f, 0x48101622, 0.45f * openAnim);
				super.render(g, mouseX, mouseY, partialTick);
				GlassRenderer.renderGlassButton(g, font, leftX + leftW - 18, bodyY, 18, 16,
						Component.literal(searching ? ".." : "Q"),
						inside(mouseX, mouseY, leftX + leftW - 18, bodyY, 18, 16), true, glassCfg, openAnim);
			} else {
				if (searchBox != null) searchBox.setVisible(false);
				super.render(g, mouseX, mouseY, partialTick);
				g.drawString(font, ClarityFont.text("ANTREAN LOKAL"), leftX + 2, bodyY + 4, subColor, false);
				boolean hoverSearch = inside(mouseX, mouseY, leftX + leftW - 18, bodyY, 18, 16);
				GlassRenderer.renderGlassPanelWithColor(g, leftX + leftW - 18, bodyY, 18, 16, 9.0f,
						hoverSearch ? 0x55FFFFFF : 0x30FFFFFF, 0.35f * openAnim);
				ClarityFont.drawIcon(g, ClarityFont.ICON_SEARCH, leftX + leftW - 14, bodyY + 3, 9, titleColor);
			}

			if (onlineResults.isEmpty() && !searching && manager.provider() instanceof HybridMusicProvider hybrid) {
				List<OnlineMusicProvider.SearchResult> preloaded = hybrid.onlineResults();
				if (!preloaded.isEmpty()) {
					onlineResults = preloaded;
				}
			}

			int errOffset = 0;
			String errMsg = state.errorMessage();
			if (errMsg != null && !errMsg.isBlank()) {
				var lines = font.split(ClarityFont.text("Error: " + errMsg), Math.max(60, leftW - 6));
				int maxLines = Math.min(2, lines.size());
				for (int li = 0; li < maxLines; li++) {
					g.drawString(font, lines.get(li), leftX + 2, bodyY + 20 + li * 11, 0xFFF87171, false);
				}
				errOffset = maxLines * 11 + 8;
			}

			int listY = bodyY + 22 + errOffset;
			int listH = Math.max(ROW_H, (py + PANEL_H - 68) - listY);
			int visibleRows = Math.max(1, listH / ROW_H);
			g.enableScissor(leftX, listY, leftX + leftW, listY + listH);
			try {
			if (activeTab == TabMode.ONLINE) {
				List<OnlineMusicProvider.SearchResult> shown = filteredOnlineResults();
				if (shown.isEmpty()) {
					HybridMusicProvider hybrid = (manager.provider() instanceof HybridMusicProvider h) ? h : null;
					String srcName = sourceDisplayName(onlineFilter);
					var pInfo = (!"all".equals(onlineFilter) && hybrid != null) ? hybrid.onlineProviderInfo(onlineFilter) : null;
					boolean isLoading = searching || (pInfo != null && pInfo.status() == com.daffacandi.claritystream.client.music.audio.MusicSourceProvider.ProviderStatus.LOADING);
					String pErr = (pInfo != null && pInfo.status() == com.daffacandi.claritystream.client.music.audio.MusicSourceProvider.ProviderStatus.ERROR)
							? (pInfo.error() != null && !pInfo.error().isBlank() ? pInfo.error() : "Error")
							: null;
					if (isLoading) {
						float pulse = 0.5f + 0.5f * (float) Math.sin(System.currentTimeMillis() * 0.008);
						int skelBg = ClarityTheme.withAlpha(0x38FFFFFF, (0.35f + 0.35f * pulse) * openAnim);
						for (int si = 0; si < Math.min(5, visibleRows); si++) {
							int sy = listY + si * ROW_H;
							GlassRenderer.renderGlassPanelWithColor(g, leftX, sy, leftW, ROW_H - 2, 6.0f, skelBg, 0.0f);
							GlassRenderer.renderGlassPanelWithColor(g, leftX + 3, sy + 2, 18, 18, 4.0f,
									ClarityTheme.withAlpha(0x44FFFFFF, (0.4f + 0.4f * pulse) * openAnim), 0.0f);
						}
					} else if (pErr != null) {
						var errLines = font.split(Component.literal(srcName + " gagal (" + pErr + ")"), Math.max(60, leftW - 8));
						int maxErrL = Math.min(2, errLines.size());
						for (int li = 0; li < maxErrL; li++) {
							g.drawString(font, errLines.get(li), leftX + 2, listY + 8 + li * 10, 0xFFF87171, false);
						}
						retryBtnW = 68;
						retryBtnH = 15;
						retryBtnX = leftX + 2;
						retryBtnY = listY + 12 + maxErrL * 10;
						retryBtnVisible = true;
						renderWhitePill(g, retryBtnX, retryBtnY, retryBtnW, retryBtnH, "Coba Lagi",
								inside(mouseX, mouseY, retryBtnX, retryBtnY, retryBtnW, retryBtnH), openAnim);
					} else {
						String emptyMsg = lastSearchQuery.isBlank()
								? "Ketik judul lagu untuk mencari..."
								: "Tidak ada hasil di " + srcName + " untuk '" + lastSearchQuery + "'";
						var emptyLines = font.split(Component.literal(emptyMsg), Math.max(60, leftW - 8));
						for (int li = 0; li < Math.min(2, emptyLines.size()); li++) {
							g.drawString(font, emptyLines.get(li), leftX + 2, listY + 12 + li * 10, subColor, false);
						}
					}
				} else {
					HybridMusicProvider hybrid = (manager.provider() instanceof HybridMusicProvider h) ? h : null;
					for (int i = 0; i < visibleRows; i++) {
						int idx = playlistScroll + i;
						if (idx >= shown.size()) break;
						int rowY = listY + i * ROW_H;
						OnlineMusicProvider.SearchResult r = shown.get(idx);
						boolean active = state.trackId().equals("yt:" + r.id());
						boolean hovered = !isSourceDropdownOpen && inside(mouseX, mouseY, leftX, rowY, leftW, ROW_H - 2);
						int bg = active ? 0x55FFFFFF : (hovered ? 0x32FFFFFF : 0x16FFFFFF);
						GlassRenderer.renderGlassPanelWithColor(g, leftX, rowY, leftW, ROW_H - 2, 6.0f, bg, 0.20f * openAnim);

						Identifier thumb = hybrid != null ? hybrid.onlineThumbnail(r.id()) : null;
						renderer.renderAlbumArt(g, thumb, leftX + 3, rowY + 2, 18, 4.0f, openAnim);
						int badgeW = 18;
						GlassRenderer.renderGlassPanelWithColor(g, leftX + 24, rowY + 11, badgeW, 9, 3.0f,
								withAlpha(r.badgeColor(), 0.85f * openAnim), 0.0f);
						g.drawString(font, ClarityFont.text(r.badgeCode()), leftX + 26, rowY + 12, 0xFFFFFFFF, false);
						g.drawString(font, ClarityFont.text(trimText((active ? "▶ " : "") + r.title(), leftW - 56)), leftX + 25, rowY + 2, titleColor, false);
						g.drawString(font, ClarityFont.text(trimText(r.artist(), leftW - 76)), leftX + 45, rowY + 12, subColor, false);

						// Right-side row actions: + (add to queue) and ♥ (favorite toggle)
						int plusX = leftX + leftW - 26;
						int heartX = leftX + leftW - 13;
						boolean hovPlus = !isSourceDropdownOpen && inside(mouseX, mouseY, plusX, rowY + 2, 11, 18);
						boolean hovHeart = !isSourceDropdownOpen && inside(mouseX, mouseY, heartX, rowY + 2, 12, 18);
						boolean isFav = MusicConfig.get().isFavorite(r.id());
						if (hybrid != null && hybrid.isOnlineCached(r.id())) {
							GlassRenderer.renderGlassPanelWithColor(g, leftX + leftW - 33, rowY + 8, 4, 4, 2.0f, 0xFF38BDF8, 0.0f);
						}
						ClarityFont.drawIcon(g, ClarityFont.ICON_PLUS, plusX + 1, rowY + 6, 9, hovPlus ? 0xFFFFFFFF : subColor);
						ClarityFont.drawIcon(g, ClarityFont.ICON_HEART, heartX, rowY + 6, 9,
								isFav ? 0xFFFF4D6D : (hovHeart ? 0xFFFF99AC : 0x77FFFFFF));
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
					g.drawString(font, ClarityFont.text("Antrean kosong"), leftX + 2, listY + 14, titleColor, false);
					g.drawString(font, ClarityFont.text("Tambahkan .ogg/.wav ke clarity-music"), leftX + 2, listY + 26, subColor, false);
				} else {
					HybridMusicProvider hybrid = (manager.provider() instanceof HybridMusicProvider h) ? h : null;
					for (int i = 0; i < visibleRows; i++) {
						int idx = playlistScroll + i;
						if (idx >= playlist.size()) break;
						int rowY = listY + i * ROW_H;
						TrackState.TrackSummary item = playlist.get(idx);
						boolean active = idx == localIdx && !state.trackId().startsWith("yt:");
						boolean hovered = inside(mouseX, mouseY, leftX, rowY, leftW, ROW_H - 2);
						int bg = active ? 0x55FFFFFF : (hovered ? 0x32FFFFFF : 0x16FFFFFF);
						GlassRenderer.renderGlassPanelWithColor(g, leftX, rowY, leftW, ROW_H - 2, 6.0f, bg, 0.20f * openAnim);

						Identifier localThumb = hybrid != null ? hybrid.localThumbnail(item.trackId()) : null;
						Identifier thumbToDraw = localThumb != null ? localThumb : (active ? state.albumArtTexture() : null);
						renderer.renderAlbumArt(g, thumbToDraw, leftX + 3, rowY + 2, 18, 4.0f, openAnim);
						g.drawString(font, ClarityFont.text(trimText((active ? "▶ " : "") + item.title(), leftW - 28)), leftX + 25, rowY + 2, titleColor, false);
						g.drawString(font, ClarityFont.text(trimText(item.artist(), leftW - 28)), leftX + 25, rowY + 12, subColor, false);
					}
				}
			}
			} finally {
				g.disableScissor();
			}
		}

		// Bottom-Left Wave + Quick Pill Controls Card (HIDDEN in Settings for +52px vertical room)
		MusicConfig mCfg = MusicConfig.get();
		if (activeTab != TabMode.SETTINGS) {
			int waveCardY = py + PANEL_H - 64;
			MusicConfig.TargetGrad cardGrad = mCfg.targetGrad(0);
			int cardBg = cardGrad.enabled
					? withAlpha((Math.round(cardGrad.opacity * 200) << 24) | (cardGrad.colorA & 0x00FFFFFF), openAnim)
					: withAlpha(0x26FFFFFF, openAnim);
			GlassRenderer.renderGlassPanelWithColor(g, leftX, waveCardY, leftW, 52, 12.0f, cardBg, 0.35f * openAnim);
			renderBubbleWave(g, leftX + 12, waveCardY + 8, leftW - 24, 18, smoothedWaves, openAnim);

			int pillY = waveCardY + 31;
			int pillW = (leftW - 20) / 3;
			String styleText = mCfg.hudStyle == MusicConfig.HudStyle.MINIMAL_CARD ? "Minimal" : "Vinyl";
			String volText = "Vol:" + Math.round(mCfg.volume * 100) + "%";
			String lyrText = mCfg.showLyricsInIsland ? "Lirik: ON" : "Lirik: OFF";

			renderWhitePill(g, leftX + 6, pillY, pillW, 14, styleText, inside(mouseX, mouseY, leftX + 6, pillY, pillW, 14), openAnim);
			if (editingVolume) {
				GlassRenderer.renderGlassPanelWithColor(g, leftX + 10 + pillW, pillY, pillW, 14, 7.0f, 0xFFFFFFFF, 0.55f * openAnim);
				volBox.render(g, mouseX, mouseY, partialTick);
			} else {
				renderWhitePill(g, leftX + 10 + pillW, pillY, pillW, 14, volText, inside(mouseX, mouseY, leftX + 10 + pillW, pillY, pillW, 14), openAnim);
			}
			renderWhitePill(g, leftX + 14 + pillW * 2, pillY, pillW, 14, lyrText, inside(mouseX, mouseY, leftX + 14 + pillW * 2, pillY, pillW, 14), openAnim);
		}

		// 4. Right Column: Audio Effects (if Audio EQ tab) OR Large Cover Art + Transport
		int rightX = px + panelW - rightW - 12;
		int rightH = PANEL_H - 36;
		MusicConfig.TargetGrad rCardGrad = mCfg.targetGrad(0);
		int rightBg = rCardGrad.enabled
				? withAlpha((Math.round(rCardGrad.opacity * 200) << 24) | (rCardGrad.colorA & 0x00FFFFFF), openAnim)
				: withAlpha(0x20FFFFFF, openAnim);
		GlassRenderer.renderGlassPanelWithColor(g, rightX, bodyY, rightW, rightH, 12.0f, rightBg, 0.35f * openAnim);

		if (activeTab == TabMode.AUDIO_EQ) {
			renderEqRightPanel(g, renderer, rightX, bodyY, rightH, mouseX, mouseY, titleColor, subColor);
		} else if (activeTab == TabMode.STYLE) {
			renderStyleRightPanel(g, rightX, bodyY, mouseX, mouseY, titleColor, subColor);
		} else if (activeTab == TabMode.LIVE_CHAT) {
			renderLiveChatRightPanel(g, rightX, bodyY, titleColor, subColor);
		} else if (activeTab == TabMode.SOCIABUZZ) {
			renderSociaBuzzRightPanel(g, rightX, bodyY, titleColor, subColor);
		} else if (activeTab == TabMode.SETTINGS) {
			renderSettingsRightPanel(g, rightX, bodyY, rightH, mouseX, mouseY, titleColor, subColor);
		} else {

		int coverSize = Math.max(56, Math.min(110, Math.min(rightW - 16, rightH - 64)));
		int coverX = rightX + (rightW - coverSize) / 2;
		int coverY = bodyY + 8;
		if (showRightLyrics) {
			GlassRenderer.renderGlassPanelWithColor(g, coverX, coverY, coverSize, coverSize, 10.0f,
					ClarityTheme.withAlpha(0x440D1017, openAnim), 0.25f * openAnim);
			var lyr = com.daffacandi.claritystream.client.music.core.LyricsManager.get().resolve(state);
			String curL = lyr.current().isEmpty() ? "Tidak ada lirik tersinkron" : lyr.current();
			String nextL = lyr.next();
			var cLines = font.split(ClarityFont.text(curL), Math.max(40, coverSize - 12));
			int ly = coverY + (coverSize - Math.min(4, cLines.size()) * 11) / 2;
			for (int li = 0; li < Math.min(4, cLines.size()); li++) {
				g.drawString(font, cLines.get(li), coverX + 6, ly + li * 11, 0xFFFFFFFF, false);
			}
			if (nextL != null && !nextL.isBlank()) {
				g.drawString(font, ClarityFont.text(trimText(nextL, coverSize - 12)), coverX + 6, coverY + coverSize - 14, subColor, false);
			}
		} else {
			Identifier rightCover = state.albumArtTexture();
			if (rightCover == null && manager.provider() instanceof HybridMusicProvider hRight) {
				String tid = state.trackId();
				if (tid != null && tid.startsWith("yt:")) {
					rightCover = hRight.onlineThumbnail(tid.substring(3));
				}
			}
			renderer.renderAlbumArt(g, rightCover, coverX, coverY, coverSize, 10.0f, openAnim);
		}
		// Small Cover <-> Lyrics toggle pill at top-right of cover area
		int lyrTogW = 24;
		int lyrTogX = coverX + coverSize - lyrTogW - 4;
		int lyrTogY = coverY + 4;
		boolean lyrTogHov = inside(mouseX, mouseY, lyrTogX, lyrTogY, lyrTogW, 12);
		GlassRenderer.renderGlassPanelWithColor(g, lyrTogX, lyrTogY, lyrTogW, 12, 6.0f,
				ClarityTheme.withAlpha(showRightLyrics ? 0xCC38BDF8 : (lyrTogHov ? 0xAA1E293B : 0x880B0E14), openAnim), 0.0f);
		g.drawString(font, ClarityFont.text(showRightLyrics ? "Art" : "Lyr"),
				lyrTogX + (lyrTogW - ClarityFont.width(font, showRightLyrics ? "Art" : "Lyr")) / 2, lyrTogY + 2, 0xFFFFFFFF, false);

		int metaY = coverY + coverSize + 7;
		g.drawString(font, ClarityFont.text(trimText(state.title(), rightW - 36)), rightX + 10, metaY, titleColor, false);
		g.drawString(font, ClarityFont.text(trimText(state.artist(), rightW - 18)), rightX + 10, metaY + 10, subColor, false);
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
		g.drawString(font, ClarityFont.text(elapsed), seekX, seekY + 5, subColor, false);
		g.drawString(font, ClarityFont.text(remaining), seekX + seekW - font.width(remaining), seekY + 5, subColor, false);

		// Transport Controls: |<  (Play/Pause)  >|
		int ctrlY = bodyY + rightH - 24;
		int centerX = rightX + rightW / 2;

		int playSize = 20;
		int playX = centerX - playSize / 2;
		boolean playHover = inside(mouseX, mouseY, playX, ctrlY, playSize, playSize);
		GlassRenderer.renderGlassPanelWithColor(g, playX, ctrlY, playSize, playSize, playSize * 0.5f,
				playHover ? 0xFFFFFFFF : 0xEAFFFFFF, 0.5f * openAnim);
		boolean isBuffering = (manager.provider() instanceof HybridMusicProvider hybrid) && hybrid.isBuffering();
		if (isBuffering) {
			g.drawString(font, ClarityFont.text(".."), playX + (playSize - ClarityFont.width(font, "..")) / 2, ctrlY + 6, 0xFF141820, false);
		} else {
			int pIconSz = 10;
			ClarityFont.drawIcon(g, state.playing() ? ClarityFont.ICON_PAUSE : ClarityFont.ICON_PLAY,
					playX + (playSize - pIconSz) / 2, ctrlY + (playSize - pIconSz) / 2, pIconSz, 0xFF141820);
		}

		int prevX = playX - 24;
		int nextX = playX + playSize + 8;
		int prevCol = inside(mouseX, mouseY, prevX - 4, ctrlY, 20, 20) ? 0xFFFFFFFF : titleColor;
		int nextCol = inside(mouseX, mouseY, nextX - 4, ctrlY, 20, 20) ? 0xFFFFFFFF : titleColor;
		ClarityFont.drawIcon(g, ClarityFont.ICON_SKIP_BACK, prevX - 1, ctrlY + 5, 10, prevCol);
		ClarityFont.drawIcon(g, ClarityFont.ICON_SKIP_FORWARD, nextX - 1, ctrlY + 5, 10, nextCol);
		}

		// Floating Bottom 44-Bar Waveform Player Dock (below Main Window, hidden in Settings)
		if (activeTab != TabMode.SETTINGS) {
			bottomDock.render(g, font, renderer, state, smoothedWaves,
					px, py, panelW, PANEL_H, height, mouseX, mouseY, openAnim);
		}
		// Render floating source dropdown (solid dark-glass background)
		if (activeTab == TabMode.ONLINE && isSourceDropdownOpen) {
			renderSourceDropdownPopup(g, leftX, bodyY, mouseX, mouseY, titleColor, subColor);
		}
		// Render cursor-origin liquid click ripples clipped inside the main panel
		g.enableScissor(px, py, px + panelW, py + PANEL_H);
		try {
		anim.renderRipples(g, openAnim);
		} finally {
			g.disableScissor();
		}
		// Render floating opaque dark-glass tooltip ABSOLUTELY LAST (anti-bleed-through)
		if (hoveredRailTip != null && !isSourceDropdownOpen) {
			int tw = font.width(hoveredRailTip) + 14;
			int tx = px + railW + 4;
			int ty = Math.max(py + 4, Math.min(hoveredRailY, py + PANEL_H - 18));
			// Drop shadow + crisp border + near-solid 96% dark fill
			g.fill(tx + 1, ty + 2, tx + tw + 2, ty + 16, 0x99000000);
			g.fill(tx - 1, ty - 1, tx + tw + 1, ty + 15, 0x66FFFFFF);
			g.fill(tx, ty, tx + tw, ty + 14, 0xF60B0F17);
			g.drawString(font, ClarityFont.text(hoveredRailTip), tx + 7, ty + 3, 0xFFFFFFFF, false);
		}
		} finally {
			g.pose().popMatrix();
		}
	}

	private void renderEqLeftPanel(GuiGraphics g, MusicGlassRenderer renderer, int x, int y, int titleCol, int subCol) {
		MusicConfig cfg = MusicConfig.get();
		g.drawString(font, ClarityFont.text("EQUALIZER FREKUENSI & PREAMP"), x + 2, y + 1, subCol, false);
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
		g.drawString(font, ClarityFont.text("EFEK & TAMBAHAN"), ix, y + 10, subCol, false);
		drawLabeledSlider(g, renderer, ix, y + 28, innerW, "Virtualizer 3D", Math.round(cfg.virtualizer * 100) + "%", cfg.virtualizer, titleCol, subCol);
		drawLabeledSlider(g, renderer, ix, y + 56, innerW, "Reverb / Echo", Math.round(cfg.reverb * 100) + "%", cfg.reverb, titleCol, subCol);

		String vocalLabel = cfg.vocalBoost ? "Vocal Booster: ON" : "Vocal Booster: OFF";
		renderWhitePill(g, ix, y + 92, innerW, 18, vocalLabel, inside(mx, my, ix, y + 92, innerW, 18), openAnim);

		renderWhitePill(g, ix, y + h - 28, innerW, 18, "Reset Audio EQ", inside(mx, my, ix, y + h - 28, innerW, 18), openAnim);
	}

	private void renderStyleLeftPanel(GuiGraphics g, int x, int y, int mx, int my, int titleCol, int subCol) {
		MusicConfig cfg = MusicConfig.get();
		if (cfg == null) {
			return;
		}
		String fontMode = cfg.lyricFont != null ? cfg.lyricFont : "Default";
		MusicConfig.ShadowMode shadow = cfg.lyricShadow != null ? cfg.lyricShadow : MusicConfig.ShadowMode.SOFT;

		g.drawString(font, ClarityFont.text("LYRIC STYLE & SYNC"), x + 2, y + 1, subCol, false);

		// Font Arrow Selector (< Font Name >)
		g.drawString(font, ClarityFont.text("Font"), x + 2, y + 18, titleCol, false);
		int arrowW = 16;
		int centerW = Math.max(40, leftW - 88);
		int leftArrX = x + 50;
		int centerX = leftArrX + arrowW + 2;
		int rightArrX = centerX + centerW + 2;
		renderPillTab(g, leftArrX, y + 15, arrowW, 15, "<", false,
				inside(mx, my, leftArrX, y + 15, arrowW, 15), openAnim);
		renderPillTab(g, centerX, y + 15, centerW, 15, trimText(fontMode, centerW - 8), true,
				inside(mx, my, centerX, y + 15, centerW, 15), openAnim);
		renderPillTab(g, rightArrX, y + 15, arrowW, 15, ">", false,
				inside(mx, my, rightArrX, y + 15, arrowW, 15), openAnim);

		// Shadow & Text Effect cycle (Off / Soft / Strong / Outline / Neon)
		g.drawString(font, ClarityFont.text("Efek"), x + 2, y + 40, titleCol, false);
		renderPillTab(g, x + 50, y + 37, Math.max(40, leftW - 52), 15, "Mode: " + shadow.name(), true,
				inside(mx, my, x + 50, y + 37, Math.max(40, leftW - 52), 15), openAnim);

		// All caps + Pill Opacity
		g.drawString(font, ClarityFont.text("Caps"), x + 2, y + 62, titleCol, false);
		renderPillTab(g, x + 50, y + 59, 54, 15, cfg.lyricAllCaps ? "ON" : "OFF", cfg.lyricAllCaps,
				inside(mx, my, x + 50, y + 59, 54, 15), openAnim);
		renderPillTab(g, x + 108, y + 59, Math.max(40, leftW - 110), 15, "Pill: " + Math.round(cfg.lyricBgOpacity * 100) + "%", true,
				inside(mx, my, x + 108, y + 59, Math.max(40, leftW - 110), 15), openAnim);

		// Lyric Sync Offset (-100ms / +100ms)
		g.drawString(font, ClarityFont.text("Sync"), x + 2, y + 84, titleCol, false);
		renderPillTab(g, x + 50, y + 81, 36, 15, "-100", false, inside(mx, my, x + 50, y + 81, 36, 15), openAnim);
		String offStr = (cfg.lyricOffsetMs >= 0 ? "+" : "") + cfg.lyricOffsetMs + "ms";
		g.drawString(font, ClarityFont.text(offStr), x + 90, y + 84, subCol, false);
		renderPillTab(g, x + leftW - 38, y + 81, 36, 15, "+100", false, inside(mx, my, x + leftW - 38, y + 81, 36, 15), openAnim);

		// Dynamic Island Anchor & Y-Offset (anti-overlap with WTHIT/Jade)
		g.drawString(font, ClarityFont.text("HUD"), x + 2, y + 106, titleCol, false);
		MusicConfig.LyricAnchor anch = cfg.lyricAnchor != null ? cfg.lyricAnchor : MusicConfig.LyricAnchor.TOP_CENTER;
		String anchStr = switch (anch) {
			case TOP_CENTER -> "Center";
			case TOP_LEFT -> "Left";
			case TOP_RIGHT -> "Right";
		};
		renderPillTab(g, x + 50, y + 103, 52, 15, anchStr, true, inside(mx, my, x + 50, y + 103, 52, 15), openAnim);
		renderPillTab(g, x + 106, y + 103, 22, 15, "-Y", false, inside(mx, my, x + 106, y + 103, 22, 15), openAnim);
		g.drawString(font, ClarityFont.text(cfg.lyricOffsetY + "px"), x + 131, y + 106, subCol, false);
		renderPillTab(g, x + leftW - 24, y + 103, 22, 15, "+Y", false, inside(mx, my, x + leftW - 24, y + 103, 22, 15), openAnim);
	}

	private void renderStyleRightPanel(GuiGraphics g, int x, int y, int mx, int my, int titleCol, int subCol) {
		MusicConfig cfg = MusicConfig.get();
		if (cfg == null) {
			return;
		}
		int ix = x + 10;
		int innerW = Math.max(80, rightW - 20);
		g.drawString(font, ClarityFont.text("LOOK"), ix, y + 10, subCol, false);
		g.drawString(font, ClarityFont.text("Letter color (16)"), ix, y + 24, titleCol, false);

		// 2 rows of 8 circular color dots
		int stepX = Math.max(12, innerW / 8);
		int dotSize = Math.max(10, Math.min(13, stepX - 2));
		for (int i = 0; i < LETTER_COLORS.length; i++) {
			int col = i % 8;
			int row = i / 8;
			int dx = ix + col * stepX;
			int dy = y + 40 + row * 20;
			int color = LETTER_COLORS[i];
			boolean isRgb = (color == 0);
			boolean selected = isRgb ? (cfg.lyricColor == 0) : ((cfg.lyricColor & 0x00FFFFFF) == (color & 0x00FFFFFF) && cfg.lyricColor != 0);
			boolean hover = inside(mx, my, dx, dy, dotSize, dotSize);
			if (selected || hover) {
				GlassRenderer.renderGlassPanelWithColor(g, dx - 1, dy - 1, dotSize + 2, dotSize + 2, (dotSize + 2) * 0.5f,
						selected ? 0xFFFFFFFF : 0x88FFFFFF, 0.0f);
			}
			int drawCol = isRgb ? hsvToRgb((System.currentTimeMillis() % 3000L) / 3000.0f, 0.85f, 1.0f) : color;
			GlassRenderer.renderGlassPanelWithColor(g, dx, dy, dotSize, dotSize, dotSize * 0.5f, withAlpha(drawCol, openAnim), 0.35f * openAnim);
			if (isRgb) {
				g.drawString(font, ClarityFont.text("R"), dx + 3, dy + 2, 0xFF141820, false);
			}
		}

		// Glow with the beat toggle
		g.drawString(font, ClarityFont.text("Glow with the beat"), ix, y + 92, titleCol, false);
		renderPillTab(g, ix, y + 106, innerW, 18, cfg.lyricGlowBeat ? "Glow Beat: ON" : "Glow Beat: OFF",
				cfg.lyricGlowBeat, inside(mx, my, ix, y + 106, innerW, 18), openAnim);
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

	private void renderLiveChatLeftPanel(GuiGraphics g, int x, int y, int mx, int my, int titleCol, int subCol) {
		MusicConfig cfg = MusicConfig.get();
		LiveChatManager chat = LiveChatManager.get();
		g.drawString(font, ClarityFont.text("STREAM LIVE CHAT & PERF"), x + 2, y + 1, subCol, false);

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
		String hideLabel = cfg.autoHideDisconnectedChat ? "Auto-Hide: ON" : "Auto-Hide: OFF";
		renderPillTab(g, x, y + 84, halfW, 17, hudLabel, cfg.chatEnabled, inside(mx, my, x, y + 84, halfW, 17), openAnim);
		renderPillTab(g, x + halfW + 6, y + 84, halfW, 17, hideLabel, cfg.autoHideDisconnectedChat,
				inside(mx, my, x + halfW + 6, y + 84, halfW, 17), openAnim);

		g.drawString(font, ClarityFont.text(trimText("Status: " + chat.status(), leftW - 4)), x + 2, y + 108, subCol, false);
	}

	private void renderLiveChatRightPanel(GuiGraphics g, int x, int y, int titleCol, int subCol) {
		int ix = x + 10;
		int innerW = rightW - 20;
		g.drawString(font, ClarityFont.text("LIVE CHAT PREVIEW"), ix, y + 10, subCol, false);
		List<LiveChatManager.ChatEntry> msgs = LiveChatManager.get().messages();
		if (msgs.isEmpty()) {
			g.drawString(font, ClarityFont.text("Belum ada pesan."), ix, y + 30, titleCol, false);
			g.drawString(font, ClarityFont.text("Isi channel Twitch"), ix, y + 44, subCol, false);
			g.drawString(font, ClarityFont.text("atau YT Video ID,"), ix, y + 56, subCol, false);
			g.drawString(font, ClarityFont.text("lalu klik Connect."), ix, y + 68, subCol, false);
			return;
		}
		int count = Math.min(8, msgs.size());
		int start = msgs.size() - count;
		g.enableScissor(x, y + 22, x + rightW, y + 165);
		try {
		for (int i = 0; i < count; i++) {
			LiveChatManager.ChatEntry e = msgs.get(start + i);
			String line = e.author() + ": " + e.message();
			g.drawString(font, ClarityFont.text(trimText(line, innerW)), ix, y + 26 + i * 16, titleCol, false);
		}
		} finally {
			g.disableScissor();
		}
	}

	private void updateChatPlaceholder() {
		if (chatBox == null) return;
		String hint = switch (MusicConfig.get().chatPlatform) {
			case TWITCH -> "Masukkan nama channel Twitch...";
			case YOUTUBE -> "Masukkan Video ID atau URL YouTube Live...";
			case TIKTOK -> "ws://localhost:21213/ atau @username";
		};
		chatBox.setHint(Component.literal(hint));
	}

	private void renderSociaBuzzLeftPanel(GuiGraphics g, int x, int y, int mx, int my, int titleCol, int subCol) {
		SociaBuzzManager sb = SociaBuzzManager.get();
		MusicConfig mCfg = MusicConfig.get();
		int statusCol = sb.isListening() ? 0xFF4ADE80 : 0xFFF87171;
		g.drawString(font, ClarityFont.text("SOCIABUZZ WEBHOOK"), x + 2, y + 1, subCol, false);
		String stLabel = sb.isListening() ? "● Running :21214" : "● Stopped";
		g.drawString(font, ClarityFont.text(stLabel), x + leftW - font.width(stLabel) - 2, y + 1, statusCol, false);

		int halfW = (leftW - 4) / 2;
		int thirdW = (leftW - 8) / 3;
		// Row 1: Start/Stop | Copy URL
		renderWhitePill(g, x, y + 14, halfW, 16, sb.isListening() ? "Stop Webhook" : "Start Webhook",
				inside(mx, my, x, y + 14, halfW, 16), openAnim);
		renderWhitePill(g, x + halfW + 4, y + 14, halfW, 16,
				System.currentTimeMillis() < copiedUntilMs ? "Copied!" : "Copy URL",
				inside(mx, my, x + halfW + 4, y + 14, halfW, 16), openAnim);

		// Row 2: Test Alert (+TTS) | Test MediaShare (+TTS)
		renderPillTab(g, x, y + 34, halfW, 16, "Test Alert +TTS", false,
				inside(mx, my, x, y + 34, halfW, 16), openAnim);
		renderPillTab(g, x + halfW + 4, y + 34, halfW, 16, "Test MS +TTS", sb.isMediaPlaying(),
				inside(mx, my, x + halfW + 4, y + 34, halfW, 16), openAnim);

		// Row 3: Skip MS | Pause Queue
		renderPillTab(g, x, y + 54, halfW, 16, sb.isMediaPlaying() ? "Skip MediaShare" : "Media Idle",
				sb.isMediaPlaying(), inside(mx, my, x, y + 54, halfW, 16), openAnim);
		renderPillTab(g, x + halfW + 4, y + 54, halfW, 16, sb.isQueuePaused() ? "Resume Queue" : "Pause Queue",
				sb.isQueuePaused(), inside(mx, my, x + halfW + 4, y + 54, halfW, 16), openAnim);

		// Row 4: Quick toggles Alert | MS | TTS ID
		renderPillTab(g, x, y + 74, thirdW, 15, "Alert:" + (sb.isHudEnabled() ? "ON" : "OFF"),
				sb.isHudEnabled(), inside(mx, my, x, y + 74, thirdW, 15), openAnim);
		renderPillTab(g, x + thirdW + 4, y + 74, thirdW, 15, "MS:" + (sb.isMediaShareEnabled() ? "ON" : "OFF"),
				sb.isMediaShareEnabled(), inside(mx, my, x + thirdW + 4, y + 74, thirdW, 15), openAnim);
		renderPillTab(g, x + (thirdW + 4) * 2, y + 74, thirdW, 15, "TTS:" + (mCfg.ttsEnabled ? "ON" : "OFF"),
				mCfg.ttsEnabled, inside(mx, my, x + (thirdW + 4) * 2, y + 74, thirdW, 15), openAnim);

		// Row 5: Goal Bar | Goal Pos | Goal BG
		renderPillTab(g, x, y + 93, thirdW, 15, "Goal:" + (mCfg.goalEnabled ? "ON" : "OFF"),
				mCfg.goalEnabled, inside(mx, my, x, y + 93, thirdW, 15), openAnim);
		String gPosShort = switch (mCfg.goalPosition) {
			case BOTTOM_LEFT -> "G:B-Kiri";
			case RIGHT_HOTBAR -> "G:Hotbar";
			case TOP_RIGHT -> "G:A-Knn";
			case BOTTOM_RIGHT -> "G:B-Knn";
		};
		renderWhitePill(g, x + thirdW + 4, y + 93, thirdW, 15, gPosShort,
				inside(mx, my, x + thirdW + 4, y + 93, thirdW, 15), openAnim);
		renderWhitePill(g, x + (thirdW + 4) * 2, y + 93, thirdW, 15, "Reset Goal",
				inside(mx, my, x + (thirdW + 4) * 2, y + 93, thirdW, 15), openAnim);

		// Row 6: Alert pos | MediaShare pos | Badge toggle
		renderWhitePill(g, x, y + 112, thirdW, 15, "A:" + mCfg.alertPosition.name(),
				inside(mx, my, x, y + 112, thirdW, 15), openAnim);
		renderWhitePill(g, x + thirdW + 4, y + 112, thirdW, 15, "MS:" + mCfg.mediaPosition.name().replace("TOP_", ""),
				inside(mx, my, x + thirdW + 4, y + 112, thirdW, 15), openAnim);
		renderPillTab(g, x + (thirdW + 4) * 2, y + 112, thirdW, 15, "Bdg:" + (mCfg.mediaBadgeEnabled ? (mCfg.mediaBadgeStyle == MusicConfig.BadgeStyle.CLEAN_TEXT ? "Txt" : "Pil") : "OFF"),
				mCfg.mediaBadgeEnabled, inside(mx, my, x + (thirdW + 4) * 2, y + 112, thirdW, 15), openAnim);
	}

	private void renderSociaBuzzRightPanel(GuiGraphics g, int x, int y, int titleCol, int subCol) {
		int ix = x + 10;
		int innerW = rightW - 20;
		g.drawString(font, ClarityFont.text("RIWAYAT DONASI"), ix, y + 10, subCol, false);
		List<SociaBuzzManager.DonationAlert> list = SociaBuzzManager.get().history();
		if (list.isEmpty()) {
			g.drawString(font, ClarityFont.text("Belum ada donasi."), ix, y + 30, titleCol, false);
			g.drawString(font, ClarityFont.text("Klik 'Test Alert +TTS'"), ix, y + 44, subCol, false);
			g.drawString(font, ClarityFont.text("untuk cek tampilan."), ix, y + 56, subCol, false);
			return;
		}
		int count = Math.min(8, list.size());
		int start = list.size() - count;
		g.enableScissor(x, y + 22, x + rightW, y + 178);
		try {
		for (int i = 0; i < count; i++) {
			SociaBuzzManager.DonationAlert d = list.get(start + i);
			int ry = y + 26 + i * 18;
			boolean hasVideo = d.mediaUrl() != null && !d.mediaUrl().isBlank();
			String line = (hasVideo ? "▶ " : "") + d.supporter() + " " + d.amountText();
			g.drawString(font, ClarityFont.text(trimText(line, innerW - 18)), ix, ry + 2, titleCol, false);
			g.drawString(font, ClarityFont.text("↻"), ix + innerW - 11, ry + 2, ClarityTheme.ACCENT, false);
		}
		} finally {
			g.disableScissor();
		}
	}

	private void drawLabeledSlider(GuiGraphics g, MusicGlassRenderer renderer, int x, int y, int w,
								   String label, String valueText, float norm, int titleCol, int subCol) {
		g.drawString(font, ClarityFont.text(label), x + 2, y, titleCol, false);
		g.drawString(font, ClarityFont.text(valueText), x + w - font.width(valueText) - 2, y, subCol, false);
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
		MusicConfig cfg = MusicConfig.get();
		ClarityThemeConfig tc = ClarityThemeConfig.get();
		int accRgb;
		int brdRgb;
		if (tc.dynamicEngineEnabled) {
			accRgb = DynamicColorResolver.resolve(tc.accentAndControls, 0.5f, smoothedWaves) & 0x00FFFFFF;
			brdRgb = DynamicColorResolver.resolve(tc.cardBorder, 0.5f, smoothedWaves) & 0x00FFFFFF;
		} else {
			MusicConfig.TargetGrad accG = cfg.targetGrad(5);
			MusicConfig.TargetGrad brdG = cfg.targetGrad(1);
			accRgb = (accG.enabled ? ClarityGradientTheme.sample(ClarityGradientTheme.forTarget(5), 0.5f, cfg.gradientSpeed, true) : 0xFF38BDF8) & 0x00FFFFFF;
			brdRgb = (brdG.enabled ? ClarityGradientTheme.sample(ClarityGradientTheme.forTarget(1), 0.5f, cfg.gradientSpeed, true) : 0xFFFFFFFF) & 0x00FFFFFF;
		}
		boolean customBrd = tc.dynamicEngineEnabled || cfg.targetGrad(1).enabled;
		int border = withAlpha(active ? ((0xCC << 24) | accRgb) : (hover ? ((0x77 << 24) | brdRgb) : (((customBrd ? 0x66 : 0x24) << 24) | brdRgb)), alpha);
		int bg = withAlpha(active ? ((0x38 << 24) | accRgb) : (hover ? 0x24FFFFFF : 0x14FFFFFF), alpha);
		int textCol = withAlpha(active ? 0xFFFFFFFF : (hover ? 0xFFFFFFFF : 0xFFE2E8F0), alpha);
		GlassRenderer.renderGlassPanelWithColor(g, x - 1, y - 1, w + 2, h + 2, h * 0.5f + 1.0f, border, 0.0f);
		GlassRenderer.renderGlassPanelWithColor(g, x, y, w, h, h * 0.5f, bg, 0.15f * alpha);
		g.drawString(font, ClarityFont.text(label), x + (w - font.width(label)) / 2, y + 4, textCol, false);
	}

	private void renderWhitePill(GuiGraphics g, int x, int y, int w, int h, String label, boolean hover, float alpha) {
		MusicConfig cfg = MusicConfig.get();
		ClarityThemeConfig tc = ClarityThemeConfig.get();
		int cardRgb;
		int brdRgb;
		int baseBgAlpha;
		if (tc.dynamicEngineEnabled) {
			cardRgb = DynamicColorResolver.resolve(tc.cardSurface, 0.35f, smoothedWaves) & 0x00FFFFFF;
			brdRgb = DynamicColorResolver.resolve(tc.cardBorder, 0.5f, smoothedWaves) & 0x00FFFFFF;
			baseBgAlpha = Math.round(tc.cardSurface.opacity * (hover ? 185 : 140));
		} else {
			MusicConfig.TargetGrad cardG = cfg.targetGrad(0);
			MusicConfig.TargetGrad brdG = cfg.targetGrad(1);
			cardRgb = (cardG.enabled ? ClarityGradientTheme.sample(ClarityGradientTheme.forTarget(0), 0.35f, cfg.gradientSpeed, true) : 0xFFFFFFFF) & 0x00FFFFFF;
			brdRgb = (brdG.enabled ? ClarityGradientTheme.sample(ClarityGradientTheme.forTarget(1), 0.5f, cfg.gradientSpeed, true) : 0xFFFFFFFF) & 0x00FFFFFF;
			baseBgAlpha = cardG.enabled ? Math.round(cardG.opacity * (hover ? 185 : 140)) : (hover ? 0x28 : 0x14);
		}
		boolean customBrd = tc.dynamicEngineEnabled || cfg.targetGrad(1).enabled;
		int border = withAlpha(hover ? ((0x88 << 24) | brdRgb) : (((customBrd ? 0x66 : 0x24) << 24) | brdRgb), alpha);
		int bg = withAlpha((baseBgAlpha << 24) | cardRgb, alpha);
		int textCol = withAlpha(hover ? 0xFFFFFFFF : 0xFFE2E8F0, alpha);
		GlassRenderer.renderGlassPanelWithColor(g, x - 1, y - 1, w + 2, h + 2, h * 0.5f + 1.0f, border, 0.0f);
		GlassRenderer.renderGlassPanelWithColor(g, x, y, w, h, h * 0.5f, bg, 0.15f * alpha);
		String trimmed = trimText(label, w - 6);
		g.drawString(font, ClarityFont.text(trimmed), x + (w - font.width(trimmed)) / 2, y + 3, textCol, false);
	}

	private static void renderBubbleWave(GuiGraphics g, int x, int y, int w, int h, float[] levels, float alpha) {
		int count = levels.length;
		int gap = 3;
		int barW = Math.max(3, Math.min(6, (w - gap * (count - 1)) / count));
		int totalW = count * barW + (count - 1) * gap;
		int startX = x + (w - totalW) / 2;
		ClarityGradientTheme.GradientPreset preset = ClarityGradientTheme.forTarget(5);
		float speed = MusicConfig.get().gradientSpeed;
		for (int i = 0; i < count; i++) {
			float lv = Math.max(0.12f, Math.min(1.0f, levels[i]));
			int barH = Math.max(3, Math.round(h * lv));
			int bx = startX + i * (barW + gap);
			int by = y + (h - barH) / 2;
			float t = count <= 1 ? 0.5f : (float) i / (float) (count - 1);
			int col = withAlpha(ClarityGradientTheme.sample(preset, t, speed, true), alpha);
			GlassRenderer.renderGlassPanelWithColor(g, bx, by, barW, barH, barW * 0.5f, col, 0.15f * alpha);
		}
	}

	private void triggerSearch() {
		if (searchBox == null) {
			return;
		}
		String q = searchBox.getValue().trim();
		if (q.isEmpty()) {
			searching = false;
			return;
		}
		lastSearchQuery = q;
		MusicProvider provider = MusicManager.get().provider();
		if (!(provider instanceof HybridMusicProvider hybrid)) {
			searching = false;
			return;
		}
		if (q.startsWith("http://") || q.startsWith("https://")) {
			searching = false;
			activeTab = TabMode.ONLINE;
			BubbleSfxEngine.get().play(BubbleSfxEngine.SoundType.SUCCESS);
			hybrid.playUrlDirect(q);
			return;
		}
		MusicConfig.get().addSearchHistory(q);
		final int token = ++searchSeq;
		searching = true;
		activeTab = TabMode.ONLINE;
		playlistScroll = 0;
		searchStatus = "Mencari di semua sumber...";
		try {
			hybrid.searchOnline(q, res -> {
				Runnable apply = () -> {
					if (token != searchSeq) return;
					onlineResults = res;
					if (!res.isEmpty()) {
						searching = false;
						searchStatus = "";
					}
				};
				if (minecraft != null) minecraft.execute(apply);
				else apply.run();
			}, () -> {
				Runnable done = () -> {
					if (token != searchSeq) return;
					searching = false;
					if (onlineResults.isEmpty()) {
						searchStatus = "Lagu tidak ditemukan";
					}
				};
				if (minecraft != null) minecraft.execute(done);
				else done.run();
			});
		} catch (Throwable t) {
			searching = false;
			searchStatus = "Error pencarian";
		}
		java.util.concurrent.CompletableFuture.delayedExecutor(7, java.util.concurrent.TimeUnit.SECONDS).execute(() -> {
			if (token == searchSeq && searching && minecraft != null) {
				minecraft.execute(() -> {
					if (token == searchSeq && searching) {
						searching = false;
					}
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
		double mx = event.x();
		double my = event.y();
		if (hudDragMode && event.button() == 0) {
			draggingHudNow = true;
			updateHudOffsetFromMouse(event.x(), event.y());
			return true;
		}
		if (hudDragMode && event.button() == 1) {
			hudDragMode = false;
			draggingHudNow = false;
			MusicConfig.get().save();
			return true;
		}
		if (event.button() == 0 && DynamicIslandOverlay.handleClick(mx, my, this.width)) {
			BubbleSfxEngine.get().play(BubbleSfxEngine.SoundType.CLICK);
			return true;
		}
		panelW = panelW(); leftW = leftW(panelW); rightW = rightW(panelW);
		int px = (width - panelW) / 2;
		int py = panelTop();
		int leftX = px + ClarityTheme.RAIL_W + 10;
		int bodyY = py + 24;
		if (event.button() == 0 && activeTab != TabMode.SETTINGS) {
			MusicManager dm = MusicManager.get();
			if (dm.provider() != null && bottomDock.mouseClicked(mx, my, px, py, panelW, PANEL_H, height, dm.currentState(), dm.provider())) {
				return true;
			}
		}
		if (event.button() == 0 && inside(mx, my, px, py, panelW, PANEL_H)) {
			anim.spawnRipple(mx, my, 24.0f, 0x38BDF8);
		}

		// 0. Dropdown popup intercepts ALL clicks first (anti-click-through)
		if (activeTab == TabMode.ONLINE && isSourceDropdownOpen && event.button() == 0) {
			int dropW = 46;
			int qW = 22;
			int boxW = Math.max(60, leftW - dropW - qW - 6);
			int dropX = leftX + boxW + 3;
			int popW = 128;
			int popX = Math.max(leftX, Math.min(dropX + dropW - popW, leftX + leftW - popW + 20));
			int popH = 10 * 14 + 6;
			int popY = Math.min(bodyY + 18, Math.max(4, this.height - popH - 4));
			String[] ids = { "all", "yt", "dz", "it", "js", "sc", "sp", "jm", "au", "bl" };
			for (int i = 0; i < ids.length; i++) {
				int iy = popY + 3 + i * 14;
				if (inside(mx, my, popX + 2, iy, popW - 4, 13)) {
					onlineFilter = ids[i];
					playlistScroll = 0;
					isSourceDropdownOpen = false;
					return true;
				}
			}
			isSourceDropdownOpen = false;
			return true;
		}

		if (activeTab == TabMode.ONLINE && event.button() == 0) {
			int dropW = 46;
			int qW = 22;
			int boxW = Math.max(60, leftW - dropW - qW - 6);
			if (searchBox != null && !searchBox.getValue().isEmpty()
					&& inside(mx, my, leftX + boxW - 12, bodyY + 1, 10, 14)) {
				searchBox.setValue("");
				this.setFocused(searchBox);
				searchBox.setFocused(true);
				return true;
			}
			int dropX = leftX + boxW + 3;
			if (inside(mx, my, dropX, bodyY, dropW, 16)) {
				isSourceDropdownOpen = !isSourceDropdownOpen;
				BubbleSfxEngine.get().play(isSourceDropdownOpen ? BubbleSfxEngine.SoundType.POPUP_OPEN : BubbleSfxEngine.SoundType.POPUP_CLOSE);
				return true;
			}
			if (inside(mx, my, leftX + leftW - qW, bodyY, qW, 16)) {
				triggerSearch();
				return true;
			}
			if (inside(mx, my, leftX, bodyY, boxW, 16) && searchBox != null) {
				this.setFocused(searchBox);
				searchBox.setFocused(true);
				searchBox.mouseClicked(event, doubleClick);
				return true;
			}
		}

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
		if (searchVisible && searchBox != null && activeTab == TabMode.LOCAL && inside(mx, my, leftX, bodyY, leftW - 22, 16)) {
			this.setFocused(searchBox);
			searchBox.setFocused(true);
			searchBox.mouseClicked(event, doubleClick);
			return true;
		}

		MusicManager manager = MusicManager.get();
		MusicProvider provider = manager.provider();

		// Header close button (top-right corner of window)
		int closeBtnXClick = px + panelW - 22;
		String lyrLblClick = MusicConfig.get().showLyricsInIsland ? "Lirik: ON" : "Lirik: OFF";
		int lyrWClick = font.width(lyrLblClick) + 12;
		int lyrXClick = closeBtnXClick - lyrWClick - 6;
		if (inside(mx, my, lyrXClick, py + 6, lyrWClick, 14)) {
			MusicConfig cfgL = MusicConfig.get();
			cfgL.showLyricsInIsland = !cfgL.showLyricsInIsland;
			cfgL.save();
			if (cfgL.showLyricsInIsland) {
				com.daffacandi.claritystream.client.music.core.LyricsManager.get().triggerFetchIfNeeded(MusicManager.get().currentState());
			}
			return true;
		}
		if (inside(mx, my, closeBtnXClick, py + 6, 16, 14)) {
			BubbleSfxEngine.get().play(BubbleSfxEngine.SoundType.POPUP_CLOSE);
			onClose();
			return true;
		}

		// Detached Left Icon Rail clicks (matching detached capsule)
		int railCapXClick = px - 8;
		int railCapWClick = ClarityTheme.RAIL_W - 2;
		TabMode[] railModesClick = { TabMode.ONLINE, TabMode.LOCAL, TabMode.PLAYLIST, TabMode.AUDIO_EQ, TabMode.STYLE, TabMode.LIVE_CHAT, TabMode.SOCIABUZZ, TabMode.SETTINGS };
		int railSpacingClick = Math.max(20, Math.min(25, (PANEL_H - 54) / 7));
		for (int ri = 0; ri < railModesClick.length; ri++) {
			int ry = ri < 7 ? (py + 12 + ri * railSpacingClick) : (py + PANEL_H - 28);
			if (inside(mx, my, railCapXClick + 2, ry - 2, railCapWClick - 4, 24)) {
				activeTab = railModesClick[ri];
				isSourceDropdownOpen = false;
				playlistScroll = 0;
				searchVisible = activeTab == TabMode.ONLINE;
				if (searchBox != null) searchBox.setVisible(activeTab == TabMode.ONLINE);
				if (chatBox != null) chatBox.setVisible(activeTab == TabMode.LIVE_CHAT);
				BubbleSfxEngine.get().play(BubbleSfxEngine.SoundType.TAB);
				return true;
			}
		}

		if (activeTab == TabMode.SOCIABUZZ) {
			SociaBuzzManager sb = SociaBuzzManager.get();
			MusicConfig mCfg = MusicConfig.get();
			int halfW = (leftW - 4) / 2;
			int thirdW = (leftW - 8) / 3;
			if (inside(mx, my, leftX, bodyY + 14, halfW, 16)) {
				if (sb.isListening()) sb.stopServer(); else sb.startServer();
				BubbleSfxEngine.get().play(sb.isListening() ? BubbleSfxEngine.SoundType.TOGGLE_ON : BubbleSfxEngine.SoundType.TOGGLE_OFF);
				return true;
			}
			if (inside(mx, my, leftX + halfW + 4, bodyY + 14, halfW, 16)) {
				if (minecraft != null) {
					minecraft.keyboardHandler.setClipboard(sb.webhookUrl());
					copiedUntilMs = System.currentTimeMillis() + 2000L;
				}
				BubbleSfxEngine.get().play(BubbleSfxEngine.SoundType.CLICK);
				return true;
			}
			if (inside(mx, my, leftX, bodyY + 34, halfW, 16)) {
				BubbleSfxEngine.get().play(BubbleSfxEngine.SoundType.SUCCESS);
				sb.triggerTestAlert();
				onClose();
				return true;
			}
			if (inside(mx, my, leftX + halfW + 4, bodyY + 34, halfW, 16)) {
				BubbleSfxEngine.get().play(BubbleSfxEngine.SoundType.SUCCESS);
				sb.triggerTestMediaShare();
				onClose();
				return true;
			}
			if (inside(mx, my, leftX, bodyY + 54, halfW, 16)) {
				sb.skipMediaShare();
				BubbleSfxEngine.get().play(BubbleSfxEngine.SoundType.CLICK);
				return true;
			}
			if (inside(mx, my, leftX + halfW + 4, bodyY + 54, halfW, 16)) {
				sb.toggleQueuePaused();
				BubbleSfxEngine.get().play(sb.isQueuePaused() ? BubbleSfxEngine.SoundType.TOGGLE_OFF : BubbleSfxEngine.SoundType.TOGGLE_ON);
				return true;
			}
			if (inside(mx, my, leftX, bodyY + 74, thirdW, 15)) {
				sb.toggleHud();
				BubbleSfxEngine.get().play(sb.isHudEnabled() ? BubbleSfxEngine.SoundType.TOGGLE_ON : BubbleSfxEngine.SoundType.TOGGLE_OFF);
				return true;
			}
			if (inside(mx, my, leftX + thirdW + 4, bodyY + 74, thirdW, 15)) {
				sb.toggleMediaShare();
				BubbleSfxEngine.get().play(sb.isMediaShareEnabled() ? BubbleSfxEngine.SoundType.TOGGLE_ON : BubbleSfxEngine.SoundType.TOGGLE_OFF);
				return true;
			}
			if (inside(mx, my, leftX + (thirdW + 4) * 2, bodyY + 74, thirdW, 15)) {
				mCfg.ttsEnabled = !mCfg.ttsEnabled;
				mCfg.save();
				BubbleSfxEngine.get().play(mCfg.ttsEnabled ? BubbleSfxEngine.SoundType.TOGGLE_ON : BubbleSfxEngine.SoundType.TOGGLE_OFF);
				return true;
			}
			if (inside(mx, my, leftX, bodyY + 93, thirdW, 15)) {
				mCfg.goalEnabled = !mCfg.goalEnabled;
				mCfg.save();
				BubbleSfxEngine.get().play(mCfg.goalEnabled ? BubbleSfxEngine.SoundType.TOGGLE_ON : BubbleSfxEngine.SoundType.TOGGLE_OFF);
				return true;
			}
			if (inside(mx, my, leftX + thirdW + 4, bodyY + 93, thirdW, 15)) {
				var vals = MusicConfig.GoalPosition.values();
				mCfg.goalPosition = vals[(mCfg.goalPosition.ordinal() + 1) % vals.length];
				mCfg.save();
				BubbleSfxEngine.get().play(BubbleSfxEngine.SoundType.CLICK);
				return true;
			}
			if (inside(mx, my, leftX + (thirdW + 4) * 2, bodyY + 93, thirdW, 15)) {
				mCfg.goalCurrent = 0L;
				mCfg.save();
				BubbleSfxEngine.get().play(BubbleSfxEngine.SoundType.POPUP_CLOSE);
				return true;
			}
			if (inside(mx, my, leftX, bodyY + 112, thirdW, 15)) {
				var vals = MusicConfig.AlertPosition.values();
				mCfg.alertPosition = vals[(mCfg.alertPosition.ordinal() + 1) % vals.length];
				mCfg.save();
				BubbleSfxEngine.get().play(BubbleSfxEngine.SoundType.CLICK);
				return true;
			}
			if (inside(mx, my, leftX + thirdW + 4, bodyY + 112, thirdW, 15)) {
				var vals = MusicConfig.MediaPosition.values();
				mCfg.mediaPosition = vals[(mCfg.mediaPosition.ordinal() + 1) % vals.length];
				mCfg.save();
				BubbleSfxEngine.get().play(BubbleSfxEngine.SoundType.CLICK);
				return true;
			}
			if (inside(mx, my, leftX + (thirdW + 4) * 2, bodyY + 112, thirdW, 15)) {
				if (!mCfg.mediaBadgeEnabled) {
					mCfg.mediaBadgeEnabled = true;
					mCfg.mediaBadgeStyle = MusicConfig.BadgeStyle.CLEAN_TEXT;
				} else if (mCfg.mediaBadgeStyle == MusicConfig.BadgeStyle.CLEAN_TEXT) {
					mCfg.mediaBadgeStyle = MusicConfig.BadgeStyle.GLASS_PILL;
				} else {
					mCfg.mediaBadgeEnabled = false;
				}
				mCfg.save();
				BubbleSfxEngine.get().play(mCfg.mediaBadgeEnabled ? BubbleSfxEngine.SoundType.TOGGLE_ON : BubbleSfxEngine.SoundType.TOGGLE_OFF);
				return true;
			}
			// Right panel Replay buttons
			int rightX = px + panelW - rightW - 12;
			int ix = rightX + 10;
			int innerW = rightW - 20;
			List<SociaBuzzManager.DonationAlert> list = sb.history();
			int count = Math.min(8, list.size());
			int start = list.size() - count;
			for (int i = 0; i < count; i++) {
				int ry = bodyY + 26 + i * 18;
				if (inside(mx, my, ix + innerW - 15, ry, 16, 15)) {
					BubbleSfxEngine.get().play(BubbleSfxEngine.SoundType.SUCCESS);
					sb.replayDonation(list.get(start + i));
					onClose();
					return true;
				}
			}
		} else if (activeTab == TabMode.LIVE_CHAT) {
			MusicConfig cfg = MusicConfig.get();
			int thirdW = (leftW - 8) / 3;
			int halfW = (leftW - 6) / 2;
			if (inside(mx, my, leftX, bodyY + 14, thirdW, 16)) {
				if (chatBox != null) cfg.setCurrentChatTarget(chatBox.getValue());
				cfg.chatPlatform = MusicConfig.ChatPlatform.TWITCH;
				if (chatBox != null) {
					chatBox.setValue(cfg.currentChatTarget());
					updateChatPlaceholder();
				}
				cfg.save();
				return true;
			}
			if (inside(mx, my, leftX + thirdW + 4, bodyY + 14, thirdW, 16)) {
				if (chatBox != null) cfg.setCurrentChatTarget(chatBox.getValue());
				cfg.chatPlatform = MusicConfig.ChatPlatform.YOUTUBE;
				if (chatBox != null) {
					chatBox.setValue(cfg.currentChatTarget());
					updateChatPlaceholder();
				}
				cfg.save();
				return true;
			}
			if (inside(mx, my, leftX + (thirdW + 4) * 2, bodyY + 14, thirdW, 16)) {
				if (chatBox != null) cfg.setCurrentChatTarget(chatBox.getValue());
				cfg.chatPlatform = MusicConfig.ChatPlatform.TIKTOK;
				if (chatBox != null) {
					chatBox.setValue(cfg.currentChatTarget());
					updateChatPlaceholder();
				}
				cfg.save();
				return true;
			}
			if (inside(mx, my, leftX, bodyY + 60, leftW, 17)) {
				LiveChatManager chat = LiveChatManager.get();
				if (chat.isConnected()) {
					chat.disconnect();
				} else {
					chat.connect(cfg.chatPlatform, chatBox != null ? chatBox.getValue() : cfg.currentChatTarget());
				}
				return true;
			}
			if (inside(mx, my, leftX, bodyY + 84, halfW, 17)) {
				cfg.chatEnabled = !cfg.chatEnabled;
				cfg.save();
				BubbleSfxEngine.get().play(cfg.chatEnabled ? BubbleSfxEngine.SoundType.TOGGLE_ON : BubbleSfxEngine.SoundType.TOGGLE_OFF);
				return true;
			}
			if (inside(mx, my, leftX + halfW + 6, bodyY + 84, halfW, 17)) {
				cfg.autoHideDisconnectedChat = !cfg.autoHideDisconnectedChat;
				cfg.save();
				BubbleSfxEngine.get().play(cfg.autoHideDisconnectedChat ? BubbleSfxEngine.SoundType.TOGGLE_ON : BubbleSfxEngine.SoundType.TOGGLE_OFF);
				return true;
			}
		} else if (activeTab == TabMode.STYLE) {
			MusicConfig cfg = MusicConfig.get();
			int arrowW = 16;
			int centerW = Math.max(40, leftW - 88);
			int leftArrX = leftX + 50;
			int centerX = leftArrX + arrowW + 2;
			int rightArrX = centerX + centerW + 2;
			if (inside(mx, my, leftArrX, bodyY + 15, arrowW, 15)) {
				int idx = Math.max(0, MusicConfig.LYRIC_FONTS.indexOf(cfg.lyricFont));
				cfg.lyricFont = MusicConfig.LYRIC_FONTS.get((idx - 1 + MusicConfig.LYRIC_FONTS.size()) % MusicConfig.LYRIC_FONTS.size());
				cfg.save();
				return true;
			}
			if (inside(mx, my, centerX, bodyY + 15, centerW, 15) || inside(mx, my, rightArrX, bodyY + 15, arrowW, 15)) {
				int idx = Math.max(0, MusicConfig.LYRIC_FONTS.indexOf(cfg.lyricFont));
				cfg.lyricFont = MusicConfig.LYRIC_FONTS.get((idx + 1) % MusicConfig.LYRIC_FONTS.size());
				cfg.save();
				return true;
			}
			if (inside(mx, my, leftX + 50, bodyY + 37, Math.max(40, leftW - 52), 15)) {
				MusicConfig.ShadowMode[] vals = MusicConfig.ShadowMode.values();
				MusicConfig.ShadowMode cur = cfg.lyricShadow != null ? cfg.lyricShadow : MusicConfig.ShadowMode.SOFT;
				cfg.lyricShadow = vals[(cur.ordinal() + 1) % vals.length];
				cfg.save();
				return true;
			}
			if (inside(mx, my, leftX + 50, bodyY + 59, 54, 15)) {
				cfg.lyricAllCaps = !cfg.lyricAllCaps;
				cfg.save();
				return true;
			}
			if (inside(mx, my, leftX + 108, bodyY + 59, Math.max(40, leftW - 110), 15)) {
				cfg.lyricBgOpacity = cfg.lyricBgOpacity + 0.15f > 1.01f ? 0.25f : Math.min(1.0f, cfg.lyricBgOpacity + 0.15f);
				cfg.save();
				return true;
			}
			if (inside(mx, my, leftX + 50, bodyY + 81, 36, 15)) {
				cfg.lyricOffsetMs = Math.max(-2000L, cfg.lyricOffsetMs - 100L);
				cfg.save();
				return true;
			}
			if (inside(mx, my, leftX + leftW - 38, bodyY + 81, 36, 15)) {
				cfg.lyricOffsetMs = Math.min(2000L, cfg.lyricOffsetMs + 100L);
				cfg.save();
				return true;
			}
			if (inside(mx, my, leftX + 50, bodyY + 103, 52, 15)) {
				MusicConfig.LyricAnchor[] vals = MusicConfig.LyricAnchor.values();
				MusicConfig.LyricAnchor cur = cfg.lyricAnchor != null ? cfg.lyricAnchor : MusicConfig.LyricAnchor.TOP_CENTER;
				cfg.lyricAnchor = vals[(cur.ordinal() + 1) % vals.length];
				cfg.save();
				return true;
			}
			if (inside(mx, my, leftX + 106, bodyY + 103, 22, 15)) {
				cfg.lyricOffsetY = Math.max(4, cfg.lyricOffsetY - 4);
				cfg.save();
				return true;
			}
			if (inside(mx, my, leftX + leftW - 24, bodyY + 103, 22, 15)) {
				cfg.lyricOffsetY = Math.min(160, cfg.lyricOffsetY + 4);
				cfg.save();
				return true;
			}

			int rightX = px + panelW - rightW - 12;
			int ix = rightX + 10;
			int innerW = Math.max(80, rightW - 20);
			int stepX = Math.max(12, innerW / 8);
			int dotSize = Math.max(10, Math.min(13, stepX - 2));
			for (int i = 0; i < LETTER_COLORS.length; i++) {
				int col = i % 8;
				int row = i / 8;
				int dx = ix + col * stepX;
				int dy = bodyY + 40 + row * 20;
				if (inside(mx, my, dx - 1, dy - 1, dotSize + 2, dotSize + 2)) {
					cfg.lyricColor = LETTER_COLORS[i];
					cfg.save();
					return true;
				}
			}
			if (inside(mx, my, ix, bodyY + 106, innerW, 18)) {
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
			int rightH = PANEL_H - 36;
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
		} else if (activeTab == TabMode.SETTINGS) {
			if (handleSettingsClick(mx, my, px, leftX, bodyY)) {
				return true;
			}
		} else if (activeTab == TabMode.PLAYLIST) {
			HybridMusicProvider hybrid = (provider instanceof HybridMusicProvider h) ? h : null;
			int half = (leftW - 4) / 2;
			if (inside(mx, my, leftX, bodyY, half, 16)) {
				playlistQueueView = false;
				playlistScroll = 0;
				return true;
			}
			if (inside(mx, my, leftX + half + 4, bodyY, half, 16)) {
				playlistQueueView = true;
				playlistScroll = 0;
				return true;
			}
			int listY = bodyY + 21;
			int listH = Math.max(ROW_H, (py + PANEL_H - 68) - listY);
			int visibleRows = Math.max(1, listH / ROW_H);
			if (!playlistQueueView) {
				List<MusicConfig.SavedTrack> favs = MusicConfig.get().favorites;
				for (int i = 0; i < visibleRows; i++) {
					int idx = playlistScroll + i;
					if (idx >= favs.size()) break;
					int rowY = listY + i * ROW_H;
					if (!inside(mx, my, leftX, rowY, leftW, ROW_H - 2)) continue;
					MusicConfig.SavedTrack fav = favs.get(idx);
					int plusX = leftX + leftW - 26;
					int heartX = leftX + leftW - 13;
					if (inside(mx, my, heartX, rowY, 13, ROW_H)) {
						MusicConfig.get().toggleFavorite(fav);
						return true;
					}
					if (inside(mx, my, plusX, rowY, 13, ROW_H) && hybrid != null) {
						hybrid.addOnlineToQueue(new OnlineMusicProvider.SearchResult(
								fav.id, fav.providerId, fav.badgeCode, fav.badgeColor,
								fav.title, fav.artist, fav.url, fav.durationMs));
						lastQueuedFeedback = "+ Antrian: " + fav.title;
						queuedFeedbackUntilMs = System.currentTimeMillis() + 2000L;
						return true;
					}
					if (hybrid != null) {
						hybrid.playFavorite(fav);
					}
					return true;
				}
			} else if (hybrid != null) {
				List<OnlineMusicProvider.SearchResult> qItems = hybrid.onlineQueue();
				if (!qItems.isEmpty() && inside(mx, my, leftX + leftW - 40, bodyY + 2, 38, 12)) {
					hybrid.clearQueue();
					playlistScroll = 0;
					return true;
				}
				for (int i = 0; i < visibleRows; i++) {
					int idx = playlistScroll + i;
					if (idx >= qItems.size()) break;
					int rowY = listY + i * ROW_H;
					if (!inside(mx, my, leftX, rowY, leftW, ROW_H - 2)) continue;
					if (inside(mx, my, leftX + leftW - 14, rowY, 14, ROW_H)) {
						hybrid.removeFromQueue(idx);
						return true;
					}
					hybrid.playQueueIndex(idx);
					return true;
				}
			}
		} else {
			// Retry button in empty error state
			if (activeTab == TabMode.ONLINE && retryBtnVisible && inside(mx, my, retryBtnX, retryBtnY, retryBtnW, retryBtnH)) {
				triggerSearch();
				return true;
			}
			// Search icon / Go button for LOCAL tab
			if (activeTab == TabMode.LOCAL && inside(mx, my, leftX + leftW - 18, bodyY, 18, 16)) {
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
			int errOffsetClick = 0;
			String errClick = manager.currentState().errorMessage();
			if (errClick != null && !errClick.isBlank()) {
				int lines = Math.min(2, font.split(Component.literal("Error: " + errClick), Math.max(60, leftW - 6)).size());
				errOffsetClick = lines * 10 + 3;
			}
			int listY = bodyY + 21 + errOffsetClick;
			int waveCardYClick = py + PANEL_H - 64;
			int listHClick = Math.max(ROW_H, (waveCardYClick - 4) - listY);
			int visibleRowsClick = Math.max(1, listHClick / ROW_H);
			List<OnlineMusicProvider.SearchResult> shownClick = filteredOnlineResults();
			for (int i = 0; i < visibleRowsClick; i++) {
				int idx = playlistScroll + i;
				int rowY = listY + i * ROW_H;
				if (!inside(mx, my, leftX, rowY, leftW, ROW_H - 2)) {
					continue;
				}
				if (activeTab == TabMode.ONLINE && idx < shownClick.size() && provider instanceof HybridMusicProvider hybrid) {
					OnlineMusicProvider.SearchResult clickedItem = shownClick.get(idx);
					int plusX = leftX + leftW - 26;
					int heartX = leftX + leftW - 13;
					if (inside(mx, my, heartX, rowY, 13, ROW_H)) {
						boolean added = MusicConfig.get().toggleFavorite(new MusicConfig.SavedTrack(
								clickedItem.id(), clickedItem.providerId(), clickedItem.badgeCode(), clickedItem.badgeColor(),
								clickedItem.title(), clickedItem.artist(), clickedItem.url(), clickedItem.durationMs()));
						BubbleSfxEngine.get().play(added ? BubbleSfxEngine.SoundType.SUCCESS : BubbleSfxEngine.SoundType.TOGGLE_OFF);
						return true;
					}
					if (inside(mx, my, plusX, rowY, 13, ROW_H)) {
						hybrid.addOnlineToQueue(clickedItem);
						BubbleSfxEngine.get().play(BubbleSfxEngine.SoundType.SUCCESS);
						lastQueuedFeedback = "+ Antrian: " + clickedItem.title();
						queuedFeedbackUntilMs = System.currentTimeMillis() + 2000L;
						return true;
					}
					int realIdx = onlineResults.indexOf(clickedItem);
					if (realIdx >= 0) {
						hybrid.playOnlineResult(realIdx);
					}
					return true;
				}
				if (activeTab == TabMode.LOCAL && provider != null) {
					if (provider instanceof HybridMusicProvider hybrid) {
						if (idx < hybrid.localPlaylist().size()) {
							hybrid.switchToLocalTrack(idx);
							return true;
						}
					} else if (idx < manager.currentState().playlist().size()) {
						provider.selectTrack(idx);
						return true;
					}
				}
			}
		}

		// Bottom-left quick pills: Style | Vol | Lyrics (hidden on Settings tab)
		if (activeTab != TabMode.SETTINGS) {
			int waveCardY = py + PANEL_H - 64;
			int pillY = waveCardY + 31;
			int pillW = (leftW - 20) / 3;
			if (inside(mx, my, leftX + 6, pillY, pillW, 14)) {
				MusicConfig cfg = MusicConfig.get();
				cfg.hudStyle = (cfg.hudStyle == MusicConfig.HudStyle.VINYL_WAVE)
						? MusicConfig.HudStyle.MINIMAL_CARD
						: MusicConfig.HudStyle.VINYL_WAVE;
				cfg.save();
				BubbleSfxEngine.get().play(BubbleSfxEngine.SoundType.CLICK);
				return true;
			}
			if (inside(mx, my, leftX + 10 + pillW, pillY, pillW, 14)) {
				editingVolume = true;
				volBox.setValue(String.valueOf(Math.round(MusicConfig.get().volume * 100)));
				volBox.setVisible(true);
				volBox.setFocused(true);
				volBox.moveCursorToEnd(false);
				BubbleSfxEngine.get().play(BubbleSfxEngine.SoundType.CLICK);
				return true;
			}
			if (inside(mx, my, leftX + 14 + pillW * 2, pillY, pillW, 14)) {
				MusicConfig cfg = MusicConfig.get();
				cfg.showLyricsInIsland = !cfg.showLyricsInIsland;
				cfg.save();
				if (cfg.showLyricsInIsland) {
					com.daffacandi.claritystream.client.music.core.LyricsManager.get().triggerFetchIfNeeded(MusicManager.get().currentState());
				}
				BubbleSfxEngine.get().play(cfg.showLyricsInIsland ? BubbleSfxEngine.SoundType.TOGGLE_ON : BubbleSfxEngine.SoundType.TOGGLE_OFF);
				return true;
			}
		}

		if (provider == null) {
			return false;
		}

		// Right column Cover <-> Lyrics toggle click
		int rightX = px + panelW - rightW - 12;
		int rightH = PANEL_H - 36;
		int coverSizeClick = Math.max(56, Math.min(110, Math.min(rightW - 16, rightH - 64)));
		int coverXClick = rightX + (rightW - coverSizeClick) / 2;
		int coverYClick = bodyY + 8;
		if (activeTab != TabMode.SETTINGS && inside(mx, my, coverXClick + coverSizeClick - 28, coverYClick + 4, 24, 12)) {
			showRightLyrics = !showRightLyrics;
			BubbleSfxEngine.get().play(showRightLyrics ? BubbleSfxEngine.SoundType.TOGGLE_ON : BubbleSfxEngine.SoundType.TOGGLE_OFF);
			return true;
		}
		int metaYClick = coverYClick + coverSizeClick + 7;
		int seekX = rightX + 10;
		int seekY = metaYClick + 23;
		int seekW = rightW - 20;
		if (activeTab != TabMode.SETTINGS && inside(mx, my, seekX, seekY - 5, seekW, 13)) {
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

	private static long lastEqSaveMs = 0L;

	private static void applyEqDrag(int index, double mx, int barX, int barW) {
		float ratio = (float) Math.max(0.0, Math.min(1.0, (mx - barX) / barW));
		BubbleSfxEngine.get().playSliderTick(ratio);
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
		if (bottomDock.isDragging() && MusicManager.get().provider() != null) {
			bottomDock.mouseDragged(event.x(), MusicManager.get().currentState(), MusicManager.get().provider());
			return true;
		}
		if (colorWheel.isDragging() && activeTab == TabMode.SETTINGS && settingsCat == 0) {
			int rightX = px + panelW - rightW - 12;
			int bodyY = panelTop() + 24;
			int wheelSize = Math.max(56, Math.min(82, rightW - 34));
			int wheelX = rightX + (rightW - wheelSize) / 2;
			int wheelY = bodyY + 20;
			long win = minecraft.getWindow().handle();
			boolean shift = GLFW.glfwGetKey(win, GLFW.GLFW_KEY_LEFT_SHIFT) == GLFW.GLFW_PRESS
					|| GLFW.glfwGetKey(win, GLFW.GLFW_KEY_RIGHT_SHIFT) == GLFW.GLFW_PRESS;
			if (colorWheel.mouseDragged(event.x(), event.y(), wheelX, wheelY, wheelSize, wheelStops, shift)) {
				MusicConfig cfg = MusicConfig.get();
				var tg = cfg.targetGrad(cfg.colorWheelTarget);
				tg.enabled = true;
				tg.colorA = wheelStops[0];
				tg.colorB = wheelStops[1];
				tg.colorC = wheelStops[2];
				cfg.useCustomGradient = true;
				cfg.customColorA = wheelStops[0];
				cfg.customColorB = wheelStops[1];
				cfg.customColorC = wheelStops[2];
				return true;
			}
		}
		if (draggingEqIndex >= 0) {
			if (draggingEqIndex < 5) {
				applyEqDrag(draggingEqIndex, event.x(), px + ClarityTheme.RAIL_W + 12, leftW - 4);
			} else {
				int rightX = px + panelW - rightW - 12;
				applyEqDrag(draggingEqIndex, event.x(), rightX + 12, rightW - 24);
			}
			return true;
		}
		if (draggingHudNow) {
			updateHudOffsetFromMouse(event.x(), event.y());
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
		bottomDock.mouseReleased();
		if (colorWheel.mouseReleased()) {
			MusicConfig cfg = MusicConfig.get();
			var tg = cfg.targetGrad(cfg.colorWheelTarget);
			tg.enabled = true;
			tg.colorA = wheelStops[0];
			tg.colorB = wheelStops[1];
			tg.colorC = wheelStops[2];
			cfg.useCustomGradient = true;
			cfg.customColorA = wheelStops[0];
			cfg.customColorB = wheelStops[1];
			cfg.customColorC = wheelStops[2];
			cfg.save();
		}
		if (draggingHudNow) {
			draggingHudNow = false;
			MusicConfig.get().save();
		}
		draggingSeek = false;
		draggingEqIndex = -1;
		return super.mouseReleased(event);
	}

	@Override
	public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
		if (activeTab == TabMode.ONLINE && isSourceDropdownOpen) {
			return true;
		}
		if (activeTab == TabMode.AUDIO_EQ) {
			return false;
		}
		if (activeTab == TabMode.SETTINGS) {
			int leftXScroll = (width - panelW()) / 2 + ClarityTheme.RAIL_W + 10;
			if (mouseX >= leftXScroll + 86) {
				if (scrollY < 0) settingsOptScroll = Math.min(80, settingsOptScroll + 16);
				else if (scrollY > 0) settingsOptScroll = Math.max(0, settingsOptScroll - 16);
			} else {
				int maxCatScroll = Math.max(0, SETTINGS_CATEGORIES.length - 10);
				if (scrollY < 0) settingsCatScroll = Math.min(maxCatScroll, settingsCatScroll + 1);
				else if (scrollY > 0) settingsCatScroll = Math.max(0, settingsCatScroll - 1);
			}
			return true;
		}
		int localTotal = (MusicManager.get().provider() instanceof HybridMusicProvider hybrid)
				? hybrid.localPlaylist().size()
				: MusicManager.get().currentState().playlist().size();
		int total;
		if (activeTab == TabMode.PLAYLIST) {
			if (!playlistQueueView) {
				total = MusicConfig.get().favorites.size();
			} else {
				total = (MusicManager.get().provider() instanceof HybridMusicProvider h) ? h.onlineQueue().size() : 0;
			}
		} else {
			total = activeTab == TabMode.ONLINE ? filteredOnlineResults().size() : localTotal;
		}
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
		if (activeTab == TabMode.ONLINE && isSourceDropdownOpen && event.key() == GLFW.GLFW_KEY_ESCAPE) {
			isSourceDropdownOpen = false;
			return true;
		}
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
		if ((activeTab == TabMode.ONLINE || searchVisible) && searchBox != null && searchBox.isFocused()) {
			if (event.key() == GLFW.GLFW_KEY_ENTER || event.key() == GLFW.GLFW_KEY_KP_ENTER) {
				triggerSearch();
				return true;
			}
			if (searchBox.keyPressed(event) || event.key() == GLFW.GLFW_KEY_BACKSPACE || event.key() == GLFW.GLFW_KEY_DELETE) {
				return true;
			}
		}
		if (event.key() == GLFW.GLFW_KEY_ESCAPE) {
			onClose();
			return true;
		}
		return super.keyPressed(event);
	}

	@Override
	public boolean charTyped(net.minecraft.client.input.CharacterEvent event) {
		if ((activeTab == TabMode.ONLINE || searchVisible) && searchBox != null && searchBox.isFocused() && searchBox.charTyped(event)) {
			return true;
		}
		return super.charTyped(event);
	}

	private static void applySeekAt(double mx, int barX, int barW, TrackState state, MusicProvider provider) {
		if (state.durationMs() <= 0L) {
			return;
		}
		float ratio = (float) Math.max(0.0, Math.min(1.0, (mx - barX) / barW));
		provider.seekTo((long) (state.durationMs() * ratio));
	}

	private List<OnlineMusicProvider.SearchResult> filteredOnlineResults() {
		if ("all".equals(onlineFilter)) {
			return onlineResults;
		}
		List<OnlineMusicProvider.SearchResult> filtered = new java.util.ArrayList<>();
		for (OnlineMusicProvider.SearchResult r : onlineResults) {
			if (onlineFilter.equals(r.providerId())) {
				filtered.add(r);
			}
		}
		return filtered;
	}

	private void renderSettingsLeftPanel(GuiGraphics g, int x, int y, int mx, int my, int titleCol, int subCol) {
		MusicConfig mCfg = MusicConfig.get();
		GlassConfig gCfg = GlassConfig.get();

		// Sub-nav (left 82px) for 12 categories — zero truncation + hover SFX
		int navW = 82;
		int navRowH = 16;
		int visibleCats = 10;
		int hovCatNow = -1;
		g.enableScissor(x, y, x + navW, y + visibleCats * navRowH);
		try {
		for (int i = 0; i < visibleCats; i++) {
			int ci = settingsCatScroll + i;
			if (ci >= SETTINGS_CATEGORIES.length) break;
			int ry = y + i * navRowH;
			boolean sel = ci == settingsCat;
			boolean hov = inside(mx, my, x, ry, navW - 2, navRowH - 1);
			if (hov) hovCatNow = ci;
			MusicConfig.TargetGrad accG = mCfg.targetGrad(5);
			int accCol = accG.enabled
					? ClarityGradientTheme.sample(ClarityGradientTheme.forTarget(5), 0.5f, mCfg.gradientSpeed, true)
					: ClarityTheme.ACCENT;
			if (sel) {
				GlassRenderer.renderGlassPanelWithColor(g, x, ry, navW - 2, navRowH - 2, 5.0f,
						ClarityTheme.withAlpha((0x38 << 24) | (accCol & 0x00FFFFFF), openAnim), 0.1f * openAnim);
				g.fill(x + 1, ry + 3, x + 3, ry + navRowH - 5, ClarityTheme.withAlpha(accCol, openAnim));
			} else if (hov) {
				GlassRenderer.renderGlassPanelWithColor(g, x, ry, navW - 2, navRowH - 2, 5.0f,
						ClarityTheme.withAlpha(ClarityTheme.CARD_HOVER, openAnim), 0.0f);
			}
			g.drawString(font, ClarityFont.text(trimText(SETTINGS_CATEGORIES[ci], navW - 8)), x + 6, ry + 3,
					sel ? ClarityTheme.TEXT_PRIMARY : (hov ? titleCol : subCol), false);
		}
		} finally {
			g.disableScissor();
		}
		if (hovCatNow != lastHoveredSettingsCat) {
			lastHoveredSettingsCat = hovCatNow;
			if (hovCatNow >= 0) BubbleSfxEngine.get().play(BubbleSfxEngine.SoundType.HOVER);
		}

		// Options canvas (right of sub-nav) with vertical scroll support
		int ox = x + navW + 4;
		int ow = Math.max(80, leftW - navW - 4);
		int half = (ow - 4) / 2;
		int optH = Math.max(120, PANEL_H - 36);
		int yOrig = y;
		g.enableScissor(ox - 2, yOrig, ox + ow + 2, yOrig + optH);
		try {
		y = yOrig - settingsOptScroll;
		String header = SETTINGS_CATEGORIES[settingsCat].toUpperCase(java.util.Locale.ROOT);
		g.drawString(font, ClarityFont.text(trimText(header, ow)), ox + 2, y + 1, ClarityTheme.ACCENT, false);

		switch (settingsCat) {
			case 0 -> { // Tema & Gradasi (Per-Target 2-Color Wheel Binding)
				String targetName = MusicConfig.COLOR_TARGET_NAMES[mCfg.colorWheelTarget];
				MusicConfig.TargetGrad tg = mCfg.targetGrad(mCfg.colorWheelTarget);
				renderPillTab(g, ox, y + 14, ow, 16, "Target: " + targetName, tg.enabled, inside(mx, my, ox, y + 14, ow, 16), openAnim);
				String[] gradModes = { "Solid (1)", "2-Stop (2)", "Flow A↔B" };
				renderWhitePill(g, ox, y + 34, ow - 38, 16, "Mode: " + gradModes[tg.mode % 3], inside(mx, my, ox, y + 34, ow - 38, 16), openAnim);
				renderWhitePill(g, ox + ow - 34, y + 34, 34, 16, "⇄A/B", inside(mx, my, ox + ow - 34, y + 34, 34, 16), openAnim);
				drawSettingsStepper(g, ox, y + 54, ow, "Opacity", Math.round(tg.opacity * 100) + "%", mx, my, titleCol, subCol);
				drawSettingsStepper(g, ox, y + 74, ow, "Speed", String.format(java.util.Locale.ROOT, "%.1fx", mCfg.gradientSpeed), mx, my, titleCol, subCol);
				renderWhitePill(g, ox, y + 96, ow, 16, "Teks Gradasi: " + (mCfg.gradientTextEnabled ? "ON" : "OFF"), inside(mx, my, ox, y + 96, ow, 16), openAnim);
				renderWhitePill(g, ox, y + 116, ow, 16, "Preset: " + trimText(mCfg.gradientPreset, ow - 44), inside(mx, my, ox, y + 116, ow, 16), openAnim);
				renderPillTab(g, ox, y + 136, ow, 16, "Acak 2-Warna", false, inside(mx, my, ox, y + 136, ow, 16), openAnim);
				// 5 Real Theme Presets (wired directly to ClarityThemeConfig.SOLID_PRESETS)
				ClarityThemeConfig tc = ClarityThemeConfig.get();
				int qW = (ow - 4) / 2;
				renderPillTab(g, ox, y + 158, qW, 15, "Frosted Blur", "frosted_blur".equals(tc.activePresetId),
						inside(mx, my, ox, y + 158, qW, 15), openAnim);
				renderPillTab(g, ox + qW + 4, y + 158, qW, 15, "Catppuccin", "catppuccin_mocha".equals(tc.activePresetId),
						inside(mx, my, ox + qW + 4, y + 158, qW, 15), openAnim);
				renderPillTab(g, ox, y + 176, qW, 15, "Nord Frost", "nord_frost".equals(tc.activePresetId),
						inside(mx, my, ox, y + 176, qW, 15), openAnim);
				renderPillTab(g, ox + qW + 4, y + 176, qW, 15, "Tokyo Night", "tokyo_night".equals(tc.activePresetId),
						inside(mx, my, ox + qW + 4, y + 176, qW, 15), openAnim);
				renderPillTab(g, ox, y + 194, ow, 15, "RGB Ambient", "rgb_ambient".equals(tc.activePresetId),
						inside(mx, my, ox, y + 194, ow, 15), openAnim);
			}
			case 1 -> { // Kaca & Font
				drawSettingsStepper(g, ox, y + 14, ow, "Opasitas", Math.round(gCfg.opacity * 100) + "%", mx, my, titleCol, subCol);
				drawSettingsStepper(g, ox, y + 34, ow, "Blur", Math.round(gCfg.blurRadius) + "", mx, my, titleCol, subCol);
				drawSettingsStepper(g, ox, y + 54, ow, "Radius", Math.round(gCfg.cornerRadius) + "px", mx, my, titleCol, subCol);
				renderWhitePill(g, ox, y + 74, ow, 16, "Font: " + trimText(mCfg.lyricFont, ow - 34), inside(mx, my, ox, y + 74, ow, 16), openAnim);
			}
			case 2 -> { // Animasi
				renderWhitePill(g, ox, y + 14, ow, 16, "Kualitas: " + (mCfg.performanceMode ? "Ringan (FPS)" : "Ultra (Blur)"), inside(mx, my, ox, y + 14, ow, 16), openAnim);
				renderWhitePill(g, ox, y + 34, ow, 16, "Dim Menu: " + (mCfg.dimInMenus ? "ON" : "OFF"), inside(mx, my, ox, y + 34, ow, 16), openAnim);
				renderWhitePill(g, ox, y + 54, ow, 16, "Smooth UI: " + (gCfg.smoothTransition ? "ON" : "OFF"), inside(mx, my, ox, y + 54, ow, 16), openAnim);
				renderWhitePill(g, ox, y + 74, ow, 16, "Beat Glow: " + (mCfg.lyricGlowBeat ? "ON" : "OFF"), inside(mx, my, ox, y + 74, ow, 16), openAnim);
			}
			case 3 -> { // Bubble SFX
				renderWhitePill(g, ox, y + 14, half, 16, "SFX: " + (mCfg.uiBubbleSfx ? "ON" : "OFF"), inside(mx, my, ox, y + 14, half, 16), openAnim);
				renderWhitePill(g, ox + half + 4, y + 14, half, 16, "Hover: " + (mCfg.uiHoverSfx ? "ON" : "OFF"), inside(mx, my, ox + half + 4, y + 14, half, 16), openAnim);
				drawSettingsStepper(g, ox, y + 34, ow, "Volume", Math.round(mCfg.uiSfxVolume * 100) + "%", mx, my, titleCol, subCol);
				drawSettingsStepper(g, ox, y + 54, ow, "Speed", String.format(java.util.Locale.ROOT, "%.2fx", mCfg.bubbleSpeed), mx, my, titleCol, subCol);
				drawSettingsStepper(g, ox, y + 74, ow, "Pitch", (mCfg.bubblePitchShift >= 0 ? "+" : "") + mCfg.bubblePitchShift, mx, my, titleCol, subCol);
				renderWhitePill(g, ox, y + 96, ow, 16, "Test Bubble Pop", inside(mx, my, ox, y + 96, ow, 16), openAnim);
			}
			case 4 -> { // Online
				String resMode = (mCfg.resolverApiUrl != null && !mCfg.resolverApiUrl.isBlank()) ? "Cloud API" : "Lokal + Cache";
				g.drawString(font, ClarityFont.text("Mode: " + resMode), ox + 2, y + 18, 0xFF4ADE80, false);
				g.drawString(font, ClarityFont.text("Cache: " + formatCacheSizeMb()), ox + 2, y + 34, subCol, false);
				renderWhitePill(g, ox, y + 54, ow, 16, "Hapus Cache Disk", inside(mx, my, ox, y + 54, ow, 16), openAnim);
				g.drawString(font, ClarityFont.text("Auto-fallback YT/JS/SC"), ox + 2, y + 78, subCol, false);
			}
			case 5 -> { // Lokal
				g.drawString(font, ClarityFont.text("Folder: " + trimText(mCfg.musicFolder, ow - 44)), ox + 2, y + 18, titleCol, false);
				g.drawString(font, ClarityFont.text("Format: .ogg/.wav/.mp3"), ox + 2, y + 34, subCol, false);
				renderWhitePill(g, ox, y + 54, ow, 16, "Buka Folder Musik", inside(mx, my, ox, y + 54, ow, 16), openAnim);
			}
			case 6 -> { // Playlist
				renderWhitePill(g, ox, y + 14, ow, 16, "Shuffle: " + (mCfg.shuffleEnabled ? "ON" : "OFF"), inside(mx, my, ox, y + 14, ow, 16), openAnim);
				renderWhitePill(g, ox, y + 34, ow, 16, "Repeat: " + mCfg.repeatMode.name(), inside(mx, my, ox, y + 34, ow, 16), openAnim);
				g.drawString(font, ClarityFont.text("Favorit: " + mCfg.favorites.size() + " lagu"), ox + 2, y + 58, subCol, false);
				g.drawString(font, ClarityFont.text("Riwayat: " + mCfg.playHistory.size() + " lagu"), ox + 2, y + 74, subCol, false);
			}
			case 7 -> { // EQ & DSP
				renderWhitePill(g, ox, y + 14, ow, 16, "Preset: " + mCfg.eqPreset, inside(mx, my, ox, y + 14, ow, 16), openAnim);
				renderWhitePill(g, ox, y + 34, ow, 16, "Auto-Duck: " + (mCfg.autoDucking ? "ON" : "OFF"), inside(mx, my, ox, y + 34, ow, 16), openAnim);
				renderWhitePill(g, ox, y + 54, ow, 16, "Vocal Boost: " + (mCfg.vocalBoost ? "ON" : "OFF"), inside(mx, my, ox, y + 54, ow, 16), openAnim);
				drawSettingsStepper(g, ox, y + 74, ow, "Preamp", formatDb(mCfg.preampDb), mx, my, titleCol, subCol);
			}
			case 8 -> { // HUD & Lirik
				renderWhitePill(g, ox, y + 14, half, 16, "HUD: " + (mCfg.showNowPlayingHud ? "ON" : "OFF"), inside(mx, my, ox, y + 14, half, 16), openAnim);
				renderWhitePill(g, ox + half + 4, y + 14, half, 16, "Lirik: " + (mCfg.showLyricsInIsland ? "ON" : "OFF"), inside(mx, my, ox + half + 4, y + 14, half, 16), openAnim);
				renderWhitePill(g, ox, y + 34, ow, 16, "Posisi: " + mCfg.corner.name().replace('_', ' '), inside(mx, my, ox, y + 34, ow, 16), openAnim);
				drawSettingsStepper(g, ox, y + 54, ow, "Offset X", mCfg.offsetX + "px", mx, my, titleCol, subCol);
				drawSettingsStepper(g, ox, y + 74, ow, "Offset Y", mCfg.offsetY + "px", mx, my, titleCol, subCol);
				drawSettingsStepper(g, ox, y + 94, ow, "Ukuran", Math.round(mCfg.hudScale * 100) + "%", mx, my, titleCol, subCol);
				renderWhitePill(g, ox, y + 116, half, 16, "F3 Hide: " + (mCfg.hideInF3 ? "ON" : "OFF"), inside(mx, my, ox, y + 116, half, 16), openAnim);
				renderWhitePill(g, ox + half + 4, y + 116, half, 16, hudDragMode ? "Selesai" : "Geser HUD", inside(mx, my, ox + half + 4, y + 116, half, 16), openAnim);
			}
			case 9 -> { // Live Chat
				renderWhitePill(g, ox, y + 14, ow, 16, "Auto-Hide Idle: " + (mCfg.autoHideDisconnectedChat ? "ON" : "OFF"), inside(mx, my, ox, y + 14, ow, 16), openAnim);
				renderWhitePill(g, ox, y + 34, ow, 16, "Song Req (!sr): " + (mCfg.chatSongRequestEnabled ? "ON" : "OFF"), inside(mx, my, ox, y + 34, ow, 16), openAnim);
				renderWhitePill(g, ox, y + 54, ow, 16, "Platform: " + mCfg.chatPlatform.name(), inside(mx, my, ox, y + 54, ow, 16), openAnim);
			}
			case 10 -> { // SociaBuzz
				renderWhitePill(g, ox, y + 14, half, 16, "TTS ID: " + (mCfg.ttsEnabled ? "ON" : "OFF"), inside(mx, my, ox, y + 14, half, 16), openAnim);
				renderWhitePill(g, ox + half + 4, y + 14, half, 16, "Goal: " + (mCfg.goalEnabled ? "ON" : "OFF"), inside(mx, my, ox + half + 4, y + 14, half, 16), openAnim);
				drawSettingsStepper(g, ox, y + 34, ow, "TTS Vol", Math.round(mCfg.ttsVolume * 100) + "%", mx, my, titleCol, subCol);
				drawSettingsStepper(g, ox, y + 54, ow, "Skala MS", Math.round(mCfg.mediaScale * 100) + "%", mx, my, titleCol, subCol);
				renderWhitePill(g, ox, y + 74, ow, 16, "Alert Pos: " + mCfg.alertPosition.name(), inside(mx, my, ox, y + 74, ow, 16), openAnim);
				renderWhitePill(g, ox, y + 94, ow, 16, "MS Pos: " + mCfg.mediaPosition.name().replace("TOP_", ""), inside(mx, my, ox, y + 94, ow, 16), openAnim);
				renderWhitePill(g, ox, y + 114, ow, 16, "Test MediaShare", inside(mx, my, ox, y + 114, ow, 16), openAnim);
			}
			default -> { // Sistem
				renderWhitePill(g, ox, y + 14, ow, 16, "Kualitas: " + (mCfg.performanceMode ? "Ringan (FPS)" : "Ultra (Blur)"), inside(mx, my, ox, y + 14, ow, 16), openAnim);
				renderWhitePill(g, ox, y + 34, ow, 16, "Hapus Cache (" + formatCacheSizeMb() + ")", inside(mx, my, ox, y + 34, ow, 16), openAnim);
				renderWhitePill(g, ox, y + 54, ow, 16, "Reset Semua Setting", inside(mx, my, ox, y + 54, ow, 16), openAnim);
			}
		}
		} finally {
			g.disableScissor();
		}
		if (hudDragMode) {
			String dragTip = "Seret mouse untuk atur posisi HUD • Klik kanan untuk selesai";
			int dw = ClarityFont.width(font, dragTip) + 16;
			int dx = (this.width - dw) / 2;
			GlassRenderer.renderGlassPanelWithColor(g, dx, 32, dw, 16, 8.0f, 0xE60B0E14, 0.0f);
			g.drawString(font, ClarityFont.text(dragTip), dx + 8, 36, 0xFF38BDF8, false);
		}
	}

	private void drawSettingsStepper(GuiGraphics g, int x, int y, int w, String label, String value,
									 int mx, int my, int titleCol, int subCol) {
		g.drawString(font, ClarityFont.text(label), x + 2, y + 4, subCol, false);
		renderWhitePill(g, x + w - 72, y, 16, 15, "-", inside(mx, my, x + w - 72, y, 16, 15), openAnim);
		int vw = font.width(value);
		g.drawString(font, ClarityFont.text(value), x + w - 55 + (38 - vw) / 2, y + 4, titleCol, false);
		renderWhitePill(g, x + w - 16, y, 16, 15, "+", inside(mx, my, x + w - 16, y, 16, 15), openAnim);
	}

	private void renderSettingsRightPanel(GuiGraphics g, int x, int y, int h, int mx, int my, int titleCol, int subCol) {
		MusicConfig mCfg = MusicConfig.get();
		ClarityGradientTheme.GradientPreset preset = ClarityGradientTheme.activePreset();
		int ix = x + 10;
		int iw = rightW - 20;

		if (settingsCat == 0) {
			MusicConfig.TargetGrad tg = mCfg.targetGrad(mCfg.colorWheelTarget);
			preset = ClarityGradientTheme.forTarget(mCfg.colorWheelTarget);
			g.drawString(font, ClarityFont.text(trimText("WHEEL: " + MusicConfig.COLOR_TARGET_NAMES[mCfg.colorWheelTarget].toUpperCase(java.util.Locale.ROOT), iw)), ix, y + 7, subCol, false);
			wheelStops[0] = tg.colorA;
			wheelStops[1] = tg.colorB;
			wheelStops[2] = tg.colorC;
			int stopCount = tg.mode == 0 ? 1 : 2;
			int wheelSize = Math.max(56, Math.min(82, rightW - 34));
			int wheelX = x + (rightW - wheelSize) / 2;
			int wheelY = y + 20;
			colorWheel.render(g, font, wheelX, wheelY, wheelSize, wheelStops, stopCount, mx, my, openAnim);

			// Mini Card Preview using EACH target's real color (never disappears!)
			int prevY = wheelY + wheelSize + 27;
			int prevH = 26;
			MusicConfig.TargetGrad cardG = mCfg.targetGrad(0);
			MusicConfig.TargetGrad brdG = mCfg.targetGrad(1);
			int pCardBg = cardG.enabled
					? withAlpha((Math.round(cardG.opacity * 220) << 24) | (ClarityGradientTheme.sample(ClarityGradientTheme.forTarget(0), 0.35f, mCfg.gradientSpeed, true) & 0x00FFFFFF), openAnim)
					: withAlpha(0x33101828, openAnim);
			int pBrdCol = brdG.enabled
					? withAlpha((0xDD << 24) | (ClarityGradientTheme.sample(ClarityGradientTheme.forTarget(1), 0.5f, mCfg.gradientSpeed, true) & 0x00FFFFFF), openAnim)
					: withAlpha(0x44FFFFFF, openAnim);
			GlassRenderer.renderGlassPanelWithColor(g, ix - 1, prevY - 1, iw + 2, prevH + 2, 6.0f, pBrdCol, 0.0f);
			GlassRenderer.renderGlassPanelWithColor(g, ix, prevY, iw, prevH, 5.0f, pCardBg, 0.1f * openAnim);
			GradientRenderer.fillHorizontalGradient(g, ix + 4, prevY + 4, iw - 8, 3,
					ClarityGradientTheme.forTarget(5), mCfg.gradientSpeed, openAnim);
			GradientRenderer.drawGradientText(g, font, trimText("Clarity Glass", iw - 10), ix + 5, prevY + 11,
					ClarityGradientTheme.forTarget(2), mCfg.gradientSpeed, openAnim, true);
			renderWhitePill(g, ix, y + h - 24, iw, 16, "Reset Pengaturan", inside(mx, my, ix, y + h - 24, iw, 16), openAnim);
			return;
		}

		g.drawString(font, ClarityFont.text("LIVE PREVIEW STUDIO"), ix, y + 8, subCol, false);

		// Live Gradient Preview Card
		int cardY = y + 22;
		int cardH = 58;
		GlassRenderer.renderGlassPanelWithColor(g, ix, cardY, iw, cardH, 8.0f,
				ClarityTheme.withAlpha(0xC00B0E17, openAnim), 0.25f * openAnim);
		GradientRenderer.fillHorizontalGradient(g, ix + 6, cardY + 6, iw - 12, 3, preset, mCfg.gradientSpeed, openAnim);
		GradientRenderer.drawGradientText(g, font, trimText("Clarity Glass", iw - 14), ix + 7, cardY + 14,
				preset, mCfg.gradientSpeed, openAnim, false);
		g.drawString(font, ClarityFont.text(trimText(preset.name(), iw - 14)), ix + 7, cardY + 26, subCol, false);
		g.fill(ix + 7, cardY + 42, ix + iw - 7, cardY + 45, 0x33FFFFFF);
		GradientRenderer.fillHorizontalGradient(g, ix + 7, cardY + 42, Math.max(12, Math.round((iw - 14) * 0.65f)), 3,
				preset, mCfg.gradientSpeed, openAnim);

		g.drawString(font, ClarityFont.text(trimText("SFX: " + (mCfg.uiBubbleSfx ? "ON" : "OFF") + " " + String.format(java.util.Locale.ROOT, "%.2fx", mCfg.bubbleSpeed), iw)),
				ix, y + 88, titleCol, false);
		g.drawString(font, ClarityFont.text(trimText("Cache: " + formatCacheSizeMb(), iw)), ix, y + 100, 0xFF4ADE80, false);

		renderWhitePill(g, ix, y + h - 44, iw, 16, "Test Bubble Pop", inside(mx, my, ix, y + h - 44, iw, 16), openAnim);
		renderWhitePill(g, ix, y + h - 24, iw, 16, "Reset Pengaturan", inside(mx, my, ix, y + h - 24, iw, 16), openAnim);

		if (System.currentTimeMillis() < settingsToastUntilMs && !settingsToast.isBlank()) {
			g.drawString(font, ClarityFont.text(trimText(settingsToast, iw)), ix, y + h - 58, 0xFF4ADE80, false);
		}
	}

	private boolean handleSettingsClick(double mx, double my, int px, int leftX, int bodyY) {
		MusicConfig mCfg = MusicConfig.get();
		GlassConfig gCfg = GlassConfig.get();

		// Sub-nav clicks (12 categories, navW=82, visible=10)
		int navW = 82;
		int navRowH = 16;
		for (int i = 0; i < 10; i++) {
			int ci = settingsCatScroll + i;
			if (ci >= SETTINGS_CATEGORIES.length) break;
			if (inside(mx, my, leftX, bodyY + i * navRowH, navW - 2, navRowH - 1)) {
				settingsCat = ci;
				settingsOptScroll = 0;
				BubbleSfxEngine.get().play(BubbleSfxEngine.SoundType.TAB);
				return true;
			}
		}

		int ox = leftX + navW + 4;
		int ow = Math.max(80, leftW - navW - 4);
		int half = (ow - 4) / 2;
		bodyY -= settingsOptScroll;
		switch (settingsCat) {
			case 0 -> { // Tema & Gradasi
				MusicConfig.TargetGrad tg = mCfg.targetGrad(mCfg.colorWheelTarget);
				if (inside(mx, my, ox, bodyY + 14, ow, 16)) {
					mCfg.colorWheelTarget = (mCfg.colorWheelTarget + 1) % MusicConfig.COLOR_TARGET_NAMES.length;
					mCfg.save();
					BubbleSfxEngine.get().play(BubbleSfxEngine.SoundType.TAB);
					return true;
				}
				if (inside(mx, my, ox, bodyY + 34, ow - 38, 16)) {
					tg.enabled = true;
					tg.mode = (tg.mode + 1) % 3;
					mCfg.useCustomGradient = true;
					mCfg.customGradMode = tg.mode;
					mCfg.save();
					BubbleSfxEngine.get().play(BubbleSfxEngine.SoundType.CLICK);
					return true;
				}
				if (inside(mx, my, ox + ow - 34, bodyY + 34, 34, 16)) {
					int tmp = tg.colorA;
					tg.colorA = tg.colorB;
					tg.colorB = tmp;
					tg.enabled = true;
					mCfg.customColorA = tg.colorA;
					mCfg.customColorB = tg.colorB;
					mCfg.useCustomGradient = true;
					mCfg.save();
					BubbleSfxEngine.get().play(BubbleSfxEngine.SoundType.TAB);
					return true;
				}
				if (inside(mx, my, ox + ow - 72, bodyY + 54, 16, 15)) {
					tg.enabled = true;
					tg.opacity = Math.max(0.10f, tg.opacity - 0.05f);
					mCfg.save();
					BubbleSfxEngine.get().play(BubbleSfxEngine.SoundType.CLICK);
					return true;
				}
				if (inside(mx, my, ox + ow - 16, bodyY + 54, 16, 15)) {
					tg.enabled = true;
					tg.opacity = Math.min(1.0f, tg.opacity + 0.05f);
					mCfg.save();
					BubbleSfxEngine.get().play(BubbleSfxEngine.SoundType.CLICK);
					return true;
				}
				if (inside(mx, my, ox + ow - 72, bodyY + 74, 16, 15)) {
					mCfg.gradientSpeed = Math.max(0.1f, mCfg.gradientSpeed - 0.2f);
					mCfg.save();
					BubbleSfxEngine.get().play(BubbleSfxEngine.SoundType.CLICK);
					return true;
				}
				if (inside(mx, my, ox + ow - 16, bodyY + 74, 16, 15)) {
					mCfg.gradientSpeed = Math.min(3.0f, mCfg.gradientSpeed + 0.2f);
					mCfg.save();
					BubbleSfxEngine.get().play(BubbleSfxEngine.SoundType.CLICK);
					return true;
				}
				if (inside(mx, my, ox, bodyY + 96, ow, 16)) {
					mCfg.gradientTextEnabled = !mCfg.gradientTextEnabled;
					mCfg.save();
					BubbleSfxEngine.get().play(mCfg.gradientTextEnabled ? BubbleSfxEngine.SoundType.TOGGLE_ON : BubbleSfxEngine.SoundType.TOGGLE_OFF);
					return true;
				}
				if (inside(mx, my, ox, bodyY + 116, ow, 16)) {
					var list = ClarityGradientTheme.PRESETS;
					int idx = 0;
					for (int i = 0; i < list.size(); i++) {
						if (list.get(i).name().equalsIgnoreCase(mCfg.gradientPreset)) idx = i;
					}
					mCfg.gradientPreset = list.get((idx + 1) % list.size()).name();
					mCfg.useCustomGradient = false;
					tg.enabled = false;
					mCfg.save();
					BubbleSfxEngine.get().play(BubbleSfxEngine.SoundType.CLICK);
					return true;
				}
				if (inside(mx, my, ox, bodyY + 136, ow, 16)) {
					var rnd = java.util.concurrent.ThreadLocalRandom.current();
					int cA = 0xFF000000 | (java.awt.Color.HSBtoRGB(rnd.nextFloat(), 0.72f + rnd.nextFloat() * 0.25f, 0.92f) & 0x00FFFFFF);
					int cB = 0xFF000000 | (java.awt.Color.HSBtoRGB(rnd.nextFloat(), 0.72f + rnd.nextFloat() * 0.25f, 0.92f) & 0x00FFFFFF);
					tg.colorA = cA;
					tg.colorB = cB;
					tg.mode = 1;
					tg.enabled = true;
					mCfg.customColorA = cA;
					mCfg.customColorB = cB;
					mCfg.useCustomGradient = true;
					mCfg.save();
					BubbleSfxEngine.get().play(BubbleSfxEngine.SoundType.SUCCESS);
					return true;
				}
				int qW = (ow - 4) / 2;
				if (inside(mx, my, ox, bodyY + 158, qW, 15)) { ClarityThemeConfig.get().applyPreset("frosted_blur"); BubbleSfxEngine.get().play(BubbleSfxEngine.SoundType.SUCCESS); return true; }
				if (inside(mx, my, ox + qW + 4, bodyY + 158, qW, 15)) { ClarityThemeConfig.get().applyPreset("catppuccin_mocha"); BubbleSfxEngine.get().play(BubbleSfxEngine.SoundType.SUCCESS); return true; }
				if (inside(mx, my, ox, bodyY + 176, qW, 15)) { ClarityThemeConfig.get().applyPreset("nord_frost"); BubbleSfxEngine.get().play(BubbleSfxEngine.SoundType.SUCCESS); return true; }
				if (inside(mx, my, ox + qW + 4, bodyY + 176, qW, 15)) { ClarityThemeConfig.get().applyPreset("tokyo_night"); BubbleSfxEngine.get().play(BubbleSfxEngine.SoundType.SUCCESS); return true; }
				if (inside(mx, my, ox, bodyY + 194, ow, 15)) { ClarityThemeConfig.get().applyPreset("rgb_ambient"); BubbleSfxEngine.get().play(BubbleSfxEngine.SoundType.SUCCESS); return true; }
			}
			case 1 -> { // Kaca & Font
				if (inside(mx, my, ox + ow - 72, bodyY + 14, 16, 15)) { gCfg.opacity = Math.max(0.10f, gCfg.opacity - 0.05f); gCfg.save(); BubbleSfxEngine.get().play(BubbleSfxEngine.SoundType.CLICK); return true; }
				if (inside(mx, my, ox + ow - 16, bodyY + 14, 16, 15)) { gCfg.opacity = Math.min(0.95f, gCfg.opacity + 0.05f); gCfg.save(); BubbleSfxEngine.get().play(BubbleSfxEngine.SoundType.CLICK); return true; }
				if (inside(mx, my, ox + ow - 72, bodyY + 34, 16, 15)) { gCfg.blurRadius = Math.max(0.0f, gCfg.blurRadius - 5.0f); gCfg.save(); BubbleSfxEngine.get().play(BubbleSfxEngine.SoundType.CLICK); return true; }
				if (inside(mx, my, ox + ow - 16, bodyY + 34, 16, 15)) { gCfg.blurRadius = Math.min(80.0f, gCfg.blurRadius + 5.0f); gCfg.save(); BubbleSfxEngine.get().play(BubbleSfxEngine.SoundType.CLICK); return true; }
				if (inside(mx, my, ox + ow - 72, bodyY + 54, 16, 15)) { gCfg.cornerRadius = Math.max(4.0f, gCfg.cornerRadius - 2.0f); gCfg.save(); BubbleSfxEngine.get().play(BubbleSfxEngine.SoundType.CLICK); return true; }
				if (inside(mx, my, ox + ow - 16, bodyY + 54, 16, 15)) { gCfg.cornerRadius = Math.min(20.0f, gCfg.cornerRadius + 2.0f); gCfg.save(); BubbleSfxEngine.get().play(BubbleSfxEngine.SoundType.CLICK); return true; }
				if (inside(mx, my, ox, bodyY + 74, ow, 16)) {
					var fonts = MusicConfig.LYRIC_FONTS;
					int idx = Math.max(0, fonts.indexOf(mCfg.lyricFont));
					mCfg.lyricFont = fonts.get((idx + 1) % fonts.size());
					mCfg.save();
					BubbleSfxEngine.get().play(BubbleSfxEngine.SoundType.CLICK);
					return true;
				}
			}
			case 2 -> { // Animasi
				if (inside(mx, my, ox, bodyY + 14, ow, 16)) { mCfg.performanceMode = !mCfg.performanceMode; mCfg.save(); BubbleSfxEngine.get().play(mCfg.performanceMode ? BubbleSfxEngine.SoundType.TOGGLE_ON : BubbleSfxEngine.SoundType.TOGGLE_OFF); return true; }
				if (inside(mx, my, ox, bodyY + 34, ow, 16)) { mCfg.dimInMenus = !mCfg.dimInMenus; mCfg.save(); BubbleSfxEngine.get().play(mCfg.dimInMenus ? BubbleSfxEngine.SoundType.TOGGLE_ON : BubbleSfxEngine.SoundType.TOGGLE_OFF); return true; }
				if (inside(mx, my, ox, bodyY + 54, ow, 16)) { gCfg.smoothTransition = !gCfg.smoothTransition; gCfg.save(); BubbleSfxEngine.get().play(gCfg.smoothTransition ? BubbleSfxEngine.SoundType.TOGGLE_ON : BubbleSfxEngine.SoundType.TOGGLE_OFF); return true; }
				if (inside(mx, my, ox, bodyY + 74, ow, 16)) { mCfg.lyricGlowBeat = !mCfg.lyricGlowBeat; mCfg.save(); BubbleSfxEngine.get().play(mCfg.lyricGlowBeat ? BubbleSfxEngine.SoundType.TOGGLE_ON : BubbleSfxEngine.SoundType.TOGGLE_OFF); return true; }
			}
			case 3 -> { // Bubble SFX
				if (inside(mx, my, ox, bodyY + 14, half, 16)) { mCfg.uiBubbleSfx = !mCfg.uiBubbleSfx; mCfg.save(); BubbleSfxEngine.get().play(mCfg.uiBubbleSfx ? BubbleSfxEngine.SoundType.TOGGLE_ON : BubbleSfxEngine.SoundType.TOGGLE_OFF); return true; }
				if (inside(mx, my, ox + half + 4, bodyY + 14, half, 16)) { mCfg.uiHoverSfx = !mCfg.uiHoverSfx; mCfg.save(); BubbleSfxEngine.get().play(mCfg.uiHoverSfx ? BubbleSfxEngine.SoundType.TOGGLE_ON : BubbleSfxEngine.SoundType.TOGGLE_OFF); return true; }
				if (inside(mx, my, ox + ow - 72, bodyY + 34, 16, 15)) { mCfg.uiSfxVolume = Math.max(0.0f, mCfg.uiSfxVolume - 0.1f); mCfg.save(); BubbleSfxEngine.get().play(BubbleSfxEngine.SoundType.CLICK); return true; }
				if (inside(mx, my, ox + ow - 16, bodyY + 34, 16, 15)) { mCfg.uiSfxVolume = Math.min(1.0f, mCfg.uiSfxVolume + 0.1f); mCfg.save(); BubbleSfxEngine.get().play(BubbleSfxEngine.SoundType.CLICK); return true; }
				if (inside(mx, my, ox + ow - 72, bodyY + 54, 16, 15)) { mCfg.bubbleSpeed = Math.max(0.75f, mCfg.bubbleSpeed - 0.15f); mCfg.save(); BubbleSfxEngine.get().play(BubbleSfxEngine.SoundType.CLICK); return true; }
				if (inside(mx, my, ox + ow - 16, bodyY + 54, 16, 15)) { mCfg.bubbleSpeed = Math.min(2.0f, mCfg.bubbleSpeed + 0.15f); mCfg.save(); BubbleSfxEngine.get().play(BubbleSfxEngine.SoundType.CLICK); return true; }
				if (inside(mx, my, ox + ow - 72, bodyY + 74, 16, 15)) { mCfg.bubblePitchShift = Math.max(-6, mCfg.bubblePitchShift - 1); mCfg.save(); BubbleSfxEngine.get().play(BubbleSfxEngine.SoundType.CLICK); return true; }
				if (inside(mx, my, ox + ow - 16, bodyY + 74, 16, 15)) { mCfg.bubblePitchShift = Math.min(6, mCfg.bubblePitchShift + 1); mCfg.save(); BubbleSfxEngine.get().play(BubbleSfxEngine.SoundType.CLICK); return true; }
				if (inside(mx, my, ox, bodyY + 96, ow, 16)) { BubbleSfxEngine.get().play(BubbleSfxEngine.SoundType.SUCCESS); return true; }
			}
			case 4 -> { // Online
				if (inside(mx, my, ox, bodyY + 54, ow, 16)) {
					int deleted = clearDiskCache();
					settingsToast = "Cache dihapus (" + deleted + " file)";
					settingsToastUntilMs = System.currentTimeMillis() + 2500L;
					BubbleSfxEngine.get().play(BubbleSfxEngine.SoundType.SUCCESS);
					return true;
				}
			}
			case 5 -> { // Lokal
				if (inside(mx, my, ox, bodyY + 54, ow, 16)) {
					try {
						java.nio.file.Path dir = mCfg.resolveMusicDirectory();
						java.nio.file.Files.createDirectories(dir);
						net.minecraft.util.Util.getPlatform().openPath(dir);
						BubbleSfxEngine.get().play(BubbleSfxEngine.SoundType.SUCCESS);
					} catch (Exception ignored) {
						BubbleSfxEngine.get().play(BubbleSfxEngine.SoundType.ERROR);
					}
					return true;
				}
			}
			case 6 -> { // Playlist
				if (inside(mx, my, ox, bodyY + 14, ow, 16)) { mCfg.shuffleEnabled = !mCfg.shuffleEnabled; mCfg.save(); BubbleSfxEngine.get().play(mCfg.shuffleEnabled ? BubbleSfxEngine.SoundType.TOGGLE_ON : BubbleSfxEngine.SoundType.TOGGLE_OFF); return true; }
				if (inside(mx, my, ox, bodyY + 34, ow, 16)) {
					var vals = MusicConfig.RepeatMode.values();
					mCfg.repeatMode = vals[(mCfg.repeatMode.ordinal() + 1) % vals.length];
					mCfg.save();
					BubbleSfxEngine.get().play(BubbleSfxEngine.SoundType.CLICK);
					return true;
				}
			}
			case 7 -> { // EQ & DSP
				if (inside(mx, my, ox, bodyY + 14, ow, 16)) {
					String[] presets = { "Flat", "Bass Boost", "Vocal Clear", "Rock", "EDM" };
					int idx = 0;
					for (int i = 0; i < presets.length; i++) if (presets[i].equalsIgnoreCase(mCfg.eqPreset)) idx = i;
					mCfg.eqPreset = presets[(idx + 1) % presets.length];
					mCfg.save();
					BubbleSfxEngine.get().play(BubbleSfxEngine.SoundType.CLICK);
					return true;
				}
				if (inside(mx, my, ox, bodyY + 34, ow, 16)) { mCfg.autoDucking = !mCfg.autoDucking; mCfg.save(); BubbleSfxEngine.get().play(mCfg.autoDucking ? BubbleSfxEngine.SoundType.TOGGLE_ON : BubbleSfxEngine.SoundType.TOGGLE_OFF); return true; }
				if (inside(mx, my, ox, bodyY + 54, ow, 16)) { mCfg.vocalBoost = !mCfg.vocalBoost; mCfg.save(); BubbleSfxEngine.get().play(mCfg.vocalBoost ? BubbleSfxEngine.SoundType.TOGGLE_ON : BubbleSfxEngine.SoundType.TOGGLE_OFF); return true; }
				if (inside(mx, my, ox + ow - 72, bodyY + 74, 16, 15)) { mCfg.preampDb = Math.max(-12.0f, mCfg.preampDb - 1.0f); mCfg.save(); BubbleSfxEngine.get().play(BubbleSfxEngine.SoundType.CLICK); return true; }
				if (inside(mx, my, ox + ow - 16, bodyY + 74, 16, 15)) { mCfg.preampDb = Math.min(12.0f, mCfg.preampDb + 1.0f); mCfg.save(); BubbleSfxEngine.get().play(BubbleSfxEngine.SoundType.CLICK); return true; }
			}
			case 8 -> { // HUD & Lirik
				if (inside(mx, my, ox, bodyY + 14, half, 16)) { mCfg.showNowPlayingHud = !mCfg.showNowPlayingHud; mCfg.save(); BubbleSfxEngine.get().play(mCfg.showNowPlayingHud ? BubbleSfxEngine.SoundType.TOGGLE_ON : BubbleSfxEngine.SoundType.TOGGLE_OFF); return true; }
				if (inside(mx, my, ox + half + 4, bodyY + 14, half, 16)) { mCfg.showLyricsInIsland = !mCfg.showLyricsInIsland; mCfg.save(); if (mCfg.showLyricsInIsland) com.daffacandi.claritystream.client.music.core.LyricsManager.get().triggerFetchIfNeeded(MusicManager.get().currentState()); BubbleSfxEngine.get().play(mCfg.showLyricsInIsland ? BubbleSfxEngine.SoundType.TOGGLE_ON : BubbleSfxEngine.SoundType.TOGGLE_OFF); return true; }
				if (inside(mx, my, ox, bodyY + 34, ow, 16)) { var vals = MusicConfig.HudCorner.values(); mCfg.corner = vals[(mCfg.corner.ordinal() + 1) % vals.length]; mCfg.save(); BubbleSfxEngine.get().play(BubbleSfxEngine.SoundType.CLICK); return true; }
				if (inside(mx, my, ox + ow - 72, bodyY + 54, 16, 15)) { mCfg.offsetX = Math.max(0, mCfg.offsetX - 8); mCfg.save(); BubbleSfxEngine.get().play(BubbleSfxEngine.SoundType.CLICK); return true; }
				if (inside(mx, my, ox + ow - 16, bodyY + 54, 16, 15)) { mCfg.offsetX = Math.min(600, mCfg.offsetX + 8); mCfg.save(); BubbleSfxEngine.get().play(BubbleSfxEngine.SoundType.CLICK); return true; }
				if (inside(mx, my, ox + ow - 72, bodyY + 74, 16, 15)) { mCfg.offsetY = Math.max(0, mCfg.offsetY - 8); mCfg.save(); BubbleSfxEngine.get().play(BubbleSfxEngine.SoundType.CLICK); return true; }
				if (inside(mx, my, ox + ow - 16, bodyY + 74, 16, 15)) { mCfg.offsetY = Math.min(400, mCfg.offsetY + 8); mCfg.save(); BubbleSfxEngine.get().play(BubbleSfxEngine.SoundType.CLICK); return true; }
				if (inside(mx, my, ox + ow - 72, bodyY + 94, 16, 15)) { mCfg.hudScale = Math.max(0.5f, Math.round((mCfg.hudScale - 0.1f) * 10.0f) / 10.0f); mCfg.save(); BubbleSfxEngine.get().play(BubbleSfxEngine.SoundType.CLICK); return true; }
				if (inside(mx, my, ox + ow - 16, bodyY + 94, 16, 15)) { mCfg.hudScale = Math.min(1.6f, Math.round((mCfg.hudScale + 0.1f) * 10.0f) / 10.0f); mCfg.save(); BubbleSfxEngine.get().play(BubbleSfxEngine.SoundType.CLICK); return true; }
				if (inside(mx, my, ox, bodyY + 116, half, 16)) { mCfg.hideInF3 = !mCfg.hideInF3; mCfg.save(); BubbleSfxEngine.get().play(mCfg.hideInF3 ? BubbleSfxEngine.SoundType.TOGGLE_ON : BubbleSfxEngine.SoundType.TOGGLE_OFF); return true; }
				if (inside(mx, my, ox + half + 4, bodyY + 116, half, 16)) {
					hudDragMode = !hudDragMode;
					if (!hudDragMode) mCfg.save();
					BubbleSfxEngine.get().play(hudDragMode ? BubbleSfxEngine.SoundType.TOGGLE_ON : BubbleSfxEngine.SoundType.TOGGLE_OFF);
					return true;
				}
			}
			case 9 -> { // Live Chat
				if (inside(mx, my, ox, bodyY + 14, ow, 16)) { mCfg.autoHideDisconnectedChat = !mCfg.autoHideDisconnectedChat; mCfg.save(); BubbleSfxEngine.get().play(mCfg.autoHideDisconnectedChat ? BubbleSfxEngine.SoundType.TOGGLE_ON : BubbleSfxEngine.SoundType.TOGGLE_OFF); return true; }
				if (inside(mx, my, ox, bodyY + 34, ow, 16)) { mCfg.chatSongRequestEnabled = !mCfg.chatSongRequestEnabled; mCfg.save(); BubbleSfxEngine.get().play(mCfg.chatSongRequestEnabled ? BubbleSfxEngine.SoundType.TOGGLE_ON : BubbleSfxEngine.SoundType.TOGGLE_OFF); return true; }
				if (inside(mx, my, ox, bodyY + 54, ow, 16)) { var vals = MusicConfig.ChatPlatform.values(); mCfg.chatPlatform = vals[(mCfg.chatPlatform.ordinal() + 1) % vals.length]; mCfg.save(); BubbleSfxEngine.get().play(BubbleSfxEngine.SoundType.CLICK); return true; }
			}
			case 10 -> { // SociaBuzz
				if (inside(mx, my, ox, bodyY + 14, half, 16)) { mCfg.ttsEnabled = !mCfg.ttsEnabled; mCfg.save(); BubbleSfxEngine.get().play(mCfg.ttsEnabled ? BubbleSfxEngine.SoundType.TOGGLE_ON : BubbleSfxEngine.SoundType.TOGGLE_OFF); return true; }
				if (inside(mx, my, ox + half + 4, bodyY + 14, half, 16)) { mCfg.goalEnabled = !mCfg.goalEnabled; mCfg.save(); BubbleSfxEngine.get().play(mCfg.goalEnabled ? BubbleSfxEngine.SoundType.TOGGLE_ON : BubbleSfxEngine.SoundType.TOGGLE_OFF); return true; }
				if (inside(mx, my, ox + ow - 72, bodyY + 34, 16, 15)) { mCfg.ttsVolume = Math.max(0.0f, mCfg.ttsVolume - 0.1f); mCfg.save(); BubbleSfxEngine.get().play(BubbleSfxEngine.SoundType.CLICK); return true; }
				if (inside(mx, my, ox + ow - 16, bodyY + 34, 16, 15)) { mCfg.ttsVolume = Math.min(1.0f, mCfg.ttsVolume + 0.1f); mCfg.save(); BubbleSfxEngine.get().play(BubbleSfxEngine.SoundType.CLICK); return true; }
				if (inside(mx, my, ox + ow - 72, bodyY + 54, 16, 15)) { mCfg.mediaScale = Math.max(0.6f, mCfg.mediaScale - 0.1f); mCfg.save(); BubbleSfxEngine.get().play(BubbleSfxEngine.SoundType.CLICK); return true; }
				if (inside(mx, my, ox + ow - 16, bodyY + 54, 16, 15)) { mCfg.mediaScale = Math.min(1.6f, mCfg.mediaScale + 0.1f); mCfg.save(); BubbleSfxEngine.get().play(BubbleSfxEngine.SoundType.CLICK); return true; }
				if (inside(mx, my, ox, bodyY + 74, ow, 16)) { var vals = MusicConfig.AlertPosition.values(); mCfg.alertPosition = vals[(mCfg.alertPosition.ordinal() + 1) % vals.length]; mCfg.save(); BubbleSfxEngine.get().play(BubbleSfxEngine.SoundType.CLICK); return true; }
				if (inside(mx, my, ox, bodyY + 94, ow, 16)) { var vals = MusicConfig.MediaPosition.values(); mCfg.mediaPosition = vals[(mCfg.mediaPosition.ordinal() + 1) % vals.length]; mCfg.save(); BubbleSfxEngine.get().play(BubbleSfxEngine.SoundType.CLICK); return true; }
				if (inside(mx, my, ox, bodyY + 114, ow, 16)) {
					SociaBuzzManager.get().triggerTestMediaShare();
					BubbleSfxEngine.get().play(BubbleSfxEngine.SoundType.SUCCESS);
					onClose();
					return true;
				}
			}
			default -> { // Sistem
				if (inside(mx, my, ox, bodyY + 14, ow, 16)) { mCfg.performanceMode = !mCfg.performanceMode; mCfg.save(); BubbleSfxEngine.get().play(mCfg.performanceMode ? BubbleSfxEngine.SoundType.TOGGLE_ON : BubbleSfxEngine.SoundType.TOGGLE_OFF); return true; }
				if (inside(mx, my, ox, bodyY + 34, ow, 16)) {
					int deleted = clearDiskCache();
					settingsToast = "Cache dihapus (" + deleted + " file)";
					settingsToastUntilMs = System.currentTimeMillis() + 2500L;
					BubbleSfxEngine.get().play(BubbleSfxEngine.SoundType.SUCCESS);
					return true;
				}
				if (inside(mx, my, ox, bodyY + 54, ow, 16)) {
					resetAllSettings(mCfg, gCfg);
					BubbleSfxEngine.get().play(BubbleSfxEngine.SoundType.POPUP_CLOSE);
					return true;
				}
			}
		}

		// Right panel clicks (Pro Color Wheel in Tema & Gradasi)
		int rightX = px + panelW - rightW - 12;
		int rightH = PANEL_H - 36;
		int ix = rightX + 10;
		int iw = rightW - 20;
		if (settingsCat == 0) {
			MusicConfig.TargetGrad tg = mCfg.targetGrad(mCfg.colorWheelTarget);
			wheelStops[0] = tg.colorA;
			wheelStops[1] = tg.colorB;
			wheelStops[2] = tg.colorC;
			int stopCount = tg.mode == 0 ? 1 : 2;
			int wheelSize = Math.max(56, Math.min(82, rightW - 34));
			int wheelX = rightX + (rightW - wheelSize) / 2;
			int wheelY = bodyY + 20;
			if (colorWheel.mouseClicked(mx, my, wheelX, wheelY, wheelSize, wheelStops, stopCount)) {
				tg.enabled = true;
				tg.colorA = wheelStops[0];
				tg.colorB = wheelStops[1];
				tg.colorC = wheelStops[2];
				mCfg.useCustomGradient = true;
				mCfg.save();
				return true;
			}
			if (inside(mx, my, ix, bodyY + rightH - 24, iw, 16)) {
				resetAllSettings(mCfg, gCfg);
				BubbleSfxEngine.get().play(BubbleSfxEngine.SoundType.POPUP_CLOSE);
				return true;
			}
			return false;
		}
		if (inside(mx, my, ix, bodyY + rightH - 44, iw, 16)) {
			BubbleSfxEngine.get().play(BubbleSfxEngine.SoundType.SUCCESS);
			return true;
		}
		if (inside(mx, my, ix, bodyY + rightH - 24, iw, 16)) {
			resetAllSettings(mCfg, gCfg);
			BubbleSfxEngine.get().play(BubbleSfxEngine.SoundType.POPUP_CLOSE);
			return true;
		}
		return false;
	}

	private void resetAllSettings(MusicConfig mCfg, GlassConfig gCfg) {
		mCfg.enabled = true;
		mCfg.corner = MusicConfig.HudCorner.BOTTOM_RIGHT;
		mCfg.offsetX = 12;
		mCfg.offsetY = 12;
		mCfg.hideInF3 = true;
		mCfg.dimInMenus = true;
		mCfg.performanceMode = false;
		mCfg.bubbleSpeed = 1.35f;
		mCfg.bubblePitchShift = 0;
		mCfg.gradientPreset = "Obsidian Glass";
		mCfg.gradientSpeed = 1.0f;
		mCfg.gradientTextEnabled = true;
		mCfg.save();
		gCfg.activePreset = "LIQUID_GLASS";
		GlassConfig.ThemeProfile prof = GlassConfig.defaultProfileFor("LIQUID_GLASS");
		gCfg.blurRadius = prof.blurRadius;
		gCfg.opacity = prof.opacity;
		gCfg.smoothTransition = true;
		gCfg.save();
		settingsToast = "Pengaturan direset";
		settingsToastUntilMs = System.currentTimeMillis() + 2500L;
	}

	private static String formatCacheSizeMb() {
		try {
			java.nio.file.Path dir = net.fabricmc.loader.api.FabricLoader.getInstance()
					.getConfigDir().resolve("clarity-stream").resolve("cache");
			if (!java.nio.file.Files.isDirectory(dir)) return "0 MB";
			long bytes = 0L;
			try (var s = java.nio.file.Files.list(dir)) {
				for (var p : s.toList()) {
					if (java.nio.file.Files.isRegularFile(p)) bytes += java.nio.file.Files.size(p);
				}
			}
			return String.format(java.util.Locale.ROOT, "%.1f MB", bytes / (1024.0 * 1024.0));
		} catch (Exception e) {
			return "0 MB";
		}
	}

	private static int clearDiskCache() {
		int count = 0;
		try {
			java.nio.file.Path dir = net.fabricmc.loader.api.FabricLoader.getInstance()
					.getConfigDir().resolve("clarity-stream").resolve("cache");
			if (!java.nio.file.Files.isDirectory(dir)) return 0;
			try (var s = java.nio.file.Files.list(dir)) {
				for (var p : s.toList()) {
					if (java.nio.file.Files.isRegularFile(p) && java.nio.file.Files.deleteIfExists(p)) {
						count++;
					}
				}
			}
		} catch (Exception ignored) {
		}
		return count;
	}

	private void renderPlaylistLeftPanel(GuiGraphics g, MusicGlassRenderer renderer, MusicManager manager,
										 int leftX, int bodyY, int bottomY, int mouseX, int mouseY,
										 int titleColor, int subColor) {
		HybridMusicProvider hybrid = (manager.provider() instanceof HybridMusicProvider h) ? h : null;
		int favCount = MusicConfig.get().favorites.size();
		int qCount = hybrid != null ? hybrid.onlineQueue().size() : 0;
		int half = (leftW - 4) / 2;
		renderPillTab(g, leftX, bodyY, half, 16, "♥ Favorit (" + favCount + ")", !playlistQueueView,
				inside(mouseX, mouseY, leftX, bodyY, half, 16), openAnim);
		renderPillTab(g, leftX + half + 4, bodyY, half, 16, "+ Antrian (" + qCount + ")", playlistQueueView,
				inside(mouseX, mouseY, leftX + half + 4, bodyY, half, 16), openAnim);

		int listY = bodyY + 21;
		int listH = Math.max(ROW_H, bottomY - listY);
		int visibleRows = Math.max(1, listH / ROW_H);
		g.enableScissor(leftX, listY, leftX + leftW, listY + listH);
		try {
		TrackState state = manager.currentState();

		if (!playlistQueueView) {
			List<MusicConfig.SavedTrack> favs = MusicConfig.get().favorites;
			if (favs.isEmpty()) {
				g.drawString(font, ClarityFont.text("Belum ada lagu favorit"), leftX + 2, listY + 12, titleColor, false);
				g.drawString(font, ClarityFont.text("Klik ♥ di tab Online untuk menyimpan"), leftX + 2, listY + 24, subColor, false);
			} else {
				for (int i = 0; i < visibleRows; i++) {
					int idx = playlistScroll + i;
					if (idx >= favs.size()) break;
					int rowY = listY + i * ROW_H;
					MusicConfig.SavedTrack fav = favs.get(idx);
					boolean active = state.trackId().equals("yt:" + fav.id);
					boolean hovered = inside(mouseX, mouseY, leftX, rowY, leftW, ROW_H - 2);
					int bg = active ? 0x55FFFFFF : (hovered ? 0x32FFFFFF : 0x16FFFFFF);
					GlassRenderer.renderGlassPanelWithColor(g, leftX, rowY, leftW, ROW_H - 2, 6.0f, bg, 0.20f * openAnim);

					Identifier thumb = hybrid != null ? hybrid.onlineThumbnail(fav.id) : null;
					renderer.renderAlbumArt(g, thumb, leftX + 3, rowY + 2, 18, 4.0f, openAnim);
					GlassRenderer.renderGlassPanelWithColor(g, leftX + 24, rowY + 11, 18, 9, 3.0f,
							withAlpha(fav.badgeColor, 0.85f * openAnim), 0.0f);
					g.drawString(font, ClarityFont.text(fav.badgeCode), leftX + 26, rowY + 12, 0xFFFFFFFF, false);
					g.drawString(font, ClarityFont.text(trimText((active ? "▶ " : "") + fav.title, leftW - 56)), leftX + 25, rowY + 2, titleColor, false);
					g.drawString(font, ClarityFont.text(trimText(fav.artist, leftW - 76)), leftX + 45, rowY + 12, subColor, false);

					ClarityFont.drawIcon(g, ClarityFont.ICON_PLUS, leftX + leftW - 25, rowY + 6, 9, subColor);
					ClarityFont.drawIcon(g, ClarityFont.ICON_HEART, leftX + leftW - 13, rowY + 6, 9, 0xFFFF4D6D);
				}
			}
		} else {
			List<OnlineMusicProvider.SearchResult> qItems = hybrid != null ? hybrid.onlineQueue() : List.of();
			if (qItems.isEmpty()) {
				g.drawString(font, ClarityFont.text("Antrian kosong"), leftX + 2, listY + 12, titleColor, false);
				g.drawString(font, ClarityFont.text("Klik + di tab Online untuk menambah"), leftX + 2, listY + 24, subColor, false);
			} else {
				for (int i = 0; i < visibleRows; i++) {
					int idx = playlistScroll + i;
					if (idx >= qItems.size()) break;
					int rowY = listY + i * ROW_H;
					OnlineMusicProvider.SearchResult q = qItems.get(idx);
					boolean hovered = inside(mouseX, mouseY, leftX, rowY, leftW, ROW_H - 2);
					int bg = hovered ? 0x32FFFFFF : 0x16FFFFFF;
					GlassRenderer.renderGlassPanelWithColor(g, leftX, rowY, leftW, ROW_H - 2, 6.0f, bg, 0.20f * openAnim);

					Identifier thumb = hybrid != null ? hybrid.onlineThumbnail(q.id()) : null;
					renderer.renderAlbumArt(g, thumb, leftX + 3, rowY + 2, 18, 4.0f, openAnim);
					g.drawString(font, ClarityFont.text(trimText((idx + 1) + ". " + q.title(), leftW - 44)), leftX + 25, rowY + 2, titleColor, false);
					g.drawString(font, ClarityFont.text(trimText(q.artist(), leftW - 44)), leftX + 25, rowY + 12, subColor, false);
					ClarityFont.drawIcon(g, ClarityFont.ICON_CLOSE, leftX + leftW - 13, rowY + 6, 8, 0xFFF87171);
				}
			}
		}
		} finally {
			g.disableScissor();
		}
		if (System.currentTimeMillis() < queuedFeedbackUntilMs && !lastQueuedFeedback.isBlank()) {
			g.drawString(font, ClarityFont.text(trimText(lastQueuedFeedback, leftW - 6)), leftX + 2, bottomY - 10, 0xFF4ADE80, false);
		}
	}

	private void renderSourceDropdownPopup(GuiGraphics g, int leftX, int bodyY, int mouseX, int mouseY, int titleColor, int subColor) {
		int dropW = 46;
		int qW = 22;
		int boxW = Math.max(60, leftW - dropW - qW - 6);
		int dropX = leftX + boxW + 3;
		int popW = 128;
		int popX = Math.max(leftX, Math.min(dropX + dropW - popW, leftX + leftW - popW + 20));
		String[] ids = { "all", "yt", "dz", "it", "js", "sc", "sp", "jm", "au", "bl" };
		String[] names = { "All", "YouTube (YT)", "Deezer (DZ)", "iTunes (IT)", "JioSaavn (JS)", "SoundCloud (SC)", "Spotify (SP)", "Jamendo (JM)", "Audius (AU)", "Bilibili (BL)" };
		int[] colors = { 0xFF94A3B8, 0xFFFF4D4D, 0xFFEF5466, 0xFFFA2D48, 0xFF2BC5B4, 0xFFFF6B00, 0xFF1DB954, 0xFF22C55E, 0xFFA855F7, 0xFF00AEEC };
		int popH = ids.length * 14 + 6;
		int popY = Math.min(bodyY + 18, Math.max(4, this.height - popH - 4));
		// Solid dark-glass background + thin border so items behind never bleed through
		g.fill(popX - 1, popY - 1, popX + popW + 1, popY + popH + 1, 0x66FFFFFF);
		g.fill(popX, popY, popX + popW, popY + popH, 0xF20D121D);

		HybridMusicProvider hybrid = (MusicManager.get().provider() instanceof HybridMusicProvider h) ? h : null;
		String hoveredError = null;
		for (int i = 0; i < ids.length; i++) {
			int iy = popY + 3 + i * 14;
			boolean sel = ids[i].equals(onlineFilter);
			boolean hov = inside(mouseX, mouseY, popX + 2, iy, popW - 4, 13);
			if (sel || hov) {
				g.fill(popX + 2, iy, popX + popW - 2, iy + 13, sel ? 0x44FFFFFF : 0x28FFFFFF);
			}
			g.fill(popX + 6, iy + 4, popX + 10, iy + 8, colors[i]);
			g.drawString(font, ClarityFont.text(names[i]), popX + 14, iy + 3, sel ? 0xFFFFFFFF : titleColor, false);

			if (i > 0 && hybrid != null) {
				var info = hybrid.onlineProviderInfo(ids[i]);
				if (info.status() == com.daffacandi.claritystream.client.music.audio.MusicSourceProvider.ProviderStatus.LOADING) {
					String dots = ((System.currentTimeMillis() / 250L) % 2L == 0L) ? "..." : "..";
					g.drawString(font, ClarityFont.text(dots), popX + popW - font.width(dots) - 5, iy + 3, 0xFFFACC15, false);
				} else if (info.status() == com.daffacandi.claritystream.client.music.audio.MusicSourceProvider.ProviderStatus.ERROR) {
					String errTag = "• Err";
					g.drawString(font, ClarityFont.text(errTag), popX + popW - font.width(errTag) - 5, iy + 3, 0xFFF87171, false);
					if (hov && info.error() != null && !info.error().isBlank()) {
						hoveredError = info.error();
					}
				} else if (info.status() == com.daffacandi.claritystream.client.music.audio.MusicSourceProvider.ProviderStatus.OK) {
					String okTag = "• " + info.count();
					g.drawString(font, ClarityFont.text(okTag), popX + popW - font.width(okTag) - 5, iy + 3, 0xFF4ADE80, false);
				}
			}
		}
		if (hoveredError != null) {
			String tip = trimText(hoveredError, 160);
			int tw = font.width(tip) + 8;
			int tx = Math.min(mouseX + 6, this.width - tw - 4);
			int ty = Math.max(4, mouseY - 14);
			g.fill(tx, ty, tx + tw, ty + 13, 0xF0181D2B);
			g.drawString(font, ClarityFont.text(tip), tx + 4, ty + 3, 0xFFFCA5A5, false);
		}
	}

	private static String sourceDisplayName(String id) {
		return switch (id) {
			case "yt" -> "YouTube";
			case "dz" -> "Deezer";
			case "it" -> "iTunes";
			case "js" -> "JioSaavn";
			case "sc" -> "SoundCloud";
			case "sp" -> "Spotify";
			case "jm" -> "Jamendo";
			case "au" -> "Audius";
			case "bl" -> "Bilibili";
			default -> "Semua Sumber";
		};
	}

	private String trimText(String text, int maxW) {
		if (text == null || text.isEmpty() || font.width(text) <= maxW) {
			return text == null ? "" : text;
		}
		return font.plainSubstrByWidth(text, Math.max(4, maxW - font.width("..."))).replaceAll("[.\\s…]+$", "") + "...";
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
