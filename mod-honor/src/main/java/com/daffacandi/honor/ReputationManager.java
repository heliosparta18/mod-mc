package com.daffacandi.honor;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import net.fabricmc.fabric.api.networking.v1.PlayerLookup;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.animal.feline.Cat;
import net.minecraft.world.entity.animal.golem.IronGolem;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.monster.Monster;
import net.minecraft.world.entity.npc.villager.Villager;
import net.minecraft.world.entity.npc.villager.VillagerProfession;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

public final class ReputationManager {
	private static final int MAX_ACTIVE_ATTACKERS = 2;
	private static final double DETECTION_RADIUS = 16.0;
	private static final double VILLAGE_EDGE_LEASH = 10.0; // 8-12 blocks past village POI edge
	private static final long OUTLAW_ATTACK_COOLDOWN_MS = 900L; // ~18 ticks (16-20 tick range)
	private static final long DISTRUSTED_ATTACK_COOLDOWN_MS = 1350L; // ~27 ticks (24-30 tick range)
	private static final long VILLAGER_DEAGGRO_COOLDOWN_MS = 4000L; // 4s cooldown (3-5s range)
	private static final long VILLAGE_CACHE_TTL_MS = 8000L;

	public record VillageBounds(double minX, double maxX, double minZ, double maxZ,
								double centerX, double centerZ, long updatedAtMs) {
		public boolean isOutsideLeash(double x, double z, double leash) {
			return x < minX - leash || x > maxX + leash || z < minZ - leash || z > maxZ + leash;
		}
	}

	public static VillageBounds getVillageBoundsPublic(ServerLevel level, BlockPos center,
													   List<Villager> villagers, long nowMs) {
		return getVillageBounds(level, center, villagers, nowMs);
	}

	public static BlockPos findNearestBellPublic(ServerLevel level, BlockPos center, int radius) {
		return findNearestBell(level, center, radius);
	}

	public static void clearAttackersForPlayer(ServerLevel level, UUID playerId) {
		clearAttackers(level, playerId);
	}

	private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
	private static final Path STORE_DIR = FabricLoader.getInstance().getConfigDir().resolve("honor_players");
	private static final Map<UUID, PlayerReputationState> STATES = new ConcurrentHashMap<>();
	private static final Map<UUID, Set<UUID>> ACTIVE_ATTACKERS = new ConcurrentHashMap<>();
	private static final Map<UUID, Integer> ATTACKER_ENTITY_IDS = new ConcurrentHashMap<>();
	private static final Map<String, VillageBounds> VILLAGE_EDGE_CACHE = new ConcurrentHashMap<>();
	private static final Map<UUID, Long> VILLAGER_DEAGGRO_UNTIL_MS = new ConcurrentHashMap<>();
	private static final Map<UUID, Long> VILLAGER_ATTACK_CD_MS = new ConcurrentHashMap<>();
	private static final Map<UUID, Long> GOLEM_ATTACK_CD_MS = new ConcurrentHashMap<>();
	private static final Map<String, Long> KILL_GIFT_COOLDOWN_TICK = new ConcurrentHashMap<>();
	private static final long KILL_GIFT_COOLDOWN_TICKS = 6000L; // 5 in-game minutes
	private static final long NEGATIVE_DECAY_TICKS = 72_000L; // 3 in-game days
	private static final Random RNG = new Random();

	private ReputationManager() {}

	public static PlayerReputationState get(UUID uuid) {
		return STATES.computeIfAbsent(uuid, ReputationManager::load);
	}

	private static PlayerReputationState load(UUID uuid) {
		Path file = STORE_DIR.resolve(uuid + ".json");
		try {
			if (Files.isRegularFile(file)) {
				PlayerReputationState st = GSON.fromJson(Files.readString(file), PlayerReputationState.class);
				if (st != null) {
					st.clamp();
					return st;
				}
			}
		} catch (Exception ignored) {
		}
		return new PlayerReputationState();
	}

