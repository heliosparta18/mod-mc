package com.daffacandi.claritystream.client.config;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import net.fabricmc.loader.api.FabricLoader;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;

public class GlassConfig {
	private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
	private static final Path CONFIG_PATH = FabricLoader.getInstance().getConfigDir().resolve("liquidglass.json");
	private static GlassConfig instance;

	public boolean enabled = true;
	public boolean smoothTransition = true;
	public String activePreset = "LIQUID_GLASS";

	public float blurRadius = 30.0f;
	public float darkness = -0.10f;
	public float opacity = 0.24f;
	public float cornerRadius = 16.0f;
	public float borderHighlight = 0.85f;
	public float refraction = 0.95f;
	public String tintHex = "#F8FBFF";

	public Map<String, ThemeProfile> profiles = createDefaultProfiles();

	public static class ThemeProfile {
		public float blurRadius;
		public float darkness;
		public float opacity;
		public float cornerRadius;
		public float borderHighlight;
		public float refraction;
		public String tintHex;

		public ThemeProfile() {
		}

		public ThemeProfile(float blurRadius, float darkness, float opacity, float cornerRadius,
							float borderHighlight, float refraction, String tintHex) {
			this.blurRadius = blurRadius;
			this.darkness = darkness;
			this.opacity = opacity;
			this.cornerRadius = cornerRadius;
			this.borderHighlight = borderHighlight;
			this.refraction = refraction;
			this.tintHex = tintHex;
		}

		public ThemeProfile copy() {
			return new ThemeProfile(blurRadius, darkness, opacity, cornerRadius, borderHighlight, refraction, tintHex);
		}
	}

	private static Map<String, ThemeProfile> createDefaultProfiles() {
		Map<String, ThemeProfile> map = new LinkedHashMap<>();
		map.put("CUSTOM", defaultProfileFor("CUSTOM"));
		map.put("CLEAR", defaultProfileFor("CLEAR"));
		map.put("FROSTED", defaultProfileFor("FROSTED"));
		map.put("DARK_SMOKE", defaultProfileFor("DARK_SMOKE"));
		map.put("LIQUID_GLASS", defaultProfileFor("LIQUID_GLASS"));
		return map;
	}

	public static ThemeProfile defaultProfileFor(String preset) {
		return switch (preset) {
			case "CLEAR" -> new ThemeProfile(25.0f, 0.0f, 0.30f, 14.0f, 0.45f, 0.75f, "#FFFFFF");
			case "FROSTED" -> new ThemeProfile(70.0f, -0.55f, 0.72f, 14.0f, 0.50f, 0.55f, "#F4F8FF");
			case "DARK_SMOKE" -> new ThemeProfile(55.0f, 0.75f, 0.78f, 12.0f, 0.30f, 0.50f, "#181C24");
			case "LIQUID_GLASS" -> new ThemeProfile(30.0f, -0.10f, 0.24f, 16.0f, 0.85f, 0.95f, "#F8FBFF");
			default -> new ThemeProfile(45.0f, 0.15f, 0.65f, 12.0f, 0.35f, 0.60f, "#FFFFFF");
		};
	}

	public static GlassConfig get() {
		if (instance == null) {
			instance = load();
		}
		return instance;
	}

	public static GlassConfig load() {
		if (!Files.exists(CONFIG_PATH)) {
			GlassConfig cfg = new GlassConfig();
			cfg.save();
			return cfg;
		}
		try {
			String json = Files.readString(CONFIG_PATH);
			GlassConfig loaded = GSON.fromJson(json, GlassConfig.class);
			if (loaded == null) {
				loaded = new GlassConfig();
			}
			loaded.ensureProfiles();
			loaded.loadFromActiveProfile();
			loaded.clamp();
			return loaded;
		} catch (Exception e) {
			return new GlassConfig();
		}
	}

