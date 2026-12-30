package com.aibuilder;

import com.aibuilder.ai.AssistantRouter;
import com.aibuilder.ai.ChatMemory;
import com.aibuilder.blueprint.BlueprintManager;
import com.aibuilder.blueprint.BlueprintRegistry;
import com.aibuilder.blueprint.ContainerStockCache;
import com.aibuilder.blueprint.UndoManager;
import com.aibuilder.command.AiCommands;
import com.aibuilder.config.DashboardData;
import com.aibuilder.config.ModConfig;
import com.aibuilder.config.WorldStorageManager;
import com.aibuilder.hud.ClarityDashboardScreen;
import com.aibuilder.hud.MiningHudOverlay;
import com.aibuilder.hud.ModKeybinds;
import com.aibuilder.hud.ProactiveNotifier;
import com.aibuilder.hud.UiSounds;
import com.aibuilder.render.AutoPickBlockHandler;
import com.aibuilder.render.HologramRenderer;
import com.aibuilder.render.OreScanner;
import com.aibuilder.mining.MiningOreRenderer;
import com.aibuilder.render.hologram.EasyPlaceHandler;
import com.aibuilder.render.hologram.HoloTransformHistory;
import com.aibuilder.render.hologram.HologramPickBlock;
import com.aibuilder.render.hologram.SchematicWorldRenderer;
import com.aibuilder.ui.AiBuilderScreen;
import com.aibuilder.ui.AiMiniHudOverlay;
import com.aibuilder.ui.AiUiConfig;
import com.aibuilder.ui.AiUiFx;
import com.aibuilder.ui.ClaritySessionController;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.message.v1.ClientSendMessageEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;

public class AiBuilderClient implements ClientModInitializer {
	private static int tickCounter = 0;
	private static boolean aiChatMode = false;
	private static ResourceKey<Level> lastDimension = null;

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
		AiUiConfig.get();
		BlueprintRegistry.init();
		BlueprintManager.ensurePresets();
		ChatMemory.get().load();

		HologramRenderer.register();
		MiningOreRenderer.register();
		EasyPlaceHandler.register();
		AutoPickBlockHandler.register();
		AiMiniHudOverlay.register();
		MiningHudOverlay.register();
		AiCommands.register();
		ModKeybinds.register();

		ClientSendMessageEvents.ALLOW_CHAT.register(message -> {
			if (aiChatMode && ModConfig.isSingleplayerAllowed()) {
				net.minecraft.client.Minecraft mc = net.minecraft.client.Minecraft.getInstance();
				ChatMemory.get().add("USER", message, "USER", null);
				UiSounds.playSend();
				AssistantRouter.handleInput(message).thenAccept(res -> {
					if (mc.player != null) {
						mc.execute(() -> {
							ChatMemory.get().add(res.fromCloud() ? "AI_CLOUD" : "AI_LOCAL", res.text(), res.sourceTag(), res.blueprintId());
							UiSounds.playReceive();
							MiningHudOverlay.showToast(res.text());
						});
					}
				});
				return false;
			}
			return true;
		});

