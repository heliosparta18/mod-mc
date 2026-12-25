package com.daffacandi.claritystream.client.music.render;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import net.fabricmc.loader.api.FabricLoader;

import java.nio.file.Files;
import java.nio.file.Path;

/**
 * ClarityMod UI Theme v3 — 3-Mode Dynamic Color Engine config (SOLID / EQUALIZER_REACTIVE / RGB_SPECTRUM).
 * Persisted cleanly to config/clarity-theme-v3.json.
 */
public final class ClarityThemeConfig {
	private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
	private static final Path PATH = FabricLoader.getInstance().getConfigDir().resolve("clarity-theme-v3.json");
	private static ClarityThemeConfig instance;

	public enum ColorMode {
		SOLID, EQUALIZER_REACTIVE, RGB_SPECTRUM
	}

	public enum FreqBand {
		BASS_LOW, MID_VOCAL, HIGH_TREBLE, FULL_RMS, PER_BAR_SPECTRUM
	}

	public static class EqConfig {
		public FreqBand frequencyBand = FreqBand.FULL_RMS;
		public float minBrightness = 0.35f;
		public float maxBrightness = 1.0f;
		public float sensitivity = 1.5f;
		public boolean beatFlash = true;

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
		public float speed = 1.0f;
		public float saturation = 0.90f;
		public float brightness = 1.0f;
		public float spreadAngle = 180.0f;

		public RgbConfig() {}

		public RgbConfig(float speed, float sat, float bri, float spread) {
			this.speed = speed;
			this.saturation = sat;
			this.brightness = bri;
			this.spreadAngle = spread;
		}
	}

	public static class TargetConfig {
		public ColorMode mode = ColorMode.SOLID;
		public String primaryHex = "#38BDF8";
		public String secondaryHex = "#C084FC";
		public float opacity = 1.0f;
		public EqConfig eqConfig = new EqConfig();
		public RgbConfig rgbConfig = new RgbConfig();

		public TargetConfig() {}

		public TargetConfig(ColorMode mode, String primary, String secondary, float opacity, EqConfig eq, RgbConfig rgb) {
			this.mode = mode;
			this.primaryHex = primary;
			this.secondaryHex = secondary;
			this.opacity = opacity;
			this.eqConfig = eq;
			this.rgbConfig = rgb;
		}

		public int primaryArgb() {
			return parseHex(primaryHex, 0xFF38BDF8);
		}

		public int secondaryArgb() {
			return parseHex(secondaryHex, 0xFFC084FC);
		}

		public void setPrimaryArgb(int argb) {
			this.primaryHex = String.format("#%06X", argb & 0x00FFFFFF);
		}

		public void setSecondaryArgb(int argb) {
			this.secondaryHex = String.format("#%06X", argb & 0x00FFFFFF);
		}
	}

	public static final String[] TARGET_KEYS = {
			"Window Glass", "Card Surface", "Card Border",
			"Aksen & Tombol", "Waveform", "Teks Utama", "Teks Lirik & HUD"
	};

