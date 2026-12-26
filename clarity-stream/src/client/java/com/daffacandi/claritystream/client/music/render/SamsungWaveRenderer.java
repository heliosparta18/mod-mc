package com.daffacandi.claritystream.client.music.render;

import com.daffacandi.claritystream.client.render.GlassRenderer;
import net.minecraft.client.gui.GuiGraphics;

/**
 * Samsung One UI-style 3-layer solid overlapping wave renderer.
 * Strictly flat solid colors per layer (NO linear/radial gradients).
 */
public final class SamsungWaveRenderer {
	private static float phase = 0.0f;
	private static float activity = 0.0f;
	private static float curR = 255.0f, curG = 255.0f, curB = 255.0f;
	private static long lastNs = System.nanoTime();

	private SamsungWaveRenderer() {}

	public static void tick(boolean playing) {
		long now = System.nanoTime();
		float dt = Math.max(0.001f, Math.min(0.05f, (now - lastNs) / 1_000_000_000.0f));
		lastNs = now;
		float target = playing ? 1.0f : 0.08f;
		activity += (target - activity) * Math.min(1.0f, dt * 6.5f);
		phase += dt * (playing ? 3.2f : 0.6f);
	}

	/**
	 * Renders 3 overlapping monochromatic solid wave hills rising from baselineY.
	 * Uses smoothly lerped baseRgb (or white fallback) with distinct solid shades and opacity per layer.
	 */
	public static void render(GuiGraphics g, int x, int baselineY, int width, int maxHillH,
							  float progress, int baseRgb, boolean playing, float alpha, boolean showThumb) {
		if (width <= 8 || alpha <= 0.01f) return;
		tick(playing);

		// Smooth RGB color lerp (~0.35s) when switching tracks
		float tr = (baseRgb >>> 16) & 0xFF;
		float tg = (baseRgb >>> 8) & 0xFF;
		float tb = baseRgb & 0xFF;
		curR += (tr - curR) * 0.10f;
		curG += (tg - curG) * 0.10f;
		curB += (tb - curB) * 0.10f;
		int smoothRgb = (clamp(Math.round(curR)) << 16) | (clamp(Math.round(curG)) << 8) | clamp(Math.round(curB));

		float prog = Math.max(0.0f, Math.min(1.0f, progress));
		boolean isWhite = (smoothRgb & 0x00FFFFFF) >= 0xF5F5F5;

		// 3 strictly solid flat colors (same hue family, NO gradient)
		int backCol = withAlpha(shiftLuminance(smoothRgb, isWhite ? 0.0f : 0.22f), (isWhite ? 0.30f : 0.35f) * alpha);
		int midCol = withAlpha(shiftLuminance(smoothRgb, isWhite ? 0.0f : -0.10f), (isWhite ? 0.55f : 0.60f) * alpha);
		int frontCol = withAlpha(smoothRgb, (isWhite ? 0.90f : 0.94f) * alpha);

		// Clean flat base track first so wave hills sit flush right on top edge with zero gap
		int trackH = showThumb ? 3 : 2;
		int trackTopY = baselineY;
		int fillW = prog <= 0.002f ? 0 : Math.max(2, Math.round(width * prog));
		int waveSpanW = fillW;

		if (waveSpanW > 2) {
			g.enableScissor(x, trackTopY - maxHillH - 3, x + waveSpanW, trackTopY + 1);
			try {
				// Back wave (tallest, slowest harmonic)
				drawSolidHill(g, x, trackTopY, waveSpanW, maxHillH, 0.92f, phase * 0.72f, 1.85f, backCol);
				// Mid wave (offset phase)
				drawSolidHill(g, x, trackTopY, waveSpanW, maxHillH, 0.74f, phase * 1.05f + 1.35f, 2.35f, midCol);
				// Front wave (crisp foreground hill)
				drawSolidHill(g, x, trackTopY, waveSpanW, maxHillH, 0.54f, phase * 1.38f + 2.75f, 2.85f, frontCol);
			} finally {
				g.disableScissor();
			}
		}

		GlassRenderer.renderGlassPanelWithColor(g, x, trackTopY, width, trackH, trackH * 0.5f,
				withAlpha(0x55FFFFFF, alpha), 0.0f);
		if (fillW > 0) {
			GlassRenderer.renderGlassPanelWithColor(g, x, trackTopY, fillW, trackH, trackH * 0.5f,
					withAlpha(baseRgb, alpha), 0.0f);
		}

		if (showThumb) {
			int thumbSize = 8;
			int tx = Math.max(x, Math.min(x + width - thumbSize, x + fillW - thumbSize / 2));
			int ty = trackTopY + (trackH - thumbSize) / 2;
			GlassRenderer.renderGlassPanelWithColor(g, tx, ty, thumbSize, thumbSize, 4.0f,
					withAlpha(0xFFFFFFFF, alpha), 0.0f);
			GlassRenderer.renderGlassPanelWithColor(g, tx + 2, ty + 2, thumbSize - 4, thumbSize - 4, 2.0f,
					withAlpha(baseRgb, alpha), 0.0f);
		}
	}

	private static void drawSolidHill(GuiGraphics g, int x, int baselineY, int spanW, int maxH,
									  float heightScale, float phaseOffset, float freq, int solidColor) {
		if (spanW <= 2) return;
		for (int i = 0; i < spanW; i++) {
			float t = (float) i / (float) Math.max(1, spanW - 1);
			// Smooth bell envelope so wave tapers cleanly at both ends like Samsung One UI
			float env = (float) Math.sin(t * Math.PI);
			env = env * env;
			float ripple = 0.52f + 0.48f * (float) Math.sin(t * Math.PI * freq + phaseOffset);
			int h = Math.round(maxH * heightScale * env * ripple * activity);
			if (h >= 1) {
				g.fill(x + i, baselineY - h, x + i + 1, baselineY, solidColor);
			}
		}
	}

	private static int shiftLuminance(int rgb, float delta) {
		int r = (rgb >>> 16) & 0xFF;
		int g = (rgb >>> 8) & 0xFF;
		int b = rgb & 0xFF;
		if (delta >= 0.0f) {
			r = Math.round(r + (255 - r) * delta);
			g = Math.round(g + (255 - g) * delta);
			b = Math.round(b + (255 - b) * delta);
		} else {
			float f = 1.0f + delta;
			r = Math.round(r * f);
			g = Math.round(g * f);
			b = Math.round(b * f);
		}
		return (clamp(r) << 16) | (clamp(g) << 8) | clamp(b);
	}

	private static int withAlpha(int rgb, float alpha) {
		int a = Math.max(0, Math.min(255, Math.round(alpha * 255.0f)));
		return (a << 24) | (rgb & 0x00FFFFFF);
	}

	private static int clamp(int v) {
		return Math.max(0, Math.min(255, v));
	}
}
