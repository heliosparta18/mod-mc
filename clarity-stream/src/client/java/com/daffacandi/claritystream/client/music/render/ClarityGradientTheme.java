package com.daffacandi.claritystream.client.music.render;

import java.util.List;

/**
 * 12+ Built-in Gradient Theme Presets & GradientSpec data model.
 */
public final class ClarityGradientTheme {
	public enum ColorMode {
		SOLID, LINEAR_2_STOP, LINEAR_3_STOP, RADIAL_GLOW, ANIMATED_FLOW, ADAPTIVE_ALBUM
	}

	public record GradientPreset(String name, int colorA, int colorB, int colorC, ColorMode mode) {
	}

	public static final List<GradientPreset> PRESETS = List.of(
			new GradientPreset("Obsidian Glass", 0xFF38BDF8, 0xFF0EA5E9, 0xFF6366F1, ColorMode.LINEAR_2_STOP),
			new GradientPreset("Cyber Neon", 0xFF22D3EE, 0xFFE879F9, 0xFF818CF8, ColorMode.ANIMATED_FLOW),
			new GradientPreset("Sunset Vapor", 0xFFFB923C, 0xFFF472B6, 0xFFA855F7, ColorMode.LINEAR_3_STOP),
			new GradientPreset("Aurora Borealis", 0xFF2DD4BF, 0xFF4ADE80, 0xFF38BDF8, ColorMode.ANIMATED_FLOW),
			new GradientPreset("Sakura Mist", 0xFFF9A8D4, 0xFFF472B6, 0xFFC084FC, ColorMode.LINEAR_2_STOP),
			new GradientPreset("Emerald Matrix", 0xFF34D399, 0xFF10B981, 0xFF059669, ColorMode.LINEAR_2_STOP),
			new GradientPreset("Royal Amethyst", 0xFFC084FC, 0xFF9333EA, 0xFF4F46E5, ColorMode.LINEAR_3_STOP),
			new GradientPreset("Crimson Ember", 0xFFF87171, 0xFFEF4444, 0xFFFB923C, ColorMode.LINEAR_2_STOP),
			new GradientPreset("Arctic Frost", 0xFFE0F2FE, 0xFF7DD3FC, 0xFF38BDF8, ColorMode.LINEAR_3_STOP),
			new GradientPreset("Luxury Gold", 0xFFFDE047, 0xFFF59E0B, 0xFFD97706, ColorMode.LINEAR_2_STOP),
			new GradientPreset("Minimal Mono", 0xFFF8FAFC, 0xFFCBD5E1, 0xFF94A3B8, ColorMode.SOLID),
			new GradientPreset("Spotify Deep", 0xFF4ADE80, 0xFF22C55E, 0xFF15803D, ColorMode.LINEAR_2_STOP)
	);

	private ClarityGradientTheme() {
	}

	public static GradientPreset byName(String name) {
		if (name != null) {
			for (GradientPreset p : PRESETS) {
				if (p.name().equalsIgnoreCase(name)) return p;
			}
		}
		return PRESETS.get(0);
	}

	public static GradientPreset activePreset() {
		var cfg = com.daffacandi.claritystream.client.music.core.MusicConfig.get();
		if (cfg.useCustomGradient) {
			return toPreset("Custom Wheel", cfg.customColorA, cfg.customColorB, cfg.customColorC, cfg.customGradMode);
		}
		return byName(cfg.gradientPreset);
	}

	public static GradientPreset forTarget(int targetIdx) {
		var cfg = com.daffacandi.claritystream.client.music.core.MusicConfig.get();
		var tg = cfg.targetGrad(targetIdx);
		if (tg.enabled) {
			return toPreset(com.daffacandi.claritystream.client.music.core.MusicConfig.COLOR_TARGET_NAMES[targetIdx],
					tg.colorA, tg.colorB, tg.colorC, tg.mode);
		}
		return activePreset();
	}

	private static GradientPreset toPreset(String name, int a, int b, int c, int modeIdx) {
		ColorMode mode = switch (modeIdx) {
			case 0 -> ColorMode.SOLID;
			case 2 -> ColorMode.LINEAR_3_STOP;
			case 3 -> ColorMode.ANIMATED_FLOW;
			default -> ColorMode.LINEAR_2_STOP;
		};
		return new GradientPreset(name, a, b, c, mode);
	}

	public static int lerpArgb(int c1, int c2, float t) {
		float f = Math.max(0.0f, Math.min(1.0f, t));
		int a1 = (c1 >>> 24) & 0xFF, r1 = (c1 >>> 16) & 0xFF, g1 = (c1 >>> 8) & 0xFF, b1 = c1 & 0xFF;
		int a2 = (c2 >>> 24) & 0xFF, r2 = (c2 >>> 16) & 0xFF, g2 = (c2 >>> 8) & 0xFF, b2 = c2 & 0xFF;
		int a = Math.round(a1 + (a2 - a1) * f);
		int r = Math.round(r1 + (r2 - r1) * f);
		int g = Math.round(g1 + (g2 - g1) * f);
		int b = Math.round(b1 + (b2 - b1) * f);
		return (a << 24) | (r << 16) | (g << 8) | b;
	}

	public static int sample(GradientPreset preset, float t, float speed, boolean animate) {
		float u = Math.max(0.0f, Math.min(1.0f, t));
		if (animate && preset.mode() == ColorMode.ANIMATED_FLOW) {
			float phase = (float) ((System.currentTimeMillis() * 0.0005 * Math.max(0.1f, speed)) % 1.0);
			u = (u + phase) % 1.0f;
			if (u > 0.5f) u = 1.0f - (u - 0.5f) * 2.0f;
			else u = u * 2.0f;
		}
		return switch (preset.mode()) {
			case SOLID -> preset.colorA();
			case LINEAR_3_STOP, ANIMATED_FLOW -> u < 0.5f
					? lerpArgb(preset.colorA(), preset.colorB(), u * 2.0f)
					: lerpArgb(preset.colorB(), preset.colorC(), (u - 0.5f) * 2.0f);
			default -> lerpArgb(preset.colorA(), preset.colorB(), u);
		};
	}
}