		ClientTickEvents.END_CLIENT_TICK.register(mc -> {
			if (mc.level == null) {
				if (!WorldStorageManager.getCurrentWorldId().isEmpty()) {
					WorldStorageManager.resetWorldId();
					OreScanner.clear();
					BlueprintManager.unloadInMemory();
					SchematicWorldRenderer.clearAll();
					MiningOreRenderer.clear();
					ContainerStockCache.clear();
					HoloTransformHistory.clear();
					ClaritySessionController.clearOnWorldLeave();
					AiUiFx.cleanup();
					lastDimension = null;
				}
			} else if (WorldStorageManager.syncWorldIfChanged()) {
				SchematicWorldRenderer.clearAll();
				MiningOreRenderer.clear();
				ContainerStockCache.clear();
				HoloTransformHistory.clear();
				ClaritySessionController.clearOnWorldLeave();
				AiUiFx.cleanup();
				ChatMemory.get().load();
				BlueprintManager.loadPinnedFromWorld();
				DashboardData.loadNotes();
				lastDimension = mc.level.dimension();
			} else if (lastDimension != null && !lastDimension.equals(mc.level.dimension())) {
				SchematicWorldRenderer.clearAll();
				MiningOreRenderer.clear();
				lastDimension = mc.level.dimension();
			} else if (lastDimension == null) {
				lastDimension = mc.level.dimension();
			}
			while (ModKeybinds.openPanel.consumeClick()) {
				if (mc.screen instanceof AiBuilderScreen) {
					mc.screen.onClose();
				} else if (mc.screen == null) {
					mc.setScreen(new AiBuilderScreen());
				}
			}
			if (!ModConfig.isSingleplayerAllowed()) {
				aiChatMode = false;
				OreScanner.clear();
				return;
			}
			while (ModKeybinds.undoAction.consumeClick()) {
				String undone = UndoManager.undo();
				if (mc.player != null) {
					mc.player.displayClientMessage(Component.literal(undone != null
							? "§e[AI Builder] Undo: §f" + undone : "§7[AI Builder] Tidak ada aksi untuk di-undo."), true);
				}
			}
			while (ModKeybinds.toggleHologram.consumeClick()) {
				boolean vis = BlueprintManager.toggleVisible();
				if (mc.player != null) {
					mc.player.displayClientMessage(Component.literal("§a[AI Builder] Hologram: §f" + (vis ? "ON" : "OFF")), true);
				}
			}
			while (ModKeybinds.anchorLook.consumeClick()) {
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
			while (ModKeybinds.rotateBlueprint.consumeClick()) {
				if (BlueprintManager.getActive() != null && mc.player != null) {
					int rot = BlueprintManager.rotate90();
					mc.player.displayClientMessage(Component.literal("§a[AI Builder] Rotasi: §f" + rot + "°"), true);
				}
			}
			while (ModKeybinds.layerNext.consumeClick()) {
				if (BlueprintManager.getActive() != null && mc.player != null) {
					int l = BlueprintManager.nextLayer();
					mc.player.displayClientMessage(Component.literal("§a[AI Builder] Layer Y: §f" + l), true);
				}
			}
			while (ModKeybinds.layerPrev.consumeClick()) {
				if (BlueprintManager.getActive() != null && mc.player != null) {
					int l = BlueprintManager.prevLayer();
					if (AiUiConfig.get().toastEnabled) MiningHudOverlay.showToast("Layer Y: " + l);
					mc.player.displayClientMessage(Component.literal("§a[AI Builder] Layer Y: §f" + l), true);
				}
			}
			while (ModKeybinds.toggleMining.consumeClick()) {
				AiUiConfig uCfg = AiUiConfig.get();
				uCfg.miningEnabled = !uCfg.miningEnabled;
				uCfg.save();
				MiningOreRenderer.forceRescan();
				if (uCfg.toastEnabled) MiningHudOverlay.showToast("Ore Highlighter: " + (uCfg.miningEnabled ? "ON" : "OFF"));
			}
			while (ModKeybinds.quickPickBlock.consumeClick()) {
				HologramPickBlock.trigger(mc);
			}
			MiningOreRenderer.tick(mc);
			ContainerStockCache.tick(mc);
			ClaritySessionController.tick();
			if (OreScanner.hasTarget()) {
				OreScanner.tickCheck();
			}
			tickCounter++;
			if (tickCounter >= 15) {
				tickCounter = 0;
				if (BlueprintManager.getActive() != null) {
					BlueprintManager.updateProgress();
				}
				DashboardData.tickTimers();
				ProactiveNotifier.tick(mc);
			}
		});

		ClientLifecycleEvents.CLIENT_STOPPING.register(mc -> {
			AiUiFx.cleanup();
			com.aibuilder.ai.CloudProxyClient.shutdown();
			ChatMemory.shutdown();
		});
	}
}
