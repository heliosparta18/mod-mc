package com.daffacandi.honor.client;

import com.daffacandi.honor.ReputationTier;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import net.fabricmc.loader.api.FabricLoader;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Client-side UI configuration persisted at config/honor/honor_ui_config.json.
 * Stores independent layouts for all 4 HUD notifications and migrates legacy flat fields.
 */
public final class HonorUiConfig {
	public static final String SLOT_HONOR_NOTIF = "honorNotif";
	public static final String SLOT_OUTLAW_BANNER = "outlawBanner";
	public static final String SLOT_EVENT_BANNER = "eventBanner";
	public static final String SLOT_GIFT_TOAST = "giftToast";
	public static final String[] ALL_SLOTS = {
			SLOT_HONOR_NOTIF, SLOT_OUTLAW_BANNER, SLOT_EVENT_BANNER, SLOT_GIFT_TOAST
	};

	public static final class LayoutEntry {
		public int posX;
		public int posY;
		public float scale;

		public LayoutEntry() {
			this(0, 0, 1.0f);
		}

		public LayoutEntry(int posX, int posY, float scale) {
			this.posX = posX;
			this.posY = posY;
			this.scale = scale;
		}

		public LayoutEntry copy() {
			return new LayoutEntry(posX, posY, scale);
		}

		public void sanitize() {
			posX = Math.max(0, Math.min(2000, posX));
			posY = Math.max(0, Math.min(1200, posY));
			scale = Math.max(0.75f, Math.min(1.50f, Float.isFinite(scale) ? scale : 1.0f));
		}
	}

	private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
	private static final Path CONFIG_PATH = FabricLoader.getInstance()
			.getConfigDir().resolve("honor").resolve("honor_ui_config.json");

	public enum EffectQuality {
		OFF("MATI"),
		LOW("LOW"),
		MEDIUM("MEDIUM"),
		HIGH("HIGH"),
		ULTRA("ULTRA");

		public final String label;

		EffectQuality(String label) {
			this.label = label;
		}

		public EffectQuality next() {
			EffectQuality[] vals = values();
			return vals[(this.ordinal() + 1) % vals.length];
		}
	}

	public boolean gridEnabled = true;
	public boolean snapToGrid = true;
	public EffectQuality effectQuality = EffectQuality.ULTRA;
	public boolean enableAnimations = true;
	public boolean enableParticles = true;
	public boolean enableScreenEffects = true;
	public Map<String, LayoutEntry> layouts = defaultLayouts();
	public Map<String, String> selectedThemes = defaultThemes();
	public Map<String, String> customAccentColors = defaultCustomAccents();

	// Legacy flat fields (read-only for one-time migration; omitted from new saves when null)
	private Integer notifPosX;
	private Integer notifPosY;
	private Float notifScale;

	private static HonorUiConfig instance;

	public static HonorUiConfig get() {
		if (instance == null) {
			instance = load();
		}
		return instance;
	}

	public static String slotLabel(String slot) {
		return switch (slot) {
			case SLOT_OUTLAW_BANNER -> "Outlaw Banner";
			case SLOT_EVENT_BANNER -> "Event Banner";
			case SLOT_GIFT_TOAST -> "Gift Toast";
			default -> "Honor Notif";
		};
	}

	public static Map<String, LayoutEntry> defaultLayouts() {
		Map<String, LayoutEntry> m = new LinkedHashMap<>();
		m.put(SLOT_HONOR_NOTIF, new LayoutEntry(120, 64, 1.0f));
		m.put(SLOT_OUTLAW_BANNER, new LayoutEntry(120, 16, 1.0f));
		m.put(SLOT_EVENT_BANNER, new LayoutEntry(120, 104, 1.0f));
		m.put(SLOT_GIFT_TOAST, new LayoutEntry(16, 144, 1.0f));
		return m;
	}

	private static Map<String, String> defaultThemes() {
		Map<String, String> m = new LinkedHashMap<>();
		for (ReputationTier t : ReputationTier.values()) {
			m.put(t.name(), HonorThemeRegistry.defaultFor(t).id());
		}
		return m;
	}

	private static Map<String, String> defaultCustomAccents() {
		Map<String, String> m = new LinkedHashMap<>();
		for (ReputationTier t : ReputationTier.values()) {
			m.put(t.name(), "");
		}
		return m;
	}

