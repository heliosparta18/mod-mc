package com.aibuilder.ui;

import com.aibuilder.config.ModConfig;
import com.aibuilder.render.hologram.SchematicWorldRenderer;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import net.fabricmc.loader.api.FabricLoader;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;

/**
 * Persistent UI, Layout, Hologram, Mini HUD, Mining, and Chat config stored at
 * config/ai-builder/ui_config.json with safe defaults and live reload.
 */
public final class AiUiConfig {
	private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
	public static final Path CONFIG_DIR = FabricLoader.getInstance().getConfigDir().resolve("ai-builder");
	private static final Path PATH = CONFIG_DIR.resolve("ui_config.json");

	// Master Toggle & Auto-Hide Timeouts (seconds)
	public boolean masterEnabled = true;
	public int miningAutoHideSec = 120;        // default 2 menit
	public int buildAutoHideSec = 180;         // default 3 menit

	// Interface
	public String lastTab = "CHAT";
	public String lastBuildSubTab = "STUDIO";
	public float glassOpacity = 0.86f;
	public String fontScale = "NORMAL";
	public String accentPreset = "ICE_SILVER";
	public boolean fxEnabled = true;
	public boolean animationsEnabled = true;
	public boolean rememberLastTab = true;
	public boolean compactMode = false;

	// Grid & Dynamic Layout
	public String layoutDensity = "BALANCED";   // COMPACT, BALANCED, SPACIOUS
	public String navRailPosition = "LEFT";     // LEFT, RIGHT, TOP
	public String workspaceWidth = "DEFAULT";   // DEFAULT, WIDE, FULL
	public int gridSnapSize = 8;                // 4, 8, 12
	public boolean showLayoutGrid = false;
	public int hudCustomX = -1;
	public int hudCustomY = -1;
	public String layoutPreset = "DEFAULT_STUDIO"; // DEFAULT_STUDIO, MINIMAL_CORNER, WIDE_CHAT, MINING_FOCUS

	// Feedback
	public boolean soundsEnabled = true;
	public float soundVolume = 0.85f;
	public boolean toastEnabled = true;

	// Mini HUD
	public boolean miniHudEnabled = true;
	public String miniHudCorner = "TOP_RIGHT";
	public float miniHudScale = 1.0f;
	public boolean hudShowBuildProgress = true;
	public boolean hudShowLayer = true;
	public boolean hudShowOreArrow = true;
	public boolean hudHideOnF3 = true;

	// Hologram default & QoL
	public float defaultAlpha = 0.46f;
	public boolean showBoundingBox = true;
	public boolean showExtraBlocks = false;
	public boolean verifierEnabled = true;
	public boolean autoPreviewAfterGenerate = true;
	public boolean snapYToFeet = false;
	public boolean crosshairInspector = true;
	public boolean includeOpenedContainers = true;
	public String holoAnchorMode = "CENTER";    // CENTER, FRONT_LEFT, FRONT_RIGHT, BACK_LEFT, BACK_RIGHT

	// Mining & bounded scan range
	public boolean miningEnabled = false;
	public int miningHorizontalRadius = 24;
	public int miningDepthDown = 16;
	public int miningHeightUp = 8;
	public int miningScanIntervalTicks = 20;
	public int miningMaxRenderedOres = 80;
	public boolean miningTracer = true;
	public boolean miningShowLabels = true;
	public boolean miningLavaWarning = true;
	public boolean miningGroupVeins = true;
	public List<String> selectedOres = new ArrayList<>(List.of("diamond", "ancient_debris", "emerald"));

	// System & Chat
	public boolean chatEnterToSend = true;
	public int chatMaxHistory = 50;

	private static AiUiConfig instance;

	public static AiUiConfig get() {
		if (instance == null) {
			instance = load();
			instance.applyToRenderer();
		}
		return instance;
	}

	public static void reload() {
		instance = load();
		instance.applyToRenderer();
	}

	private static AiUiConfig load() {
		AiUiConfig cfg = new AiUiConfig();
		try {
			if (Files.isRegularFile(PATH)) {
				AiUiConfig parsed = GSON.fromJson(Files.readString(PATH), AiUiConfig.class);
				if (parsed != null) cfg = parsed;
			} else {
				cfg.sanitize();
				cfg.save();
				return cfg;
			}
		} catch (Exception ignored) {
			cfg = new AiUiConfig();
		}
		cfg.sanitize();
		return cfg;
	}

