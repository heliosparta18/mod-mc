package com.aibuilder.ui;

/**
 * Compatibility shim delegating all UI audio calls to centralized AiSounds.
 */
public final class AiUiAudio {
	private AiUiAudio() {}

	public static void playClick() {
		AiSounds.tap();
	}

	public static void playToggle(boolean on) {
		AiSounds.toggle(on);
	}
}
