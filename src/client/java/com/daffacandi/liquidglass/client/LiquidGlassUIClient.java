package com.daffacandi.liquidglass.client;

import com.daffacandi.liquidglass.LiquidGlassUI;
import com.daffacandi.liquidglass.client.config.GlassConfig;
import com.daffacandi.liquidglass.client.screen.LiquidGlassConfigScreen;
import com.mojang.blaze3d.platform.InputConstants;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.minecraft.client.KeyMapping;
import org.lwjgl.glfw.GLFW;

public class LiquidGlassUIClient implements ClientModInitializer {
	private static KeyMapping openConfigKey;

	@Override
	public void onInitializeClient() {
		GlassConfig.get();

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
