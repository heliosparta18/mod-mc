package com.aibuilder.hud.components;

import com.aibuilder.config.ModConfig;
import com.aibuilder.hud.GlassStyle;
import com.aibuilder.hud.GlassUiHelper;
import com.aibuilder.hud.MiningHudOverlay;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;

import java.util.List;

public final class DashboardWidgets {
	public record Zone(int x, int y, int w, int h, Runnable action) {
		public boolean contains(double mx, double my) {
			return mx >= x && mx <= x + w && my >= y && my <= y + h;
		}
	}

	private DashboardWidgets() {}

	public static void drawSidebar(GuiGraphics g, Font font, int x, int y, int w, int h,
								   String[] labels, int activeIdx, float slidePos, float alpha,
								   int mouseX, int mouseY, List<Zone> zones, java.util.function.IntConsumer onSelect) {
		int sbBg = GlassStyle.isColored() ? 0x260F172A : 0x18000000;
		GlassUiHelper.drawRoundedBox(g, x, y, w, h, Math.max(6f, GlassStyle.cornerRadius() - 2f),
				GlassUiHelper.scaleAlpha(sbBg, alpha), GlassStyle.borderAlpha(alpha * 0.7f));

		g.drawString(font, Component.literal("✦ Clarity AI").withStyle(MiningHudOverlay.CLEAN_FONT),
				Math.round(x + 10), Math.round(y + 11), GlassStyle.textPrimary(alpha), true);

		int listTop = y + 32;
		int avail = Math.max(96, h - 40);
		int step = Math.min(26, Math.max(18, avail / labels.length));
		int itemH = Math.max(16, step - 4);

		// Sliding active pill
		int pillY = Math.round(listTop + slidePos * step);
		int pillBg = GlassStyle.isColored() ? 0x3C38BDF8 : 0x2AFFFFFF;
		GlassUiHelper.drawRoundedBox(g, x + 6, pillY, w - 12, itemH, 6.0f,
				GlassUiHelper.scaleAlpha(pillBg, alpha), GlassStyle.borderAlpha(alpha * 1.2f));

		for (int i = 0; i < labels.length; i++) {
			int iy = listTop + i * step;
			boolean sel = i == activeIdx;
			boolean hov = mouseX >= x + 6 && mouseX <= x + w - 6 && mouseY >= iy && mouseY <= iy + itemH;
			if (!sel && hov) {
				GlassUiHelper.drawRoundedBox(g, x + 6, iy, w - 12, itemH, 6.0f,
						GlassUiHelper.scaleAlpha(0x14FFFFFF, alpha), 0f);
			}
			int col = sel ? 0xFFFFFFFF : GlassStyle.textMuted(alpha);
			GlassText.drawTrimmed(g, font, labels[i], x + 12, Math.round(iy + (itemH - 8) / 2f), w - 22, col, sel);
			final int idx = i;
			zones.add(new Zone(x + 6, iy, w - 12, itemH, () -> onSelect.accept(idx)));
		}
	}

	public static int drawHeaderRow(GuiGraphics g, Font font, int x, int y, int w,
									String title, String subtitle, String statusText, boolean statusOk,
									boolean masterOn, float alpha, List<Zone> zones, Runnable onToggleMaster) {
		int toggleW = 34;
		int toggleX = x + w - toggleW;
		int toggleY = y + 2;
		int pillBg = masterOn ? 0xFFF8FAFC : 0x33FFFFFF;
		GlassUiHelper.drawRoundedBox(g, toggleX, toggleY, toggleW, 16, 8.0f,
				GlassUiHelper.scaleAlpha(pillBg, alpha), GlassStyle.borderAlpha(alpha));
		String tLbl = masterOn ? "On" : "Off";
		int tCol = masterOn ? 0xFF0F172A : GlassStyle.textPrimary(alpha);
		GlassText.drawCenteredTrimmed(g, font, tLbl, toggleX, toggleY, toggleW, 16, tCol, !masterOn);
		zones.add(new Zone(toggleX, toggleY, toggleW, 16, onToggleMaster));

		String statusStr = "• " + statusText;
		int sw = font.width(Component.literal(statusStr).withStyle(MiningHudOverlay.CLEAN_FONT));
		int sx = toggleX - sw - 8;
		int rightBound = toggleX - 8;
		if (sx > x + 80) {
			g.drawString(font, Component.literal(statusStr).withStyle(MiningHudOverlay.CLEAN_FONT),
					Math.round(sx), Math.round(y + 6),
					GlassUiHelper.scaleAlpha(statusOk ? 0xFF4ADE80 : 0xFFF87171, alpha), true);
			rightBound = sx - 8;
		}

		int maxTitleW = Math.max(50, rightBound - x);
		GlassText.drawTrimmed(g, font, title, x, y + 2, maxTitleW, GlassStyle.textPrimary(alpha), true);
		GlassText.drawTrimmed(g, font, subtitle, x, y + 14, Math.max(50, rightBound - x), GlassStyle.textSecondary(alpha), false);
		return 26;
	}

