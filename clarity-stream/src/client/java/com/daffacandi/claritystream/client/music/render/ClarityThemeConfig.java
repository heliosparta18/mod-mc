package com.daffacandi.claritystream.client.music.render;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import net.fabricmc.loader.api.FabricLoader;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/**
 * ClarityMod Liquid Glass v4 — Pure SOLID theme engine (RGB rainbow removed per user request).
 * Supports 10 curated solid Liquid Glass presets + optional subtle Equalizer brightness pulse.
 */
public final class ClarityThemeConfig {
	private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
	private static final Path PATH = FabricLoader.getInstance().getConfigDir().resolve("clarity-theme-v3.json");
	private static ClarityThemeConfig instance;

	public enum ColorMode {
		SOLID, EQUALIZER_REACTIVE
	}

	public enum FreqBand {
		BASS_LOW, MID_VOCAL, HIGH_TREBLE, FULL_RMS, PER_BAR_SPECTRUM
	}

	public static class EqConfig {
		public FreqBand frequencyBand = FreqBand.FULL_RMS;
		public float minBrightness = 0.55f;
		public float maxBrightness = 1.0f;
		public float sensitivity = 1.3f;
		public boolean beatFlash = false;

		public EqConfig() {}

		public EqConfig(FreqBand band, float minB, float maxB, float sens, boolean flash) {
			this.frequencyBand = band;
			this.minBrightness = minB;
			this.maxBrightness = maxB;
			this.sensitivity = sens;
			this.beatFlash = flash;
		}
	}

	public static class RgbConfig {
		public float speed = 0.0f;
		public float saturation = 0.0f;
		public float brightness = 1.0f;
		public float spreadAngle = 0.0f;
	}

	public static class TargetConfig {
		public ColorMode mode = ColorMode.SOLID;
		public String primaryHex = "#38BDF8";
		public String secondaryHex = "#818CF8";
		public float opacity = 1.0f;
		public EqConfig eqConfig = new EqConfig();
		public RgbConfig rgbConfig = new RgbConfig();

		public TargetConfig() {}

		public TargetConfig(ColorMode mode, String primary, String secondary, float opacity) {
			this.mode = mode;
			this.primaryHex = primary;
			this.secondaryHex = secondary;
			this.opacity = opacity;
		}

		public int primaryArgb() {
			return parseHex(primaryHex, 0xFF38BDF8);
		}

		public int secondaryArgb() {
			return parseHex(secondaryHex, 0xFF818CF8);
		}
	}

	public record SolidPreset(String id, String name, String windowBg, String cardBg,
							  String borderHex, String accentHex, String accent2Hex, String textHex) {
	}

	public static final List<SolidPreset> SOLID_PRESETS = List.of(
			new SolidPreset("liquid_glass_default", "Frost", "#141923", "#1E293B", "#4DFFFFFF", "#38BDF8", "#818CF8", "#F8FAFC"),
			new SolidPreset("velvet_amethyst_glass", "Amethyst", "#3B176F", "#4C1D95", "#5CE9D5FF", "#C084FC", "#F472B6", "#FFFFFF"),
			new SolidPreset("ios_obsidian_notch", "Obsidian", "#09090E", "#161820", "#38FFFFFF", "#22C55E", "#4ADE80", "#FFFFFF"),
			new SolidPreset("sunset_liquid_coral", "Coral", "#5E2312", "#7C2D12", "#50FDBA74", "#FB923C", "#F43F5E", "#FFF7ED"),
			new SolidPreset("emerald_aurora_glass", "Emerald", "#063D2F", "#064E3B", "#4D6EE7B7", "#34D399", "#2DD4BF", "#ECFDF5"),
			new SolidPreset("sakura_rose_quartz", "Sakura", "#5D1331", "#831843", "#55FBCFE8", "#F472B6", "#FB7185", "#FDF2F8"),
			new SolidPreset("midnight_sapphire", "Sapphire", "#13265A", "#1E3A8A", "#5093C5FD", "#60A5FA", "#38BDF8", "#EFF6FF"),
			new SolidPreset("golden_amber_lounge", "Amber", "#4D220A", "#78350F", "#50FCD34D", "#FBBF24", "#F59E0B", "#FFFBEB"),
			new SolidPreset("arctic_crystal_frost", "Arctic", "#1E293B", "#334155", "#5EE2E8F0", "#E2E8F0", "#38BDF8", "#FFFFFF"),
			new SolidPreset("minimal_slate", "Slate", "#111318", "#1F242E", "#4094A3B8", "#94A3B8", "#CBD5E1", "#F8FAFC")
	);

	public static final String[] TARGET_KEYS = {
			"Window Glass", "Card Surface", "Card Border",
			"Aksen & Tombol", "Waveform", "Teks Utama", "Teks Lirik & HUD"
	};

	public boolean dynamicEngineEnabled = true;
	public int activeTargetIdx = 0;
	public String activePresetId = "liquid_glass_default";
	public TargetConfig windowGlass = new TargetConfig(ColorMode.SOLID, "#141923", "#0B0E14", 0.84f);
	public TargetConfig cardSurface = new TargetConfig(ColorMode.SOLID, "#1E293B", "#334155", 0.58f);
	public TargetConfig cardBorder = new TargetConfig(ColorMode.SOLID, "#4DFFFFFF", "#38FFFFFF", 0.34f);
	public TargetConfig accentAndControls = new TargetConfig(ColorMode.SOLID, "#38BDF8", "#818CF8", 1.0f);
	public TargetConfig waveformAndVisualizer = new TargetConfig(ColorMode.SOLID, "#38BDF8", "#818CF8", 1.0f);
	public TargetConfig primaryText = new TargetConfig(ColorMode.SOLID, "#F8FAFC", "#CBD5E1", 1.0f);
	public TargetConfig lyricsAndHud = new TargetConfig(ColorMode.SOLID, "#38BDF8", "#818CF8", 1.0f);

