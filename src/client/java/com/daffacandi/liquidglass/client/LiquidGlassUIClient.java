package com.daffacandi.liquidglass.client;

import com.daffacandi.liquidglass.LiquidGlassUI;
import com.daffacandi.liquidglass.client.config.GlassConfig;
import com.daffacandi.liquidglass.client.music.audio.HybridMusicProvider;
import com.daffacandi.liquidglass.client.music.core.LiveChatManager;
import com.daffacandi.liquidglass.client.music.core.MusicManager;
import com.daffacandi.liquidglass.client.music.core.SociaBuzzManager;
import com.daffacandi.liquidglass.client.music.input.MusicInputHandler;
import com.daffacandi.liquidglass.client.music.render.LiveChatOverlay;
import com.daffacandi.liquidglass.client.music.render.MusicHudOverlay;
import com.daffacandi.liquidglass.client.music.render.SociaBuzzOverlay;
import com.daffacandi.liquidglass.client.screen.LiquidGlassConfigScreen;
import com.mojang.blaze3d.platform.InputConstants;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.fabricmc.fabric.api.client.rendering.v1.HudRenderCallback;
import net.minecraft.client.KeyMapping;
import org.lwjgl.glfw.GLFW;

public class LiquidGlassUIClient implements ClientModInitializer {
	private static KeyMapping openConfigKey;

	@Override
	public void onInitializeClient() {
		GlassConfig.get();

		MusicManager.get().init(HybridMusicProvider::new);
		MusicInputHandler.register();
		HudRenderCallback.EVENT.register(MusicHudOverlay::render);
		HudRenderCallback.EVENT.register(LiveChatOverlay::render);
		HudRenderCallback.EVENT.register(SociaBuzzOverlay::render);
		ClientLifecycleEvents.CLIENT_STOPPING.register(client -> {
			SociaBuzzManager.get().close();
			LiveChatManager.get().close();
			MusicManager.get().close();
		});

		openConfigKey = KeyBindingHelper.registerKeyBinding(new KeyMapping(
				"key.liquidglass.open_config",
				InputConstants.Type.KEYSYM,
				GLFW.GLFW_KEY_G,
				KeyMapping.Category.register(LiquidGlassUI.id("general"))
		));

		ClientTickEvents.END_CLIENT_TICK.register(client -> {
			while (openConfigKey.consumeClick()) {
				if (client.screen instanceof LiquidGlassConfigScreen) {
					client.screen.onClose();
				} else {
					client.setScreen(new LiquidGlassConfigScreen(client.screen));
				}
			}
		});
	}
}
