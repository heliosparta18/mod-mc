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
			new SolidPreset("frosted_blur", "Frosted Blur", "#141923", "#1E293B", "#4DFFFFFF", "#38BDF8", "#818CF8", "#F8FAFC"),
			new SolidPreset("catppuccin_mocha", "Catppuccin Mocha", "#1E1E2E", "#313244", "#4DCBA6F7", "#CBA6F7", "#F5C2E7", "#CDD6F4"),
			new SolidPreset("nord_frost", "Nord Frost", "#2E3440", "#3B4252", "#4D88C0D0", "#88C0D0", "#81A1C1", "#ECEFF4"),
			new SolidPreset("tokyo_night", "Tokyo Night", "#1A1B26", "#24283B", "#4D7AA2F7", "#7AA2F7", "#7DCFFF", "#C0CAF5"),
			new SolidPreset("rgb_ambient", "RGB Ambient", "#0E1117", "#161B24", "#5538BDF8", "#38BDF8", "#A78BFA", "#F8FAFC")
	);

	public boolean isRgbAmbient() {
		return "rgb_ambient".equals(activePresetId);
	}

	public static int sampleRgbAccent(float offset, float alpha) {
		float hue = (float) (((System.currentTimeMillis() * 0.00018) + offset) % 1.0);
		if (hue < 0f) hue += 1f;
		int rgb = java.awt.Color.HSBtoRGB(hue, 0.72f, 0.96f) & 0x00FFFFFF;
		int a = Math.max(0, Math.min(255, Math.round(alpha * 255.0f)));
		return (a << 24) | rgb;
	}

	public static final String[] TARGET_KEYS = {
			"Window Glass", "Card Surface", "Card Border",
			"Aksen & Tombol", "Waveform", "Teks Utama", "Teks Lirik & HUD"
	};

	public boolean dynamicEngineEnabled = true;
	public int activeTargetIdx = 0;
	public String activePresetId = "frosted_blur";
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
		// Unified sync bridge across GlassConfig & MusicConfig so one preset updates every layer
		var gc = com.daffacandi.claritystream.client.config.GlassConfig.get();
		gc.tintHex = found.windowBg().length() >= 7 ? found.windowBg() : "#141923";
		gc.save();
		var mc = com.daffacandi.claritystream.client.music.core.MusicConfig.get();
		mc.customColorA = parseHex(found.accentHex(), 0xFF38BDF8);
		mc.customColorB = parseHex(found.accent2Hex(), 0xFF818CF8);
		mc.save();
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
			Path tmp = PATH.resolveSibling(PATH.getFileName() + ".tmp");
			Files.writeString(tmp, GSON.toJson(this));
			try {
				Files.move(tmp, PATH, java.nio.file.StandardCopyOption.REPLACE_EXISTING, java.nio.file.StandardCopyOption.ATOMIC_MOVE);
			} catch (Exception atomicEx) {
				Files.move(tmp, PATH, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
			}
		} catch (Exception ignored) {
		}
	}
}
