package com.daffacandi.honor.client;

import com.daffacandi.honor.ModSounds;
import com.daffacandi.honor.ReputationTier;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundEvents;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Plays tier/event-specific notification stingers with a light cooldown.
 * Falls back cleanly to matching vanilla sounds if custom .ogg assets are not yet present.
 */
public final class HonorNotifAudio {
	private static final long COOLDOWN_MS = 250L;
	private static final Map<String, Long> LAST_PLAYED_MS = new ConcurrentHashMap<>();

	private HonorNotifAudio() {}

	public static void playForTier(ReputationTier tier) {
		switch (tier) {
			case OUTLAW, DISTRUSTED -> playLowHonor();
			case RESPECTED, HERO -> playHighHonor();
			default -> playNeutral();
		}
	}

	public static void playLowHonor() {
		if (!allow("low")) return;
		if (HonorClient.hasSoundAsset("notif_low_honor.ogg")) {
			playUi(ModSounds.NOTIF_LOW_HONOR, 1.0f, 0.72f);
		} else {
			playUi(SoundEvents.BELL_BLOCK, 0.55f, 0.58f);
			playUi(SoundEvents.NOTE_BLOCK_BASS.value(), 0.55f, 0.55f);
		}
	}

	public static void playHighHonor() {
		if (!allow("high")) return;
		if (HonorClient.hasSoundAsset("notif_high_honor.ogg")) {
			playUi(ModSounds.NOTIF_HIGH_HONOR, 1.0f, 0.70f);
		} else {
			playUi(SoundEvents.UI_TOAST_CHALLENGE_COMPLETE, 1.05f, 0.52f);
			playUi(SoundEvents.EXPERIENCE_ORB_PICKUP, 1.30f, 0.35f);
		}
	}

	public static void playNeutral() {
		if (!allow("neutral")) return;
		if (HonorClient.hasSoundAsset("notif_neutral.ogg")) {
			playUi(ModSounds.NOTIF_NEUTRAL, 1.0f, 0.55f);
		} else {
			playUi(SoundEvents.NOTE_BLOCK_CHIME.value(), 1.0f, 0.38f);
		}
	}

	public static void playWarEvent() {
		if (!allow("war")) return;
		if (HonorClient.hasSoundAsset("notif_war_event.ogg")) {
			playUi(ModSounds.NOTIF_WAR_EVENT, 1.0f, 0.80f);
		} else {
			playUi(SoundEvents.BELL_BLOCK, 0.76f, 0.72f);
			playUi(SoundEvents.RAID_HORN.value(), 0.96f, 0.45f);
		}
	}

	public static void playGiftToast() {
		if (!allow("gift")) return;
		playUi(SoundEvents.EXPERIENCE_ORB_PICKUP, 1.38f, 0.40f);
	}

	public static void playTierUp() {
		if (!allow("tier_up")) return;
		playUi(SoundEvents.UI_TOAST_CHALLENGE_COMPLETE, 1.08f, 0.48f);
	}

	public static void playTierDown() {
		if (!allow("tier_down")) return;
		playUi(SoundEvents.BELL_BLOCK, 0.52f, 0.50f);
		playUi(SoundEvents.NOTE_BLOCK_BASS.value(), 0.50f, 0.48f);
	}

	public static void playUiClick() {
		if (!allow("ui_click", 60L)) return;
		playUi(SoundEvents.UI_BUTTON_CLICK.value(), 1.05f, 0.30f);
	}

	public static void playUiHover() {
		if (!allow("ui_hover", 90L)) return;
		playUi(SoundEvents.NOTE_BLOCK_CHIME.value(), 1.65f, 0.09f);
	}

	private static boolean allow(String key) {
		return allow(key, COOLDOWN_MS);
	}

	private static boolean allow(String key, long cdMs) {
		long now = System.currentTimeMillis();
		long last = LAST_PLAYED_MS.getOrDefault(key, 0L);
		if (now - last < cdMs) return false;
		LAST_PLAYED_MS.put(key, now);
		return true;
	}

	private static void playUi(SoundEvent ev, float pitch, float volume) {
		try {
			Minecraft mc = Minecraft.getInstance();
			if (mc.getSoundManager() != null) {
				mc.getSoundManager().play(SimpleSoundInstance.forUI(ev, pitch, volume));
			}
		} catch (Exception ignored) {
		}
	}
}
