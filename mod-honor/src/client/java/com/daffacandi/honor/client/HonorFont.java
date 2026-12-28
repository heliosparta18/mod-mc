package com.daffacandi.honor.client;

import com.daffacandi.honor.HonorMod;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.FontDescription;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.resources.Identifier;

/**
 * Standalone Poppins font helper for mod-honor (no external mod dependencies).
 */
public final class HonorFont {
	public static final FontDescription.Resource SEMI =
			new FontDescription.Resource(Identifier.fromNamespaceAndPath(HonorMod.MOD_ID, "poppins"));
	public static final FontDescription.Resource BOLD =
			new FontDescription.Resource(Identifier.fromNamespaceAndPath(HonorMod.MOD_ID, "poppins_bold"));

	private HonorFont() {}

	public static MutableComponent text(String s) {
		return Component.literal(s == null ? "" : s).withStyle(st -> st.withFont(SEMI));
	}

	public static MutableComponent bold(String s) {
		return Component.literal(s == null ? "" : s).withStyle(st -> st.withFont(BOLD));
	}

	public static int width(Font font, String s) {
		return font.width(text(s));
	}

	public static int boldWidth(Font font, String s) {
		return font.width(bold(s));
	}

	public static void draw(GuiGraphics g, Font font, String s, int x, int y, int color, boolean shadow) {
		g.drawString(font, text(s), Math.round(x), Math.round(y), color, shadow);
	}

	public static void drawBold(GuiGraphics g, Font font, String s, int x, int y, int color, boolean shadow) {
		g.drawString(font, bold(s), Math.round(x), Math.round(y), color, shadow);
	}

	public static void drawCentered(GuiGraphics g, Font font, String s, int cx, int y, int color, boolean shadow) {
		int w = width(font, s);
		g.drawString(font, text(s), cx - w / 2, y, color, shadow);
	}

	public static void drawCenteredBold(GuiGraphics g, Font font, String s, int cx, int y, int color, boolean shadow) {
		int w = boldWidth(font, s);
		g.drawString(font, bold(s), cx - w / 2, y, color, shadow);
	}
}
