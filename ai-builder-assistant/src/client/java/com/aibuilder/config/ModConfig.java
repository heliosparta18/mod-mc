package com.aibuilder.config;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

public class ModConfig {
	private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
	private static final Path CONFIG_PATH = FabricLoader.getInstance().getConfigDir().resolve("ai-builder").resolve("config.json");
	private static final Path LEGACY_PATH = FabricLoader.getInstance().getConfigDir().resolve("ai-builder-assistant.json");
	private static ModConfig instance;

	public boolean enabled = true;
	public boolean singleplayerOnly = true;
	public boolean enableLocalHologram = true;
	public boolean enableMiningGuide = true;
	public boolean hasSeenOnboarding = false;

	// 1. Tampilan & Glass
	public float glassOpacity = 0.62f;
	public float glassBorderOpacity = 0.14f;
	public int cornerRadius = 10;
	public int blurIntensity = 6;
	public String themePreset = "Monokrom Gelap";
	public String popupSizePreset = "Normal";
	public float uiFontScale = 1.0f;
	public float panelWidthRatio = 0.48f;
	public float panelHeightRatio = 0.78f;
	public float toastPopupScale = 1.0f;
	public boolean autoScaleTextWithPopup = true;
	public boolean lowEffectsMode = false;
	public float animationSpeed = 1.0f;
	public String toastPosition = "Atas Hotbar";
	public int toastDurationSeconds = 6;

	// 2. Chat & AI
	public boolean enableTypewriterEffect = true;
	public int typewriterSpeedMs = 40;
	public boolean autoScrollOnMessage = true;
	public boolean showLocalZeroQuotaBadge = true;
	public boolean showMessageTimestamp = true;
	public int multiTurnContextCount = 6;
	public boolean enableWorldContext = true;
	public boolean enableProactiveTriggers = true;
	public int proactiveCooldownSeconds = 90;
	public String chatProxyUrl = "https://clarity-ai.heliosparta18.workers.dev/";

	// 3. Hologram & Build
	public int renderDistance = 24;
	public int hologramMaxRenderedBlocks = 1500;
	public float hologramOpacity = 0.35f;
	public boolean defaultLayerByLayer = true;
	public boolean autoAdvanceLayer = true;
	public boolean hideCompletedBlocks = true;
	public boolean showWrongBlockHighlight = true;
	public boolean showTerrainPreview = true;
	public boolean showSupportOrder = true;
	public boolean enableAutoPickBlock = true;
	public boolean autoPickIgnoreWhenSneaking = true;
	public int maxPinnedBlueprints = 5;

	// 4. HUD & World Finder
	public boolean showHudPill = true;
	public boolean showBuildProgressPill = true;
	public boolean autoHideHudWhenIdle = false;
	public int finderMaxChunkRadius = 3;
	public int finderMaxCachedTargets = 12;
	public float finderClearDistance = 2.5f;
	public boolean finderShowOffscreenArrow = true;

	// 5. Audio SFX
	public boolean enableUiSounds = true;
	public float uiSoundVolume = 0.45f;
	public boolean sfxOnSend = true;
	public boolean sfxOnReceive = true;
	public boolean sfxOnFinderLock = true;
	public boolean sfxOnLayerComplete = true;

	// 6. Blueprint & Data
	public boolean isolateStoragePerWorld = true;
	public int maxStoredChatMessages = 100;

	// 7. Kontrol & Debug
	public boolean enableDebugLogs = false;

	public String activeWaypoint = "";
	public List<Waypoint> waypoints = new ArrayList<>();

	public static volatile String lastError = "";

	public static class Waypoint {
		public String name;
		public String dimension;
		public int x;
		public int y;
		public int z;

		public Waypoint() {
		}

		public Waypoint(String name, String dimension, int x, int y, int z) {
			this.name = name;
			this.dimension = dimension;
			this.x = x;
			this.y = y;
			this.z = z;
		}
	}

	public static boolean isSingleplayerAllowed() {
		Minecraft mc = Minecraft.getInstance();
		if (mc.level == null) return false;
		return !get().singleplayerOnly || mc.hasSingleplayerServer();
	}

	public static ModConfig get() {
		if (instance == null) {
			instance = load();
		}
		return instance;
	}

