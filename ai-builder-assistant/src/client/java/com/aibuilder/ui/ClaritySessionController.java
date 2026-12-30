package com.aibuilder.ui;

import com.aibuilder.hud.MiningHudOverlay;
import com.aibuilder.hud.ProactiveNotifier;

import java.util.Locale;

/**
 * Coordinates Master Toggle state with temporary Auto-Wake sessions triggered
 * explicitly by user Chat messages, plus separate idle auto-hide timeouts
 * for Mining (default 120s) and Building (default 180s).
 */
public final class ClaritySessionController {
	private static final String[] MINING_KEYWORDS = {
			"diamond", "iron", "gold", "emerald", "coal", "copper", "lapis", "redstone",
			"ancient debris", "debris", "ore", "mining", "tambang", "vein",
			"temukan", "cari ore", "lihat ore", "cari diamond", "cari iron", "cari gold"
	};
	private static final String[] BUILD_KEYWORDS = {
			"buatkan", "buat ", "bangun", "rumah", "menara", "gudang", "jembatan",
			"taman", "pendopo", "blueprint", "hologram", "lanjut bangun", "tampilkan blueprint",
			"build", "layer"
	};

	private static long miningWakeUntilMs = 0L;
	private static long buildWakeUntilMs = 0L;

	private ClaritySessionController() {}

	public static boolean isMasterOn() {
		return AiUiConfig.get().masterEnabled;
	}

	public static boolean isMiningVisualActive() {
		return isMasterOn() || System.currentTimeMillis() < miningWakeUntilMs;
	}

	public static boolean isBuildVisualActive() {
		return isMasterOn() || System.currentTimeMillis() < buildWakeUntilMs;
	}

	public static boolean isMiningTempAwake() {
		return !isMasterOn() && System.currentTimeMillis() < miningWakeUntilMs;
	}

	public static boolean isBuildTempAwake() {
		return !isMasterOn() && System.currentTimeMillis() < buildWakeUntilMs;
	}

	public static void setMasterEnabled(boolean enabled) {
		AiUiConfig cfg = AiUiConfig.get();
		cfg.masterEnabled = enabled;
		cfg.save();
		if (enabled) {
			miningWakeUntilMs = 0L;
			buildWakeUntilMs = 0L;
		} else {
			ProactiveNotifier.resetState();
			MiningHudOverlay.clearToast();
			AiMiniHudOverlay.clearToast();
		}
		AiSounds.masterToggle(enabled);
		if (cfg.toastEnabled) {
			String msg = enabled ? "AI Clarity diaktifkan" : "AI Clarity mode siaga (Chat tetap aktif)";
			AiMiniHudOverlay.showToast(msg);
			MiningHudOverlay.showToast(msg);
		}
	}

	/** Called ONLY on explicit user Chat/prompt submission. Never alters masterEnabled. */
	public static void detectIntentAndWake(String userMessage) {
		if (userMessage == null || userMessage.isBlank() || isMasterOn()) return;
		String lower = userMessage.toLowerCase(Locale.ROOT);
		long now = System.currentTimeMillis();
		AiUiConfig cfg = AiUiConfig.get();

		if (containsAny(lower, MINING_KEYWORDS)) {
			miningWakeUntilMs = now + cfg.miningAutoHideSec * 1000L;
			AiSounds.autoWake();
		}
		if (containsAny(lower, BUILD_KEYWORDS)) {
			buildWakeUntilMs = now + cfg.buildAutoHideSec * 1000L;
			AiSounds.autoWake();
		}
	}

	/** Resets Mining idle timer ONLY if a temporary Mining session is already active. */
	public static void touchMining() {
		if (isMiningTempAwake()) {
			miningWakeUntilMs = System.currentTimeMillis() + AiUiConfig.get().miningAutoHideSec * 1000L;
		}
	}

	/** Resets Building idle timer ONLY if a temporary Building session is already active. */
	public static void touchBuild() {
		if (isBuildTempAwake()) {
			buildWakeUntilMs = System.currentTimeMillis() + AiUiConfig.get().buildAutoHideSec * 1000L;
		}
	}

	public static void tick() {
		if (isMasterOn()) return;
		long now = System.currentTimeMillis();
		if (miningWakeUntilMs > 0L && now >= miningWakeUntilMs) {
			miningWakeUntilMs = 0L;
			MiningHudOverlay.clearToast();
			AiMiniHudOverlay.clearToast();
			AiSounds.autoHideIdle();
			if (AiUiConfig.get().toastEnabled) {
				AiMiniHudOverlay.showToast("Overlay Mining dinonaktifkan (idle)");
				MiningHudOverlay.showToast("Overlay Mining dinonaktifkan (idle)");
			}
		}
		if (buildWakeUntilMs > 0L && now >= buildWakeUntilMs) {
			buildWakeUntilMs = 0L;
			ProactiveNotifier.resetState();
			MiningHudOverlay.clearToast();
			AiMiniHudOverlay.clearToast();
			AiSounds.autoHideIdle();
			if (AiUiConfig.get().toastEnabled) {
				AiMiniHudOverlay.showToast("Hologram Building dinonaktifkan (idle)");
				MiningHudOverlay.showToast("Hologram Building dinonaktifkan (idle)");
			}
		}
	}

	public static void clearOnWorldLeave() {
		miningWakeUntilMs = 0L;
		buildWakeUntilMs = 0L;
		ProactiveNotifier.resetState();
		MiningHudOverlay.clearToast();
		AiMiniHudOverlay.clearToast();
	}

	private static boolean containsAny(String text, String[] keys) {
		for (String k : keys) {
			if (text.contains(k)) return true;
		}
		return false;
	}
}
