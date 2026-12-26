package com.daffacandi.claritystream.client.music.render;

import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;

/**
 * Renders multi-stop / animated flowing gradient cards, borders, progress bars, and per-character gradient text.
 */
public final class GradientRenderer {
	private GradientRenderer() {
	}

	public static void fillHorizontalGradient(GuiGraphics g, int x, int y, int w, int h,
											  ClarityGradientTheme.GradientPreset preset,
											  float speed, float alpha) {
		if (w <= 0 || h <= 0) return;
		int slices = Math.min(w, 16);
		for (int i = 0; i < slices; i++) {
			int x0 = x + (i * w) / slices;
			int x1 = x + ((i + 1) * w) / slices;
			float t = slices <= 1 ? 0.0f : (float) i / (float) (slices - 1);
			int col = ClarityTheme.withAlpha(ClarityGradientTheme.sample(preset, t, speed, true), alpha);
			g.fill(x0, y, x1, y + h, col);
		}
	}

	public static void drawGradientText(GuiGraphics g, Font font, String text, int x, int y,
										ClarityGradientTheme.GradientPreset preset,
										float speed, float alpha, boolean shadow) {
		if (text == null || text.isEmpty()) return;
		int len = text.length();
		int cx = x;
		for (int i = 0; i < len; i++) {
			String ch = String.valueOf(text.charAt(i));
			float t = len <= 1 ? 0.0f : (float) i / (float) (len - 1);
			int col = ClarityTheme.withAlpha(ClarityGradientTheme.sample(preset, t, speed, true), alpha);
			g.drawString(font, ClarityFont.text(ch), cx, y, col, shadow);
			cx += ClarityFont.width(font, ch);
		}
	}
}