	public void sanitize() {
		glassOpacity = clamp(glassOpacity, 0.55f, 0.98f, 0.86f);
		soundVolume = clamp(soundVolume, 0.0f, 1.0f, 0.25f);
		miniHudScale = clamp(miniHudScale, 0.75f, 1.35f, 1.0f);
		defaultAlpha = clamp(defaultAlpha, 0.15f, 1.0f, 0.46f);

		if (lastTab == null || lastTab.isBlank()) lastTab = "CHAT";
		if (lastBuildSubTab == null || lastBuildSubTab.isBlank()) lastBuildSubTab = "STUDIO";
		if (!List.of("SMALL", "NORMAL", "LARGE").contains(fontScale)) fontScale = "NORMAL";
		if (!List.of("ICE_SILVER", "CRISP_CYAN", "SOFT_EMERALD", "PURE_WHITE").contains(accentPreset)) accentPreset = "ICE_SILVER";
		if (!List.of("TOP_LEFT", "TOP_RIGHT", "BOTTOM_LEFT", "BOTTOM_RIGHT").contains(miniHudCorner)) miniHudCorner = "TOP_RIGHT";
		if (!List.of("COMPACT", "BALANCED", "SPACIOUS").contains(layoutDensity)) layoutDensity = "BALANCED";
		if (!List.of("LEFT", "RIGHT", "TOP").contains(navRailPosition)) navRailPosition = "LEFT";
		if (!List.of("DEFAULT", "WIDE", "FULL").contains(workspaceWidth)) workspaceWidth = "DEFAULT";
		if (gridSnapSize != 4 && gridSnapSize != 8 && gridSnapSize != 12) gridSnapSize = 8;
		if (!List.of("CENTER", "FRONT_LEFT", "FRONT_RIGHT", "BACK_LEFT", "BACK_RIGHT").contains(holoAnchorMode)) holoAnchorMode = "CENTER";

		miningAutoHideSec = Math.max(30, Math.min(600, miningAutoHideSec));
		buildAutoHideSec = Math.max(30, Math.min(600, buildAutoHideSec));
		miningHorizontalRadius = Math.max(8, Math.min(64, miningHorizontalRadius));
		miningDepthDown = Math.max(4, Math.min(48, miningDepthDown));
		miningHeightUp = Math.max(2, Math.min(24, miningHeightUp));
		if (miningScanIntervalTicks != 10 && miningScanIntervalTicks != 20 && miningScanIntervalTicks != 40) miningScanIntervalTicks = 20;
		miningMaxRenderedOres = Math.max(20, Math.min(150, miningMaxRenderedOres));
		if (selectedOres == null) selectedOres = new ArrayList<>(List.of("diamond", "ancient_debris", "emerald"));
		if (chatMaxHistory != 20 && chatMaxHistory != 50 && chatMaxHistory != 100) chatMaxHistory = 50;
	}

	private static float clamp(float v, float min, float max, float def) {
		return Float.isFinite(v) ? Math.max(min, Math.min(max, v)) : def;
	}

	public void applyLayoutPreset(String preset) {
		this.layoutPreset = preset;
		switch (preset) {
			case "MINIMAL_CORNER" -> {
				layoutDensity = "COMPACT";
				navRailPosition = "TOP";
				workspaceWidth = "DEFAULT";
				miniHudScale = 0.85f;
				miniHudCorner = "TOP_RIGHT";
				hudCustomX = -1;
				hudCustomY = -1;
			}
			case "WIDE_CHAT" -> {
				layoutDensity = "BALANCED";
				navRailPosition = "LEFT";
				workspaceWidth = "WIDE";
				lastTab = "CHAT";
			}
			case "MINING_FOCUS" -> {
				layoutDensity = "COMPACT";
				navRailPosition = "TOP";
				workspaceWidth = "DEFAULT";
				lastTab = "MINING";
				hudShowOreArrow = true;
				hudShowBuildProgress = false;
			}
			default -> {
				layoutDensity = "BALANCED";
				navRailPosition = "LEFT";
				workspaceWidth = "DEFAULT";
				miniHudScale = 1.0f;
				hudCustomX = -1;
				hudCustomY = -1;
			}
		}
		save();
	}

	public void applyToRenderer() {
		sanitize();
		SchematicWorldRenderer.setGhostAlpha(defaultAlpha);
		SchematicWorldRenderer.setVerifierEnabled(verifierEnabled);
		SchematicWorldRenderer.setShowExtraBlocks(showExtraBlocks);
		SchematicWorldRenderer.setShowBoundingBox(showBoundingBox);
		try { ModConfig.get().maxStoredChatMessages = chatMaxHistory; } catch (Exception ignored) {}
	}