	public boolean dynamicEngineEnabled = false;
	public int activeTargetIdx = 4; // default: Waveform
	public String activePresetId = "obsidian_solid";
	public TargetConfig windowGlass = new TargetConfig(ColorMode.SOLID, "#0D1017", "#161B26", 0.86f,
			new EqConfig(FreqBand.BASS_LOW, 0.35f, 1.0f, 1.4f, false),
			new RgbConfig(0.4f, 0.70f, 0.25f, 45.0f));
	public TargetConfig cardSurface = new TargetConfig(ColorMode.EQUALIZER_REACTIVE, "#182232", "#38BDF8", 0.65f,
			new EqConfig(FreqBand.FULL_RMS, 0.25f, 0.90f, 1.6f, true),
			new RgbConfig(0.8f, 0.80f, 0.45f, 90.0f));
	public TargetConfig cardBorder = new TargetConfig(ColorMode.RGB_SPECTRUM, "#38BDF8", "#A855F7", 0.78f,
			new EqConfig(FreqBand.BASS_LOW, 0.30f, 1.0f, 1.8f, true),
			new RgbConfig(1.2f, 0.95f, 1.0f, 180.0f));
	public TargetConfig accentAndControls = new TargetConfig(ColorMode.EQUALIZER_REACTIVE, "#38BDF8", "#818CF8", 1.0f,
			new EqConfig(FreqBand.MID_VOCAL, 0.55f, 1.0f, 1.5f, true),
			new RgbConfig(1.0f, 0.90f, 1.0f, 120.0f));
	public TargetConfig waveformAndVisualizer = new TargetConfig(ColorMode.RGB_SPECTRUM, "#38BDF8", "#C084FC", 1.0f,
			new EqConfig(FreqBand.PER_BAR_SPECTRUM, 0.45f, 1.0f, 1.7f, true),
			new RgbConfig(1.5f, 0.95f, 1.0f, 240.0f));
	public TargetConfig primaryText = new TargetConfig(ColorMode.SOLID, "#F8FAFC", "#38BDF8", 1.0f,
			new EqConfig(FreqBand.HIGH_TREBLE, 0.75f, 1.0f, 1.2f, false),
			new RgbConfig(0.9f, 0.70f, 1.0f, 160.0f));
	public TargetConfig lyricsAndHud = new TargetConfig(ColorMode.EQUALIZER_REACTIVE, "#38BDF8", "#F472B6", 1.0f,
			new EqConfig(FreqBand.FULL_RMS, 0.60f, 1.0f, 1.5f, true),
			new RgbConfig(1.1f, 0.90f, 1.0f, 180.0f));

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
		this.activePresetId = presetId;
		this.dynamicEngineEnabled = true;
		switch (presetId) {
			case "cyber_rgb_pulse" -> {
				windowGlass.mode = ColorMode.SOLID;
				windowGlass.primaryHex = "#0D1017";
				windowGlass.opacity = 0.86f;
				cardSurface.mode = ColorMode.EQUALIZER_REACTIVE;
				cardSurface.primaryHex = "#182232";
				cardSurface.secondaryHex = "#38BDF8";
				cardBorder.mode = ColorMode.RGB_SPECTRUM;
				cardBorder.rgbConfig.speed = 1.2f;
				accentAndControls.mode = ColorMode.EQUALIZER_REACTIVE;
				accentAndControls.primaryHex = "#38BDF8";
				accentAndControls.secondaryHex = "#C084FC";
				waveformAndVisualizer.mode = ColorMode.RGB_SPECTRUM;
				waveformAndVisualizer.rgbConfig.speed = 1.5f;
				lyricsAndHud.mode = ColorMode.RGB_SPECTRUM;
			}
			case "bass_reactor" -> {
				windowGlass.mode = ColorMode.SOLID;
				windowGlass.primaryHex = "#07121A";
				windowGlass.opacity = 0.88f;
				cardSurface.mode = ColorMode.EQUALIZER_REACTIVE;
				cardSurface.primaryHex = "#0E2230";
				cardSurface.secondaryHex = "#06B6D4";
				cardBorder.mode = ColorMode.EQUALIZER_REACTIVE;
				cardBorder.primaryHex = "#06B6D4";
				cardBorder.secondaryHex = "#3B82F6";
				accentAndControls.mode = ColorMode.EQUALIZER_REACTIVE;
				accentAndControls.primaryHex = "#06B6D4";
				accentAndControls.secondaryHex = "#3B82F6";
				waveformAndVisualizer.mode = ColorMode.EQUALIZER_REACTIVE;
				waveformAndVisualizer.primaryHex = "#06B6D4";
				waveformAndVisualizer.secondaryHex = "#38BDF8";
				lyricsAndHud.mode = ColorMode.EQUALIZER_REACTIVE;
				lyricsAndHud.primaryHex = "#06B6D4";
				lyricsAndHud.secondaryHex = "#3B82F6";
			}
			case "gamer_chroma" -> {
				windowGlass.mode = ColorMode.RGB_SPECTRUM;
				windowGlass.rgbConfig.brightness = 0.22f;
				windowGlass.rgbConfig.speed = 0.6f;
				windowGlass.opacity = 0.88f;
				cardSurface.mode = ColorMode.RGB_SPECTRUM;
				cardSurface.rgbConfig.brightness = 0.35f;
				cardSurface.rgbConfig.speed = 0.9f;
				cardBorder.mode = ColorMode.RGB_SPECTRUM;
				cardBorder.rgbConfig.speed = 1.6f;
				accentAndControls.mode = ColorMode.RGB_SPECTRUM;
				accentAndControls.rgbConfig.speed = 1.4f;
				waveformAndVisualizer.mode = ColorMode.RGB_SPECTRUM;
				waveformAndVisualizer.rgbConfig.speed = 2.0f;
				lyricsAndHud.mode = ColorMode.RGB_SPECTRUM;
				lyricsAndHud.rgbConfig.speed = 1.5f;
			}
			default -> { // obsidian_solid
				windowGlass.mode = ColorMode.SOLID;
				windowGlass.primaryHex = "#0D1017";
				windowGlass.opacity = 0.86f;
				cardSurface.mode = ColorMode.SOLID;
				cardSurface.primaryHex = "#151A24";
				cardSurface.opacity = 0.65f;
				cardBorder.mode = ColorMode.SOLID;
				cardBorder.primaryHex = "#334155";
				cardBorder.opacity = 0.70f;
				accentAndControls.mode = ColorMode.SOLID;
				accentAndControls.primaryHex = "#38BDF8";
				waveformAndVisualizer.mode = ColorMode.SOLID;
				waveformAndVisualizer.primaryHex = "#38BDF8";
				primaryText.mode = ColorMode.SOLID;
				primaryText.primaryHex = "#F8FAFC";
				lyricsAndHud.mode = ColorMode.SOLID;
				lyricsAndHud.primaryHex = "#38BDF8";
			}
		}
		save();
	}

	public static int parseHex(String hex, int fallback) {
		if (hex == null || hex.isBlank()) return fallback;
		String clean = hex.trim().replace("#", "");
		try {
			if (clean.length() == 6) {
				return 0xFF000000 | Integer.parseInt(clean, 16);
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
