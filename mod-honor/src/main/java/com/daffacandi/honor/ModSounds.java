package com.daffacandi.honor;

import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.sounds.SoundEvent;

public final class ModSounds {
	public static final Identifier BANNER_SHINE_ID = id("ui_banner_shine");
	public static final SoundEvent UI_BANNER_SHINE = SoundEvent.createVariableRangeEvent(BANNER_SHINE_ID);

	public static final Identifier EVENT_AMBIENCE_ID = id("event_ambience");
	public static final SoundEvent EVENT_AMBIENCE = SoundEvent.createVariableRangeEvent(EVENT_AMBIENCE_ID);

	public static final Identifier NOTIF_LOW_HONOR_ID = id("notif_low_honor");
	public static final SoundEvent NOTIF_LOW_HONOR = SoundEvent.createVariableRangeEvent(NOTIF_LOW_HONOR_ID);

	public static final Identifier NOTIF_HIGH_HONOR_ID = id("notif_high_honor");
	public static final SoundEvent NOTIF_HIGH_HONOR = SoundEvent.createVariableRangeEvent(NOTIF_HIGH_HONOR_ID);

	public static final Identifier NOTIF_NEUTRAL_ID = id("notif_neutral");
	public static final SoundEvent NOTIF_NEUTRAL = SoundEvent.createVariableRangeEvent(NOTIF_NEUTRAL_ID);

	public static final Identifier NOTIF_WAR_EVENT_ID = id("notif_war_event");
	public static final SoundEvent NOTIF_WAR_EVENT = SoundEvent.createVariableRangeEvent(NOTIF_WAR_EVENT_ID);

	private ModSounds() {}

	private static Identifier id(String path) {
		return Identifier.fromNamespaceAndPath(HonorMod.MOD_ID, path);
	}

	public static void init() {
		Registry.register(BuiltInRegistries.SOUND_EVENT, BANNER_SHINE_ID, UI_BANNER_SHINE);
		Registry.register(BuiltInRegistries.SOUND_EVENT, EVENT_AMBIENCE_ID, EVENT_AMBIENCE);
		Registry.register(BuiltInRegistries.SOUND_EVENT, NOTIF_LOW_HONOR_ID, NOTIF_LOW_HONOR);
		Registry.register(BuiltInRegistries.SOUND_EVENT, NOTIF_HIGH_HONOR_ID, NOTIF_HIGH_HONOR);
		Registry.register(BuiltInRegistries.SOUND_EVENT, NOTIF_NEUTRAL_ID, NOTIF_NEUTRAL);
		Registry.register(BuiltInRegistries.SOUND_EVENT, NOTIF_WAR_EVENT_ID, NOTIF_WAR_EVENT);
	}
}
