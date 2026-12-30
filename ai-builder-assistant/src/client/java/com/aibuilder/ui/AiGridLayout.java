package com.aibuilder.ui;

import net.minecraft.client.gui.GuiGraphics;

/**
 * Responsive grid metrics, density tokens, snap-to-grid math, and subtle grid overlay.
 * Informed by YACL option alignment and owo-lib container padding principles (zero external deps).
 */
public final class AiGridLayout {
	public record Metrics(int pad, int gap, int rowH, int btnH) {}

	private AiGridLayout() {}

	public static Metrics metrics() {
		AiUiConfig cfg = AiUiConfig.get();
		if (cfg.compactMode || "COMPACT".equals(cfg.layoutDensity)) {
			return new Metrics(7, 3, 18, 17);
		}
		if ("SPACIOUS".equals(cfg.layoutDensity)) {
			return new Metrics(13, 6, 23, 22);
		}
		return new Metrics(10, 4, 20, 19);
	}

	public static int workspaceWidth(int screenW) {
		return switch (AiUiConfig.get().workspaceWidth) {
			case "WIDE" -> Math.min(620, Math.max(400, screenW - 36));
			case "FULL" -> Math.max(360, screenW - 24);
			default -> Math.min(500, Math.max(360, screenW - 44));
		};
	}

	public static int workspaceHeight(int screenH) {
		return switch (AiUiConfig.get().workspaceWidth) {
			case "FULL" -> Math.max(240, screenH - 28);
			case "WIDE" -> Math.min(360, Math.max(248, screenH - 36));
			default -> Math.min(330, Math.max(246, screenH - 40));
		};
	}

	public static int snap(int value) {
		int g = Math.max(4, AiUiConfig.get().gridSnapSize);
		return Math.round(value / (float) g) * g;
	}

	public static void drawGridOverlay(GuiGraphics g, int w, int h, int color) {
		int step = Math.max(4, AiUiConfig.get().gridSnapSize);
		for (int x = 0; x < w; x += step) {
			g.fill(x, 0, x + 1, h, color);
		}
		for (int y = 0; y < h; y += step) {
			g.fill(0, y, w, y + 1, color);
		}
		// Subtle center guides
		g.fill(w / 2, 0, w / 2 + 1, h, AiTheme.withAlpha(AiTheme.accent(), 0.25f));
		g.fill(0, h / 2, w, h / 2 + 1, AiTheme.withAlpha(AiTheme.accent(), 0.25f));
	}
}
