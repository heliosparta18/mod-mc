package com.aibuilder.ui;

/**
 * Architectural Studio / CAD Modern — Frosted Slate Monochrome color tokens
 * with live accent & glass opacity pulled from AiUiConfig.
 */
public final class AiTheme {
	public static final int BACKDROP = 0x6B000000;          // ~0.42 alpha
	public static final int PANEL_MAIN = 0xDB101318;        // Charcoal Slate ~0.86
	public static final int SURFACE_CARD = 0xD1161B22;      // Elevated card ~0.82
	public static final int SURFACE_HOVER = 0xE61E2530;     // Hover surface
	public static final int SURFACE_INPUT = 0xE60C0F14;     // Recessed input field

	public static final int BORDER_HAIRLINE = 0x1CFFFFFF;   // #FFFFFF @ 0.11
	public static final int BORDER_ACTIVE = 0x738FD3FF;     // #8FD3FF @ 0.45

	public static final int TEXT_PRIMARY = 0xFFEEF2F6;
	public static final int TEXT_SECONDARY = 0xFF9BA6B2;
	public static final int TEXT_MUTED = 0xFF5D6672;

	public static final int ACCENT = 0xFF8FD3FF;            // Default Ice Silver
	public static final int ACCENT_SOFT = 0xFFD8E8F2;
	public static final int ACCENT_RGB = 0x8FD3FF;

	public static final int STATUS_READY = 0xFF5EE3A1;      // Emerald (Match/Ready)
	public static final int STATUS_WARN = 0xFFF5B951;       // Amber (Wrong State/Generating)
	public static final int STATUS_ERROR = 0xFFF06C6C;      // Coral Red (Wrong Block/Destructive)
	public static final int STATUS_EXTRA = 0xFFC77DFF;      // Soft Magenta (Extra Block)
	public static final int LAVA_WARN = 0xFFFF6B35;         // Orange-Red Lava warning

	private AiTheme() {}

	public static int accent() {
		return AiUiConfig.get().getAccentColor();
	}

	public static int borderActive() {
		return (0x73 << 24) | (accent() & 0x00FFFFFF);
	}

	public static int panelMain() {
		int a = Math.max(0, Math.min(255, Math.round(AiUiConfig.get().glassOpacity * 255.0f)));
		return (a << 24) | 0x101318;
	}

	public static int surfaceCard() {
		int a = Math.max(0, Math.min(255, Math.round(Math.min(0.96f, AiUiConfig.get().glassOpacity - 0.04f) * 255.0f)));
		return (a << 24) | 0x161B22;
	}

	public static int withAlpha(int argb, float alphaMul) {
		int a = Math.max(0, Math.min(255, Math.round(((argb >>> 24) & 0xFF) * alphaMul)));
		return (a << 24) | (argb & 0x00FFFFFF);
	}
}