	public static ModConfig load() {
		Path src = Files.exists(CONFIG_PATH) ? CONFIG_PATH : (Files.exists(LEGACY_PATH) ? LEGACY_PATH : null);
		if (src == null) {
			ModConfig cfg = new ModConfig();
			cfg.save();
			return cfg;
		}
		try {
			ModConfig loaded = GSON.fromJson(Files.readString(src), ModConfig.class);
			if (loaded == null) loaded = new ModConfig();
			loaded.clamp();
			instance = loaded;
			if (src == LEGACY_PATH) loaded.save();
			return loaded;
		} catch (Exception e) {
			lastError = "Config load error: " + e.getMessage();
			return new ModConfig();
		}
	}

	public void save() {
		clamp();
		WorldStorageManager.atomicWrite(CONFIG_PATH, GSON.toJson(this));
	}

	public int themeSurfaceArgb(float alphaMul) {
		int baseRgb = switch (themePreset) {
			case "Slate Biru" -> 0x0F172A;
			case "Minimal Terang" -> 0xE4E4E7;
			case "High Contrast" -> 0x050507;
			case "Liquid Glass Berwarna" -> 0x141E30;
			default -> 0x121216;
		};
		float op = "High Contrast".equals(themePreset) ? Math.max(0.82f, glassOpacity) : glassOpacity;
		int a = Math.max(10, Math.min(245, Math.round(op * alphaMul * 255.0f)));
		return (a << 24) | baseRgb;
	}

	public boolean isColoredGlass() {
		return "Liquid Glass Berwarna".equals(themePreset);
	}

	public int themeTextColor() {
		if ("Minimal Terang".equals(themePreset)) return 0xFF18181B;
		if (isColoredGlass()) return 0xFFF8FAFC;
		return 0xFFFFFFFF;
	}

	public int themeMutedColor() {
		if ("Minimal Terang".equals(themePreset)) return 0xFF3F3F46;
		if (isColoredGlass()) return 0xFFCBD5E1;
		return 0xFFD4D4D8;
	}

	public void resetAll() {
		ModConfig def = new ModConfig();
		def.hasSeenOnboarding = this.hasSeenOnboarding;
		def.waypoints = this.waypoints;
		def.activeWaypoint = this.activeWaypoint;
		instance = def;
		def.save();
	}

	public void resetCategory(int catIndex) {
		ModConfig d = new ModConfig();
		switch (catIndex) {
			case 0 -> {
				glassOpacity = d.glassOpacity; glassBorderOpacity = d.glassBorderOpacity;
				cornerRadius = d.cornerRadius; blurIntensity = d.blurIntensity;
				themePreset = d.themePreset; popupSizePreset = d.popupSizePreset;
				uiFontScale = d.uiFontScale; panelWidthRatio = d.panelWidthRatio;
				panelHeightRatio = d.panelHeightRatio; toastPopupScale = d.toastPopupScale;
				autoScaleTextWithPopup = d.autoScaleTextWithPopup; lowEffectsMode = d.lowEffectsMode;
				animationSpeed = d.animationSpeed; toastPosition = d.toastPosition;
				toastDurationSeconds = d.toastDurationSeconds;
			}
			case 1 -> {
				enableTypewriterEffect = d.enableTypewriterEffect; typewriterSpeedMs = d.typewriterSpeedMs;
				autoScrollOnMessage = d.autoScrollOnMessage; showLocalZeroQuotaBadge = d.showLocalZeroQuotaBadge;
				showMessageTimestamp = d.showMessageTimestamp; multiTurnContextCount = d.multiTurnContextCount;
				enableWorldContext = d.enableWorldContext; enableProactiveTriggers = d.enableProactiveTriggers;
				proactiveCooldownSeconds = d.proactiveCooldownSeconds; chatProxyUrl = d.chatProxyUrl;
			}
			case 2 -> {
				renderDistance = d.renderDistance; hologramMaxRenderedBlocks = d.hologramMaxRenderedBlocks;
				hologramOpacity = d.hologramOpacity; defaultLayerByLayer = d.defaultLayerByLayer;
				autoAdvanceLayer = d.autoAdvanceLayer; hideCompletedBlocks = d.hideCompletedBlocks;
				showWrongBlockHighlight = d.showWrongBlockHighlight; showTerrainPreview = d.showTerrainPreview;
				showSupportOrder = d.showSupportOrder; enableAutoPickBlock = d.enableAutoPickBlock;
				autoPickIgnoreWhenSneaking = d.autoPickIgnoreWhenSneaking; maxPinnedBlueprints = d.maxPinnedBlueprints;
			}
			case 3 -> {
				showHudPill = d.showHudPill; showBuildProgressPill = d.showBuildProgressPill;
				autoHideHudWhenIdle = d.autoHideHudWhenIdle; finderMaxChunkRadius = d.finderMaxChunkRadius;
				finderMaxCachedTargets = d.finderMaxCachedTargets; finderClearDistance = d.finderClearDistance;
				finderShowOffscreenArrow = d.finderShowOffscreenArrow; singleplayerOnly = d.singleplayerOnly;
			}
			case 4 -> {
				enableUiSounds = d.enableUiSounds; uiSoundVolume = d.uiSoundVolume;
				sfxOnSend = d.sfxOnSend; sfxOnReceive = d.sfxOnReceive;
				sfxOnFinderLock = d.sfxOnFinderLock; sfxOnLayerComplete = d.sfxOnLayerComplete;
			}
			case 5 -> {
				isolateStoragePerWorld = d.isolateStoragePerWorld;
				maxStoredChatMessages = d.maxStoredChatMessages;
			}
			case 6 -> enableDebugLogs = d.enableDebugLogs;
		}
		save();
	}

