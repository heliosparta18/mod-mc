package com.daffacandi.honor.client;

import com.daffacandi.honor.ReputationTier;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;

/**
 * Clean Liquid Glass Honor HUD overlay: smooth fade + slide, continuous gradient bar,
 * thin marker, witness eye pill, and top tier-change toast (3.5s).
 */
public final class HonorHudOverlay {
	private static float alpha = 0.0f;
	private static float displayScore = 0.0f;
	private static float bannerAlpha = 0.0f;

	private HonorHudOverlay() {}

	public static void render(GuiGraphics g, DeltaTracker deltaTracker) {
		Minecraft mc = Minecraft.getInstance();
		if (mc.options.hideGui || mc.font == null) return;

		long now = System.currentTimeMillis();
		ReputationTier tier = ReputationTier.fromScore(HonorClient.score);
		int accent = accentFor(tier);

		// Tier transition toast (fade + slide from top)
		boolean showBanner = now < HonorClient.tierBannerUntilMs;
		bannerAlpha += ((showBanner ? 1.0f : 0.0f) - bannerAlpha) * 0.14f;
		if (bannerAlpha > 0.02f) {
			int bw = 204;
			int bh = 36;
			int bx = (g.guiWidth() - bw) / 2;
			int by = Math.round(14 - (1.0f - bannerAlpha) * 14.0f);
			drawGlassPanel(g, bx, by, bw, bh, 7, withAlpha(0xC8101319, bannerAlpha), withAlpha(0x36FFFFFF, bannerAlpha));
			g.fill(bx + 18, by, bx + bw - 18, by + 1, withAlpha(accent, bannerAlpha * 0.9f));
			HonorFont.drawCenteredBold(g, mc.font, tier.rdrTitle, g.guiWidth() / 2, by + 7, withAlpha(accent, bannerAlpha), true);
			HonorFont.drawCentered(g, mc.font, tier.subtitle, g.guiWidth() / 2, by + 20, withAlpha(0xFFE4E4E7, bannerAlpha), false);
		}

		// Witness alert pill
		if (now < HonorClient.witnessAlertUntilMs) {
			String alert = "TERLIHAT SAKSI";
			int aw = HonorFont.width(mc.font, alert) + 22;
			int ax = (g.guiWidth() - aw) / 2;
			int ay = g.guiHeight() - 86;
			drawGlassPanel(g, ax, ay, aw, 16, 6, 0xCC181012, 0xAAEF4444);
			HonorFont.drawCenteredBold(g, mc.font, alert, g.guiWidth() / 2, ay + 3, 0xFFFCA5A5, false);
		}

		boolean visible = HonorClient.alwaysShowHud || now < HonorClient.showHudUntilMs;
		alpha += ((visible ? 1.0f : 0.0f) - alpha) * 0.14f;
		if (alpha <= 0.02f) return;

		displayScore += (HonorClient.score - displayScore) * 0.15f;

		int barW = 166;
		int barH = 4;
		int x = (g.guiWidth() - barW) / 2;
		int baseY = g.guiHeight() - 56;
		int slideOffset = Math.round((1.0f - alpha) * 10.0f);
		int y = baseY + slideOffset;

		// Single clean glass pill (no double border)
		drawGlassPanel(g, x - 12, y - 16, barW + 24, barH + 24, 7, withAlpha(0xC2101319, alpha), withAlpha(0x2EFFFFFF, alpha));

		// Label + delta in Poppins
		String deltaStr = HonorClient.lastDelta > 0 ? ("+" + HonorClient.lastDelta) : String.valueOf(HonorClient.lastDelta);
		String label = tier.label + "  " + HonorClient.score + (HonorClient.lastDelta != 0 ? " (" + deltaStr + ")" : "");
		HonorFont.drawCentered(g, mc.font, label, g.guiWidth() / 2, y - 12, withAlpha(accent, alpha), false);

		// Continuous pixel-smooth gradient track (red -> white -> gold)
		drawSmoothHonorBar(g, x, y + 1, barW, barH, displayScore, alpha);
	}

	public static int accentFor(ReputationTier tier) {
		return switch (tier) {
			case OUTLAW, DISTRUSTED -> 0xFFEF4444;
			case RESPECTED, HERO -> 0xFFFBBF24;
			case NEUTRAL -> 0xFFF4F4F5;
		};
	}

	public static void drawSmoothHonorBar(GuiGraphics g, int x, int y, int w, int h, float score, float alpha) {
		for (int i = 0; i < w; i++) {
			float t = i / (float) Math.max(1, w - 1);
			int col = t < 0.5f
					? lerpRgb(0xEF4444, 0xF4F4F5, t * 2.0f)
					: lerpRgb(0xF4F4F5, 0xFBBF24, (t - 0.5f) * 2.0f);
			g.fill(x + i, y, x + i + 1, y + h, withAlpha(0xFF000000 | col, alpha * 0.90f));
		}
		float ratio = Math.max(0.0f, Math.min(1.0f, (score + 100.0f) / 200.0f));
		int tx = x + Math.round(ratio * (w - 2));
		g.fill(tx - 1, y - 3, tx + 3, y + h + 3, withAlpha(0x90000000, alpha));
		g.fill(tx, y - 2, tx + 2, y + h + 2, withAlpha(0xFFFFFFFF, alpha));
	}

	public static void drawGlassPanel(GuiGraphics g, int x, int y, int w, int h, int r, int bg, int border) {
		// Fill rounded rect body using horizontal strips
		for (int dy = 0; dy < h; dy++) {
			int inset = cornerInset(dy, h, r);
			g.fill(x + inset, y + dy, x + w - inset, y + dy + 1, bg);
		}
		// Subtle 1px outer border (top/bottom + sides + rounded steps)
		g.fill(x + r, y, x + w - r, y + 1, border);
		g.fill(x + r, y + h - 1, x + w - r, y + h, border);
		for (int dy = 1; dy < h - 1; dy++) {
			int inset = cornerInset(dy, h, r);
			g.fill(x + inset, y + dy, x + inset + 1, y + dy + 1, border);
			g.fill(x + w - inset - 1, y + dy, x + w - inset, y + dy + 1, border);
		}
	}

	private static int cornerInset(int dy, int h, int r) {
		if (r <= 0) return 0;
		int dist = dy < r ? (r - dy - 1) : (dy >= h - r ? dy - (h - r) : -1);
		if (dist < 0) return 0;
		double d = Math.sqrt(Math.max(0.0, r * r - dist * dist));
		return Math.max(0, r - (int) Math.round(d));
	}

	private static int lerpRgb(int c1, int c2, float t) {
		int r = Math.round(((c1 >>> 16) & 0xFF) + (((c2 >>> 16) & 0xFF) - ((c1 >>> 16) & 0xFF)) * t);
		int g = Math.round(((c1 >>> 8) & 0xFF) + (((c2 >>> 8) & 0xFF) - ((c1 >>> 8) & 0xFF)) * t);
		int b = Math.round((c1 & 0xFF) + ((c2 & 0xFF) - (c1 & 0xFF)) * t);
		return (r << 16) | (g << 8) | b;
	}

	public static int withAlpha(int argb, float a) {
		int ai = Math.max(0, Math.min(255, Math.round(((argb >>> 24) & 0xFF) * a)));
		return (ai << 24) | (argb & 0x00FFFFFF);
	}
}
