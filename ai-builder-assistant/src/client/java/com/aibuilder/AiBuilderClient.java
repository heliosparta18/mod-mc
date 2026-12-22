package com.aibuilder;

import com.aibuilder.ai.ChatMemory;
import com.aibuilder.ai.GeminiClient;
import com.aibuilder.blueprint.BlueprintManager;
import com.aibuilder.command.AiCommands;
import com.aibuilder.config.ModConfig;
import com.aibuilder.hud.MiningHudOverlay;
import com.aibuilder.render.HologramRenderer;
import com.aibuilder.render.OreScanner;
import com.mojang.blaze3d.platform.InputConstants;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.fabricmc.fabric.api.client.message.v1.ClientSendMessageEvents;
import net.minecraft.client.KeyMapping;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import org.lwjgl.glfw.GLFW;

public class AiBuilderClient implements ClientModInitializer {
	private static KeyMapping toggleHologramKey;
	private static KeyMapping anchorLookKey;
	private static int tickCounter = 0;
	private static boolean aiChatMode = false;

	public static boolean isAiChatMode() {
		return aiChatMode;
	}

	public static void setAiChatMode(boolean enabled) {
		aiChatMode = enabled;
	}

	public static boolean toggleAiChatMode() {
		aiChatMode = !aiChatMode;
		return aiChatMode;
	}

	@Override
	public void onInitializeClient() {
		ModConfig.get();
		BlueprintManager.ensurePresets();
		ChatMemory.get().load();

		HologramRenderer.register();
		MiningHudOverlay.register();
		AiCommands.register();

		KeyMapping.Category category = KeyMapping.Category.register(Identifier.fromNamespaceAndPath("aibuilder", "general"));
		toggleHologramKey = KeyBindingHelper.registerKeyBinding(new KeyMapping(
				"key.aibuilder.toggle_hologram", InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_H, category));
		anchorLookKey = KeyBindingHelper.registerKeyBinding(new KeyMapping(
				"key.aibuilder.anchor_look", InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_J, category));

		ClientSendMessageEvents.ALLOW_CHAT.register(message -> {
			if (aiChatMode && ModConfig.isSingleplayerAllowed()) {
				GeminiClient.askAsync(message);
				return false;
			}
			return true;
		});

		ClientTickEvents.END_CLIENT_TICK.register(mc -> {
			if (!ModConfig.isSingleplayerAllowed()) {
				aiChatMode = false;
				OreScanner.clear();
				if (GeminiClient.isBusy()) {
					GeminiClient.cancelActive();
				}
				return;
			}
			while (toggleHologramKey.consumeClick()) {
				boolean vis = BlueprintManager.toggleVisible();
				if (mc.player != null) {
					mc.player.displayClientMessage(Component.literal("§a[AI Builder] Hologram: §f" + (vis ? "ON" : "OFF")), true);
				}
			}
			while (anchorLookKey.consumeClick()) {
				if (BlueprintManager.getActive() != null && mc.player != null) {
					BlockPos target;
					if (mc.hitResult instanceof BlockHitResult bhr && bhr.getType() == HitResult.Type.BLOCK) {
						target = bhr.getBlockPos().relative(bhr.getDirection());
					} else {
						target = mc.player.blockPosition().relative(mc.player.getDirection(), 3);
					}
					BlueprintManager.setAnchor(target);
					mc.player.displayClientMessage(Component.literal("§a[AI Builder] Anchor dipindah ke §f" + target.toShortString()), true);
				}
			}
			tickCounter++;
			if (tickCounter >= 15) {
				tickCounter = 0;
				if (BlueprintManager.getActive() != null) {
					BlueprintManager.updateProgress();
				}
				if (OreScanner.hasTarget()) {
					OreScanner.scanNow();
				}
			}
		});

		ClientLifecycleEvents.CLIENT_STOPPING.register(mc -> GeminiClient.shutdown());
	}
}