	private static HonorUiConfig load() {
		HonorUiConfig cfg = new HonorUiConfig();
		try {
			if (Files.isRegularFile(CONFIG_PATH)) {
				HonorUiConfig parsed = GSON.fromJson(Files.readString(CONFIG_PATH), HonorUiConfig.class);
				if (parsed != null) cfg = parsed;
			} else {
				cfg.sanitize();
				cfg.save();
				return cfg;
			}
		} catch (Exception ignored) {
			cfg = new HonorUiConfig();
		}
		cfg.migrateLegacy();
		cfg.sanitize();
		return cfg;
	}

	private void migrateLegacy() {
		if (layouts == null) layouts = new LinkedHashMap<>();
		if (notifPosX != null || notifPosY != null || notifScale != null) {
			if (!layouts.containsKey(SLOT_HONOR_NOTIF)) {
				int lx = notifPosX != null ? notifPosX : 120;
				int ly = notifPosY != null ? notifPosY : 64;
				float ls = notifScale != null ? notifScale : 1.0f;
				layouts.put(SLOT_HONOR_NOTIF, new LayoutEntry(lx, ly, ls));
			}
			notifPosX = null;
			notifPosY = null;
			notifScale = null;
		}
	}

	public void sanitize() {
		if (layouts == null) layouts = defaultLayouts();
		Map<String, LayoutEntry> defs = defaultLayouts();
		for (String slot : ALL_SLOTS) {
			LayoutEntry entry = layouts.get(slot);
			if (entry == null) {
				entry = defs.get(slot).copy();
				layouts.put(slot, entry);
			}
			entry.sanitize();
		}
		if (effectQuality == null) effectQuality = EffectQuality.ULTRA;
		if (selectedThemes == null) selectedThemes = defaultThemes();
		if (customAccentColors == null) customAccentColors = defaultCustomAccents();
		for (ReputationTier t : ReputationTier.values()) {
			String key = t.name();
			String tid = selectedThemes.get(key);
			selectedThemes.put(key, HonorThemeRegistry.find(t, tid).id());
			String hex = customAccentColors.getOrDefault(key, "");
			customAccentColors.put(key, isValidHex(hex) ? hex.toUpperCase() : "");
		}
	}

	public LayoutEntry layout(String slot) {
		if (layouts == null) layouts = defaultLayouts();
		LayoutEntry entry = layouts.get(slot);
		if (entry == null) {
			entry = defaultLayouts().getOrDefault(slot, new LayoutEntry(120, 64, 1.0f)).copy();
			layouts.put(slot, entry);
		}
		entry.sanitize();
		return entry;
	}

	public LayoutEntry honorNotif() {
		return layout(SLOT_HONOR_NOTIF);
	}

	public void resetLayoutsToDefault() {
		this.layouts = defaultLayouts();
	}

	public void setEffectQuality(EffectQuality q) {
		this.effectQuality = (q == null) ? EffectQuality.ULTRA : q;
		switch (this.effectQuality) {
			case OFF -> {
				enableAnimations = false;
				enableParticles = false;
				enableScreenEffects = false;
			}
			case LOW -> {
				enableAnimations = true;
				enableParticles = false;
				enableScreenEffects = false;
			}
			case MEDIUM -> {
				enableAnimations = true;
				enableParticles = true;
				enableScreenEffects = false;
			}
			case HIGH, ULTRA -> {
				enableAnimations = true;
				enableParticles = true;
				enableScreenEffects = true;
			}
		}
	}

	public boolean animOn() {
		return effectQuality != EffectQuality.OFF && enableAnimations;
	}

	public boolean particlesOn() {
		return effectQuality.ordinal() >= EffectQuality.MEDIUM.ordinal() && enableParticles;
	}

	public boolean screenFxOn() {
		return effectQuality.ordinal() >= EffectQuality.HIGH.ordinal() && enableScreenEffects;
	}

	public boolean bloomOn() {
		return effectQuality != EffectQuality.OFF && enableScreenEffects;
	}

	/** True if manual toggles diverge from the selected EffectQuality preset's defaults. */
	public boolean isCustomEffectState() {
		if (effectQuality == null) return false;
		return switch (effectQuality) {
			case OFF -> enableAnimations || enableParticles || enableScreenEffects;
			case LOW -> !enableAnimations || enableParticles || enableScreenEffects;
			case MEDIUM -> !enableAnimations || !enableParticles || enableScreenEffects;
			case HIGH, ULTRA -> !enableAnimations || !enableParticles || !enableScreenEffects;
		};
	}

