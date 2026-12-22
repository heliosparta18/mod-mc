package com.aibuilder.config;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

public class ModConfig {
	private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
	private static final Path CONFIG_PATH = FabricLoader.getInstance().getConfigDir().resolve("ai-builder-assistant.json");
	private static ModConfig instance;

	public boolean enabled = true;
	public String geminiApiKey = "";
	public String geminiModel = "gemini-2.5-flash";
	public int maxHistoryMessages = 16;
	public boolean persistHistory = true;
	public float hologramOpacity = 0.45f;
	public int renderDistance = 24;
	public boolean showMiningHelper = true;
	public boolean showWrongBlockHighlight = true;
	public String activeWaypoint = "";
	public List<Waypoint> waypoints = new ArrayList<>();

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
		return mc.level != null && mc.hasSingleplayerServer();
	}

	public static ModConfig get() {
		if (instance == null) {
			instance = load();
		}
		return instance;
	}

	public static ModConfig load() {
		if (!Files.exists(CONFIG_PATH)) {
			ModConfig cfg = new ModConfig();
			cfg.save();
			return cfg;
		}
		try {
			ModConfig loaded = GSON.fromJson(Files.readString(CONFIG_PATH), ModConfig.class);
			if (loaded == null) {
				loaded = new ModConfig();
			}
			loaded.clamp();
			return loaded;
		} catch (Exception e) {
			return new ModConfig();
		}
	}

	public void save() {
		clamp();
		try {
			Files.createDirectories(CONFIG_PATH.getParent());
			Files.writeString(CONFIG_PATH, GSON.toJson(this));
		} catch (IOException ignored) {
		}
	}

	public void clamp() {
		if (geminiApiKey == null) geminiApiKey = "";
		if (geminiModel == null || geminiModel.isBlank()) geminiModel = "gemini-2.5-flash";
		if (activeWaypoint == null) activeWaypoint = "";
		maxHistoryMessages = Math.max(2, Math.min(40, maxHistoryMessages));
		hologramOpacity = Math.max(0.1f, Math.min(0.95f, hologramOpacity));
		renderDistance = Math.max(8, Math.min(64, renderDistance));
		if (waypoints == null) waypoints = new ArrayList<>();
	}
}
