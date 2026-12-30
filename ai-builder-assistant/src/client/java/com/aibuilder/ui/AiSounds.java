package com.aibuilder.ui;

import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundEvents;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.HashMap;
import java.util.Map;
import java.util.Random;

/**
 * Centralized Liquid Glass / Architectural Studio SFX manager for AI Clarity.
 * Fixed previous root cause where baseGain (~0.18) * soundVolume (0.25) = 0.045 (inaudible).
 * Now uses clear base gains (0.55 - 1.0) with default soundVolume = 0.85.
 */
public final class AiSounds {
	private static final Logger LOGGER = LoggerFactory.getLogger("ai-builder-assistant");
	private static final Map<String, Long> LAST_PLAYED = new HashMap<>();
	private static final Random RNG = new Random();

	private AiSounds() {}

	// ---- A. Master Toggle & Status Mod ----
	public static void masterToggle(boolean on) {
		if (on) {
			play("master_toggle", 100L, SoundEvents.AMETHYST_BLOCK_CHIME, 1.15f, 0.90f, false);
			playRaw(SoundEvents.NOTE_BLOCK_CHIME.value(), 1.50f, 0.78f);
		} else {
			play("master_toggle", 100L, SoundEvents.AMETHYST_BLOCK_CHIME, 1.05f, 0.82f, false);
			playRaw(SoundEvents.NOTE_BLOCK_CHIME.value(), 0.78f, 0.72f);
		}
	}

	public static void autoWake() {
		play("chat_wake", 250L, SoundEvents.AMETHYST_BLOCK_RESONATE, 1.38f, 0.88f, false);
		playRaw(SoundEvents.NOTE_BLOCK_CHIME.value(), 1.68f, 0.65f);
	}

	public static void autoHideIdle() {
		play("auto_hide", 250L, SoundEvents.AMETHYST_BLOCK_RESONATE, 0.72f, 0.78f, false);
	}

	// ---- B. Navigasi UI & Kontrol ----
	public static void panelOpen() {
		play("ui_open", 120L, SoundEvents.AMETHYST_BLOCK_RESONATE, 1.18f, 0.72f, false);
	}

	public static void panelClose() {
		play("ui_close", 120L, SoundEvents.AMETHYST_BLOCK_RESONATE, 0.82f, 0.66f, false);
	}

	public static void tabSwitch() {
		play("ui_tab", 45L, SoundEvents.NOTE_BLOCK_HAT.value(), 1.60f, 0.58f, true);
	}

	public static void toggle(boolean on) {
		play("ui_toggle", 45L, SoundEvents.NOTE_BLOCK_CHIME.value(), on ? 1.55f : 1.05f, 0.62f, true);
	}

	public static void tap() {
		play("ui_tap", 40L, SoundEvents.NOTE_BLOCK_HAT.value(), 1.85f, 0.55f, true);
	}

	public static void sliderTick() {
		play("ui_slider", 55L, SoundEvents.NOTE_BLOCK_HAT.value(), 1.95f, 0.42f, true);
	}

	// ---- C. AI Chat ----
	public static void chatSend() {
		play("chat_send", 60L, SoundEvents.BUBBLE_COLUMN_BUBBLE_POP, 1.42f, 0.78f, true);
	}

	public static void chatReceive() {
		play("chat_recv", 120L, SoundEvents.NOTE_BLOCK_CHIME.value(), 1.26f, 0.76f, false);
		playRaw(SoundEvents.AMETHYST_BLOCK_CHIME, 1.58f, 0.74f);
	}

	public static void chatError() {
		play("chat_err", 180L, SoundEvents.NOTE_BLOCK_BASEDRUM.value(), 0.62f, 0.78f, false);
	}

	// ---- D. Building / Holo / Blocks (events gated by isBuildVisualActive) ----
	public static void blueprintLoad() {
		play("build_load", 80L, SoundEvents.NOTE_BLOCK_CHIME.value(), 1.18f, 0.74f, false);
	}

	public static void holoToggle(boolean on) {
		play("holo_toggle", 60L, SoundEvents.NOTE_BLOCK_CHIME.value(), on ? 1.42f : 0.92f, 0.72f, false);
	}

	public static void buildLayer() {
		play("build_layer", 65L, SoundEvents.NOTE_BLOCK_CHIME.value(), 1.22f, 0.66f, true);
	}