	public void clamp() {
		if (chatProxyUrl == null || chatProxyUrl.isBlank()) chatProxyUrl = "https://clarity-ai.heliosparta18.workers.dev/";
		if (themePreset == null || themePreset.isBlank()) themePreset = "Monokrom Gelap";
		if (popupSizePreset == null || popupSizePreset.isBlank()) popupSizePreset = "Normal";
		if (toastPosition == null || toastPosition.isBlank()) toastPosition = "Atas Hotbar";
		if (activeWaypoint == null) activeWaypoint = "";
		glassOpacity = Math.max(0.25f, Math.min(0.92f, glassOpacity));
		glassBorderOpacity = Math.max(0.05f, Math.min(0.40f, glassBorderOpacity));
		cornerRadius = Math.max(2, Math.min(18, cornerRadius));
		blurIntensity = Math.max(0, Math.min(10, blurIntensity));
		uiFontScale = Math.max(0.8f, Math.min(1.35f, uiFontScale));
		panelWidthRatio = Math.max(0.35f, Math.min(0.78f, panelWidthRatio));
		panelHeightRatio = Math.max(0.55f, Math.min(0.92f, panelHeightRatio));
		toastPopupScale = Math.max(0.8f, Math.min(1.35f, toastPopupScale));
		animationSpeed = Math.max(0.0f, Math.min(1.5f, animationSpeed));
		toastDurationSeconds = Math.max(2, Math.min(12, toastDurationSeconds));
		typewriterSpeedMs = Math.max(15, Math.min(90, typewriterSpeedMs));
		multiTurnContextCount = Math.max(0, Math.min(10, multiTurnContextCount));
		proactiveCooldownSeconds = Math.max(30, Math.min(300, proactiveCooldownSeconds));
		renderDistance = Math.max(8, Math.min(64, renderDistance));
		hologramMaxRenderedBlocks = Math.max(200, Math.min(4000, hologramMaxRenderedBlocks));
		hologramOpacity = Math.max(0.10f, Math.min(0.85f, hologramOpacity));
		maxPinnedBlueprints = Math.max(1, Math.min(5, maxPinnedBlueprints));
		finderMaxChunkRadius = Math.max(1, Math.min(6, finderMaxChunkRadius));
		finderMaxCachedTargets = Math.max(4, Math.min(24, finderMaxCachedTargets));
		finderClearDistance = Math.max(1.5f, Math.min(5.0f, finderClearDistance));
		uiSoundVolume = Math.max(0.0f, Math.min(1.0f, uiSoundVolume));
		maxStoredChatMessages = Math.max(25, Math.min(300, maxStoredChatMessages));
		if (waypoints == null) waypoints = new ArrayList<>();
	}
}
