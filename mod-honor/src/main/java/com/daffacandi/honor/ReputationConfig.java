package com.daffacandi.honor;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import net.fabricmc.loader.api.FabricLoader;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

public class ReputationConfig {
	private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
	private static final Path PATH = FabricLoader.getInstance().getConfigDir().resolve("reputation_config.json");
	private static ReputationConfig instance;

	public int minScore = -100;
	public int maxScore = 100;
	public int witnessRadiusBlocks = 20;

	// Point rules
	public int killHostileMin = 5;
	public int killHostileMax = 15;
	public int outlawPositiveBonus = 5;
	public int cureZombieVillagerPoints = 15;
	public int winRaidPoints = 25;
	public int fairTradeMin = 1;
	public int fairTradeMax = 2;
	public int tradeCooldownSeconds = 20;
	public int replantCropPoints = 1;
	public int replantCooldownSeconds = 3;
	public int replantDailyCap = 10;

	public int hitOnceMin = -5;
	public int hitOnceMax = -3;
	public int sweepAttackGraceSeconds = 2;
	public int hitRepeatedMin = -15;
	public int hitRepeatedMax = -10;
	public int killIronGolemPoints = -20;
	public int killVillagerMin = -35;
	public int killVillagerMax = -25;
	public int breakHouseBlockMin = -5;
	public int breakHouseBlockMax = -3;
	public int lootOrUnreplantedMin = -5;
	public int lootOrUnreplantedMax = -2;

	// Gift cooldowns (real-time minutes)
	public int respectedGiftCooldownMinutes = 10;
	public int heroGiftCooldownMinutes = 20;
	public int netheriteJackpotCooldownMinutes = 70;
	public int heroPityFailsBeforeBoost = 4;
	public float heroPityBoostedDiamondChance = 0.50f;
	public float professionOverrideChance = 0.30f;

	// Bounty & Recovery defaults
	public boolean uiBountyEnabled = true;
	public int bountyPointsPerEmerald = 3;
	public int bountyDailyEmeraldCap = 10;
	public int passiveRecoveryNoOffenseDays = 2;
	public int passiveRecoveryPointsPerDay = 5;
	public int truceSecondsAfterPay = 18;

	// Hero burdens & decay
	public float heroNegativePenaltyMultiplier = 1.75f;
	public int heroIdleDaysBeforeDecay = 3;
	public int heroDecayAboveScore = 75;
	public int heroDecayFloorScore = 60;
	public int minorNegativeDecayMin = -10;
	public int minorNegativeDecayMax = -1;

	public static ReputationConfig get() {
		if (instance == null) {
			instance = load();
		}
		return instance;
	}

	public static ReputationConfig reload() {
		instance = load();
		return instance;
	}

	private static ReputationConfig load() {
		try {
			if (Files.isRegularFile(PATH)) {
				ReputationConfig loaded = GSON.fromJson(Files.readString(PATH), ReputationConfig.class);
				if (loaded != null) {
					loaded.clamp();
					return loaded;
				}
			}
		} catch (Exception ignored) {
		}
		ReputationConfig def = new ReputationConfig();
		def.save();
		return def;
	}

	private void clamp() {
		witnessRadiusBlocks = Math.max(8, Math.min(48, witnessRadiusBlocks));
		bountyPointsPerEmerald = Math.max(1, Math.min(10, bountyPointsPerEmerald));
		bountyDailyEmeraldCap = Math.max(1, Math.min(32, bountyDailyEmeraldCap));
		heroNegativePenaltyMultiplier = Math.max(1.0f, Math.min(3.0f, heroNegativePenaltyMultiplier));
		respectedGiftCooldownMinutes = Math.max(1, respectedGiftCooldownMinutes);
		heroGiftCooldownMinutes = Math.max(1, heroGiftCooldownMinutes);
		netheriteJackpotCooldownMinutes = Math.max(10, netheriteJackpotCooldownMinutes);
	}

	public void save() {
		clamp();
		try {
			Files.createDirectories(PATH.getParent());
			Path tmp = PATH.resolveSibling(PATH.getFileName() + ".tmp");
			Files.writeString(tmp, GSON.toJson(this));
			try {
				Files.move(tmp, PATH, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
			} catch (IOException atomicEx) {
				Files.move(tmp, PATH, StandardCopyOption.REPLACE_EXISTING);
			}
		} catch (IOException ignored) {
		}
	}
}
