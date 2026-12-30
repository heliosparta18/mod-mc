package com.daffacandi.honor;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.reflect.TypeToken;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.monster.Witch;
import net.minecraft.world.entity.monster.illager.Evoker;
import net.minecraft.world.entity.monster.illager.Pillager;
import net.minecraft.world.entity.monster.illager.Vindicator;
import net.minecraft.world.entity.monster.skeleton.Skeleton;
import net.minecraft.world.entity.monster.skeleton.Stray;
import net.minecraft.world.entity.monster.spider.Spider;
import net.minecraft.world.entity.monster.zombie.Drowned;
import net.minecraft.world.entity.monster.zombie.Husk;
import net.minecraft.world.entity.monster.zombie.Zombie;
import net.minecraft.world.entity.npc.villager.Villager;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.AABB;

import java.io.IOException;
import java.lang.reflect.Type;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Manages Random Village Defense Events (Zombie Ambush, Sleep Interruption,
 * Pillager Patrol, Mini Raid, Village Assault), persistent per-village timers,
 * temporary truce, aggro window/cooldowns, and proximity gate.
 */
public final class VillageRandomEventManager {
	private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
	private static final Path VILLAGE_STATE_PATH = FabricLoader.getInstance().getConfigDir().resolve("honor_villages.json");
	private static final Type MAP_TYPE = new TypeToken<Map<String, VillageData>>() {}.getType();

	private static final long EVAL_INTERVAL_TICKS = 1200L; // 1 min
	private static final long MIN_EVENT_COOLDOWN_TICKS = 6000L; // 5 min
	private static final long MAX_EVENT_COOLDOWN_TICKS = 12000L; // 10 min
	private static final long AWAY_TIMEOUT_TICKS = 4800L; // 4 min (3-5 min range)
	private static final long GRACE_PERIOD_TICKS = 6000L; // 5 min
	public static final long AGGRO_WINDOW_TICKS = 1800L; // 1.5 min (1-2 min range)
	public static final long COOLDOWN_DISTRUSTED_TICKS = 4800L; // ~4 min
	public static final long COOLDOWN_OUTLAW_TICKS = 2400L; // ~2 min
	private static final double ACTIVE_ZONE_PAD = 20.0; // 16-24 blocks past village edge
	private static final int VICTORY_HONOR_BONUS = 18;
	private static final int VICTORY_HONOR_BONUS_ASSAULT = 28;
	private static final Set<UUID> ASSAULT_MOB_UUIDS = ConcurrentHashMap.newKeySet();

	public static boolean isAssaultMob(UUID uuid) {
		return uuid != null && ASSAULT_MOB_UUIDS.contains(uuid);
	}

	private static final Random RNG = new Random();
	private static final Map<String, VillageData> VILLAGE_DATA = new ConcurrentHashMap<>();
	private static final Map<String, ActiveEvent> ACTIVE_EVENTS = new ConcurrentHashMap<>();
	private static boolean loaded = false;

	private VillageRandomEventManager() {}

	public static class VillageData {
		public long lastEventTick = -12000L;
		public long aggroEndTick = 0L;
		public long aggroCooldownUntilTick = 0L;
		public long gracePeriodUntilTick = 0L;
		public long nextCooldownTicks = 8400L;
	}

	private static class ActiveEvent {
		final String villageKey;
		final ResourceKey<Level> dimension;
		final VillageEventType type;
		final ReputationManager.VillageBounds bounds;
		final BlockPos bellPos;
		final Set<UUID> spawnedUuids = new HashSet<>();
		final Set<UUID> notifiedPlayers = new HashSet<>();
		final Map<UUID, Integer> playerKills = new HashMap<>();
		int totalSpawned = 0;
		int killedByPlayerCount = 0;
		long playerAwaySinceTick = -1L;

		ActiveEvent(String villageKey, ResourceKey<Level> dimension, VillageEventType type,
					ReputationManager.VillageBounds bounds, BlockPos bellPos) {
			this.villageKey = villageKey;
			this.dimension = dimension;
			this.type = type;
			this.bounds = bounds;
			this.bellPos = bellPos;
		}
	}

