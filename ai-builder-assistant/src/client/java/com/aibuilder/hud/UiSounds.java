package com.aibuilder.hud;

import com.aibuilder.ui.AiSounds;

/**
 * Delegates legacy UiSounds hooks to centralized AiSounds (zero dry vanilla clicks).
 */
public final class UiSounds {
	private UiSounds() {}

	public static void playOpen() { AiSounds.panelOpen(); }
	public static void playClose() { AiSounds.panelClose(); }
	public static void playSend() { AiSounds.chatSend(); }
	public static void playReceive() { AiSounds.chatReceive(); }
	public static void playClick() { AiSounds.tap(); }
	public static void playFinderLock() { AiSounds.miningFocus(); }
	public static void playLayerComplete() { AiSounds.buildLayerComplete(); }
	public static void playQuotaExhausted() { AiSounds.buildMissingMaterials(); }
}
