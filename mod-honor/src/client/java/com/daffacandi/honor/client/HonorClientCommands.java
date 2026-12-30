package com.daffacandi.honor.client;

import com.daffacandi.honor.ReputationTier;
import com.mojang.brigadier.arguments.StringArgumentType;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandManager;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.minecraft.network.chat.Component;

/**
 * Client-only /test command for previewing cinematic Honor animations & audio stingers.
 * Never modifies player reputation score or server gameplay state.
 */
public final class HonorClientCommands {
	private HonorClientCommands() {}

	public static void register() {
		ClientCommandRegistrationCallback.EVENT.register((dispatcher, registryAccess) -> {
			dispatcher.register(ClientCommandManager.literal("test")
					.then(ClientCommandManager.literal("honor")
							.then(ClientCommandManager.literal("low")
									.executes(ctx -> {
										HonorNotificationQueue.clear();
										HonorHudOverlay.triggerTestNotification(ReputationTier.OUTLAW, "BURONAN DESA: -15 HONOR", 6600L);
										HonorNotifAudio.playLowHonor();
										ctx.getSource().sendFeedback(Component.literal("Menampilkan pratinjau notifikasi Low Honor."));
										return 1;
									}))
							.then(ClientCommandManager.literal("high")
									.executes(ctx -> {
										HonorNotificationQueue.clear();
										HonorHudOverlay.triggerTestNotification(ReputationTier.HERO, "+25 PEMBELA DESA: LEGENDA", 6600L);
										HonorNotifAudio.playHighHonor();
										ctx.getSource().sendFeedback(Component.literal("Menampilkan pratinjau notifikasi High Honor."));
										return 1;
									})))
					.then(ClientCommandManager.literal("perang")
							.executes(ctx -> {
								ReputationTier currentTier = ReputationTier.fromScore(HonorClient.score);
								triggerWarPreview(currentTier);
								ctx.getSource().sendFeedback(Component.literal("Menampilkan pratinjau Event Peperangan (" + currentTier.label + ")."));
								return 1;
							})
							.then(ClientCommandManager.argument("tier", StringArgumentType.word())
									.suggests((ctx, builder) -> {
										for (ReputationTier t : ReputationTier.values()) {
											builder.suggest(t.name().toLowerCase());
										}
										return builder.buildFuture();
									})
									.executes(ctx -> {
										String arg = StringArgumentType.getString(ctx, "tier").trim().toUpperCase();
										ReputationTier chosen;
										try {
											chosen = ReputationTier.valueOf(arg);
										} catch (IllegalArgumentException ex) {
											ctx.getSource().sendFeedback(Component.literal("Tier tidak valid. Pilihan: outlaw, distrusted, neutral, respected, hero."));
											return 0;
										}
										triggerWarPreview(chosen);
										ctx.getSource().sendFeedback(Component.literal("Menampilkan pratinjau Event Peperangan (" + chosen.label + ")."));
										return 1;
									}))));
		});
	}

	private static void triggerWarPreview(ReputationTier tier) {
		HonorNotificationQueue.clear();
		EventBannerHudRenderer.show(4, tier.ordinal(), false, "PERANG DESA: SERANGAN PILLAGER!");
		HonorNotifAudio.playWarEvent();
	}
}