	public static int drawSegmentedTabs(GuiGraphics g, Font font, int x, int y, int maxW,
										String[] tabs, int activeTab, float alpha,
										List<Zone> zones, java.util.function.IntConsumer onSelect) {
		int cx = x;
		int cy = y;
		int rows = 1;
		for (int i = 0; i < tabs.length; i++) {
			Component c = Component.literal(tabs[i]).withStyle(MiningHudOverlay.CLEAN_FONT);
			int tw = font.width(c);
			int bw = Math.min(maxW, tw + 16);
			if (cx > x && cx + bw > x + maxW) {
				cx = x;
				cy += 20;
				rows++;
			}
			boolean active = i == activeTab;
			int bg = active ? 0xFFF8FAFC : (GlassStyle.isColored() ? 0x2238BDF8 : 0x16FFFFFF);
			GlassUiHelper.drawRoundedBox(g, cx, cy, bw, 17, 7.0f,
					GlassUiHelper.scaleAlpha(bg, alpha), active ? 0f : GlassStyle.borderAlpha(alpha));
			int tc = active ? 0xFF0F172A : GlassStyle.textPrimary(alpha);
			GlassText.drawCenteredTrimmed(g, font, tabs[i], cx, cy, bw, 17, tc, !active);
			final int idx = i;
			zones.add(new Zone(cx, cy, bw, 17, () -> onSelect.accept(idx)));
			cx += bw + 4;
		}
		return rows * 20 + 2;
	}

	public static void drawFloatingBottomBar(GuiGraphics g, Font font, int x, int y, int w, int h,
											 String statusText, float alpha, List<Zone> zones,
											 String[] btnLabels, boolean[] btnHighlights, Runnable[] btnActions) {
		GlassUiHelper.drawGlassPanel(g, x, y, w, h, Math.min(10f, GlassStyle.cornerRadius()), alpha,
				GlassStyle.elevatedSurfaceArgb(1.0f), GlassStyle.borderAlpha(1.1f), !GlassStyle.lowEffects());

		int rx = x + w - 8;
		for (int i = btnLabels.length - 1; i >= 0; i--) {
			Component c = Component.literal(btnLabels[i]).withStyle(MiningHudOverlay.CLEAN_FONT);
			int tw = font.width(c);
			int bw = tw + 14;
			rx -= bw;
			int bg = btnHighlights[i] ? 0x3838BDF8 : 0x1AFFFFFF;
			GlassUiHelper.drawRoundedBox(g, rx, y + (h - 17) / 2, bw, 17, 5.0f,
					GlassUiHelper.scaleAlpha(bg, alpha), GlassStyle.borderAlpha(alpha));
			GlassText.drawCenteredTrimmed(g, font, btnLabels[i], rx, y + (h - 17) / 2, bw, 17, GlassStyle.textPrimary(alpha), true);
			zones.add(new Zone(rx, y + (h - 17) / 2, bw, 17, btnActions[i]));
			rx -= 4;
		}

		int maxStatusW = Math.max(40, rx - x - 14);
		GlassText.drawTrimmed(g, font, statusText, x + 10, Math.round(y + (h - 8) / 2f), maxStatusW, GlassStyle.textPrimary(alpha), true);
	}

	public static void drawLivePreviewCard(GuiGraphics g, Font font, int x, int y, int w, float alpha) {
		GlassUiHelper.drawGlassPanel(g, x, y, w, 62, GlassStyle.cornerRadius(), alpha,
				GlassStyle.elevatedSurfaceArgb(1.0f), GlassStyle.borderAlpha(1.2f), !GlassStyle.lowEffects());
		int uw = 92;
		GlassUiHelper.drawRoundedBox(g, x + w - uw - 8, y + 6, uw, 15, Math.min(8f, GlassStyle.cornerRadius()),
				GlassStyle.userBubbleArgb(alpha), GlassStyle.borderAlpha(alpha));
		g.drawString(font, Component.literal("Cari diamond").withStyle(MiningHudOverlay.CLEAN_FONT),
				x + w - uw - 2, y + 10, GlassStyle.textPrimary(alpha), true);

		int aw = Math.min(154, w - 24);
		GlassUiHelper.drawRoundedBox(g, x + 8, y + 23, aw, 22, Math.min(8f, GlassStyle.cornerRadius()),
				GlassStyle.aiLocalBubbleArgb(alpha), GlassStyle.borderAlpha(alpha));
		g.drawString(font, Component.literal("Lokal • 0 Kuota").withStyle(MiningHudOverlay.CLEAN_FONT),
				x + 14, y + 26, GlassStyle.accentArgb(alpha), false);
		g.drawString(font, Component.literal("Diamond di Y=-59").withStyle(MiningHudOverlay.CLEAN_FONT),
				x + 14, y + 35, GlassStyle.textPrimary(alpha), true);

		int tw = 104;
		if (w > aw + tw + 24) {
			GlassUiHelper.drawGlassPanel(g, x + w - tw - 8, y + 38, tw, 16, Math.min(8f, GlassStyle.cornerRadius()),
					alpha, GlassStyle.surfaceArgb(1.0f), GlassStyle.borderAlpha(1.0f), !GlassStyle.lowEffects());
			g.drawString(font, Component.literal("Toast Preview").withStyle(MiningHudOverlay.CLEAN_FONT),
					x + w - tw - 2, y + 42, GlassStyle.textMuted(alpha), false);
		}
	}
}
