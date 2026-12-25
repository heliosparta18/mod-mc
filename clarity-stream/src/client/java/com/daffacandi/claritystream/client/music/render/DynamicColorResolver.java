package com.daffacandi.claritystream.client.music.render;

import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;

import java.awt.Color;

/**
 * Centralized 3-Mode Dynamic Color Resolver (SOLID, EQUALIZER_REACTIVE, RGB_SPECTRUM).
 * Called uniformly by Cards, Borders, Buttons, Waveform, Visualizer, Text, and Dynamic Island HUD.
 */
public final class DynamicColorResolver {
	private DynamicColorResolver() {
	}

	public static int resolve(ClarityThemeConfig.TargetConfig cfg, float spatialT, float[] spectrum) {
		return resolveInternal(cfg, spatialT, -1, 1, spectrum);
	}

	public static int resolveBar(ClarityThemeConfig.TargetConfig cfg, int barIdx, int barCount, float[] spectrum) {
		float spatialT = barCount <= 1 ? 0.5f : (float) barIdx / (float) (barCount - 1);
		return resolveInternal(cfg, spatialT, barIdx, barCount, spectrum);
	}

	private static int resolveInternal(ClarityThemeConfig.TargetConfig cfg, float spatialT,
									   int barIdx, int barCount, float[] spectrum) {
		float op = Math.max(0.05f, Math.min(1.0f, cfg.opacity));
		int alpha = Math.round(op * 255.0f);
		int rgb;

		switch (cfg.mode) {
			case EQUALIZER_REACTIVE -> {
				float rawEnergy = computeBandEnergy(cfg.eqConfig.frequencyBand, barIdx, barCount, spectrum);
				float energy = Math.max(0.0f, Math.min(1.0f, rawEnergy * cfg.eqConfig.sensitivity));
				int base = ClarityGradientTheme.lerpArgb(cfg.primaryArgb(), cfg.secondaryArgb(), energy);
				float lum = cfg.eqConfig.minBrightness + (cfg.eqConfig.maxBrightness - cfg.eqConfig.minBrightness) * energy;
				if (cfg.eqConfig.beatFlash && energy > 0.72f) {
					lum = Math.min(1.25f, lum + (energy - 0.72f) * 0.9f);
				}
				rgb = scaleRgb(base, lum);
			}
			case RGB_SPECTRUM -> {
				double timePhase = (System.currentTimeMillis() / 1000.0) * Math.max(0.1f, cfg.rgbConfig.speed) * 0.25;
				float hue = (float) ((timePhase + spatialT * (cfg.rgbConfig.spreadAngle / 360.0f)) % 1.0);
				if (hue < 0.0f) hue += 1.0f;
				rgb = Color.HSBtoRGB(hue,
						Math.max(0.0f, Math.min(1.0f, cfg.rgbConfig.saturation)),
						Math.max(0.05f, Math.min(1.0f, cfg.rgbConfig.brightness))) & 0x00FFFFFF;
			}
			default -> rgb = cfg.primaryArgb() & 0x00FFFFFF;
		}
		return (alpha << 24) | (rgb & 0x00FFFFFF);
	}

	private static float computeBandEnergy(ClarityThemeConfig.FreqBand band, int barIdx, int barCount, float[] s) {
		if (s == null || s.length == 0) return 0.0f;
		int n = s.length;
		return switch (band) {
			case BASS_LOW -> avg(s, 0, Math.min(n, Math.max(1, n / 4)));
			case MID_VOCAL -> avg(s, n / 4, Math.min(n, Math.max(2, (n * 2) / 3)));
			case HIGH_TREBLE -> avg(s, (n * 2) / 3, n);
			case PER_BAR_SPECTRUM -> {
				if (barIdx < 0 || barCount <= 0) yield avg(s, 0, n);
				int mapped = Math.min(n - 1, (barIdx * n) / barCount);
				yield s[mapped];
			}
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
		if (cfg.mode == ClarityThemeConfig.ColorMode.SOLID) {
			g.fill(x, y, x + w, y + h, ClarityTheme.withAlpha(resolve(cfg, 0.5f, spectrum), alphaMult));
			return;
		}
		int slices = Math.min(w, 16);
		for (int i = 0; i < slices; i++) {
			int x0 = x + (i * w) / slices;
			int x1 = x + ((i + 1) * w) / slices;
			float t = slices <= 1 ? 0.5f : (float) i / (float) (slices - 1);
			g.fill(x0, y, x1, y + h, ClarityTheme.withAlpha(resolve(cfg, t, spectrum), alphaMult));
		}
	}

	public static void drawDynamicText(GuiGraphics g, Font font, String text, int x, int y,
									   ClarityThemeConfig.TargetConfig cfg, float[] spectrum,
									   float alphaMult, boolean shadow) {
		if (text == null || text.isEmpty()) return;
		if (cfg.mode == ClarityThemeConfig.ColorMode.SOLID) {
			g.drawString(font, text, x, y, ClarityTheme.withAlpha(resolve(cfg, 0.5f, spectrum), alphaMult), shadow);
			return;
		}
		int len = text.length();
		int cx = x;
		for (int i = 0; i < len; i++) {
			String ch = String.valueOf(text.charAt(i));
			float t = len <= 1 ? 0.5f : (float) i / (float) (len - 1);
			g.drawString(font, ch, cx, y, ClarityTheme.withAlpha(resolve(cfg, t, spectrum), alphaMult), shadow);
			cx += font.width(ch);
		}
	}
}