	public void resetToDefaults() {
		this.gridEnabled = true;
		this.snapToGrid = true;
		this.effectQuality = EffectQuality.ULTRA;
		this.enableAnimations = true;
		this.enableParticles = true;
		this.enableScreenEffects = true;
		this.layouts = defaultLayouts();
		this.selectedThemes = defaultThemes();
		this.customAccentColors = defaultCustomAccents();
	}

	public void save() {
		migrateLegacy();
		sanitize();
		try {
			Files.createDirectories(CONFIG_PATH.getParent());
			Path tmp = CONFIG_PATH.resolveSibling(CONFIG_PATH.getFileName() + ".tmp");
			Files.writeString(tmp, GSON.toJson(this));
			try {
				Files.move(tmp, CONFIG_PATH, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
			} catch (IOException ex) {
				Files.move(tmp, CONFIG_PATH, StandardCopyOption.REPLACE_EXISTING);
			}
		} catch (IOException ignored) {
		}
	}

	public HonorUiConfig copy() {
		HonorUiConfig c = new HonorUiConfig();
		c.gridEnabled = this.gridEnabled;
		c.snapToGrid = this.snapToGrid;
		c.effectQuality = this.effectQuality;
		c.enableAnimations = this.enableAnimations;
		c.enableParticles = this.enableParticles;
		c.enableScreenEffects = this.enableScreenEffects;
		c.layouts = new LinkedHashMap<>();
		for (String slot : ALL_SLOTS) {
			c.layouts.put(slot, this.layout(slot).copy());
		}
		c.selectedThemes = new LinkedHashMap<>(this.selectedThemes);
		c.customAccentColors = new LinkedHashMap<>(this.customAccentColors);
		return c;
	}

	public void applyFrom(HonorUiConfig other) {
		this.gridEnabled = other.gridEnabled;
		this.snapToGrid = other.snapToGrid;
		this.effectQuality = other.effectQuality == null ? EffectQuality.ULTRA : other.effectQuality;
		this.enableAnimations = other.enableAnimations;
		this.enableParticles = other.enableParticles;
		this.enableScreenEffects = other.enableScreenEffects;
		this.layouts = new LinkedHashMap<>();
		for (String slot : ALL_SLOTS) {
			this.layouts.put(slot, other.layout(slot).copy());
		}
		this.selectedThemes = new LinkedHashMap<>(other.selectedThemes);
		this.customAccentColors = new LinkedHashMap<>(other.customAccentColors);
		sanitize();
	}

	public String getThemeId(ReputationTier tier) {
		return selectedThemes.getOrDefault(tier.name(), HonorThemeRegistry.defaultFor(tier).id());
	}

	public void setThemeId(ReputationTier tier, String id) {
		selectedThemes.put(tier.name(), HonorThemeRegistry.find(tier, id).id());
	}

	public String getCustomAccent(ReputationTier tier) {
		return customAccentColors.getOrDefault(tier.name(), "");
	}

	public void setCustomAccent(ReputationTier tier, String hex) {
		if (hex == null || hex.trim().isEmpty()) {
			customAccentColors.put(tier.name(), "");
		} else {
			String s = hex.trim();
			if (!s.startsWith("#")) s = "#" + s;
			customAccentColors.put(tier.name(), isValidHex(s) ? s.toUpperCase() : "");
		}
	}

	public static boolean isValidHex(String s) {
		if (s == null || s.length() != 7 || s.charAt(0) != '#') return false;
		for (int i = 1; i < 7; i++) {
			char c = s.charAt(i);
			boolean ok = (c >= '0' && c <= '9') || (c >= 'a' && c <= 'f') || (c >= 'A' && c <= 'F');
			if (!ok) return false;
		}
		return true;
	}

	public static int parseHexRgb(String hex, int fallbackRgb) {
		if (!isValidHex(hex)) return fallbackRgb & 0xFFFFFF;
		try {
			return Integer.parseInt(hex.substring(1), 16) & 0xFFFFFF;
		} catch (NumberFormatException ignored) {
			return fallbackRgb & 0xFFFFFF;
		}
	}

	public static Path getConfigPath() {
		return CONFIG_PATH;
	}
}
