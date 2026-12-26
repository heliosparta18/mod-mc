package com.daffacandi.claritystream.client.music.render;

import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;

/**
 * Pure SOLID Liquid Glass color resolver (RGB rainbow removed per user request).
 * Supports crisp SOLID colors and optional subtle EQUALIZER_REACTIVE brightness pulse.
 */
public final class DynamicColorResolver {
	private DynamicColorResolver() {
	}

	public static int resolve(ClarityThemeConfig.TargetConfig cfg, float spatialT, float[] spectrum) {
		return resolveInternal(cfg, -1, 1, spectrum);
	}

	public static int resolveBar(ClarityThemeConfig.TargetConfig cfg, int barIdx, int barCount, float[] spectrum) {
		return resolveInternal(cfg, barIdx, barCount, spectrum);
	}

	private static int resolveInternal(ClarityThemeConfig.TargetConfig cfg, int barIdx, int barCount, float[] spectrum) {
		float op = Math.max(0.05f, Math.min(1.0f, cfg.opacity));
		int alpha = Math.round(op * 255.0f);
		ClarityThemeConfig tc = ClarityThemeConfig.get();
		if (tc.isRgbAmbient() && (cfg == tc.cardBorder || cfg == tc.accentAndControls || cfg == tc.waveformAndVisualizer)) {
			float offset = barCount > 1 && barIdx >= 0 ? (barIdx / (float) barCount) * 0.35f : (cfg == tc.cardBorder ? 0.12f : 0.0f);
			return ClarityThemeConfig.sampleRgbAccent(offset, op);
		}
		int rgb;

		if (cfg.mode == ClarityThemeConfig.ColorMode.EQUALIZER_REACTIVE && cfg.eqConfig != null) {
			float rawEnergy = computeBandEnergy(cfg.eqConfig.frequencyBand, barIdx, barCount, spectrum);
			float energy = Math.max(0.0f, Math.min(1.0f, rawEnergy * cfg.eqConfig.sensitivity));
			int base = ClarityGradientTheme.lerpArgb(cfg.primaryArgb(), cfg.secondaryArgb(), energy);
			float lum = cfg.eqConfig.minBrightness + (cfg.eqConfig.maxBrightness - cfg.eqConfig.minBrightness) * energy;
			rgb = scaleRgb(base, lum);
		} else {
			rgb = cfg.primaryArgb() & 0x00FFFFFF;
		}
		return (alpha << 24) | (rgb & 0x00FFFFFF);
	}

	private static float computeBandEnergy(ClarityThemeConfig.FreqBand band, int barIdx, int barCount, float[] s) {
		if (s == null || s.length == 0 || band == null) return 0.0f;
		int n = s.length;
		return switch (band) {
			case BASS_LOW -> avg(s, 0, Math.min(n, Math.max(1, n / 4)));
			case MID_VOCAL -> avg(s, n / 4, Math.min(n, Math.max(2, (n * 2) / 3)));
			case HIGH_TREBLE -> avg(s, (n * 2) / 3, n);
			case PER_BAR_SPECTRUM -> (barIdx < 0 || barCount <= 0) ? avg(s, 0, n) : s[Math.min(n - 1, (barIdx * n) / barCount)];
			default -> avg(s, 0, n);
		};
	}

	private static float avg(float[] s, int from, int to) {
		if (to <= from) return 0.0f;
		float sum = 0.0f;
		for (int i = from; i < to; i++) sum += s[i];
		return sum / (to - from);
	}

	private static int scaleRgb(int argb, float mult) {
		int r = Math.max(0, Math.min(255, Math.round(((argb >>> 16) & 0xFF) * mult)));
		int g = Math.max(0, Math.min(255, Math.round(((argb >>> 8) & 0xFF) * mult)));
		int b = Math.max(0, Math.min(255, Math.round((argb & 0xFF) * mult)));
		return (r << 16) | (g << 8) | b;
	}

	public static void fillHorizontalBar(GuiGraphics g, int x, int y, int w, int h,
										 ClarityThemeConfig.TargetConfig cfg, float[] spectrum, float alphaMult) {
		if (w <= 0 || h <= 0) return;
		g.fill(x, y, x + w, y + h, ClarityTheme.withAlpha(resolve(cfg, 0.5f, spectrum), alphaMult));
	}

	public static void drawDynamicText(GuiGraphics g, Font font, String text, int x, int y,
									   ClarityThemeConfig.TargetConfig cfg, float[] spectrum,
									   float alphaMult, boolean shadow) {
		if (text == null || text.isEmpty()) return;
		g.drawString(font, text, x, y, ClarityTheme.withAlpha(resolve(cfg, 0.5f, spectrum), alphaMult), shadow);
	}
}