	public static String villageKey(BlockPos pos) {
		return (pos.getX() >> 5) + ":" + (pos.getZ() >> 5);
	}

	private static void ensureLoaded() {
		if (loaded) return;
		loaded = true;
		try {
			if (Files.isRegularFile(VILLAGE_STATE_PATH)) {
				Map<String, VillageData> parsed = GSON.fromJson(Files.readString(VILLAGE_STATE_PATH), MAP_TYPE);
				if (parsed != null) VILLAGE_DATA.putAll(parsed);
			}
		} catch (Exception ignored) {
		}
	}

	public static VillageData getData(String key) {
		ensureLoaded();
		return VILLAGE_DATA.computeIfAbsent(key, k -> new VillageData());
	}

	public static void saveAll() {
		ensureLoaded();
		try {
			Files.createDirectories(VILLAGE_STATE_PATH.getParent());
			Path tmp = VILLAGE_STATE_PATH.resolveSibling(VILLAGE_STATE_PATH.getFileName() + ".tmp");
			Files.writeString(tmp, GSON.toJson(VILLAGE_DATA));
			try {
				Files.move(tmp, VILLAGE_STATE_PATH, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
			} catch (IOException ex) {
				Files.move(tmp, VILLAGE_STATE_PATH, StandardCopyOption.REPLACE_EXISTING);
			}
		} catch (IOException ignored) {
		}
	}

	public static boolean isTruceOrGraceActive(String villageKey, long worldTime) {
		if (ACTIVE_EVENTS.containsKey(villageKey)) return true;
		VillageData d = getData(villageKey);
		return worldTime < d.gracePeriodUntilTick;
	}

	public static boolean isAggroOnCooldown(String villageKey, long worldTime) {
		VillageData d = getData(villageKey);
		return worldTime < d.aggroCooldownUntilTick;
	}

	/** Starts aggro window if not running; returns true when window expires right now. */
	public static boolean checkAggroWindow(String villageKey, long worldTime, ReputationTier tier) {
		VillageData d = getData(villageKey);
		if (d.aggroEndTick <= 0L) {
			d.aggroEndTick = worldTime + AGGRO_WINDOW_TICKS;
			return false;
		}
		if (worldTime >= d.aggroEndTick) {
			startAggroCooldown(villageKey, worldTime, tier);
			return true;
		}
		return false;
	}

	public static void startAggroCooldown(String villageKey, long worldTime, ReputationTier tier) {
		VillageData d = getData(villageKey);
		d.aggroEndTick = 0L;
		long cd = (tier == ReputationTier.OUTLAW) ? COOLDOWN_OUTLAW_TICKS : COOLDOWN_DISTRUSTED_TICKS;
		d.aggroCooldownUntilTick = worldTime + cd;
		saveAll();
	}

	public static void onServerTick(MinecraftServer server) {
		long tick = server.overworld().getGameTime();

		// Perimeter lock every 10 ticks & proximity gate every 20 ticks for active events
		if (tick % 10L == 0L && !ACTIVE_EVENTS.isEmpty()) {
			tickActiveEvents(server, tick % 20L == 0L);
		}

		// Lightweight random event evaluation every 1200 ticks (1 minute)
		if (tick % EVAL_INTERVAL_TICKS != 0L) return;
		for (ServerPlayer player : server.getPlayerList().getPlayers()) {
			if (!(player.level() instanceof ServerLevel level)) continue;
			if (player.isSpectator()) continue;
			tryTriggerRandomEvent(level, player, tick);
		}
	}

	private static void tryTriggerRandomEvent(ServerLevel level, ServerPlayer player, long worldTime) {
		List<Villager> villagers = level.getEntitiesOfClass(Villager.class,
				player.getBoundingBox().inflate(24.0), LivingEntity::isAlive);
		if (villagers.isEmpty()) return;

		String key = villageKey(player.blockPosition());
		if (ACTIVE_EVENTS.containsKey(key)) return;
		if (level.isRaided(player.blockPosition())) return;

		VillageData d = getData(key);
		long elapsed = Math.max(0L, worldTime - d.lastEventTick);
		if (elapsed < d.nextCooldownTicks) return;

		// Light chance per minute once off cooldown
		if (RNG.nextFloat() >= 0.45f) return;

		boolean isNight = (level.getDayTime() % 24000L) >= 12500L;
		VillageEventType chosen;
		if (RNG.nextFloat() < 0.16f) {
			chosen = VillageEventType.VILLAGE_ASSAULT; // Rare inside-village assault
		} else if (isNight) {
			chosen = RNG.nextFloat() < 0.72f ? VillageEventType.ZOMBIE_AMBUSH : VillageEventType.MINI_RAID;
		} else {
			chosen = RNG.nextFloat() < 0.75f ? VillageEventType.PILLAGER_PATROL : VillageEventType.MINI_RAID;
		}
		startEvent(level, player.blockPosition(), chosen);
	}

	/**
	 * Sleep Interruption hook (~25% chance when sleeping in a village off cooldown).
	 * Returns true if the player was woken up and event started.
	 */
	public static boolean tryStartSleepInterruption(ServerPlayer player, BlockPos bedPos) {
		if (!(player.level() instanceof ServerLevel level)) return false;
		List<Villager> villagers = level.getEntitiesOfClass(Villager.class,
				new AABB(bedPos).inflate(20.0), LivingEntity::isAlive);
		if (villagers.isEmpty()) return false;

		String key = villageKey(bedPos);
		if (ACTIVE_EVENTS.containsKey(key) || level.isRaided(bedPos)) return false;

		VillageData d = getData(key);
		long worldTime = level.getGameTime();
		if (Math.max(0L, worldTime - d.lastEventTick) < d.nextCooldownTicks) return false;
		if (RNG.nextFloat() >= 0.25f) return false;

		level.getServer().execute(() -> {
			if (player.isSleeping()) player.stopSleeping();
		});
		startEvent(level, bedPos, VillageEventType.SLEEP_INTERRUPTION);
		return true;
	}

	/**
	 * Starts a village defense event (shared by natural scheduler and sleep hook).
	 */
	public static boolean startEvent(ServerLevel level, BlockPos nearPos, VillageEventType forcedType) {
		List<Villager> villagers = level.getEntitiesOfClass(Villager.class,
				new AABB(nearPos).inflate(26.0), LivingEntity::isAlive);
		if (villagers.isEmpty()) {
			return false;
		}

		long worldTime = level.getGameTime();
		ReputationManager.VillageBounds bounds = ReputationManager.getVillageBoundsPublic(level, nearPos, villagers, System.currentTimeMillis());
		String key = villageKey(BlockPos.containing(bounds.centerX(), nearPos.getY(), bounds.centerZ()));

		// Clean up any existing event in this village first (no stacking)
		if (ACTIVE_EVENTS.containsKey(key)) {
			discardEvent(level, key, false);
		}

		VillageEventType type = (forcedType == null || forcedType == VillageEventType.NONE)
				? pickRandomEventType()
				: forcedType;

		BlockPos bellPos = ReputationManager.findNearestBellPublic(level, nearPos, 24);
		ActiveEvent ev = new ActiveEvent(key, level.dimension(), type, bounds, bellPos);

		// Spawn validated mobs around village edge (max 2-6 mobs, max 10 attempts each)
		List<Mob> spawned = spawnMobsForEvent(level, ev);
		if (spawned.isEmpty()) {
			return false;
		}
		for (Mob m : spawned) {
			ev.spawnedUuids.add(m.getUUID());
			if (type == VillageEventType.VILLAGE_ASSAULT) {
				ASSAULT_MOB_UUIDS.add(m.getUUID());
			}
		}
		ev.totalSpawned = spawned.size();
		ACTIVE_EVENTS.put(key, ev);

		// Update persistent cooldown timer
		VillageData d = getData(key);
		d.lastEventTick = worldTime;
		d.nextCooldownTicks = MIN_EVENT_COOLDOWN_TICKS + RNG.nextInt((int) (MAX_EVENT_COOLDOWN_TICKS - MIN_EVENT_COOLDOWN_TICKS) + 1);
		saveAll();

		// Play natural village bell + zombie ambient when relevant
		BlockPos audioPos = (bellPos != null) ? bellPos : nearPos;
		level.playSound(null, audioPos, SoundEvents.BELL_BLOCK, SoundSource.BLOCKS, 1.4f, 1.0f);
		if (bellPos != null) {
			level.blockEvent(bellPos, net.minecraft.world.level.block.Blocks.BELL, 1, 0);
		}
		if (type == VillageEventType.ZOMBIE_AMBUSH || type == VillageEventType.SLEEP_INTERRUPTION) {
			level.playSound(null, audioPos, SoundEvents.ZOMBIE_AMBIENT, SoundSource.HOSTILE, 1.1f, 0.9f);
		}

		// Notify players in active zone 1x & trigger temporary truce for Distrusted/Outlaw
		List<ServerPlayer> zonePlayers = getPlayersInActiveZone(level, bounds);
		boolean allowInside = (type == VillageEventType.VILLAGE_ASSAULT);
		for (Mob m : spawned) {
			assignEventTarget(level, m, bounds, zonePlayers, villagers, allowInside);
		}
		for (ServerPlayer sp : zonePlayers) {
			ReputationManager.clearAttackersForPlayer(level, sp.getUUID());
			if (ev.notifiedPlayers.add(sp.getUUID())) {
				ReputationTier tier = ReputationTier.fromScore(ReputationManager.get(sp.getUUID()).honorScore);
				ServerPlayNetworking.send(sp, new HonorNetworking.VillageEventBannerPayload(
						(byte) type.ordinal(), (byte) tier.ordinal(), false, type.bannerText
				));
			}
		}

		return true;
	}

	private static VillageEventType pickRandomEventType() {
		VillageEventType[] pool = {
				VillageEventType.ZOMBIE_AMBUSH,
				VillageEventType.SLEEP_INTERRUPTION,
				VillageEventType.PILLAGER_PATROL,
				VillageEventType.MINI_RAID,
				VillageEventType.VILLAGE_ASSAULT
		};
		return pool[RNG.nextInt(pool.length)];
	}

	private static List<Mob> spawnMobsForEvent(ServerLevel level, ActiveEvent ev) {
		List<Mob> out = new ArrayList<>();
		int total = switch (ev.type) {
			case ZOMBIE_AMBUSH -> 3 + RNG.nextInt(4);      // 3-6
			case SLEEP_INTERRUPTION -> 3 + RNG.nextInt(3); // 3-5
			case PILLAGER_PATROL -> 2 + RNG.nextInt(3);    // 2-4
			case MINI_RAID -> 3 + RNG.nextInt(2);          // 3-4
			case VILLAGE_ASSAULT -> 4 + RNG.nextInt(3);    // 4-6
			default -> 0;
		};

		for (int i = 0; i < total; i++) {
			BlockPos pos = findSafeEdgeSpawn(level, ev.bounds);
			if (pos == null) continue;
			Mob mob = createVariedMob(level, ev.type, i);
			if (mob == null) continue;
			mob.setPos(pos.getX() + 0.5, pos.getY(), pos.getZ() + 0.5);
			mob.setPersistenceRequired();
			level.addFreshEntity(mob);
			out.add(mob);
		}
		return out;
	}

	private static Mob createVariedMob(ServerLevel level, VillageEventType type, int idx) {
		if (type == VillageEventType.ZOMBIE_AMBUSH || type == VillageEventType.SLEEP_INTERRUPTION) {
			return switch (RNG.nextInt(6)) {
				case 0 -> new Zombie(EntityType.ZOMBIE, level);
				case 1 -> new Husk(EntityType.HUSK, level);
				case 2 -> new Drowned(EntityType.DROWNED, level);
				case 3 -> {
					Skeleton sk = new Skeleton(EntityType.SKELETON, level);
					sk.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(Items.BOW));
					yield sk;
				}
				case 4 -> {
					Stray st = new Stray(EntityType.STRAY, level);
					st.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(Items.BOW));
					yield st;
				}
				default -> new Spider(EntityType.SPIDER, level);
			};
		}
		if (type == VillageEventType.PILLAGER_PATROL) {
			if (idx == 0 || RNG.nextFloat() < 0.65f) {
				return createArmedPillager(level);
			}
			return RNG.nextBoolean() ? createArmedVindicator(level) : new Witch(EntityType.WITCH, level);
		}
		if (type == VillageEventType.MINI_RAID) {
			if (idx == 0) return createArmedPillager(level);
			if (idx == 1) return createArmedVindicator(level);
			float r = RNG.nextFloat();
			if (r < 0.40f) return createArmedPillager(level);
			if (r < 0.65f) return new Witch(EntityType.WITCH, level);
			if (r < 0.85f) {
				Skeleton sk = new Skeleton(EntityType.SKELETON, level);
				sk.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(Items.BOW));
				return sk;
			}
			return new Evoker(EntityType.EVOKER, level);
		}
		if (type == VillageEventType.VILLAGE_ASSAULT) {
			if (idx == 0) return createArmedPillager(level);
			if (idx == 1) return createArmedVindicator(level);
			return switch (RNG.nextInt(5)) {
				case 0 -> createArmedPillager(level);
				case 1 -> createArmedVindicator(level);
				case 2 -> new Witch(EntityType.WITCH, level);
				case 3 -> new Husk(EntityType.HUSK, level);
				default -> {
					Skeleton sk = new Skeleton(EntityType.SKELETON, level);
					sk.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(Items.BOW));
					yield sk;
				}
			};
		}
		return null;
	}

	private static Pillager createArmedPillager(ServerLevel level) {
		Pillager p = new Pillager(EntityType.PILLAGER, level);
		p.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(Items.CROSSBOW));
		p.setDropChance(EquipmentSlot.MAINHAND, 0.0f);
		return p;
	}

	private static Vindicator createArmedVindicator(ServerLevel level) {
		Vindicator v = new Vindicator(EntityType.VINDICATOR, level);
		v.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(Items.IRON_AXE));
		v.setDropChance(EquipmentSlot.MAINHAND, 0.0f);
		return v;
	}

	private static void assignEventTarget(ServerLevel level, Mob mob, ReputationManager.VillageBounds bounds,
										  List<ServerPlayer> players, List<Villager> villagers, boolean allowInside) {
		// Prevent perimeter-locked event mobs from targeting villagers deep inside the village
		LivingEntity cur = mob.getTarget();
		if (!allowInside && cur instanceof Villager && !bounds.isOutsideLeash(cur.getX(), cur.getZ(), 0.0)) {
			mob.setTarget(null);
			cur = null;
		}
		if (cur != null && cur.isAlive()) return;

		LivingEntity best = null;
		double bestDistSq = Double.MAX_VALUE;
		for (ServerPlayer sp : players) {
			if (sp.isCreative() || sp.isSpectator() || !sp.isAlive()) continue;
			double d = mob.distanceToSqr(sp);
			if (d < bestDistSq) { bestDistSq = d; best = sp; }
		}
		if (best == null) {
			for (Villager v : villagers) {
				if (!v.isAlive()) continue;
				if (!allowInside && !bounds.isOutsideLeash(v.getX(), v.getZ(), -1.5)) continue;
				double d = mob.distanceToSqr(v);
				if (d < bestDistSq) { bestDistSq = d; best = v; }
			}
		}
		if (best != null) {
			mob.setTarget(best);
			if (allowInside || bounds.isOutsideLeash(best.getX(), best.getZ(), 0.0)) {
				mob.getNavigation().moveTo(best, allowInside ? 1.05 : 1.0);
			}
		}
	}

	private static void enforcePerimeter(ServerLevel level, Mob mob, ReputationManager.VillageBounds b) {
		double mx = mob.getX();
		double mz = mob.getZ();
		if (b.isOutsideLeash(mx, mz, 0.5)) return;

		// Calculate penetration depth inside the village bounds
		double dLeft = mx - b.minX();
		double dRight = b.maxX() - mx;
		double dTop = mz - b.minZ();
		double dBot = b.maxZ() - mz;
		double depth = Math.min(Math.min(dLeft, dRight), Math.min(dTop, dBot));

		mob.getNavigation().stop();
		if (mob.getTarget() instanceof Villager) {
			mob.setTarget(null);
		}

		double dx = mx - b.centerX();
		double dz = mz - b.centerZ();
		double len = Math.sqrt(dx * dx + dz * dz);
		double nx = len > 0.001 ? dx / len : 1.0;
		double nz = len > 0.001 ? dz / len : 0.0;

		if (depth > 3.5) {
			// Short safe snap right outside the nearest village edge
			double tx = mx, tz = mz;
			if (depth == dLeft) tx = b.minX() - 2.5;
			else if (depth == dRight) tx = b.maxX() + 2.5;
			else if (depth == dTop) tz = b.minZ() - 2.5;
			else tz = b.maxZ() + 2.5;
			int ix = (int) Math.floor(tx);
			int iz = (int) Math.floor(tz);
			int topY = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, ix, iz);
			BlockPos safe = new BlockPos(ix, topY, iz);
			if (level.getBlockState(safe.below()).blocksMotion()
					&& !level.getBlockState(safe).blocksMotion()) {
				mob.teleportTo(safe.getX() + 0.5, safe.getY(), safe.getZ() + 0.5);
				return;
			}
		}

		// Gentle outward pushback to hold mob outside the village perimeter
		mob.push(nx * 0.28, 0.04, nz * 0.28);
		mob.hurtMarked = true;
	}

	private static BlockPos findSafeEdgeSpawn(ServerLevel level, ReputationManager.VillageBounds b) {
		for (int attempt = 0; attempt < 10; attempt++) {
			int side = RNG.nextInt(4);
			double dist = 6.0 + RNG.nextDouble() * 6.0; // Strictly 6-12 blocks outside village edge
			double x, z;
			if (side == 0) { x = b.minX() - dist; z = lerp(b.minZ(), b.maxZ(), RNG.nextDouble()); }
			else if (side == 1) { x = b.maxX() + dist; z = lerp(b.minZ(), b.maxZ(), RNG.nextDouble()); }
			else if (side == 2) { z = b.minZ() - dist; x = lerp(b.minX(), b.maxX(), RNG.nextDouble()); }
			else { z = b.maxZ() + dist; x = lerp(b.minX(), b.maxX(), RNG.nextDouble()); }

			int ix = (int) Math.floor(x);
			int iz = (int) Math.floor(z);
			if (!b.isOutsideLeash(ix, iz, 4.0)) continue; // Guarantee spawn is outside village box
			int topY = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, ix, iz);
			BlockPos foot = new BlockPos(ix, topY, iz);
			BlockPos below = foot.below();
			if (!level.getBlockState(below).blocksMotion()) continue;
			if (level.getBlockState(below).getFluidState().is(FluidTags.LAVA)
					|| level.getBlockState(below).getFluidState().is(FluidTags.WATER)) continue;
			if (level.getBlockState(foot).blocksMotion() || level.getBlockState(foot.above()).blocksMotion()) continue;
			return foot;
		}
		return null;
	}

	private static double lerp(double a, double b, double t) {
		return a + (b - a) * t;
	}

	private static List<ServerPlayer> getPlayersInActiveZone(ServerLevel level, ReputationManager.VillageBounds b) {
		List<ServerPlayer> list = new ArrayList<>();
		for (ServerPlayer sp : level.players()) {
			if (!b.isOutsideLeash(sp.getX(), sp.getZ(), ACTIVE_ZONE_PAD)) {
				list.add(sp);
			}
		}
		return list;
	}

	private static void tickActiveEvents(MinecraftServer server, boolean runProximityGate) {
		long worldTime = server.overworld().getGameTime();
		Iterator<Map.Entry<String, ActiveEvent>> it = ACTIVE_EVENTS.entrySet().iterator();
		while (it.hasNext()) {
			var entry = it.next();
			ActiveEvent ev = entry.getValue();
			ServerLevel level = server.getLevel(ev.dimension);
			if (level == null) {
				it.remove();
				continue;
			}
			worldTime = level.getGameTime();

			// Enforce outer village perimeter lock every 10 ticks (exempt VILLAGE_ASSAULT)
			if (ev.type != VillageEventType.VILLAGE_ASSAULT) {
				for (UUID uuid : ev.spawnedUuids) {
					Entity e = level.getEntity(uuid);
					if (e instanceof Mob m && m.isAlive()) {
						enforcePerimeter(level, m, ev.bounds);
					}
				}
			}
			if (!runProximityGate) continue;

			// Prune dead/removed entities
			ev.spawnedUuids.removeIf(uuid -> {
				Entity e = level.getEntity(uuid);
				if (e == null || !e.isAlive()) {
					ASSAULT_MOB_UUIDS.remove(uuid);
					return true;
				}
				return false;
			});

			if (ev.spawnedUuids.isEmpty()) {
				it.remove();
				finishEvent(level, ev, worldTime);
				continue;
			}

			List<ServerPlayer> nearby = getPlayersInActiveZone(level, ev.bounds);
			if (nearby.isEmpty()) {
				if (ev.playerAwaySinceTick < 0L) ev.playerAwaySinceTick = worldTime;
				// Hold mobs passive while player is away so village isn't destroyed unseen
				for (UUID uuid : ev.spawnedUuids) {
					Entity e = level.getEntity(uuid);
					if (e instanceof Mob m) {
						m.setTarget(null);
						m.getNavigation().stop();
					}
				}
				if (Math.max(0L, worldTime - ev.playerAwaySinceTick) >= AWAY_TIMEOUT_TICKS) {
					it.remove();
					notifyStopBacksound(level, ev);
					discardRemainingMobs(level, ev);
				}
			} else {
				ev.playerAwaySinceTick = -1L;
				// Re-engage idle mobs (VILLAGE_ASSAULT allowed inside village)
				boolean allowInside = (ev.type == VillageEventType.VILLAGE_ASSAULT);
				AABB vBox = new AABB(ev.bounds.minX(), -64, ev.bounds.minZ(), ev.bounds.maxX(), 320, ev.bounds.maxZ());
				List<Villager> vList = level.getEntitiesOfClass(Villager.class, vBox, LivingEntity::isAlive);
				for (UUID uuid : ev.spawnedUuids) {
					Entity e = level.getEntity(uuid);
					if (e instanceof Mob m && m.isAlive()) {
						assignEventTarget(level, m, ev.bounds, nearby, vList, allowInside);
					}
				}
				// Notify newly arriving players in zone once
				for (ServerPlayer sp : nearby) {
					ReputationManager.clearAttackersForPlayer(level, sp.getUUID());
					if (ev.notifiedPlayers.add(sp.getUUID())) {
						ReputationTier tier = ReputationTier.fromScore(ReputationManager.get(sp.getUUID()).honorScore);
						ServerPlayNetworking.send(sp, new HonorNetworking.VillageEventBannerPayload(
								(byte) ev.type.ordinal(), (byte) tier.ordinal(), false, ev.type.bannerText
						));
					}
				}
			}
		}
	}

	public static void onEntityDeath(ServerLevel level, LivingEntity entity, DamageSource source) {
		if (ACTIVE_EVENTS.isEmpty()) return;
		UUID deadId = entity.getUUID();
		ASSAULT_MOB_UUIDS.remove(deadId);
		for (ActiveEvent ev : new ArrayList<>(ACTIVE_EVENTS.values())) {
			if (!ev.spawnedUuids.remove(deadId)) continue;
			if (source.getEntity() instanceof ServerPlayer sp) {
				ev.killedByPlayerCount++;
				ev.playerKills.merge(sp.getUUID(), 1, Integer::sum);
			}
			if (ev.spawnedUuids.isEmpty()) {
				ACTIVE_EVENTS.remove(ev.villageKey);
				finishEvent(level, ev, level.getGameTime());
			}
			return;
		}
	}

	private static void finishEvent(ServerLevel level, ActiveEvent ev, long worldTime) {
		boolean majorityByPlayers = ev.totalSpawned > 0 && ev.killedByPlayerCount * 2 >= ev.totalSpawned;
		if (!majorityByPlayers) {
			notifyStopBacksound(level, ev);
			return;
		}

		VillageData d = getData(ev.villageKey);
		d.gracePeriodUntilTick = worldTime + GRACE_PERIOD_TICKS;
		saveAll();

		int cx = (int) Math.floor(ev.bounds.centerX());
		int cz = (int) Math.floor(ev.bounds.centerZ());
		int fallbackY = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, cx, cz);
		BlockPos bellPos = ev.bellPos != null ? ev.bellPos : new BlockPos(cx, fallbackY, cz);
		level.playSound(null, bellPos, SoundEvents.BELL_BLOCK, SoundSource.BLOCKS, 0.7f, 1.15f);

		// Spawn gentle happy particles on nearby villagers
		AABB box = new AABB(ev.bounds.minX(), -64, ev.bounds.minZ(), ev.bounds.maxX(), 320, ev.bounds.maxZ());
		for (Villager v : level.getEntitiesOfClass(Villager.class, box, LivingEntity::isAlive)) {
			level.sendParticles(ParticleTypes.HAPPY_VILLAGER, v.getX(), v.getY() + 1.8, v.getZ(), 2, 0.25, 0.2, 0.25, 0.02);
		}

		// Reward participating players + send Victory banner 1x
		int bonus = (ev.type == VillageEventType.VILLAGE_ASSAULT) ? VICTORY_HONOR_BONUS_ASSAULT : VICTORY_HONOR_BONUS;
		for (UUID pid : ev.playerKills.keySet()) {
			ServerPlayer sp = level.getServer().getPlayerList().getPlayer(pid);
			if (sp == null) continue;
			ReputationManager.addHonor(sp, bonus, false, false, "Membela desa dari serangan");
			ReputationTier tier = ReputationTier.fromScore(ReputationManager.get(pid).honorScore);
			ServerPlayNetworking.send(sp, new HonorNetworking.VillageEventBannerPayload(
					(byte) ev.type.ordinal(), (byte) tier.ordinal(), true, "Desa Aman: Reputasi Meningkat"
			));
		}
		if (ev.playerKills.isEmpty()) {
			notifyStopBacksound(level, ev);
		}
	}

	private static void discardEvent(ServerLevel level, String key, boolean unused) {
		ActiveEvent ev = ACTIVE_EVENTS.remove(key);
		if (ev != null) {
			notifyStopBacksound(level, ev);
			discardRemainingMobs(level, ev);
		}
	}

	private static void notifyStopBacksound(ServerLevel level, ActiveEvent ev) {
		HonorNetworking.VillageEventBannerPayload stopPkt = new HonorNetworking.VillageEventBannerPayload(
				(byte) 0, (byte) 0, false, ""
		);
		for (UUID pid : ev.notifiedPlayers) {
			ServerPlayer sp = level.getServer().getPlayerList().getPlayer(pid);
			if (sp != null) {
				ServerPlayNetworking.send(sp, stopPkt);
			}
		}
	}

	private static void discardRemainingMobs(ServerLevel level, ActiveEvent ev) {
		for (UUID uuid : ev.spawnedUuids) {
			ASSAULT_MOB_UUIDS.remove(uuid);
			Entity e = level.getEntity(uuid);
			if (e != null) e.discard();
		}
		ev.spawnedUuids.clear();
		ev.notifiedPlayers.clear();
	}

	public static void onPlayerDisconnect(UUID playerId) {
		for (ActiveEvent ev : ACTIVE_EVENTS.values()) {
			ev.notifiedPlayers.remove(playerId);
		}
	}

	public static void cleanupAll() {
		saveAll();
		ACTIVE_EVENTS.clear();
		ASSAULT_MOB_UUIDS.clear();
	}
}