	public static void buildTransform() {
		play("build_xform", 60L, SoundEvents.NOTE_BLOCK_HAT.value(), 1.35f, 0.62f, true);
	}

	public static void undo() {
		play("build_undo", 65L, SoundEvents.NOTE_BLOCK_CHIME.value(), 0.92f, 0.68f, false);
	}

	public static void redo() {
		play("build_redo", 65L, SoundEvents.NOTE_BLOCK_CHIME.value(), 1.38f, 0.68f, false);
	}

	public static void buildLayerComplete() {
		if (!ClaritySessionController.isBuildVisualActive()) return;
		play("build_complete", 400L, SoundEvents.NOTE_BLOCK_CHIME.value(), 1.00f, 0.85f, false);
		playRaw(SoundEvents.NOTE_BLOCK_CHIME.value(), 1.26f, 0.76f);
		playRaw(SoundEvents.NOTE_BLOCK_CHIME.value(), 1.50f, 0.72f);
	}

	public static void buildMissingMaterials() {
		if (!ClaritySessionController.isBuildVisualActive()) return;
		play("build_missing", 800L, SoundEvents.NOTE_BLOCK_BASEDRUM.value(), 0.58f, 0.74f, false);
	}

	// ---- E. Mining ----
	public static void miningToggle(boolean on) {
		play("mine_toggle", 60L, SoundEvents.AMETHYST_BLOCK_RESONATE, on ? 1.42f : 0.78f, 0.78f, false);
	}

	public static void miningFilterTick() {
		play("mine_filter", 50L, SoundEvents.NOTE_BLOCK_HAT.value(), 1.72f, 0.58f, true);
	}

	public static void miningFocus() {
		if (!ClaritySessionController.isMiningVisualActive()) return;
		play("mine_focus", 80L, SoundEvents.NOTE_BLOCK_CHIME.value(), 1.56f, 0.78f, true);
	}

	public static void miningRareVein() {
		if (!ClaritySessionController.isMiningVisualActive()) return;
		play("mine_rare", 4000L, SoundEvents.AMETHYST_BLOCK_CHIME, 1.62f, 0.88f, false);
	}

	public static void miningLavaWarning() {
		if (!ClaritySessionController.isMiningVisualActive()) return;
		play("mine_lava", 3000L, SoundEvents.NOTE_BLOCK_BASEDRUM.value(), 0.65f, 0.82f, false);
	}

	// ---- F. Toast & Preview ----
	public static void toast() {
		play("toast_info", 120L, SoundEvents.BUBBLE_COLUMN_BUBBLE_POP, 1.18f, 0.62f, false);
	}

	public static void previewVolume() {
		play("vol_preview", 80L, SoundEvents.AMETHYST_BLOCK_CHIME, 1.28f, 0.90f, false);
		playRaw(SoundEvents.NOTE_BLOCK_CHIME.value(), 1.60f, 0.78f);
	}

	private static void play(String id, long cooldownMs, SoundEvent event, float basePitch, float baseGain, boolean varyPitch) {
		AiUiConfig cfg = AiUiConfig.get();
		if (!cfg.soundsEnabled || cfg.soundVolume <= 0.01f) return;
		long now = System.currentTimeMillis();
		Long prev = LAST_PLAYED.get(id);
		if (prev != null && now - prev < cooldownMs) return;
		LAST_PLAYED.put(id, now);
		float pitch = varyPitch ? basePitch + (RNG.nextFloat() * 0.06f - 0.03f) : basePitch;
		playRaw(event, pitch, baseGain);
	}

	private static void playRaw(SoundEvent event, float pitch, float baseGain) {
		AiUiConfig cfg = AiUiConfig.get();
		if (!cfg.soundsEnabled || cfg.soundVolume <= 0.01f) return;
		float vol = Math.max(0.05f, Math.min(1.0f, baseGain * cfg.soundVolume));
		try {
			Minecraft mc = Minecraft.getInstance();
			if (mc.getSoundManager() != null) {
				mc.getSoundManager().play(SimpleSoundInstance.forUI(event, pitch, vol));
			}
		} catch (Exception ex) {
			LOGGER.warn("[AI Clarity] Gagal memutar SFX {}: {}", event.location(), ex.getMessage());
		}
	}
}
