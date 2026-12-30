package com.aibuilder.ui;

import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.FontDescription;
import net.minecraft.network.chat.Style;
import net.minecraft.resources.Identifier;

/**
 * Poppins typography helper for ai-builder-assistant with centralized Unicode
 * normalization (prevents □ tofu boxes) and safe fallback to Style.EMPTY.
 */
public final class AiFont {
	public static final Identifier POPPINS_ID = Identifier.fromNamespaceAndPath("ai-builder-assistant", "poppins");
	public static final Identifier POPPINS_BOLD_ID = Identifier.fromNamespaceAndPath("ai-builder-assistant", "poppins_bold");

	private static final Style REGULAR_STYLE;
	private static final Style BOLD_STYLE;

	static {
		Style reg = Style.EMPTY;
		Style bld = Style.EMPTY;
		try {
			reg = Style.EMPTY.withFont(new FontDescription.Resource(POPPINS_ID));
			bld = Style.EMPTY.withFont(new FontDescription.Resource(POPPINS_BOLD_ID));
		} catch (Throwable ignored) {
		}
		REGULAR_STYLE = reg;
		BOLD_STYLE = bld;
	}

	private AiFont() {}

	/**
	 * Normalizes Unicode punctuation, special spaces, and zero-width characters
	 * that are missing from the Poppins font atlas so text never renders as □.
	 */
	public static String normalizeText(String input) {
		if (input == null || input.isEmpty()) return "";
		StringBuilder sb = new StringBuilder(input.length());
		for (int i = 0; i < input.length(); i++) {
			char c = input.charAt(i);
			switch (c) {
				case '\u2013', '\u2014', '\u2012', '\u2015', '\u2011', '\u2212' -> sb.append('-');
				case '\u201C', '\u201D' -> sb.append('"');
				case '\u2018', '\u2019' -> sb.append('\'');
				case '\u2026' -> sb.append("...");
				case '\u00A0', '\u2007', '\u202F' -> sb.append(' ');
				case '\u200B', '\u200C', '\u200D', '\uFEFF' -> { /* strip invisible zero-width */ }
				default -> sb.append(c);
			}
		}
		return sb.toString();
	}

	public static Style regularStyle() { return REGULAR_STYLE; }
	public static Style boldStyle() { return BOLD_STYLE; }

	public static Component text(String s) {
		return Component.literal(normalizeText(s)).withStyle(REGULAR_STYLE);
	}

	public static Component bold(String s) {
		return Component.literal(normalizeText(s)).withStyle(BOLD_STYLE);
	}

	public static Component muted(String s, int color) {
		return Component.literal(normalizeText(s)).withStyle(REGULAR_STYLE.withColor(color & 0xFFFFFF));
	}

	public static int width(Font font, String s) {
		return font.width(text(s));
	}

	public static int boldWidth(Font font, String s) {
		return font.width(bold(s));
	}

	public static void draw(GuiGraphics g, Font font, String s, int x, int y, int color) {
		g.drawString(font, text(s), x, y, color, false);
	}

	public static void drawShadow(GuiGraphics g, Font font, String s, int x, int y, int color) {
		g.drawString(font, text(s), x, y, color, true);
	}

	public static void drawBold(GuiGraphics g, Font font, String s, int x, int y, int color) {
		g.drawString(font, bold(s), x, y, color, false);
	}

	public static void drawCentered(GuiGraphics g, Font font, String s, int cx, int y, int color) {
		Component c = text(s);
		g.drawString(font, c, cx - font.width(c) / 2, y, color, false);
	}

	public static void drawCenteredBold(GuiGraphics g, Font font, String s, int cx, int y, int color) {
		Component c = bold(s);
		g.drawString(font, c, cx - font.width(c) / 2, y, color, false);
	}

	public static String ellipsize(Font font, String s, int maxWidth) {
		String clean = normalizeText(s);
		if (clean.isEmpty() || width(font, clean) <= maxWidth) return clean;
		String dots = "...";
		int dotsW = width(font, dots);
		int target = Math.max(4, maxWidth - dotsW);
		StringBuilder sb = new StringBuilder();
		for (int i = 0; i < clean.length(); i++) {
			char ch = clean.charAt(i);
			if (width(font, sb.toString() + ch) > target) break;
			sb.append(ch);
		}
		return sb + dots;
	}
}
