package com.daffacandi.musicsociabuzz.client.music.input;

import com.daffacandi.musicsociabuzz.MusicSociaBuzzMod;
import com.daffacandi.musicsociabuzz.client.music.audio.MusicProvider;
import com.daffacandi.musicsociabuzz.client.music.core.HudState;
import com.daffacandi.musicsociabuzz.client.music.core.MusicManager;
import com.daffacandi.musicsociabuzz.client.music.render.MusicExpandedScreen;
import com.mojang.blaze3d.platform.InputConstants;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import org.lwjgl.glfw.GLFW;

/**
 * Registers all music player keybinds in Minecraft Controls and dispatches actions on client tick.
 */
public final class MusicInputHandler {
	private static final float VOLUME_STEP = 0.05f;

	private static KeyMapping toggleModuleKey;
	private static KeyMapping playPauseKey;
	private static KeyMapping nextTrackKey;
	private static KeyMapping prevTrackKey;
	private static KeyMapping volumeUpKey;
	private static KeyMapping volumeDownKey;
	private static KeyMapping toggleExpandKey;

	private MusicInputHandler() {
	}

	public static void register() {
		KeyMapping.Category category = KeyMapping.Category.register(MusicSociaBuzzMod.id("music"));

		toggleModuleKey = registerKey("key.liquidglass.music.toggle", GLFW.GLFW_KEY_M, category);
		playPauseKey = registerKey("key.liquidglass.music.play_pause", GLFW.GLFW_KEY_P, category);
		nextTrackKey = registerKey("key.liquidglass.music.next", GLFW.GLFW_KEY_RIGHT_BRACKET, category);
		prevTrackKey = registerKey("key.liquidglass.music.prev", GLFW.GLFW_KEY_LEFT_BRACKET, category);
		volumeUpKey = registerKey("key.liquidglass.music.vol_up", GLFW.GLFW_KEY_EQUAL, category);
		volumeDownKey = registerKey("key.liquidglass.music.vol_down", GLFW.GLFW_KEY_MINUS, category);
		toggleExpandKey = registerKey("key.liquidglass.music.expand", GLFW.GLFW_KEY_N, category);

		ClientTickEvents.END_CLIENT_TICK.register(MusicInputHandler::onClientTick);
	}

	private static KeyMapping registerKey(String translationKey, int defaultKey, KeyMapping.Category category) {
		return KeyBindingHelper.registerKeyBinding(new KeyMapping(
				translationKey,
				InputConstants.Type.KEYSYM,
				defaultKey,
				category
		));
	}

	private static void onClientTick(Minecraft mc) {
		MusicManager manager = MusicManager.get();

		while (toggleModuleKey.consumeClick()) {
			manager.toggleEnabled();
			if (manager.hudState() == HudState.DISABLED && mc.screen instanceof MusicExpandedScreen) {
				mc.screen.onClose();
			}
		}

		if (manager.hudState() == HudState.DISABLED) {
			drainInactiveClicks();
			return;
		}

		MusicProvider provider = manager.provider();
		while (playPauseKey.consumeClick()) {
			if (provider != null) {
				provider.togglePlayPause();
			}
		}
		while (nextTrackKey.consumeClick()) {
			if (provider != null) {
				provider.next();
			}
		}
		while (prevTrackKey.consumeClick()) {
			if (provider != null) {
				provider.previous();
			}
		}
		while (volumeUpKey.consumeClick()) {
			manager.adjustVolume(VOLUME_STEP);
		}
		while (volumeDownKey.consumeClick()) {
			manager.adjustVolume(-VOLUME_STEP);
		}
		while (toggleExpandKey.consumeClick()) {
			if (mc.screen instanceof MusicExpandedScreen) {
				mc.screen.onClose();
			} else if (mc.screen == null) {
				manager.setHudState(HudState.EXPANDED_OVERLAY);
				mc.setScreen(new MusicExpandedScreen());
			}
		}
	}

	private static void drainInactiveClicks() {
		while (playPauseKey.consumeClick()) {}
		while (nextTrackKey.consumeClick()) {}
		while (prevTrackKey.consumeClick()) {}
		while (volumeUpKey.consumeClick()) {}
		while (volumeDownKey.consumeClick()) {}
		while (toggleExpandKey.consumeClick()) {}
	}
}