	public int getAccentColor() {
		return switch (accentPreset) {
			case "CRISP_CYAN" -> 0xFF4CE6F5;
			case "SOFT_EMERALD" -> 0xFF5EE3A1;
			case "PURE_WHITE" -> 0xFFF2F5F8;
			default -> 0xFF8FD3FF;
		};
	}

	public void resetLayoutOnly() {
		layoutDensity = "BALANCED";
		navRailPosition = "LEFT";
		workspaceWidth = "DEFAULT";
		gridSnapSize = 8;
		showLayoutGrid = false;
		hudCustomX = -1;
		hudCustomY = -1;
		layoutPreset = "DEFAULT_STUDIO";
		save();
	}

	public void resetToDefaults() {
		AiUiConfig def = new AiUiConfig();
		this.masterEnabled = def.masterEnabled;
		this.miningAutoHideSec = def.miningAutoHideSec;
		this.buildAutoHideSec = def.buildAutoHideSec;
		this.lastTab = def.lastTab;
		this.lastBuildSubTab = def.lastBuildSubTab;
		this.glassOpacity = def.glassOpacity;
		this.fontScale = def.fontScale;
		this.accentPreset = def.accentPreset;
		this.fxEnabled = def.fxEnabled;
		this.animationsEnabled = def.animationsEnabled;
		this.rememberLastTab = def.rememberLastTab;
		this.compactMode = def.compactMode;
		this.layoutDensity = def.layoutDensity;
		this.navRailPosition = def.navRailPosition;
		this.workspaceWidth = def.workspaceWidth;
		this.gridSnapSize = def.gridSnapSize;
		this.showLayoutGrid = def.showLayoutGrid;
		this.hudCustomX = def.hudCustomX;
		this.hudCustomY = def.hudCustomY;
		this.layoutPreset = def.layoutPreset;
		this.soundsEnabled = def.soundsEnabled;
		this.soundVolume = def.soundVolume;
		this.toastEnabled = def.toastEnabled;
		this.miniHudEnabled = def.miniHudEnabled;
		this.miniHudCorner = def.miniHudCorner;
		this.miniHudScale = def.miniHudScale;
		this.hudShowBuildProgress = def.hudShowBuildProgress;
		this.hudShowLayer = def.hudShowLayer;
		this.hudShowOreArrow = def.hudShowOreArrow;
		this.hudHideOnF3 = def.hudHideOnF3;
		this.defaultAlpha = def.defaultAlpha;
		this.showBoundingBox = def.showBoundingBox;
		this.showExtraBlocks = def.showExtraBlocks;
		this.verifierEnabled = def.verifierEnabled;
		this.autoPreviewAfterGenerate = def.autoPreviewAfterGenerate;
		this.snapYToFeet = def.snapYToFeet;
		this.crosshairInspector = def.crosshairInspector;
		this.includeOpenedContainers = def.includeOpenedContainers;
		this.holoAnchorMode = def.holoAnchorMode;
		this.miningEnabled = def.miningEnabled;
		this.miningHorizontalRadius = def.miningHorizontalRadius;
		this.miningDepthDown = def.miningDepthDown;
		this.miningHeightUp = def.miningHeightUp;
		this.miningScanIntervalTicks = def.miningScanIntervalTicks;
		this.miningMaxRenderedOres = def.miningMaxRenderedOres;
		this.miningTracer = def.miningTracer;
		this.miningShowLabels = def.miningShowLabels;
		this.miningLavaWarning = def.miningLavaWarning;
		this.miningGroupVeins = def.miningGroupVeins;
		this.selectedOres = new ArrayList<>(def.selectedOres);
		this.chatEnterToSend = def.chatEnterToSend;
		this.chatMaxHistory = def.chatMaxHistory;
		applyToRenderer();
		save();
	}

	public void save() {
		sanitize();
		try {
			Files.createDirectories(PATH.getParent());
			Path tmp = PATH.resolveSibling(PATH.getFileName() + ".tmp");
			Files.writeString(tmp, GSON.toJson(this));
			try {
				Files.move(tmp, PATH, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
			} catch (IOException ex) {
				Files.move(tmp, PATH, StandardCopyOption.REPLACE_EXISTING);
			}
		} catch (IOException ignored) {
		}
	}
}
