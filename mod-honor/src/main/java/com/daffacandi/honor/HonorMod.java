package com.daffacandi.honor;

import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.entity.event.v1.ServerPlayerEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.event.player.AttackEntityCallback;
import net.fabricmc.fabric.api.event.player.PlayerBlockBreakEvents;
import net.fabricmc.fabric.api.event.player.UseEntityCallback;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.commands.Commands;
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
import net.minecraft.world.level.block.BedBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CropBlock;
import net.minecraft.world.level.block.DoorBlock;

import java.util.List;
import java.util.Map;
import java.util.UUID;

public class HonorMod implements ModInitializer {
	public static final String MOD_ID = "honor";
	public static final TagKey<Block> PROTECTED_VILLAGE_BLOCKS =
			TagKey.create(Registries.BLOCK, Identifier.fromNamespaceAndPath(MOD_ID, "protected_village_blocks"));

	@Override
	public void onInitialize() {
		ReputationConfig.get();

		PayloadTypeRegistry.playS2C().register(HonorNetworking.HonorSyncPayload.TYPE, HonorNetworking.HonorSyncPayload.CODEC);
		PayloadTypeRegistry.playS2C().register(HonorNetworking.OpenScreenPayload.TYPE, HonorNetworking.OpenScreenPayload.CODEC);
		PayloadTypeRegistry.playS2C().register(HonorNetworking.VillagerSwingPayload.TYPE, HonorNetworking.VillagerSwingPayload.CODEC);
		PayloadTypeRegistry.playC2S().register(HonorNetworking.PayBountyPayload.TYPE, HonorNetworking.PayBountyPayload.CODEC);

		ServerPlayNetworking.registerGlobalReceiver(HonorNetworking.PayBountyPayload.TYPE, (payload, ctx) -> {
			ctx.server().execute(() -> ReputationManager.payBounty(ctx.player(), payload.emeralds()));
		});

		ServerPlayConnectionEvents.JOIN.register((handler, sender, server) ->
				ReputationManager.sync(handler.player, 0));

		// Honor persists across death/respawn (never resets)
		ServerPlayerEvents.AFTER_RESPAWN.register((oldPlayer, newPlayer, alive) ->
				ReputationManager.sync(newPlayer, 0));

		ServerLifecycleEvents.SERVER_STOPPING.register(server -> ReputationManager.saveAll());

		ServerTickEvents.END_SERVER_TICK.register(server -> {
			for (ServerPlayer player : server.getPlayerList().getPlayers()) {
				ReputationManager.tickPlayerBehavior(player);
			}
		});

		// Block trading when OUTLAW; grant fair_trade points with cooldown otherwise
		UseEntityCallback.EVENT.register((player, world, hand, entity, hitResult) -> {
			if (world.isClientSide() || !(player instanceof ServerPlayer sp) || !(entity instanceof Villager)) {
				return InteractionResult.PASS;
			}
			PlayerReputationState st = ReputationManager.get(sp.getUUID());
			if (ReputationTier.fromScore(st.honorScore) == ReputationTier.OUTLAW && world.getGameTime() >= st.truceUntilTick) {
				if (world instanceof ServerLevel sl) {
					sl.playSound(null, entity.blockPosition(), SoundEvents.VILLAGER_NO, SoundSource.NEUTRAL, 0.8f, 0.9f);
				}
				sp.displayClientMessage(Component.literal("Villager menolak berdagang denganmu"), true);
				return InteractionResult.FAIL;
			}
			ReputationConfig cfg = ReputationConfig.get();
			long now = System.currentTimeMillis();
			if (now - st.lastTradePointMs >= cfg.tradeCooldownSeconds * 1000L) {
				st.lastTradePointMs = now;
				ReputationManager.addHonor(sp, ReputationManager.randBetween(cfg.fairTradeMin, cfg.fairTradeMax), false, false, "Berdagang adil");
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

			if (entity instanceof IronGolem && world instanceof ServerLevel sl) {
				boolean monsterNearby = !sl.getEntitiesOfClass(Monster.class, entity.getBoundingBox().inflate(8.0), m -> m.isAlive()).isEmpty();
				if (monsterNearby && now - st.lastGolemHitMs > 2000L) {
					st.lastGolemHitMs = now; // Ignore first accidental sweep hit during defense
					return InteractionResult.PASS;
				}
				st.lastGolemHitMs = now;
				return InteractionResult.PASS;
			}

			if (!(entity instanceof Villager)) {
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

		// Kill events: hostile near village (+ with diminishing returns), iron golem (-20), villager (-25..-35)
		ServerLivingEntityEvents.AFTER_DEATH.register((entity, source) -> {
			if (!(entity.level() instanceof ServerLevel sl)) return;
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
			}
		});

		// Block break checks (beds exempt; house blocks/crops require awake villager witness with line-of-sight)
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

		// Single unified command: /honor -> opens full RDR2 UI (info, bounty, leaderboard, HUD toggle)
		CommandRegistrationCallback.EVENT.register((dispatcher, registryAccess, environment) -> {
			dispatcher.register(Commands.literal("honor")
					.executes(ctx -> {
						ServerPlayer sp = ctx.getSource().getPlayerOrException();
						ReputationManager.sync(sp, 0);
						var server = ctx.getSource().getServer();
						List<Map.Entry<UUID, Integer>> top = ReputationManager.getTopScores(8);
						StringBuilder sb = new StringBuilder();
						for (var entry : top) {
							if (!sb.isEmpty()) sb.append('|');
							var online = server.getPlayerList().getPlayer(entry.getKey());
							String name = online != null ? online.getName().getString() : entry.getKey().toString().substring(0, 8);
							sb.append(name).append(':').append(entry.getValue());
						}
						ServerPlayNetworking.send(sp, new HonorNetworking.OpenScreenPayload(sb.toString()));
						return 1;
					}));
		});
	}
}
