package com.aibuilder.hud.components;

import com.aibuilder.hud.MiningHudOverlay;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;

import java.util.List;
import java.util.Locale;

public final class GlassText {
	private GlassText() {}

	public static String trimToWidthWithEllipsis(Font font, String text, int maxWidth) {
		if (text == null || text.isEmpty() || maxWidth <= 0) return "";
		Component full = Component.literal(text).withStyle(MiningHudOverlay.CLEAN_FONT);
		if (font.width(full) <= maxWidth) return text;
		int ew = font.width("...");
		if (maxWidth <= ew) return "";
		String sub = font.plainSubstrByWidth(text, maxWidth - ew);
		return sub.stripTrailing() + "...";
	}

	public static void drawTrimmed(GuiGraphics gg, Font font, String text, int x, int y,
								   int maxWidth, int color, boolean shadow) {
		String trimmed = trimToWidthWithEllipsis(font, text, maxWidth);
		if (trimmed.isEmpty()) return;
		gg.drawString(font, Component.literal(trimmed).withStyle(MiningHudOverlay.CLEAN_FONT),
				Math.round(x), Math.round(y), color, shadow);
	}

	public static void drawCenteredTrimmed(GuiGraphics gg, Font font, String text,
										   int boxX, int boxY, int boxW, int boxH, int color, boolean shadow) {
		String trimmed = trimToWidthWithEllipsis(font, text, Math.max(0, boxW - 8));
		if (trimmed.isEmpty()) return;
		Component comp = Component.literal(trimmed).withStyle(MiningHudOverlay.CLEAN_FONT);
		int tw = font.width(comp);
		int tx = Math.round(boxX + (boxW - tw) / 2.0f);
		int ty = Math.round(boxY + (boxH - 8) / 2.0f);
		gg.drawString(font, comp, tx, ty, color, shadow);
	}

	public static int drawWrappedClamped(GuiGraphics gg, Font font, String text, int x, int y,
										 int maxWidth, int maxLines, int lineHeight, int color, boolean shadow) {
		if (text == null || text.isEmpty() || maxWidth <= 8 || maxLines <= 0) return 0;
		List<FormattedCharSequence> lines = font.split(Component.literal(text).withStyle(MiningHudOverlay.CLEAN_FONT), maxWidth);
		int count = Math.min(maxLines, lines.size());
		for (int i = 0; i < count; i++) {
			if (i == maxLines - 1 && lines.size() > maxLines) {
				String remaining = text;
				if (i > 0) {
					drawTrimmed(gg, font, "...", x, Math.round(y + i * lineHeight), maxWidth, color, shadow);
				} else {
					drawTrimmed(gg, font, remaining, x, Math.round(y + i * lineHeight), maxWidth, color, shadow);
				}
			} else {
				gg.drawString(font, lines.get(i), Math.round(x), Math.round(y + i * lineHeight), color, shadow);
			}
		}
		return count * lineHeight;
	}

	public static void withScissor(GuiGraphics gg, int x1, int y1, int x2, int y2, Runnable action) {
		if (x2 <= x1 || y2 <= y1) return;
		gg.enableScissor(x1, y1, x2, y2);
		try {
			action.run();
		} finally {
			gg.disableScissor();
		}
	}

	public static String humanizeBlueprintName(String rawId) {
		if (rawId == null || rawId.isBlank()) return "Blueprint";
		String[] parts = rawId.trim().split("[_\\-]+");
		StringBuilder sb = new StringBuilder();
		for (String p : parts) {
			if (p.isEmpty()) continue;
			if (sb.length() > 0) sb.append(' ');
			sb.append(Character.toUpperCase(p.charAt(0)));
			if (p.length() > 1) sb.append(p.substring(1).toLowerCase(Locale.ROOT));
		}
		return sb.toString();
	}
}
