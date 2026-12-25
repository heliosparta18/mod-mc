package com.aibuilder.hud;

import com.aibuilder.config.ModConfig;

public final class GlassStyle {
	private GlassStyle() {
	}

	public static int surfaceArgb(float alphaMul) {
		return ModConfig.get().themeSurfaceArgb(alphaMul);
	}

	public static int elevatedSurfaceArgb(float alphaMul) {
		ModConfig cfg = ModConfig.get();
		int base = cfg.themeSurfaceArgb(alphaMul);
		int a = Math.min(248, ((base >>> 24) & 0xFF) + 18);
		return (a << 24) | (base & 0x00FFFFFF);
	}

	public static boolean isColored() {
		return ModConfig.get().isColoredGlass();
	}

	public static int userBubbleArgb(float alphaMul) {
		ModConfig cfg = ModConfig.get();
		if (cfg.isColoredGlass()) {
			int a = Math.round((0.26f + cfg.glassOpacity * 0.14f) * alphaMul * 255.0f);
			return (Math.max(18, Math.min(220, a)) << 24) | 0x4F46E5;
		}
		boolean light = "Minimal Terang".equals(cfg.themePreset);
		int rgb = light ? 0x18181B : 0xFFFFFF;
		int a = Math.round((light ? 0.14f : 0.16f + cfg.glassOpacity * 0.12f) * alphaMul * 255.0f);
		return (Math.max(12, Math.min(220, a)) << 24) | rgb;
	}

	public static int aiBubbleArgb(float alphaMul) {
		ModConfig cfg = ModConfig.get();
		if (cfg.isColoredGlass()) {
			int a = Math.round((0.18f + cfg.glassOpacity * 0.12f) * alphaMul * 255.0f);
			return (Math.max(14, Math.min(200, a)) << 24) | 0x0284C7;
		}
		boolean light = "Minimal Terang".equals(cfg.themePreset);
		int rgb = light ? 0x18181B : 0xFFFFFF;
		int a = Math.round((light ? 0.07f : 0.06f + cfg.glassOpacity * 0.06f) * alphaMul * 255.0f);
		return (Math.max(8, Math.min(180, a)) << 24) | rgb;
	}

	public static int aiLocalBubbleArgb(float alphaMul) {
		ModConfig cfg = ModConfig.get();
		if (cfg.isColoredGlass()) {
			int a = Math.round((0.18f + cfg.glassOpacity * 0.12f) * alphaMul * 255.0f);
			return (Math.max(14, Math.min(200, a)) << 24) | 0x0D9488;
		}
		return aiBubbleArgb(alphaMul);
	}

	public static int rimColorRgb() {
		return isColored() ? 0xBAE6FD : 0xFFFFFF;
	}

	public static int timestampColor(float alphaMul) {
		if (isColored()) return GlassUiHelper.scaleAlpha(0xFF94A3B8, alphaMul);
		return textMuted(alphaMul * 0.8f);
	}

	public static int textPrimary(float alphaMul) {
		return GlassUiHelper.scaleAlpha(ModConfig.get().themeTextColor(), alphaMul);
	}

	public static int textMuted(float alphaMul) {
		return GlassUiHelper.scaleAlpha(ModConfig.get().themeMutedColor(), alphaMul);
	}

	public static int textSecondary(float alphaMul) {
		ModConfig cfg = ModConfig.get();
		int base = "Minimal Terang".equals(cfg.themePreset) ? 0xCC3F3F46 : 0xC8CBD5E1;
		return GlassUiHelper.scaleAlpha(base, alphaMul);
	}

	public static int accentArgb(float alphaMul) {
		ModConfig cfg = ModConfig.get();
		int rgb = "High Contrast".equals(cfg.themePreset) ? 0x38BDF8 : 0x7DD3FC;
		return GlassUiHelper.scaleAlpha(0xFF000000 | rgb, alphaMul);
	}

	public static float borderAlpha(float alphaMul) {
		return ModConfig.get().glassBorderOpacity * alphaMul;
	}

	public static float cornerRadius() {
		return ModConfig.get().cornerRadius;
	}

	public static int blurIntensity() {
		ModConfig cfg = ModConfig.get();
		return cfg.lowEffectsMode ? 0 : cfg.blurIntensity;
	}

	public static boolean lowEffects() {
		return ModConfig.get().lowEffectsMode;
	}

	public static long animDurationMs(long baseMs) {
		float spd = ModConfig.get().animationSpeed;
		if (spd <= 0.05f || ModConfig.get().lowEffectsMode) {
			return 1L;
		}
		return Math.max(16L, Math.round(baseMs / spd));
	}

	public static float fontScale() {
		ModConfig cfg = ModConfig.get();
		if (!cfg.autoScaleTextWithPopup) {
			return cfg.uiFontScale;
		}
		float pMul = 0.90f + 0.10f * (cfg.panelWidthRatio / 0.48f) * popupScaleFactor();
		return Math.max(0.82f, Math.min(1.35f, cfg.uiFontScale * pMul));
	}

	public static float popupScaleFactor() {
		return switch (ModConfig.get().popupSizePreset) {
			case "Kecil" -> 0.82f;
			case "Besar" -> 1.18f;
			default -> 1.0f;
		};
	}

	public static int panelWidth(int screenWidth) {
		ModConfig cfg = ModConfig.get();
		float wMul = "Lebar".equals(cfg.popupSizePreset) ? 1.22f : popupScaleFactor();
		int target = Math.round(screenWidth * cfg.panelWidthRatio * wMul);
		return Math.max(260, Math.min(screenWidth - 20, target));
	}

	public static int panelHeight(int screenHeight) {
		ModConfig cfg = ModConfig.get();
		float hMul = "Lebar".equals(cfg.popupSizePreset) ? 1.0f : popupScaleFactor();
		int target = Math.round(screenHeight * cfg.panelHeightRatio * hMul);
		return Math.max(210, Math.min(screenHeight - 16, target));
	}
}