	public void save() {
		syncActiveProfile();
		clamp();
		try {
			Files.createDirectories(CONFIG_PATH.getParent());
			Path tmp = CONFIG_PATH.resolveSibling(CONFIG_PATH.getFileName() + ".tmp");
			Files.writeString(tmp, GSON.toJson(this));
			try {
				Files.move(tmp, CONFIG_PATH, java.nio.file.StandardCopyOption.REPLACE_EXISTING, java.nio.file.StandardCopyOption.ATOMIC_MOVE);
			} catch (IOException atomicEx) {
				Files.move(tmp, CONFIG_PATH, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
			}
		} catch (IOException ignored) {
		}
	}

	public GlassConfig copy() {
		GlassConfig c = new GlassConfig();
		c.copyFrom(this);
		return c;
	}

	public void copyFrom(GlassConfig other) {
		this.enabled = other.enabled;
		this.smoothTransition = other.smoothTransition;
		this.activePreset = other.activePreset;
		this.blurRadius = other.blurRadius;
		this.darkness = other.darkness;
		this.opacity = other.opacity;
		this.cornerRadius = other.cornerRadius;
		this.borderHighlight = other.borderHighlight;
		this.refraction = other.refraction;
		this.tintHex = other.tintHex;
		this.profiles = new LinkedHashMap<>();
		if (other.profiles != null) {
			for (Map.Entry<String, ThemeProfile> entry : other.profiles.entrySet()) {
				this.profiles.put(entry.getKey(), entry.getValue().copy());
			}
		}
		ensureProfiles();
		clamp();
	}

	public void ensureProfiles() {
		if (profiles == null) {
			profiles = createDefaultProfiles();
		}
		for (String key : new String[]{"CUSTOM", "CLEAR", "FROSTED", "DARK_SMOKE", "LIQUID_GLASS"}) {
			profiles.computeIfAbsent(key, GlassConfig::defaultProfileFor);
		}
	}

	public void syncActiveProfile() {
		ensureProfiles();
		clamp();
		ThemeProfile p = profiles.computeIfAbsent(activePreset, GlassConfig::defaultProfileFor);
		p.blurRadius = this.blurRadius;
		p.darkness = this.darkness;
		p.opacity = this.opacity;
		p.cornerRadius = this.cornerRadius;
		p.borderHighlight = this.borderHighlight;
		p.refraction = this.refraction;
		p.tintHex = this.tintHex;
	}

	public void loadFromActiveProfile() {
		ensureProfiles();
		ThemeProfile p = profiles.getOrDefault(activePreset, defaultProfileFor(activePreset));
		this.blurRadius = p.blurRadius;
		this.darkness = p.darkness;
		this.opacity = p.opacity;
		this.cornerRadius = p.cornerRadius;
		this.borderHighlight = p.borderHighlight;
		this.refraction = p.refraction;
		this.tintHex = p.tintHex;
		clamp();
	}

	public void resetActiveTheme() {
		ensureProfiles();
		ThemeProfile def = defaultProfileFor(activePreset);
		profiles.put(activePreset, def);
		loadFromActiveProfile();
	}

	public void applyPreset(String preset) {
		syncActiveProfile();
		this.activePreset = preset;
		loadFromActiveProfile();
	}

	public void clamp() {
		blurRadius = Math.max(0.0f, Math.min(100.0f, blurRadius));
		darkness = Math.max(-1.0f, Math.min(1.0f, darkness));
		opacity = Math.max(0.0f, Math.min(1.0f, opacity));
		cornerRadius = Math.max(0.0f, Math.min(24.0f, cornerRadius));
		borderHighlight = Math.max(0.0f, Math.min(1.0f, borderHighlight));
		refraction = Math.max(0.0f, Math.min(1.0f, refraction));
		if (tintHex == null || !tintHex.matches("^#[0-9A-Fa-f]{6}$")) {
			tintHex = "#FFFFFF";
		}
		if (activePreset == null || (!activePreset.equals("CUSTOM") && !activePreset.equals("CLEAR")
				&& !activePreset.equals("FROSTED") && !activePreset.equals("DARK_SMOKE")
				&& !activePreset.equals("LIQUID_GLASS"))) {
			activePreset = "LIQUID_GLASS";
		}
	}

	public int parseTintRgb() {
		try {
			return Integer.parseInt(tintHex.substring(1), 16);
		} catch (Exception e) {
			return 0xFFFFFF;
		}
	}
}
