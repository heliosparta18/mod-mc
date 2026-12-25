package com.daffacandi.claritystream.client.music.render;

/**
 * Centralized Apple Liquid Glass / Raycast / Spotify-Compact design tokens.
 * Tonal surface hierarchy with restrained hairline borders (no heavy white boxes).
 */
public final class ClarityTheme {
	public static final int WINDOW_BG = 0xCC0D1017;
	public static final int RAIL_BG = 0x80080A0F;
	public static final int PANEL_SURFACE = 0x0DFFFFFF;
	public static final int CARD_SURFACE = 0x0DFFFFFF;
	public static final int CARD_HOVER = 0x1AFFFFFF;
	public static final int CARD_ACTIVE = 0x26FFFFFF;
	public static final int HAIRLINE = 0x1AFFFFFF;
	public static final int HAIRLINE_SOFT = 0x14FFFFFF;

	public static final int TEXT_PRIMARY = 0xFFF8FAFC;
	public static final int TEXT_SECONDARY = 0xFF94A3B8;
	public static final int TEXT_MUTED = 0xFF64748B;

	public static final int ACCENT = 0xFF38BDF8;
	public static final int ACCENT_SOFT = 0x3338BDF8;
	public static final int SUCCESS = 0xFF4ADE80;
	public static final int WARNING = 0xFFFACC15;
	public static final int DANGER = 0xFFEF4444;
	public static final int FAV_RED = 0xFFFF4D6D;

	public static final int HUD_PILL_BG = 0xBF0B0E14;
	public static final int HUD_PILL_BORDER = 0x1FFFFFFF;

	public static final int WINDOW_RADIUS = 14;
	public static final int ART_RADIUS = 10;
	public static final int THUMB_RADIUS = 6;
	public static final int RAIL_W = 42;
	public static final int UTILITY_H = 26;

	private ClarityTheme() {
	}

	public static int withAlpha(int argb, float alpha) {
		int a = Math.max(0, Math.min(255, Math.round(((argb >>> 24) & 0xFF) * alpha)));
		return (a << 24) | (argb & 0x00FFFFFF);
	}
}
