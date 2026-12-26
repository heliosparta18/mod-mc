package com.daffacandi.claritystream.client.music.input;

import com.daffacandi.claritystream.ClarityStreamMod;
import com.daffacandi.claritystream.client.music.audio.MusicProvider;
import com.daffacandi.claritystream.client.music.core.HudState;
import com.daffacandi.claritystream.client.music.core.MusicManager;
import com.daffacandi.claritystream.client.music.render.MusicExpandedScreen;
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
	private static KeyMapping toggleExpandKey;

	private MusicInputHandler() {
	}

	public static void register() {
		KeyMapping.Category category = KeyMapping.Category.register(ClarityStreamMod.id("music"));

		toggleModuleKey = registerKey("key.liquidglass.music.toggle", GLFW.GLFW_KEY_M, category);
		playPauseKey = registerKey("key.liquidglass.music.play_pause", GLFW.GLFW_KEY_P, category);
		nextTrackKey = registerKey("key.liquidglass.music.next", GLFW.GLFW_KEY_RIGHT_BRACKET, category);
		prevTrackKey = registerKey("key.liquidglass.music.prev", GLFW.GLFW_KEY_LEFT_BRACKET, category);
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

		// Both M and N open/close MusicExpandedScreen WITHOUT stopping/killing audio playback
		while (toggleModuleKey.consumeClick()) {
			openOrCloseScreen(mc, manager);
		}

		while (toggleExpandKey.consumeClick()) {
			openOrCloseScreen(mc, manager);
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
	}

	private static void openOrCloseScreen(Minecraft mc, MusicManager manager) {
		if (mc.screen instanceof MusicExpandedScreen) {
			mc.screen.onClose();
		} else if (mc.screen == null) {
			if (manager.hudState() == HudState.DISABLED) {
				manager.enable();
			}
			manager.setHudState(HudState.EXPANDED_OVERLAY);
			mc.setScreen(new MusicExpandedScreen());
		}
	}

	private static void drainInactiveClicks() {
		while (playPauseKey.consumeClick()) {}
		while (nextTrackKey.consumeClick()) {}
		while (prevTrackKey.consumeClick()) {}
	}
}
