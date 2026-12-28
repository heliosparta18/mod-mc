package com.daffacandi.honor.client;

import com.daffacandi.honor.HonorMod;
import com.daffacandi.honor.HonorNetworking;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.minecraft.resources.Identifier;
import net.minecraft.sounds.SoundEvents;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

public class HonorClient implements ClientModInitializer {
	public static volatile int score = 0;
	public static volatile int lastDelta = 0;
	public static volatile int bountyRemaining = 10;
	public static volatile int emeraldCount = 0;
	public static volatile int pityCounter = 0;
	public static volatile boolean truceActive = false;
	public static volatile int personalBest = 0;
	public static volatile int personalWorst = 0;
	public static volatile String dynamicSubtitle = "";
	public static volatile String[] recentLog = new String[0];
	public static volatile String[] leaderboard = new String[0];
	public static volatile long showHudUntilMs = 0L;
	public static volatile long witnessAlertUntilMs = 0L;
	public static volatile long tierBannerUntilMs = 0L;
	public static volatile boolean alwaysShowHud = false;

	private static final Map<Integer, Long> VILLAGER_SWING_MS = new ConcurrentHashMap<>();
	private static final long SWING_DURATION_MS = 320L;

	public static float getVillagerSwingProgress(int entityId) {
		Long start = VILLAGER_SWING_MS.get(entityId);
		if (start == null) return 0.0f;
		long elapsed = System.currentTimeMillis() - start;
		if (elapsed >= SWING_DURATION_MS) {
			VILLAGER_SWING_MS.remove(entityId);
			return 0.0f;
		}
		return elapsed / (float) SWING_DURATION_MS;
	}

	@Override
	public void onInitializeClient() {
		ClientPlayNetworking.registerGlobalReceiver(HonorNetworking.HonorSyncPayload.TYPE, (payload, ctx) -> {
			ctx.client().execute(() -> {
				score = payload.score();
				lastDelta = payload.delta();
				bountyRemaining = payload.bountyRemaining();
				emeraldCount = payload.emeraldCount();
				pityCounter = payload.pityCounter();
				truceActive = payload.truceActive();
				personalBest = payload.personalBest();
				personalWorst = payload.personalWorst();
				dynamicSubtitle = payload.dynamicSubtitle() == null ? "" : payload.dynamicSubtitle();
				String logStr = payload.recentLog();
				recentLog = (logStr == null || logStr.isEmpty()) ? new String[0] : logStr.split("\\|");

				long now = System.currentTimeMillis();
				if (payload.delta() != 0) {
					showHudUntilMs = now + 4500L;
					var player = ctx.client().player;
					if (player != null) {
						if (payload.tierChanged()) {
							tierBannerUntilMs = now + 3500L;
							if (payload.delta() > 0) {
								player.playSound(SoundEvents.BELL_BLOCK, 0.45f, 1.25f);
							} else {
								player.playSound(SoundEvents.BELL_BLOCK, 0.55f, 0.55f);
								player.playSound(SoundEvents.NOTE_BLOCK_BASS.value(), 0.50f, 0.60f);
							}
						} else if (payload.delta() > 0) {
							player.playSound(SoundEvents.EXPERIENCE_ORB_PICKUP, 0.35f, 1.35f);
						} else {
							player.playSound(SoundEvents.NOTE_BLOCK_BASS.value(), 0.45f, 0.68f);
						}
					}
				}
				if (payload.witnessAlert()) {
					witnessAlertUntilMs = now + 3200L;
				}
			});
		});

		ClientPlayNetworking.registerGlobalReceiver(HonorNetworking.VillagerSwingPayload.TYPE, (payload, ctx) -> {
			VILLAGER_SWING_MS.put(payload.entityId(), System.currentTimeMillis());
		});

		ClientPlayNetworking.registerGlobalReceiver(HonorNetworking.OpenScreenPayload.TYPE, (payload, ctx) -> {
			ctx.client().execute(() -> {
				String lb = payload.leaderboard();
				leaderboard = (lb == null || lb.isEmpty()) ? new String[0] : lb.split("\\|");
				ctx.client().setScreen(new HonorScreen());
			});
		});

		HudElementRegistry.addLast(Identifier.fromNamespaceAndPath(HonorMod.MOD_ID, "honor_bar"), HonorHudOverlay::render);
	}
}