	public static void save(UUID uuid) {
		PlayerReputationState st = STATES.get(uuid);
		if (st == null) return;
		st.clamp();
		try {
			Files.createDirectories(STORE_DIR);
			Path file = STORE_DIR.resolve(uuid + ".json");
			Path tmp = STORE_DIR.resolve(uuid + ".json.tmp");
			Files.writeString(tmp, GSON.toJson(st));
			try {
				Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
			} catch (IOException ex) {
				Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING);
			}
		} catch (IOException ignored) {
		}
	}

	public static void saveAll() {
		for (UUID uuid : STATES.keySet()) {
			save(uuid);
		}
	}

	public static int randBetween(int min, int max) {
		if (max <= min) return min;
		return min + RNG.nextInt(max - min + 1);
	}

	public static void addHonor(ServerPlayer player, int rawDelta, boolean isNegative, boolean isOffense) {
		addHonor(player, rawDelta, isNegative, isOffense, isNegative ? "Pelanggaran desa" : "Aksi positif");
	}

	public static void addHonor(ServerPlayer player, int rawDelta, boolean isNegative, boolean isOffense, String reason) {
		ReputationConfig cfg = ReputationConfig.get();
		PlayerReputationState st = get(player.getUUID());
		ReputationTier beforeTier = ReputationTier.fromScore(st.honorScore);

		int delta = rawDelta;
		if (isNegative && beforeTier == ReputationTier.HERO) {
			delta = Math.round(rawDelta * cfg.heroNegativePenaltyMultiplier);
		}
		if (!isNegative && beforeTier == ReputationTier.OUTLAW && rawDelta >= 5 && !"Bayar tebusan".equals(reason)) {
			delta += cfg.outlawPositiveBonus;
		}

		int oldScore = st.honorScore;
		st.honorScore = Math.max(cfg.minScore, Math.min(cfg.maxScore, st.honorScore + delta));
		int actualDelta = st.honorScore - oldScore;
		long nowMs = System.currentTimeMillis();
		st.lastActionTime = nowMs;
		if (isOffense) {
			st.lastOffenseTime = nowMs;
			st.witnessAlertUntilMs = nowMs + 3500L;
			if (player.level() instanceof ServerLevel sl) {
				st.lastNegativeActionOrVisitTick = sl.getGameTime();
			}
		} else if (actualDelta > 0 && player.level() instanceof ServerLevel sl) {
			st.lastPositiveVillageInteractionDay = sl.getDayTime() / 24000L;
		}

		if (actualDelta != 0 && reason != null && !reason.isEmpty()) {
			st.pushLog(actualDelta, reason);
			String low = reason.toLowerCase();
			if (low.contains("zombie") || low.contains("menyembuhkan")) st.cureCount++;
			else if (low.contains("monster") || low.contains("raid")) st.defenseCount++;
			else if (low.contains("tanaman") || low.contains("chest") || low.contains("rumah")) st.lootCount++;
			else if (low.contains("villager") || low.contains("golem")) st.attackCount++;
		}
		if (st.honorScore > st.highestScore) st.highestScore = st.honorScore;
		if (st.honorScore < st.lowestScore) st.lowestScore = st.honorScore;

		ReputationTier afterTier = ReputationTier.fromScore(st.honorScore);
		boolean tierChanged = afterTier != beforeTier;

		// One-time Hero milestones
		if (st.honorScore >= 60 && !st.milestoneHero60Claimed) {
			st.milestoneHero60Claimed = true;
			giveMilestoneReward(player, new ItemStack(Items.GOLDEN_CARROT, 4), new ItemStack(Items.EMERALD, 3),
					"Milestone Hero (+60)! Warga memberimu hadiah penghormatan.");
		}
		if (st.honorScore >= 100 && !st.milestoneHero100Claimed) {
			st.milestoneHero100Claimed = true;
			giveMilestoneReward(player, new ItemStack(Items.DIAMOND, 2), new ItemStack(Items.EMERALD, 6),
					"Milestone Legenda (+100)! Seluruh desa menghormatimu.");
		}

		save(player.getUUID());
		sync(player, actualDelta, tierChanged, isOffense);
	}

	private static void giveMilestoneReward(ServerPlayer player, ItemStack a, ItemStack b, String msg) {
		if (!player.getInventory().add(a)) player.drop(a, false);
		if (!player.getInventory().add(b)) player.drop(b, false);
		player.sendSystemMessage(Component.literal(msg));
		ServerPlayNetworking.send(player, new HonorNetworking.HonorToastPayload(
				(byte) 2, (byte) ReputationTier.HERO.ordinal(), "Hadiah Milestone",
				a.getHoverName().getString() + " x" + a.getCount() + ", " + b.getHoverName().getString() + " x" + b.getCount()
		));
		if (player.level() instanceof ServerLevel sl) {
			sl.playSound(null, player.blockPosition(), SoundEvents.UI_TOAST_CHALLENGE_COMPLETE, SoundSource.PLAYERS, 0.6f, 1.1f);
		}
	}

	public static void sync(ServerPlayer player, int delta) {
		sync(player, delta, false, false);
	}

	public static void sync(ServerPlayer player, int delta, boolean tierChanged, boolean witnessAlert) {
		ReputationConfig cfg = ReputationConfig.get();
		PlayerReputationState st = get(player.getUUID());
		st.lastName = player.getName().getString();
		resetDailyBountyIfNeeded(player, st);
		int remaining = Math.max(0, cfg.bountyDailyEmeraldCap - st.dailyBountyPaidToday);
		int emeralds = countEmeralds(player);
		boolean showWitness = witnessAlert || System.currentTimeMillis() < st.witnessAlertUntilMs;
		boolean truceActive = player.level().getGameTime() < st.truceUntilTick;
		ReputationTier tier = ReputationTier.fromScore(st.honorScore);
		ServerPlayNetworking.send(player, new HonorNetworking.HonorSyncPayload(
				st.honorScore, delta, remaining, emeralds, st.heroPityCounter,
				showWitness, tierChanged, truceActive,
				st.highestScore, st.lowestScore, st.dynamicSubtitle(tier), st.joinedLog()
		));
	}

	private static int countEmeralds(ServerPlayer player) {
		int total = 0;
		var inv = player.getInventory();
		for (int i = 0; i < inv.getContainerSize(); i++) {
			ItemStack stack = inv.getItem(i);
			if (stack.is(Items.EMERALD)) total += stack.getCount();
		}
		return total;
	}

	public static void setScore(ServerPlayer target, int score) {
		ReputationConfig cfg = ReputationConfig.get();
		PlayerReputationState st = get(target.getUUID());
		int old = st.honorScore;
		ReputationTier before = ReputationTier.fromScore(old);
		st.honorScore = Math.max(cfg.minScore, Math.min(cfg.maxScore, score));
		int delta = st.honorScore - old;
		st.pushLog(delta, "Diatur admin");
		save(target.getUUID());
		sync(target, delta, ReputationTier.fromScore(st.honorScore) != before, false);
	}

	public static void resetPlayer(ServerPlayer target) {
		PlayerReputationState fresh = new PlayerReputationState();
		fresh.pushLog(0, "Direset admin");
		STATES.put(target.getUUID(), fresh);
		save(target.getUUID());
		sync(target, 0, true, false);
	}

	public static List<Map.Entry<UUID, Integer>> getTopScores(int limit) {
		return STATES.entrySet().stream()
				.map(e -> Map.entry(e.getKey(), e.getValue().honorScore))
				.sorted((a, b) -> Integer.compare(b.getValue(), a.getValue()))
				.limit(limit)
				.toList();
	}

	public static int applyHostileKillDiminishing(PlayerReputationState st, int rawPoints) {
		long now = System.currentTimeMillis();
		if (now - st.lastHostileKillMs > 90_000L) {
			st.recentHostileCount = 0;
		}
		st.lastHostileKillMs = now;
		st.recentHostileCount++;
		if (st.recentHostileCount <= 4) return rawPoints;
		return Math.max(1, rawPoints / 2);
	}

	private static void resetDailyBountyIfNeeded(ServerPlayer player, PlayerReputationState st) {
		long day = player.level().getDayTime() / 24000L;
		if (day != st.lastBountyResetDay) {
			st.lastBountyResetDay = day;
			st.dailyBountyPaidToday = 0;
		}
	}

	public static boolean hasVillagerWitness(ServerLevel level, BlockPos pos) {
		int r = ReputationConfig.get().witnessRadiusBlocks;
		AABB box = new AABB(pos).inflate(r);
		return !level.getEntitiesOfClass(Villager.class, box, v -> v.isAlive() && !v.isSleeping()).isEmpty();
	}

	public static boolean hasVillagerWitness(ServerLevel level, BlockPos pos, ServerPlayer actor) {
		int r = ReputationConfig.get().witnessRadiusBlocks;
		AABB box = new AABB(pos).inflate(r);
		List<Villager> list = level.getEntitiesOfClass(Villager.class, box, v -> v.isAlive() && !v.isSleeping());
		for (Villager v : list) {
			if (v.hasLineOfSight(actor)) return true;
		}
		return false;
	}

	public static void payBounty(ServerPlayer player, int requested) {
		ReputationConfig cfg = ReputationConfig.get();
		if (!cfg.uiBountyEnabled) return;
		PlayerReputationState st = get(player.getUUID());
		resetDailyBountyIfNeeded(player, st);

		int remaining = cfg.bountyDailyEmeraldCap - st.dailyBountyPaidToday;
		if (remaining <= 0) {
			player.sendSystemMessage(Component.literal("Batas tebusan harian sudah habis (" + cfg.bountyDailyEmeraldCap + " Emerald)."));
			sync(player, 0);
			return;
		}
		int toSpend = Math.max(1, Math.min(requested, remaining));
		int consumed = consumeEmeralds(player, toSpend);
		if (consumed <= 0) {
			player.sendSystemMessage(Component.literal("Emerald tidak cukup untuk membayar tebusan."));
			sync(player, 0);
			return;
		}
		st.dailyBountyPaidToday += consumed;
		int gained = consumed * cfg.bountyPointsPerEmerald;
		st.truceUntilTick = player.level().getGameTime() + (cfg.truceSecondsAfterPay * 20L);
		addHonor(player, gained, false, false, "Bayar tebusan");
		player.sendSystemMessage(Component.literal("Tebusan dibayar: -" + consumed + " Emerald, +" + gained + " Honor (Gencatan " + cfg.truceSecondsAfterPay + "d)."));
	}

	private static int consumeEmeralds(ServerPlayer player, int amount) {
		int need = amount;
		var inv = player.getInventory();
		for (int i = 0; i < inv.getContainerSize() && need > 0; i++) {
			ItemStack stack = inv.getItem(i);
			if (stack.is(Items.EMERALD)) {
				int take = Math.min(need, stack.getCount());
				stack.shrink(take);
				need -= take;
			}
		}
		return amount - need;
	}

	public static void tickPlayerBehavior(ServerPlayer player) {
		if (!(player.level() instanceof ServerLevel level)) return;
		PlayerReputationState st = get(player.getUUID());
		ReputationConfig cfg = ReputationConfig.get();
		ReputationTier tier = ReputationTier.fromScore(st.honorScore);
		long gameTime = level.getGameTime();
		long day = level.getDayTime() / 24000L;

		if (st.lastDecayDayChecked != day) {
			st.lastDecayDayChecked = day;
			if (st.honorScore >= cfg.minorNegativeDecayMin && st.honorScore <= cfg.minorNegativeDecayMax) {
				addHonor(player, 1, false, false);
			}
			if (tier == ReputationTier.OUTLAW && st.lastOffenseTime > 0L) {
				long quietMs = System.currentTimeMillis() - st.lastOffenseTime;
				if (quietMs >= cfg.passiveRecoveryNoOffenseDays * 20L * 60L * 1000L) {
					int capped = Math.min(-15, st.honorScore + cfg.passiveRecoveryPointsPerDay);
					if (capped > st.honorScore) {
						addHonor(player, capped - st.honorScore, false, false);
					}
				}
			}
			if (tier == ReputationTier.HERO && st.honorScore > cfg.heroDecayAboveScore
					&& day - st.lastPositiveVillageInteractionDay >= cfg.heroIdleDaysBeforeDecay) {
				int next = Math.max(cfg.heroDecayFloorScore, st.honorScore - 2);
				addHonor(player, next - st.honorScore, true, false);
			}
		}

		if (gameTime % 10L != 0L) return;
		boolean inTruce = gameTime < st.truceUntilTick;
		boolean canAggroGameMode = !player.isCreative() && !player.isSpectator();
		long nowMs = System.currentTimeMillis();

		AABB nearBox = player.getBoundingBox().inflate(DETECTION_RADIUS);
		List<Villager> villagers = level.getEntitiesOfClass(Villager.class, nearBox, v -> v.isAlive() && !v.isSleeping());
		if (villagers.isEmpty()) {
			clearAttackers(level, player.getUUID());
			return;
		}

		// Feature 4: Lazy natural negative reputation decay (sleep-safe gameTime, never above Neutral)
		if (gameTime % 1200L == 0L || st.lastNegativeActionOrVisitTick < 0L) {
			applyLazyNegativeDecay(level, player, st, gameTime);
		}
		if (VILLAGER_DEAGGRO_UNTIL_MS.size() > 64) {
			long cutoff = System.currentTimeMillis();
			VILLAGER_DEAGGRO_UNTIL_MS.entrySet().removeIf(e -> e.getValue() < cutoff);
		}
		if (VILLAGER_ATTACK_CD_MS.size() > 64) {
			long cutoff = System.currentTimeMillis() - 60_000L;
			VILLAGER_ATTACK_CD_MS.entrySet().removeIf(e -> e.getValue() < cutoff);
		}
		if (GOLEM_ATTACK_CD_MS.size() > 64) {
			long cutoff = System.currentTimeMillis() - 60_000L;
			GOLEM_ATTACK_CD_MS.entrySet().removeIf(e -> e.getValue() < cutoff);
		}
		if (VILLAGE_EDGE_CACHE.size() > 64) {
			long cutoff = System.currentTimeMillis() - VILLAGE_CACHE_TTL_MS * 4L;
			VILLAGE_EDGE_CACHE.entrySet().removeIf(e -> e.getValue().updatedAtMs() < cutoff);
		}
		tier = ReputationTier.fromScore(st.honorScore);

		String villageKey = VillageRandomEventManager.villageKey(player.blockPosition());
		boolean tempTruce = VillageRandomEventManager.isTruceOrGraceActive(villageKey, gameTime);
		// Sleep immunity & calm Iron Golems for Neutral+ / truce / grace players
		if (inTruce || tempTruce || player.isSleeping() || tier == ReputationTier.NEUTRAL || !canAggroGameMode) {
			clearAttackers(level, player.getUUID());
			if (tier == ReputationTier.NEUTRAL || tier == ReputationTier.RESPECTED || tier == ReputationTier.HERO || tempTruce || inTruce) {
				calmNearbyGolems(level, player);
			}
			if (player.isSleeping() || tempTruce) {
				return;
			}
		}
		if (tier == ReputationTier.OUTLAW && !inTruce) {
			if (!canAggroGameMode) {
				if (!st.creativeAggroNoteShown) {
					st.creativeAggroNoteShown = true;
					System.out.println("[Honor] Aggro villager & Iron Golem hanya aktif di mode Survival/Adventure.");
				}
				return;
			}
			// Outlaw village entry banner (60s cooldown per player)
			if (nowMs - st.lastOutlawEntryBannerMs >= 60_000L) {
				st.lastOutlawEntryBannerMs = nowMs;
				ServerPlayNetworking.send(player, new HonorNetworking.HonorToastPayload(
						(byte) 1, (byte) ReputationTier.OUTLAW.ordinal(), "BURONAN DESA", "WILAYAH INI MENOLAKMU"
				));
			}

			// Outlaw village bell alarm (cooldown 75s, scan every 20 ticks)
			if (gameTime % 20L == 0L && nowMs - st.lastBellRingMs >= 75_000L) {
				BlockPos bell = findNearestBell(level, player.blockPosition(), 14);
				if (bell != null) {
					st.lastBellRingMs = nowMs;
					level.blockEvent(bell, Blocks.BELL, 1, 0);
					level.playSound(null, bell, SoundEvents.BELL_BLOCK, SoundSource.BLOCKS, 1.5f, 1.0f);
					for (Villager v : villagers) {
						v.getNavigation().moveTo(bell.getX() + 0.5, bell.getY(), bell.getZ() + 0.5, 0.85);
					}
				}
			}

			// Village cats hiss & flee from Outlaw (every 20 ticks)
			if (gameTime % 20L == 0L) {
				reactCats(level, player, st, tier, nowMs);
			}

			// Iron Golem persistent targeting (every 10 ticks so vanilla brain doesn't reset it)
			List<IronGolem> golems = level.getEntitiesOfClass(IronGolem.class, player.getBoundingBox().inflate(18.0), LivingEntity::isAlive);
			for (IronGolem g : golems) {
				g.setTarget(player);
				g.setLastHurtByMob(player);
				double gd = g.distanceTo(player);
				if (gd > 2.6) {
					g.getNavigation().moveTo(player, 1.0);
				} else {
					long lastG = GOLEM_ATTACK_CD_MS.getOrDefault(g.getUUID(), 0L);
					if (nowMs - lastG >= 1200L) {
						GOLEM_ATTACK_CD_MS.put(g.getUUID(), nowMs);
						level.broadcastEntityEvent(g, (byte) 4);
						g.doHurtTarget(level, player);
					}
				}
			}

			// Cached village edge bounds (refreshed every 8s, never every tick)
			VillageBounds bounds = getVillageBounds(level, player.blockPosition(), villagers, nowMs);
			boolean outsideVillage = bounds.isOutsideLeash(player.getX(), player.getZ(), VILLAGE_EDGE_LEASH);

			// Outlaw: aggressive 2 attackers, 1.5-2.0F dmg, 16-20 tick cd, 2.5 reach, faster chase, light-med knockback
			List<Monster> threats = level.getEntitiesOfClass(Monster.class, player.getBoundingBox().inflate(DETECTION_RADIUS), LivingEntity::isAlive);
			if (outsideVillage) {
				deaggroAllAttackers(level, player.getUUID(), villagers, bounds, nowMs);
				VillageRandomEventManager.startAggroCooldown(villageKey, gameTime, tier);
				return;
			}
			// Aggro window (1-2 min) & per-tier cooldown (Outlaw 2 min)
			if (VillageRandomEventManager.isAggroOnCooldown(villageKey, gameTime)) {
				clearAttackers(level, player.getUUID());
				return;
			}
			if (VillageRandomEventManager.checkAggroWindow(villageKey, gameTime, tier)) {
				deaggroAllAttackers(level, player.getUUID(), villagers, bounds, nowMs);
				return;
			}
			Set<UUID> attackers = refreshAttackers(level, player.getUUID(), villagers, player, threats, DETECTION_RADIUS, nowMs);
			for (Villager v : villagers) {
				double pDist = v.distanceTo(player);
				if (pDist > DETECTION_RADIUS || hasCloserMonster(v, pDist, threats)) {
					continue;
				}
				if (!attackers.contains(v.getUUID())) {
					if (nowMs >= VILLAGER_DEAGGRO_UNTIL_MS.getOrDefault(v.getUUID(), 0L)) {
						v.getLookControl().setLookAt(player, 30.0f, 30.0f);
						handleBystanderVillager(level, v, player, 3.5);
					}
					continue;
				}
				v.getLookControl().setLookAt(player, 35.0f, 35.0f);
				long lastAtk = VILLAGER_ATTACK_CD_MS.getOrDefault(v.getUUID(), 0L);
				boolean canStrike = (nowMs - lastAtk >= OUTLAW_ATTACK_COOLDOWN_MS) && pDist <= 2.5 && v.hasLineOfSight(player);
				if (canStrike) {
					VILLAGER_ATTACK_CD_MS.put(v.getUUID(), nowMs);
					performVillagerMelee(level, v, player, 1.5f + RNG.nextFloat() * 0.5f, 0.24, 0.72f, 0.85f);
				} else if (pDist > 2.2) {
					v.getNavigation().moveTo(player, 0.76);
				} else {
					// Stay engaged while on cooldown (slight orbit push instead of freezing)
					strafeSlightly(v, player, 0.08);
				}
			}
		} else if (tier == ReputationTier.DISTRUSTED && !inTruce) {
			if (!canAggroGameMode) return;
			if (gameTime % 20L == 0L && nowMs - st.lastDoorSlamMs >= 8000L) {
				if (closeNearestOpenDoor(level, player.blockPosition(), 6)) {
					st.lastDoorSlamMs = nowMs;
				}
			}
			VillageBounds bounds = getVillageBounds(level, player.blockPosition(), villagers, nowMs);
			boolean outsideVillage = bounds.isOutsideLeash(player.getX(), player.getZ(), VILLAGE_EDGE_LEASH);
			List<Monster> threats = level.getEntitiesOfClass(Monster.class, player.getBoundingBox().inflate(10.0), LivingEntity::isAlive);
			if (outsideVillage) {
				deaggroAllAttackers(level, player.getUUID(), villagers, bounds, nowMs);
				VillageRandomEventManager.startAggroCooldown(villageKey, gameTime, tier);
				return;
			}
			// Aggro window (1-2 min) & per-tier cooldown (Distrusted 4 min)
			if (VillageRandomEventManager.isAggroOnCooldown(villageKey, gameTime)) {
				clearAttackers(level, player.getUUID());
				return;
			}
			if (VillageRandomEventManager.checkAggroWindow(villageKey, gameTime, tier)) {
				deaggroAllAttackers(level, player.getUUID(), villagers, bounds, nowMs);
				return;
			}
			// Distrusted: 2 push-away attackers, 0.5-1.0F dmg, 24-30 tick cd, 2.1 reach, normal speed, strong knockback
			Set<UUID> attackers = refreshAttackers(level, player.getUUID(), villagers, player, threats, 6.0, nowMs);
			for (Villager v : villagers) {
				double pDist = v.distanceTo(player);
				if (pDist > DETECTION_RADIUS || hasCloserMonster(v, pDist, threats)) {
					continue;
				}
				if (gameTime % 40L == 0L && pDist <= 6.0) {
					level.sendParticles(ParticleTypes.ANGRY_VILLAGER, v.getX(), v.getY() + 1.8, v.getZ(), 1, 0.18, 0.1, 0.18, 0.01);
				}
				if (!attackers.contains(v.getUUID())) {
					if (nowMs >= VILLAGER_DEAGGRO_UNTIL_MS.getOrDefault(v.getUUID(), 0L)) {
						v.getLookControl().setLookAt(player, 25.0f, 25.0f);
						handleBystanderVillager(level, v, player, 3.5);
					}
					continue;
				}
				v.getLookControl().setLookAt(player, 30.0f, 30.0f);
				long lastAtk = VILLAGER_ATTACK_CD_MS.getOrDefault(v.getUUID(), 0L);
				boolean canStrike = (nowMs - lastAtk >= DISTRUSTED_ATTACK_COOLDOWN_MS) && pDist <= 2.1 && v.hasLineOfSight(player);
				if (canStrike) {
					VILLAGER_ATTACK_CD_MS.put(v.getUUID(), nowMs);
					performVillagerMelee(level, v, player, 0.5f + RNG.nextFloat() * 0.5f, 0.48, 0.55f, 1.0f);
				} else if (pDist > 1.9) {
					v.getNavigation().moveTo(player, 0.62);
				} else {
					strafeSlightly(v, player, 0.05);
				}
			}
		} else if (tier == ReputationTier.RESPECTED || tier == ReputationTier.HERO) {
			clearAttackers(level, player.getUUID());
			if (gameTime % 20L != 0L) return;
			if (tier == ReputationTier.HERO) {
				// Soft daily villager greeting (once per in-game day)
				if (st.lastHeroGreetDay != day) {
					st.lastHeroGreetDay = day;
					Villager greeter = villagers.get(0);
					level.playSound(null, greeter.blockPosition(), SoundEvents.VILLAGER_YES, SoundSource.NEUTRAL, 0.45f, 1.05f);
					level.sendParticles(ParticleTypes.HAPPY_VILLAGER,
							greeter.getX(), greeter.getY() + 1.7, greeter.getZ(), 4, 0.3, 0.25, 0.3, 0.03);
				}
				reactCats(level, player, st, tier, nowMs);
				for (Villager bv : villagers) {
					if (bv.isBaby() && bv.distanceTo(player) > 2.2 && bv.distanceTo(player) <= 10.0) {
						bv.getNavigation().moveTo(player, 0.65);
						level.sendParticles(ParticleTypes.HAPPY_VILLAGER, bv.getX(), bv.getY() + 1.0, bv.getZ(), 1, 0.15, 0.1, 0.15, 0.01);
					}
				}
			}
			if (gameTime % 40L != 0L) return;
			Villager v = villagers.get(0);
			level.sendParticles(tier == ReputationTier.HERO ? ParticleTypes.HEART : ParticleTypes.HAPPY_VILLAGER,
					v.getX(), v.getY() + 1.8, v.getZ(), tier == ReputationTier.HERO ? 1 : 2, 0.25, 0.2, 0.25, 0.02);
			if (tier == ReputationTier.HERO) {
				List<Monster> threats = level.getEntitiesOfClass(Monster.class, player.getBoundingBox().inflate(12.0), LivingEntity::isAlive);
				if (!threats.isEmpty()) {
					List<IronGolem> golems = level.getEntitiesOfClass(IronGolem.class, player.getBoundingBox().inflate(18.0), LivingEntity::isAlive);
					for (IronGolem g : golems) {
						if (g.getTarget() == null) g.setTarget(threats.get(0));
					}
				}
			}
			tryGiveGift(player, v, st, tier, level);
		}
	}

	private static void performVillagerMelee(ServerLevel level, Villager v, ServerPlayer player,
											 float dmg, double knock, float vol, float pitch) {
		v.swing(InteractionHand.MAIN_HAND);
		// Broadcast arm swing animation to all tracking players for multiplayer sync
		HonorNetworking.VillagerSwingPayload swingPkt = new HonorNetworking.VillagerSwingPayload(v.getId());
		for (ServerPlayer watcher : PlayerLookup.tracking(v)) {
			ServerPlayNetworking.send(watcher, swingPkt);
		}
		// Subtle lunge forward hop
		Vec3 lunge = player.position().subtract(v.position()).normalize();
		v.push(lunge.x * 0.22, 0.14, lunge.z * 0.22);
		v.hurtMarked = true;

		player.hurtServer(level, level.damageSources().mobAttack(v), dmg);
		level.playSound(null, v.blockPosition(), SoundEvents.VILLAGER_NO, SoundSource.NEUTRAL, vol, pitch);
		level.sendParticles(ParticleTypes.ANGRY_VILLAGER, v.getX(), v.getY() + 1.8, v.getZ(), 1, 0.2, 0.15, 0.2, 0.01);
		level.sendParticles(ParticleTypes.CRIT, player.getX(), player.getY() + 1.1, player.getZ(), 5, 0.25, 0.25, 0.25, 0.08);
		knockAway(v, player, knock);
	}

	private static BlockPos findNearestBell(ServerLevel level, BlockPos center, int radius) {
		BlockPos best = null;
		double bestDist = Double.MAX_VALUE;
		for (int dx = -radius; dx <= radius; dx += 2) {
			for (int dy = -4; dy <= 6; dy += 2) {
				for (int dz = -radius; dz <= radius; dz += 2) {
					BlockPos p = center.offset(dx, dy, dz);
					if (level.getBlockState(p).is(Blocks.BELL)) {
						double d = p.distSqr(center);
						if (d < bestDist) { bestDist = d; best = p; }
					}
				}
			}
		}
		return best;
	}

	private static boolean closeNearestOpenDoor(ServerLevel level, BlockPos center, int radius) {
		for (int dx = -radius; dx <= radius; dx++) {
			for (int dy = -2; dy <= 3; dy++) {
				for (int dz = -radius; dz <= radius; dz++) {
					BlockPos p = center.offset(dx, dy, dz);
					BlockState bs = level.getBlockState(p);
					if (bs.getBlock() instanceof DoorBlock && bs.getValue(DoorBlock.OPEN)) {
						level.setBlock(p, bs.setValue(DoorBlock.OPEN, false), 10);
						level.playSound(null, p, SoundEvents.WOODEN_DOOR_CLOSE, SoundSource.BLOCKS, 0.9f, 0.95f);
						return true;
					}
				}
			}
		}
		return false;
	}

	private static void reactCats(ServerLevel level, ServerPlayer player, PlayerReputationState st,
								  ReputationTier tier, long nowMs) {
		List<Cat> cats = level.getEntitiesOfClass(Cat.class, player.getBoundingBox().inflate(10.0), LivingEntity::isAlive);
		for (Cat cat : cats) {
			if (tier == ReputationTier.OUTLAW) {
				Vec3 away = cat.position().subtract(player.position()).normalize();
				cat.getNavigation().moveTo(cat.getX() + away.x * 6.0, cat.getY(), cat.getZ() + away.z * 6.0, 1.25);
				if (nowMs - st.lastCatHissMs >= 7000L) {
					st.lastCatHissMs = nowMs;
					level.playSound(null, cat.blockPosition(), SoundEvents.CAT_HISS, SoundSource.NEUTRAL, 0.6f, 1.0f);
				}
			} else if (tier == ReputationTier.HERO && cat.distanceTo(player) > 2.4) {
				cat.getNavigation().moveTo(player, 0.85);
				level.sendParticles(ParticleTypes.HEART, cat.getX(), cat.getY() + 0.7, cat.getZ(), 1, 0.1, 0.1, 0.1, 0.01);
			}
		}
	}

	private static VillageBounds getVillageBounds(ServerLevel level, BlockPos center,
												  List<Villager> villagers, long nowMs) {
		String key = (center.getX() >> 5) + ":" + (center.getZ() >> 5);
		VillageBounds cached = VILLAGE_EDGE_CACHE.get(key);
		if (cached != null && nowMs - cached.updatedAtMs() < VILLAGE_CACHE_TTL_MS) {
			return cached;
		}
		double minX = Double.MAX_VALUE, maxX = -Double.MAX_VALUE;
		double minZ = Double.MAX_VALUE, maxZ = -Double.MAX_VALUE;
		for (Villager v : villagers) {
			minX = Math.min(minX, v.getX());
			maxX = Math.max(maxX, v.getX());
			minZ = Math.min(minZ, v.getZ());
			maxZ = Math.max(maxZ, v.getZ());
		}
		BlockPos bell = findNearestBell(level, center, 22);
		if (bell != null) {
			minX = Math.min(minX, bell.getX());
			maxX = Math.max(maxX, bell.getX());
			minZ = Math.min(minZ, bell.getZ());
			maxZ = Math.max(maxZ, bell.getZ());
		}
		if (minX > maxX) {
			minX = maxX = center.getX();
			minZ = maxZ = center.getZ();
		}
		// Add small village perimeter tolerance around outermost villager/POI
		double pad = 6.0;
		VillageBounds nb = new VillageBounds(minX - pad, maxX + pad, minZ - pad, maxZ + pad,
				(minX + maxX) * 0.5, (minZ + maxZ) * 0.5, nowMs);
		VILLAGE_EDGE_CACHE.put(key, nb);
		return nb;
	}

	private static Set<UUID> refreshAttackers(ServerLevel level, UUID playerId, List<Villager> villagers,
											  ServerPlayer player, List<Monster> threats, double maxRange, long nowMs) {
		Set<UUID> set = ACTIVE_ATTACKERS.computeIfAbsent(playerId, k -> new HashSet<>());
		Set<UUID> eligibleIds = new HashSet<>();
		for (Villager v : villagers) {
			UUID id = v.getUUID();
			if (nowMs < VILLAGER_DEAGGRO_UNTIL_MS.getOrDefault(id, 0L)) continue;
			double d = v.distanceTo(player);
			if (d <= maxRange && !hasCloserMonster(v, d, threats)) {
				eligibleIds.add(id);
			}
		}
		// Sync red eyes OFF for villagers removed from attacker slots
		set.removeIf(id -> {
			if (!eligibleIds.contains(id)) {
				Integer eid = ATTACKER_ENTITY_IDS.remove(id);
				if (eid != null) broadcastAggro(level, eid, player.blockPosition(), false);
				return true;
			}
			return false;
		});
		if (set.size() < MAX_ACTIVE_ATTACKERS) {
			villagers.stream()
					.filter(v -> eligibleIds.contains(v.getUUID()) && !set.contains(v.getUUID()))
					.sorted(Comparator.comparingDouble(v -> v.distanceToSqr(player)))
					.limit(MAX_ACTIVE_ATTACKERS - set.size())
					.forEach(v -> {
						set.add(v.getUUID());
						ATTACKER_ENTITY_IDS.put(v.getUUID(), v.getId());
						broadcastAggroToTracking(v, true);
						// Feature 1: Edge-triggered SFX + ANGRY_VILLAGER particle once on entering aggro
						if (v.isAlive() && !v.isRemoved()) {
							float pitch = 0.8f + RNG.nextFloat() * 0.1f;
							level.playSound(null, v.blockPosition(), SoundEvents.VILLAGER_NO, SoundSource.NEUTRAL, 0.85f, pitch);
							int count = 1 + RNG.nextInt(3);
							level.sendParticles(ParticleTypes.ANGRY_VILLAGER,
									v.getX(), v.getY() + v.getBbHeight() + 0.3, v.getZ(),
									count, 0.22, 0.12, 0.22, 0.02);
						}
					});
		}
		return set;
	}

	private static void deaggroAllAttackers(ServerLevel level, UUID playerId, List<Villager> villagers,
											VillageBounds bounds, long nowMs) {
		Set<UUID> set = ACTIVE_ATTACKERS.remove(playerId);
		if (set == null || set.isEmpty()) return;
		for (Villager v : villagers) {
			if (set.remove(v.getUUID())) {
				ATTACKER_ENTITY_IDS.remove(v.getUUID());
				VILLAGER_DEAGGRO_UNTIL_MS.put(v.getUUID(), nowMs + VILLAGER_DEAGGRO_COOLDOWN_MS);
				v.getNavigation().moveTo(bounds.centerX(), v.getY(), bounds.centerZ(), 0.65);
				broadcastAggroToTracking(v, false);
			}
		}
		int cx = (int) Math.floor(bounds.centerX());
		int cz = (int) Math.floor(bounds.centerZ());
		int fallbackY = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, cx, cz);
		BlockPos fallbackPos = new BlockPos(cx, fallbackY, cz);
		for (UUID leftover : set) {
			Integer eid = ATTACKER_ENTITY_IDS.remove(leftover);
			if (eid != null) broadcastAggro(level, eid, fallbackPos, false);
		}
	}

	private static void clearAttackers(ServerLevel level, UUID playerId) {
		Set<UUID> set = ACTIVE_ATTACKERS.remove(playerId);
		if (set == null || set.isEmpty()) return;
		ServerPlayer sp = level.getServer().getPlayerList().getPlayer(playerId);
		for (UUID id : set) {
			Integer eid = ATTACKER_ENTITY_IDS.remove(id);
			if (eid != null) {
				var ent = level.getEntity(eid);
				if (ent instanceof Villager v) {
					broadcastAggroToTracking(v, false);
				} else if (sp != null) {
					ServerPlayNetworking.send(sp, new HonorNetworking.VillagerAggroPayload(eid, false));
				}
			}
		}
	}

	private static void broadcastAggroToTracking(Villager v, boolean attacking) {
		HonorNetworking.VillagerAggroPayload pkt = new HonorNetworking.VillagerAggroPayload(v.getId(), attacking);
		for (ServerPlayer watcher : PlayerLookup.tracking(v)) {
			ServerPlayNetworking.send(watcher, pkt);
		}
	}

	private static void broadcastAggro(ServerLevel level, int entityId, BlockPos near, boolean attacking) {
		HonorNetworking.VillagerAggroPayload pkt = new HonorNetworking.VillagerAggroPayload(entityId, attacking);
		for (ServerPlayer p : level.players()) {
			if (p.blockPosition().closerThan(near, 64.0)) {
				ServerPlayNetworking.send(p, pkt);
			}
		}
	}

	private static void strafeSlightly(Villager v, ServerPlayer player, double strength) {
		Vec3 to = player.position().subtract(v.position());
		if (to.lengthSqr() < 0.0001) return;
		to = to.normalize();
		double sign = ((v.getId() & 1) == 0) ? 1.0 : -1.0;
		v.push(-to.z * strength * sign, 0.0, to.x * strength * sign);
		v.hurtMarked = true;
	}

	private static void handleBystanderVillager(ServerLevel level, Villager v, ServerPlayer player, double safeDist) {
		v.getNavigation().stop();
		double distSq = v.distanceToSqr(player);
		if (distSq > safeDist * safeDist || !v.hasLineOfSight(player)) {
			return;
		}
		double dx = v.getX() - player.getX();
		double dz = v.getZ() - player.getZ();
		double len = Math.sqrt(dx * dx + dz * dz);
		if (len < 0.001) return;
		double nx = dx / len;
		double nz = dz / len;
		// Check 1.5 blocks behind before backing away (avoid cliffs, lava, deep water, walls)
		BlockPos targetPos = BlockPos.containing(v.getX() + nx * 1.5, v.getY(), v.getZ() + nz * 1.5);
		if (!isSafeRetreatPos(level, targetPos)) {
			return;
		}
		v.push(nx * 0.12, 0.0, nz * 0.12);
		v.hurtMarked = true;
	}

	private static boolean isSafeRetreatPos(ServerLevel level, BlockPos foot) {
		BlockPos head = foot.above();
		BlockState footState = level.getBlockState(foot);
		BlockState headState = level.getBlockState(head);
		if (footState.blocksMotion() || headState.blocksMotion()) return false;
		if (footState.getFluidState().is(FluidTags.LAVA)) return false;
		// Avoid deep water (>= 2 blocks deep)
		if (footState.getFluidState().is(FluidTags.WATER) && level.getBlockState(foot.below()).getFluidState().is(FluidTags.WATER)) {
			return false;
		}
		// Require solid ground within 2 blocks down (no cliff/deep hole)
		BlockPos g1 = foot.below();
		BlockPos g2 = g1.below();
		BlockState g1State = level.getBlockState(g1);
		if (g1State.getFluidState().is(FluidTags.LAVA)) return false;
		return g1State.blocksMotion() || level.getBlockState(g2).blocksMotion();
	}

	private static void applyLazyNegativeDecay(ServerLevel level, ServerPlayer player,
											   PlayerReputationState st, long worldTime) {
		if (st.lastNegativeActionOrVisitTick < 0L) {
			st.lastNegativeActionOrVisitTick = worldTime;
			save(player.getUUID());
			return;
		}
		long elapsed = Math.max(0L, worldTime - st.lastNegativeActionOrVisitTick);
		if (elapsed >= NEGATIVE_DECAY_TICKS && st.honorScore <= -15) {
			int steps = (int) Math.min(2L, elapsed / NEGATIVE_DECAY_TICKS);
			int newScore = st.honorScore;
			for (int i = 0; i < steps; i++) {
				if (newScore <= -50) newScore = -30;      // Outlaw -> Distrusted
				else if (newScore <= -15) newScore = 0;   // Distrusted -> Neutral
			}
			int delta = newScore - st.honorScore;
			if (delta > 0) {
				st.honorScore = newScore;
				st.pushLog(delta, "Reputasi membaik alami");
				st.lastNegativeActionOrVisitTick = worldTime;
				save(player.getUUID());
				sync(player, delta, true, false);
				return;
			}
		}
	}

	/**
	 * Feature 3: Small thank-you gift (~35% chance) when a high-reputation player kills
	 * a hostile mob inside a village near an adult awake villager. 5-min cooldown per village.
	 */
	public static void onCureZombieVillager(ServerLevel level, UUID starterId) {
		if (starterId == null) return;
		ReputationConfig cfg = ReputationConfig.get();
		int pts = cfg.cureZombieVillagerPoints;
		ServerPlayer sp = level.getServer().getPlayerList().getPlayer(starterId);
		if (sp != null) {
			addHonor(sp, pts, false, false, "Menyembuhkan warga desa");
			return;
		}
		// Offline fallback: safely update state file without NPE
		PlayerReputationState st = get(starterId);
		ReputationTier before = ReputationTier.fromScore(st.honorScore);
		int delta = pts + (before == ReputationTier.OUTLAW ? cfg.outlawPositiveBonus : 0);
		int oldScore = st.honorScore;
		st.honorScore = Math.max(cfg.minScore, Math.min(cfg.maxScore, st.honorScore + delta));
		int actual = st.honorScore - oldScore;
		if (actual != 0) {
			st.pushLog(actual, "Menyembuhkan warga desa");
			st.cureCount++;
		}
		if (st.honorScore > st.highestScore) st.highestScore = st.honorScore;
		save(starterId);
	}

	public static void onWinRaid(ServerLevel level, Set<UUID> heroes) {
		if (heroes == null || heroes.isEmpty()) return;
		int pts = ReputationConfig.get().winRaidPoints;
		for (UUID id : heroes) {
			ServerPlayer sp = level.getServer().getPlayerList().getPlayer(id);
			if (sp != null) {
				addHonor(sp, pts, false, false, "Memenangkan raid desa");
			}
		}
	}

	public static void tryDropDefenseGift(ServerLevel level, ServerPlayer player, BlockPos mobPos) {
		PlayerReputationState st = get(player.getUUID());
		ReputationTier tier = ReputationTier.fromScore(st.honorScore);
		if (tier != ReputationTier.RESPECTED && tier != ReputationTier.HERO) {
			return;
		}
		List<Villager> adults = level.getEntitiesOfClass(
				Villager.class, new AABB(mobPos).inflate(10.0),
				v -> v.isAlive() && !v.isBaby() && !v.isSleeping()
		);
		if (adults.isEmpty()) return;

		String villageKey = (mobPos.getX() >> 5) + ":" + (mobPos.getZ() >> 5);
		String cdKey = player.getUUID() + "@" + villageKey;
		long worldTime = level.getGameTime();
		if (KILL_GIFT_COOLDOWN_TICK.size() > 64) {
			KILL_GIFT_COOLDOWN_TICK.entrySet().removeIf(e -> worldTime - e.getValue() >= KILL_GIFT_COOLDOWN_TICKS);
		}
		long lastTick = KILL_GIFT_COOLDOWN_TICK.getOrDefault(cdKey, -KILL_GIFT_COOLDOWN_TICKS);
		if (worldTime - lastTick < KILL_GIFT_COOLDOWN_TICKS) {
			return;
		}
		if (RNG.nextFloat() >= 0.35f) {
			return;
		}
		KILL_GIFT_COOLDOWN_TICK.put(cdKey, worldTime);
		Villager v = adults.get(0);
		int roll = RNG.nextInt(3);
		ItemStack gift = switch (roll) {
			case 0 -> new ItemStack(Items.BREAD, 1 + RNG.nextInt(2));
			case 1 -> new ItemStack(Items.APPLE, 1);
			default -> new ItemStack(Items.WHEAT_SEEDS, 1 + RNG.nextInt(3));
		};
		dropGift(level, v, player, gift);
		ServerPlayNetworking.send(player, new HonorNetworking.HonorToastPayload(
				(byte) 2, (byte) tier.ordinal(), "Hadiah Desa",
				gift.getHoverName().getString() + " x" + gift.getCount()
		));
		level.playSound(null, v.blockPosition(), SoundEvents.VILLAGER_YES, SoundSource.NEUTRAL, 0.45f, 1.1f);
		level.sendParticles(ParticleTypes.HAPPY_VILLAGER, v.getX(), v.getY() + 1.6, v.getZ(), 2, 0.25, 0.2, 0.25, 0.02);
	}

	private static boolean hasCloserMonster(Villager v, double playerDist, List<Monster> threats) {
		for (Monster m : threats) {
			if (v.distanceTo(m) < playerDist) return true;
		}
		return false;
	}

	/**
	 * Single source of truth for villager trade pricing per Honor tier.
	 * Resets vanilla gossip / Hero of the Village diff first so Neutral is always 0%
	 * and discounts/markups never stack when reopening the trade screen.
	 */
	public static void applyHonorTradePricing(Villager villager, ServerPlayer player) {
		ReputationTier tier = ReputationTier.fromScore(get(player.getUUID()).honorScore);
		for (var offer : villager.getOffers()) {
			offer.resetSpecialPriceDiff();
			if (tier == ReputationTier.NEUTRAL) {
				continue; // Exact 0% diff: no green/red strikethrough
			}
			var base = offer.getBaseCostA();
			int baseCount = base.getCount();
			int maxCount = Math.max(1, base.getMaxStackSize());
			if (baseCount <= 0) continue;

			int rawDiff = switch (tier) {
				case OUTLAW, DISTRUSTED -> Math.max(1, Math.round(baseCount * 0.30f));
				case RESPECTED -> baseCount >= 2 ? -Math.max(1, Math.round(baseCount * 0.15f)) : 0;
				case HERO -> baseCount >= 2 ? -Math.max(1, Math.round(baseCount * 0.35f)) : 0;
				default -> 0;
			};
			int finalCount = Math.max(1, Math.min(maxCount, baseCount + rawDiff));
			offer.setSpecialPriceDiff(finalCount - baseCount);
		}
	}

	private static void calmNearbyGolems(ServerLevel level, ServerPlayer player) {
		List<IronGolem> golems = level.getEntitiesOfClass(IronGolem.class, player.getBoundingBox().inflate(18.0), LivingEntity::isAlive);
		for (IronGolem g : golems) {
			if (g.getTarget() == player || g.getLastHurtByMob() == player || player.getUUID().equals(g.getPersistentAngerTarget() != null ? g.getPersistentAngerTarget().getUUID() : null)) {
				g.setTarget(null);
				g.setLastHurtByMob(null);
				g.setPersistentAngerTarget(null);
				g.stopBeingAngry();
			}
		}
	}

	private static void knockAway(LivingEntity from, LivingEntity target, double strength) {
		Vec3 dir = target.position().subtract(from.position()).normalize();
		target.push(dir.x * strength, 0.15, dir.z * strength);
		target.hurtMarked = true;
	}

	private static void tryGiveGift(ServerPlayer player, Villager villager, PlayerReputationState st,
									ReputationTier tier, ServerLevel level) {
		ReputationConfig cfg = ReputationConfig.get();
		long now = System.currentTimeMillis();
		if (tier == ReputationTier.RESPECTED) {
			if (now - st.lastGiftTimeRespected < cfg.respectedGiftCooldownMinutes * 60_000L) return;
			st.lastGiftTimeRespected = now;
			ItemStack gift = rollRespectedGift(villager);
			dropGift(level, villager, player, gift);
			save(player.getUUID());
		} else if (tier == ReputationTier.HERO) {
			if (now - st.lastGiftTimeHero < cfg.heroGiftCooldownMinutes * 60_000L) return;
			st.lastGiftTimeHero = now;
			rollAndDropHeroGift(level, villager, player, st, cfg);
			save(player.getUUID());
		}
	}

	private static ItemStack rollRespectedGift(Villager v) {
		if (RNG.nextFloat() < ReputationConfig.get().professionOverrideChance) {
			ItemStack prof = rollProfessionGift(v, false);
			if (!prof.isEmpty()) return prof;
		}
		int r = RNG.nextInt(100);
		if (r < 25) return new ItemStack(Items.BREAD, randBetween(3, 5));
		if (r < 45) return new ItemStack(RNG.nextBoolean() ? Items.APPLE : Items.BAKED_POTATO, randBetween(3, 5));
		if (r < 65) return new ItemStack(Items.EMERALD, randBetween(1, 2));
		if (r < 83) return new ItemStack(Items.IRON_INGOT, randBetween(1, 3));
		if (r < 95) return new ItemStack(Items.GOLDEN_CARROT, randBetween(2, 3));
		return new ItemStack(Items.GOLD_INGOT, randBetween(1, 2));
	}

	private static void rollAndDropHeroGift(ServerLevel level, Villager v, ServerPlayer player,
											PlayerReputationState st, ReputationConfig cfg) {
		if (RNG.nextFloat() < cfg.professionOverrideChance) {
			ItemStack prof = rollProfessionGift(v, true);
			if (!prof.isEmpty()) {
				dropGift(level, v, player, prof);
				return;
			}
		}
		if (st.heroPityCounter >= cfg.heroPityFailsBeforeBoost && RNG.nextFloat() < cfg.heroPityBoostedDiamondChance) {
			st.heroPityCounter = 0;
			dropGift(level, v, player, new ItemStack(Items.DIAMOND, randBetween(1, 2)));
			return;
		}
		int r = RNG.nextInt(100);
		if (r < 30) { st.heroPityCounter++; dropGift(level, v, player, new ItemStack(Items.EMERALD, randBetween(4, 8))); }
		else if (r < 50) { st.heroPityCounter++; dropGift(level, v, player, new ItemStack(Items.GOLDEN_CARROT, randBetween(4, 6))); }
		else if (r < 65) { st.heroPityCounter++; dropGift(level, v, player, new ItemStack(Items.IRON_INGOT, randBetween(4, 8))); }
		else if (r < 80) { st.heroPityCounter++; dropGift(level, v, player, new ItemStack(Items.GOLDEN_APPLE, 1)); }
		else if (r < 90) { st.heroPityCounter = 0; dropGift(level, v, player, new ItemStack(Items.DIAMOND, randBetween(1, 2))); }
		else if (r < 95) { st.heroPityCounter = 0; dropGift(level, v, player, new ItemStack(Items.ENCHANTED_BOOK, 1)); }
		else if (r < 98) {
			long now = System.currentTimeMillis();
			if (now - st.lastNetheriteJackpotTime >= cfg.netheriteJackpotCooldownMinutes * 60_000L) {
				st.lastNetheriteJackpotTime = now;
				st.heroPityCounter = 0;
				dropGift(level, v, player, new ItemStack(Items.NETHERITE_SCRAP, 1));
			} else {
				st.heroPityCounter = 0;
				dropGift(level, v, player, new ItemStack(Items.DIAMOND, 2));
			}
		} else {
			st.heroPityCounter = 0;
			dropGift(level, v, player, new ItemStack(Items.DIAMOND, 3));
			dropGift(level, v, player, new ItemStack(Items.EMERALD, 6));
		}
	}

	private static ItemStack rollProfessionGift(Villager v, boolean isHero) {
		var profKey = v.getVillagerData().profession().unwrapKey();
		if (profKey.isEmpty()) return ItemStack.EMPTY;
		var key = profKey.get();
		if (key.equals(VillagerProfession.TOOLSMITH) || key.equals(VillagerProfession.WEAPONSMITH) || key.equals(VillagerProfession.ARMORER)) {
			Item[] pool = isHero ? new Item[]{Items.COAL, Items.IRON_INGOT, Items.DIAMOND} : new Item[]{Items.COAL, Items.IRON_INGOT};
			return new ItemStack(pool[RNG.nextInt(pool.length)], 1);
		}
		if (key.equals(VillagerProfession.CLERIC)) {
			Item[] pool = {Items.REDSTONE, Items.LAPIS_LAZULI, Items.GLOWSTONE, Items.ENDER_PEARL};
			return new ItemStack(pool[RNG.nextInt(pool.length)], 1);
		}
		if (key.equals(VillagerProfession.FARMER)) {
			Item[] pool = {Items.GOLDEN_CARROT, Items.PUMPKIN_PIE, Items.EMERALD};
			return new ItemStack(pool[RNG.nextInt(pool.length)], 2);
		}
		if (key.equals(VillagerProfession.LIBRARIAN)) {
			Item[] pool = {Items.BOOKSHELF, Items.PAPER, Items.ENCHANTED_BOOK};
			return new ItemStack(pool[RNG.nextInt(pool.length)], 1);
		}
		return ItemStack.EMPTY;
	}

	private static void dropGift(ServerLevel level, Villager v, ServerPlayer player, ItemStack stack) {
		if (stack.isEmpty()) return;
		ItemEntity entity = new ItemEntity(level, v.getX(), v.getY() + 1.2, v.getZ(), stack);
		Vec3 dir = player.position().subtract(v.position()).normalize();
		entity.setDeltaMovement(dir.x * 0.25, 0.28, dir.z * 0.25);
		entity.setPickUpDelay(10);
		level.addFreshEntity(entity);
		level.sendParticles(ParticleTypes.HAPPY_VILLAGER, v.getX(), v.getY() + 1.6, v.getZ(), 8, 0.4, 0.3, 0.4, 0.05);
		level.playSound(null, v.blockPosition(), SoundEvents.EXPERIENCE_ORB_PICKUP, SoundSource.NEUTRAL, 0.5f, 1.3f);
	}
}