	public static ClarityThemeConfig get() {
		if (instance == null) {
			instance = load();
		}
		return instance;
	}

	public TargetConfig targetByIndex(int idx) {
		return switch (Math.max(0, Math.min(TARGET_KEYS.length - 1, idx))) {
			case 0 -> windowGlass;
			case 1 -> cardSurface;
			case 2 -> cardBorder;
			case 3 -> accentAndControls;
			case 4 -> waveformAndVisualizer;
			case 5 -> primaryText;
			default -> lyricsAndHud;
		};
	}

	public void applyPreset(String presetId) {
		SolidPreset found = SOLID_PRESETS.get(0);
		for (SolidPreset p : SOLID_PRESETS) {
			if (p.id().equals(presetId)) {
				found = p;
				break;
			}
		}
		this.activePresetId = found.id();
		this.dynamicEngineEnabled = true;

		windowGlass.mode = ColorMode.SOLID;
		windowGlass.primaryHex = found.windowBg();
		windowGlass.opacity = 0.84f;

		cardSurface.mode = ColorMode.SOLID;
		cardSurface.primaryHex = found.cardBg();
		cardSurface.opacity = 0.58f;

		cardBorder.mode = ColorMode.SOLID;
		cardBorder.primaryHex = found.borderHex().length() > 7 ? "#" + found.borderHex().substring(3) : found.borderHex();
		cardBorder.opacity = 0.34f;

		accentAndControls.mode = ColorMode.SOLID;
		accentAndControls.primaryHex = found.accentHex();
		accentAndControls.secondaryHex = found.accent2Hex();
		accentAndControls.opacity = 1.0f;

		waveformAndVisualizer.mode = ColorMode.SOLID;
		waveformAndVisualizer.primaryHex = found.accentHex();
		waveformAndVisualizer.secondaryHex = found.accent2Hex();
		waveformAndVisualizer.opacity = 1.0f;

		primaryText.mode = ColorMode.SOLID;
		primaryText.primaryHex = found.textHex();
		primaryText.opacity = 1.0f;

		lyricsAndHud.mode = ColorMode.SOLID;
		lyricsAndHud.primaryHex = found.accentHex();
		lyricsAndHud.secondaryHex = found.accent2Hex();
		lyricsAndHud.opacity = 1.0f;
		save();
	}

	public static int parseHex(String hex, int fallback) {
		if (hex == null || hex.isBlank()) return fallback;
		String clean = hex.trim().replace("#", "");
		try {
			if (clean.length() == 6) {
				return 0xFF000000 | Integer.parseInt(clean, 16);
			}
			if (clean.length() == 8) {
				return (int) Long.parseLong(clean, 16);
			}
		} catch (NumberFormatException ignored) {
		}
		return fallback;
	}

	private static ClarityThemeConfig load() {
		try {
			if (Files.exists(PATH)) {
				ClarityThemeConfig loaded = GSON.fromJson(Files.readString(PATH), ClarityThemeConfig.class);
				if (loaded != null) {
					loaded.ensureDefaults();
					return loaded;
				}
			}
		} catch (Exception ignored) {
		}
		ClarityThemeConfig def = new ClarityThemeConfig();
		def.save();
		return def;
	}

	private void ensureDefaults() {
		ClarityThemeConfig d = new ClarityThemeConfig();
		if (windowGlass == null) windowGlass = d.windowGlass;
		if (cardSurface == null) cardSurface = d.cardSurface;
		if (cardBorder == null) cardBorder = d.cardBorder;
		if (accentAndControls == null) accentAndControls = d.accentAndControls;
		if (waveformAndVisualizer == null) waveformAndVisualizer = d.waveformAndVisualizer;
		if (primaryText == null) primaryText = d.primaryText;
		if (lyricsAndHud == null) lyricsAndHud = d.lyricsAndHud;
		// Force SOLID if old saved file had removed RGB enum
		if (windowGlass.mode == null) windowGlass.mode = ColorMode.SOLID;
		if (cardSurface.mode == null) cardSurface.mode = ColorMode.SOLID;
		if (cardBorder.mode == null) cardBorder.mode = ColorMode.SOLID;
		if (accentAndControls.mode == null) accentAndControls.mode = ColorMode.SOLID;
		if (waveformAndVisualizer.mode == null) waveformAndVisualizer.mode = ColorMode.SOLID;
		if (primaryText.mode == null) primaryText.mode = ColorMode.SOLID;
		if (lyricsAndHud.mode == null) lyricsAndHud.mode = ColorMode.SOLID;
		activeTargetIdx = Math.max(0, Math.min(TARGET_KEYS.length - 1, activeTargetIdx));
	}

	public void save() {
		try {
			ensureDefaults();
			Files.createDirectories(PATH.getParent());
			Files.writeString(PATH, GSON.toJson(this));
		} catch (Exception ignored) {
		}
	}
}
