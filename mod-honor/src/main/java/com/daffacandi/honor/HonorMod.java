package com.daffacandi.honor;

import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.entity.event.v1.EntitySleepEvents;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.entity.event.v1.ServerPlayerEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.event.player.AttackEntityCallback;
import net.fabricmc.fabric.api.event.player.PlayerBlockBreakEvents;
import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.fabricmc.fabric.api.event.player.UseEntityCallback;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.tags.TagKey;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.animal.golem.IronGolem;
import net.minecraft.world.entity.monster.Monster;
import net.minecraft.world.entity.npc.villager.Villager;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.BedBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CropBlock;
import net.minecraft.world.level.block.DoorBlock;

public class HonorMod implements ModInitializer {
	public static final String MOD_ID = "honor";
	public static final TagKey<Block> PROTECTED_VILLAGE_BLOCKS =
			TagKey.create(Registries.BLOCK, Identifier.fromNamespaceAndPath(MOD_ID, "protected_village_blocks"));

	@Override
	public void onInitialize() {
		ReputationConfig.get();
		ModSounds.init();

		PayloadTypeRegistry.playS2C().register(HonorNetworking.HonorSyncPayload.TYPE, HonorNetworking.HonorSyncPayload.CODEC);
		PayloadTypeRegistry.playS2C().register(HonorNetworking.OpenScreenPayload.TYPE, HonorNetworking.OpenScreenPayload.CODEC);
		PayloadTypeRegistry.playS2C().register(HonorNetworking.VillagerSwingPayload.TYPE, HonorNetworking.VillagerSwingPayload.CODEC);
		PayloadTypeRegistry.playS2C().register(HonorNetworking.VillagerAggroPayload.TYPE, HonorNetworking.VillagerAggroPayload.CODEC);
		PayloadTypeRegistry.playS2C().register(HonorNetworking.VillageEventBannerPayload.TYPE, HonorNetworking.VillageEventBannerPayload.CODEC);
		PayloadTypeRegistry.playS2C().register(HonorNetworking.HonorToastPayload.TYPE, HonorNetworking.HonorToastPayload.CODEC);
		PayloadTypeRegistry.playC2S().register(HonorNetworking.PayBountyPayload.TYPE, HonorNetworking.PayBountyPayload.CODEC);

		ServerPlayNetworking.registerGlobalReceiver(HonorNetworking.PayBountyPayload.TYPE, (payload, ctx) -> {
			ctx.server().execute(() -> ReputationManager.payBounty(ctx.player(), payload.emeralds()));
		});

		ServerPlayConnectionEvents.JOIN.register((handler, sender, server) ->
				ReputationManager.sync(handler.player, 0));

		ServerPlayConnectionEvents.DISCONNECT.register((handler, server) ->
				VillageRandomEventManager.onPlayerDisconnect(handler.player.getUUID()));

		// Honor persists across death/respawn (never resets); stop any active event backsound on respawn
		ServerPlayerEvents.AFTER_RESPAWN.register((oldPlayer, newPlayer, alive) -> {
			ReputationManager.sync(newPlayer, 0);
			ServerPlayNetworking.send(newPlayer, new HonorNetworking.VillageEventBannerPayload((byte) 0, (byte) 0, false, ""));
		});

		// Sleep Interruption event (~25% chance when sleeping inside a village off cooldown)
		EntitySleepEvents.START_SLEEPING.register((entity, sleepingPos) -> {
			if (entity instanceof ServerPlayer sp) {
				VillageRandomEventManager.tryStartSleepInterruption(sp, sleepingPos);
			}
		});

		ServerLifecycleEvents.SERVER_STOPPING.register(server -> {
			ReputationManager.saveAll();
			VillageRandomEventManager.cleanupAll();
		});

		ServerTickEvents.END_SERVER_TICK.register(server -> {
			for (ServerPlayer player : server.getPlayerList().getPlayers()) {
				ReputationManager.tickPlayerBehavior(player);
			}
			VillageRandomEventManager.onServerTick(server);
		});

		// Block trading when OUTLAW (unless personal or village truce/grace is active)
		UseEntityCallback.EVENT.register((player, world, hand, entity, hitResult) -> {
			if (world.isClientSide() || !(player instanceof ServerPlayer sp) || !(entity instanceof Villager)) {
				return InteractionResult.PASS;
			}
			PlayerReputationState st = ReputationManager.get(sp.getUUID());
			String vKey = VillageRandomEventManager.villageKey(sp.blockPosition());
			boolean truce = world.getGameTime() < st.truceUntilTick
					|| VillageRandomEventManager.isTruceOrGraceActive(vKey, world.getGameTime());
			if (ReputationTier.fromScore(st.honorScore) == ReputationTier.OUTLAW && !truce) {
				long nowMs = System.currentTimeMillis();
				if (nowMs - st.lastTradeRejectMsgMs >= 1800L) {
					st.lastTradeRejectMsgMs = nowMs;
					if (world instanceof ServerLevel sl) {
						sl.playSound(null, entity.blockPosition(), SoundEvents.VILLAGER_NO, SoundSource.NEUTRAL, 0.8f, 0.9f);
					}
					sp.displayClientMessage(Component.literal("Warga desa menolak berdagang denganmu!"), true);
				}
				return InteractionResult.FAIL;
			}
			return InteractionResult.PASS;
		});

		// Hitting villagers (sweep grace vs repeated) & Iron Golem grace period when hostile mobs are nearby
		AttackEntityCallback.EVENT.register((player, world, hand, entity, hitResult) -> {
			if (world.isClientSide() || !(player instanceof ServerPlayer sp)) {
				return InteractionResult.PASS;
			}
			PlayerReputationState st = ReputationManager.get(sp.getUUID());
			ReputationConfig cfg = ReputationConfig.get();
			long now = System.currentTimeMillis();

			if (entity instanceof IronGolem golem && world instanceof ServerLevel sl) {
				ReputationTier tier = ReputationTier.fromScore(st.honorScore);
				String vKey = VillageRandomEventManager.villageKey(sp.blockPosition());
				boolean protectedTier = tier == ReputationTier.NEUTRAL
						|| tier == ReputationTier.RESPECTED
						|| tier == ReputationTier.HERO
						|| VillageRandomEventManager.isTruceOrGraceActive(vKey, world.getGameTime());
				boolean monsterNearby = !sl.getEntitiesOfClass(Monster.class, entity.getBoundingBox().inflate(8.0), m -> m.isAlive()).isEmpty();
				if (protectedTier) {
					golem.setTarget(null);
					golem.setLastHurtByMob(null);
					golem.setPersistentAngerTarget(null);
					golem.stopBeingAngry();
					// Small cooldown-gated penalty; skip if accidental sweep hit while fighting monsters nearby
					if (!monsterNearby && now - st.lastGolemHitMs > 2000L) {
						st.lastGolemHitMs = now;
						ReputationManager.addHonor(sp, -2, true, false, "Menyerang Iron Golem tidak sengaja");
					} else {
						st.lastGolemHitMs = now;
					}
					return InteractionResult.PASS;
				}
				if (monsterNearby && now - st.lastGolemHitMs > 2000L) {
					st.lastGolemHitMs = now;
					return InteractionResult.PASS;
				}
				st.lastGolemHitMs = now;
				return InteractionResult.PASS;
			}

			if (!(entity instanceof Villager) || sp.isCreative() || sp.isSpectator()) {
				return InteractionResult.PASS;
			}
			if (now - st.lastVillagerHitMs < cfg.sweepAttackGraceSeconds * 1000L) {
				st.recentHitCount++;
				if (st.recentHitCount >= 2) {
					ReputationManager.addHonor(sp, ReputationManager.randBetween(cfg.hitRepeatedMin, cfg.hitRepeatedMax), true, true, "Menyerang villager berulang");
					st.recentHitCount = 0;
				}
			} else {
				st.recentHitCount = 1;
				ReputationManager.addHonor(sp, ReputationManager.randBetween(cfg.hitOnceMin, cfg.hitOnceMax), true, true, "Memukul villager");
			}
			st.lastVillagerHitMs = now;
			return InteractionResult.PASS;
		});

		// Kill events: track village random event kills + honor updates
		ServerLivingEntityEvents.AFTER_DEATH.register((entity, source) -> {
			if (!(entity.level() instanceof ServerLevel sl)) return;
			VillageRandomEventManager.onEntityDeath(sl, entity, source);
			if (!(source.getEntity() instanceof ServerPlayer sp)) return;
			ReputationConfig cfg = ReputationConfig.get();

			if (entity instanceof Villager) {
				ReputationManager.addHonor(sp, ReputationManager.randBetween(cfg.killVillagerMin, cfg.killVillagerMax), true, true, "Membunuh villager");
			} else if (entity instanceof IronGolem) {
				ReputationManager.addHonor(sp, cfg.killIronGolemPoints, true, true, "Membunuh Iron Golem");
			} else if (entity instanceof Monster && ReputationManager.hasVillagerWitness(sl, entity.blockPosition())) {
				PlayerReputationState st = ReputationManager.get(sp.getUUID());
				int pts = ReputationManager.applyHostileKillDiminishing(st, ReputationManager.randBetween(cfg.killHostileMin, cfg.killHostileMax));
				ReputationManager.addHonor(sp, pts, false, false, "Membasmi monster di desa");
				ReputationManager.tryDropDefenseGift(sl, sp, entity.blockPosition());
			}
		});

		// Replant crop in village farmland (+1 Honor, cooldown + daily cap + anti-same-pos)
		UseBlockCallback.EVENT.register((player, world, hand, hitResult) -> {
			if (world.isClientSide() || !(player instanceof ServerPlayer sp) || !(world instanceof ServerLevel sl)) {
				return InteractionResult.PASS;
			}
			if (hitResult.getDirection() != Direction.UP) return InteractionResult.PASS;
			ItemStack held = sp.getItemInHand(hand);
			if (!isCropSeed(held)) return InteractionResult.PASS;
			BlockPos farmlandPos = hitResult.getBlockPos();
			if (!sl.getBlockState(farmlandPos).is(Blocks.FARMLAND)) return InteractionResult.PASS;
			BlockPos cropPos = farmlandPos.above();
			if (!sl.getBlockState(cropPos).isAir()) return InteractionResult.PASS;
			if (!ReputationManager.hasVillagerWitness(sl, farmlandPos)) return InteractionResult.PASS;

			long posLong = cropPos.asLong();
			long nowMs = System.currentTimeMillis();
			long day = sl.getDayTime() / 24000L;
			PlayerReputationState st = ReputationManager.get(sp.getUUID());
			if (st.lastReplantDay != day) {
				st.lastReplantDay = day;
				st.replantCountToday = 0;
			}
			ReputationConfig cfg = ReputationConfig.get();
			long cdMs = cfg.replantCooldownSeconds * 1000L;
			if (nowMs - st.lastReplantMs < cdMs || st.replantCountToday >= cfg.replantDailyCap || st.lastReplantPosLong == posLong) {
				return InteractionResult.PASS;
			}
			sl.getServer().execute(() -> {
				if (!sl.getBlockState(cropPos).isAir()) {
					PlayerReputationState cur = ReputationManager.get(sp.getUUID());
					long t = System.currentTimeMillis();
					if (t - cur.lastReplantMs < cdMs || cur.replantCountToday >= cfg.replantDailyCap || cur.lastReplantPosLong == posLong) {
						return;
					}
					cur.lastReplantMs = t;
					cur.replantCountToday++;
					cur.lastReplantPosLong = posLong;
					ReputationManager.addHonor(sp, cfg.replantCropPoints, false, false, "Menanam ulang kebun desa");
				}
			});
			return InteractionResult.PASS;
		});

		// Block break checks (beds exempt; house blocks/crops require awake villager witness with line-of-sight; loot_chest has no penalty)
		PlayerBlockBreakEvents.AFTER.register((world, player, pos, state, blockEntity) -> {
			if (world.isClientSide() || !(player instanceof ServerPlayer sp) || !(world instanceof ServerLevel sl)) return;
			if (state.getBlock() instanceof BedBlock) return;
			PlayerReputationState st = ReputationManager.get(sp.getUUID());
			long now = System.currentTimeMillis();
			if (now - st.lastBlockBreakMs < 2500L) return;
			if (!ReputationManager.hasVillagerWitness(sl, pos, sp)) return;
			ReputationConfig cfg = ReputationConfig.get();
			if (state.is(PROTECTED_VILLAGE_BLOCKS) || state.getBlock() instanceof DoorBlock || state.is(Blocks.GLASS) || state.is(Blocks.GLASS_PANE)) {
				st.lastBlockBreakMs = now;
				ReputationManager.addHonor(sp, ReputationManager.randBetween(cfg.breakHouseBlockMin, cfg.breakHouseBlockMax), true, true, "Merusak rumah desa");
			} else if (state.getBlock() instanceof CropBlock) {
				st.lastBlockBreakMs = now;
				ReputationManager.addHonor(sp, ReputationManager.randBetween(cfg.lootOrUnreplantedMin, cfg.lootOrUnreplantedMax), true, true, "Mengambil tanaman warga");
			}
		});

		// Single unified command: /honor -> opens Honor UI (profile, bounty, theme & layout settings)
		CommandRegistrationCallback.EVENT.register((dispatcher, registryAccess, environment) -> {
			dispatcher.register(Commands.literal("honor")
					.executes(ctx -> {
						ServerPlayer sp = ctx.getSource().getPlayerOrException();
						ReputationManager.sync(sp, 0);
						ServerPlayNetworking.send(sp, new HonorNetworking.OpenScreenPayload(""));
						return 1;
					}));
		});
	}

	private static boolean isCropSeed(ItemStack stack) {
		return stack.is(Items.WHEAT_SEEDS)
				|| stack.is(Items.CARROT)
				|| stack.is(Items.POTATO)
				|| stack.is(Items.BEETROOT_SEEDS)
				|| stack.is(Items.TORCHFLOWER_SEEDS)
				|| stack.is(Items.PITCHER_POD);
	}
}
