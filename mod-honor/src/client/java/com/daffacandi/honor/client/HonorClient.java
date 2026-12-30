package com.daffacandi.honor.client;

import com.daffacandi.honor.HonorMod;
import com.daffacandi.honor.HonorNetworking;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.entity.npc.villager.Villager;
import net.minecraft.world.level.Level;

import java.util.Map;
import java.util.Set;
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
	public static volatile long showHudUntilMs = 0L;
	public static volatile long witnessAlertUntilMs = 0L;
	public static volatile boolean alwaysShowHud = false;
	private static ResourceKey<Level> lastDimension = null;
	private static final Map<String, Boolean> SOUND_ASSET_CACHE = new ConcurrentHashMap<>();

	public static boolean hasSoundAsset(String fileName) {
		Boolean cached = SOUND_ASSET_CACHE.get(fileName);
		if (cached != null) return cached;
		boolean exists = false;
		try {
			var mc = net.minecraft.client.Minecraft.getInstance();
			if (mc.getResourceManager() != null) {
				exists = mc.getResourceManager().getResource(
						Identifier.fromNamespaceAndPath(HonorMod.MOD_ID, "sounds/" + fileName)).isPresent();
			}
		} catch (Exception ignored) {
		}
		SOUND_ASSET_CACHE.put(fileName, exists);
		return exists;
	}

	private static final Map<Integer, Long> VILLAGER_SWING_MS = new ConcurrentHashMap<>();
	private static final Set<Integer> ATTACKING_VILLAGERS = ConcurrentHashMap.newKeySet();
	private static final Map<Integer, Float> EYE_ALPHA = new ConcurrentHashMap<>();
	private static final Map<Integer, Long> EYE_LAST_MS = new ConcurrentHashMap<>();
	private static final long SWING_DURATION_MS = 320L;
	private static final float EYE_FADE_IN_MS = 250.0f;
	private static final float EYE_FADE_OUT_MS = 650.0f;

	public static float getVillagerEyeAlpha(int entityId) {
		boolean active = ATTACKING_VILLAGERS.contains(entityId);
		Float curObj = EYE_ALPHA.get(entityId);
		if (!active && curObj == null) {
			return 0.0f;
		}
		long now = System.currentTimeMillis();
		long last = EYE_LAST_MS.getOrDefault(entityId, now);
		float dt = Math.max(0.0f, Math.min(100.0f, now - last));
		EYE_LAST_MS.put(entityId, now);

		float cur = curObj == null ? 0.0f : curObj;
		if (active) {
			cur = Math.min(1.0f, cur + dt / EYE_FADE_IN_MS);
		} else {
			cur = Math.max(0.0f, cur - dt / EYE_FADE_OUT_MS);
		}
		if (!active && cur <= 0.005f) {
			EYE_ALPHA.remove(entityId);
			EYE_LAST_MS.remove(entityId);
			return 0.0f;
		}
		EYE_ALPHA.put(entityId, cur);
		return cur;
	}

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
		HonorUiConfig.get();
		HonorClientCommands.register();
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
							HonorHudOverlay.triggerTierBanner();
							if (payload.delta() > 0) {
								HonorNotifAudio.playTierUp();
							} else {
								HonorNotifAudio.playTierDown();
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

		ClientPlayNetworking.registerGlobalReceiver(HonorNetworking.VillagerAggroPayload.TYPE, (payload, ctx) -> {
			if (payload.attacking()) {
				ATTACKING_VILLAGERS.add(payload.entityId());
			} else {
				ATTACKING_VILLAGERS.remove(payload.entityId());
			}
		});

		ClientPlayNetworking.registerGlobalReceiver(HonorNetworking.OpenScreenPayload.TYPE, (payload, ctx) -> {
			ctx.client().execute(() -> ctx.client().setScreen(new HonorScreen()));
		});

		ClientPlayNetworking.registerGlobalReceiver(HonorNetworking.VillageEventBannerPayload.TYPE, (payload, ctx) -> {
			ctx.client().execute(() -> {
				if (payload.eventType() == 0) {
					// Event timed out / ended silently -> stop backsound cleanly
					EventBacksoundHandler.fadeOutAndStop();
					return;
				}
				EventBannerHudRenderer.show(
						payload.eventType(), payload.honorTier(), payload.isVictory(), payload.text()
				);
				if (payload.isVictory()) {
					EventBacksoundHandler.fadeOutAndStop();
				} else {
					EventBacksoundHandler.start();
				}
			});
		});

		ClientPlayNetworking.registerGlobalReceiver(HonorNetworking.HonorToastPayload.TYPE, (payload, ctx) -> {
			ctx.client().execute(() -> {
				if (payload.kind() == 1) {
					EventBannerHudRenderer.showOutlawEntry(payload.title(), payload.subtitle());
				} else {
					HonorHudOverlay.showToast(payload.honorTier(), payload.title(), payload.subtitle());
				}
			});
		});

		ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> {
			EventBannerHudRenderer.reset();
			HonorHudOverlay.reset();
			HonorNotificationQueue.clear();
			HonorSoftTextures.reset();
			EventBacksoundHandler.stopImmediate();
			ATTACKING_VILLAGERS.clear();
			EYE_ALPHA.clear();
			EYE_LAST_MS.clear();
			SOUND_ASSET_CACHE.clear();
			lastDimension = null;
		});

		ClientTickEvents.END_CLIENT_TICK.register(client -> {
			if (client.player == null) {
				lastDimension = null;
				return;
			}
			ResourceKey<Level> dim = client.player.level().dimension();
			if (lastDimension != null && !lastDimension.equals(dim)) {
				EventBannerHudRenderer.reset();
				HonorNotificationQueue.clear();
				HonorSoftTextures.reset();
				EventBacksoundHandler.fadeOutAndStop();
				ATTACKING_VILLAGERS.clear();
				EYE_ALPHA.clear();
				EYE_LAST_MS.clear();
			}
			lastDimension = dim;
			if (!client.player.isAlive()) {
				EventBacksoundHandler.fadeOutAndStop();
			}
			// Lightweight in-world villager atmosphere particles (every 30 ticks, respects particlesOn)
			if (client.player.tickCount % 30 == 0 && HonorUiConfig.get().particlesOn() && client.level != null) {
				int sc = score;
				boolean good = sc >= 15;
				boolean bad = sc <= -50;
				if (good || bad) {
					var list = client.level.getEntitiesOfClass(Villager.class,
							client.player.getBoundingBox().inflate(10.0), v -> v.isAlive());
					if (!list.isEmpty()) {
						Villager v = list.get(client.player.tickCount % list.size());
						double ox = (client.level.random.nextDouble() - 0.5) * 0.4;
						double oz = (client.level.random.nextDouble() - 0.5) * 0.4;
						client.level.addParticle(good ? ParticleTypes.HAPPY_VILLAGER : ParticleTypes.SMOKE,
								v.getX() + ox, v.getY() + 1.85, v.getZ() + oz, 0.0, 0.03, 0.0);
					}
				}
			}
		});

		HudElementRegistry.addLast(Identifier.fromNamespaceAndPath(HonorMod.MOD_ID, "honor_bar"), HonorHudOverlay::render);
		HudElementRegistry.addLast(Identifier.fromNamespaceAndPath(HonorMod.MOD_ID, "event_banner"), EventBannerHudRenderer::render);
	}
}
