package com.daffacandi.claritystream.client.music.render;

import com.daffacandi.claritystream.ClarityStreamMod;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.FontDescription;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.resources.Identifier;

/**
 * Shared Poppins SemiBold font & crisp anti-aliased playback icon helper.
 */
public final class ClarityFont {
	public static final FontDescription.Resource POPPINS =
			new FontDescription.Resource(ClarityStreamMod.id("poppins"));

	public static final Identifier ICON_PLAY = ClarityStreamMod.id("textures/gui/icons/play.png");
	public static final Identifier ICON_PAUSE = ClarityStreamMod.id("textures/gui/icons/pause.png");
	public static final Identifier ICON_SKIP_BACK = ClarityStreamMod.id("textures/gui/icons/skip_back.png");
	public static final Identifier ICON_SKIP_FORWARD = ClarityStreamMod.id("textures/gui/icons/skip_forward.png");
	public static final Identifier ICON_PLUS = ClarityStreamMod.id("textures/gui/icons/plus.png");
	public static final Identifier ICON_HEART = ClarityStreamMod.id("textures/gui/icons/heart.png");
	public static final Identifier ICON_CLOSE = ClarityStreamMod.id("textures/gui/icons/close.png");
	public static final Identifier ICON_SEARCH = ClarityStreamMod.id("textures/gui/icons/search.png");
	public static final Identifier[] NAV_ICONS = {
			ClarityStreamMod.id("textures/gui/icons/nav_music.png"),
			ClarityStreamMod.id("textures/gui/icons/nav_home.png"),
			ClarityStreamMod.id("textures/gui/icons/nav_heart.png"),
			ClarityStreamMod.id("textures/gui/icons/nav_list.png"),
			ClarityStreamMod.id("textures/gui/icons/nav_sparkles.png"),
			ClarityStreamMod.id("textures/gui/icons/nav_chat.png"),
			ClarityStreamMod.id("textures/gui/icons/nav_star.png"),
			ClarityStreamMod.id("textures/gui/icons/nav_settings.png")
	};

	private ClarityFont() {}

	public static String sanitize(String s) {
		if (s == null || s.isEmpty()) return "";
		StringBuilder sb = new StringBuilder(s.length());
		for (int i = 0; i < s.length(); i++) {
			char c = s.charAt(i);
			// Keep ASCII, Latin-1 accented chars, and common UI/punctuation symbols; drop tofu/unsupported scripts
			if (c >= 0x20 && c <= 0x00FF) {
				sb.append(c);
			} else if (c == '\u2013' || c == '\u2014' || c == '\u2018' || c == '\u2019'
					|| c == '\u201C' || c == '\u201D' || c == '\u2022' || c == '\u2026'
					|| c == '\u266A' || c == '\u266B' || c == '\u00B7' || c == '\u25B6' || c == '\u23F8') {
				sb.append(c);
			}
		}
		return sb.toString().replaceAll("\\s{2,}", " ").trim();
	}

	public static MutableComponent text(String s) {
		return Component.literal(sanitize(s)).withStyle(st -> st.withFont(POPPINS));
	}

	public static int width(Font font, String s) {
		return font.width(text(s));
	}

	public static void drawIcon(GuiGraphics g, Identifier icon, int x, int y, int size, int tintArgb) {
		g.blit(RenderPipelines.GUI_TEXTURED, icon, x, y, 0.0f, 0.0f, size, size, size, size, tintArgb);
	}
}
