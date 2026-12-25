package com.aibuilder.hud;

import com.aibuilder.config.ModConfig;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.sounds.SoundEvents;

public final class UiSounds {
	private UiSounds() {
	}

	public static void playOpen() {
		play(SoundEvents.AMETHYST_BLOCK_CHIME, 1.25f, 0.30f);
	}

	public static void playClose() {
		play(SoundEvents.AMETHYST_BLOCK_CHIME, 0.85f, 0.25f);
	}

	public static void playSend() {
		if (ModConfig.get().sfxOnSend) play(SoundEvents.BUBBLE_COLUMN_BUBBLE_POP, 1.35f, 0.40f);
	}

	public static void playReceive() {
		if (ModConfig.get().sfxOnReceive) play(SoundEvents.EXPERIENCE_ORB_PICKUP, 1.20f, 0.30f);
	}

	public static void playQuotaExhausted() {
		play(SoundEvents.NOTE_BLOCK_HAT.value(), 0.75f, 0.45f);
	}

	public static void playFinderLock() {
		if (ModConfig.get().sfxOnFinderLock) play(SoundEvents.NOTE_BLOCK_BELL.value(), 1.45f, 0.45f);
	}

	public static void playLayerComplete() {
		if (ModConfig.get().sfxOnLayerComplete) play(SoundEvents.EXPERIENCE_ORB_PICKUP, 1.55f, 0.35f);
	}

	private static void play(net.minecraft.sounds.SoundEvent event, float pitch, float baseVol) {
		ModConfig cfg = ModConfig.get();
		if (!cfg.enableUiSounds || cfg.uiSoundVolume <= 0.01f) {
			return;
		}
		Minecraft mc = Minecraft.getInstance();
		mc.getSoundManager().play(SimpleSoundInstance.forUI(event, pitch, baseVol * cfg.uiSoundVolume));
	}
}
