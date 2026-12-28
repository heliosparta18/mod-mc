package com.daffacandi.honor;

import java.util.ArrayList;
import java.util.List;

public class PlayerReputationState {
	public int honorScore = 0;
	public long lastGiftTimeRespected = 0L;
	public long lastGiftTimeHero = 0L;
	public long lastNetheriteJackpotTime = 0L;
	public int heroPityCounter = 0;
	public int dailyBountyPaidToday = 0;
	public long lastBountyResetDay = 0L;
	public long lastActionTime = 0L;
	public long lastOffenseTime = 0L;
	public long lastPositiveVillageInteractionDay = 0L;
	public long truceUntilTick = 0L;
	public boolean milestoneHero60Claimed = false;
	public boolean milestoneHero100Claimed = false;
	public int highestScore = 0;
	public int lowestScore = 0;
	public int cureCount = 0;
	public int defenseCount = 0;
	public int lootCount = 0;
	public int attackCount = 0;
	public List<String> actionLog = new ArrayList<>();

	// Transient anti-exploit runtime cooldowns (not persisted)
	public transient long lastTradePointMs = 0L;
	public transient long lastVillagerHitMs = 0L;
	public transient int recentHitCount = 0;
	public transient long lastBlockBreakMs = 0L;
	public transient long lastDecayDayChecked = -1L;
	public transient long lastHostileKillMs = 0L;
	public transient int recentHostileCount = 0;
	public transient long witnessAlertUntilMs = 0L;
	public transient long lastGolemHitMs = 0L;
	public transient long lastBellRingMs = 0L;
	public transient long lastDoorSlamMs = 0L;
	public transient long lastCatHissMs = 0L;
	public transient boolean creativeAggroNoteShown = false;

	public String dynamicSubtitle(ReputationTier tier) {
		int max = Math.max(Math.max(cureCount, defenseCount), Math.max(lootCount, attackCount));
		if (max >= 2) {
			if (cureCount == max) return "Tabib Desa";
			if (defenseCount == max) return "Pelindung Gerbang";
			if (lootCount == max) return "Maling Kampung";
			if (attackCount == max) return "Pembuat Onar";
		}
		return tier.subtitle;
	}

	public void pushLog(int delta, String reason) {
		if (actionLog == null) actionLog = new ArrayList<>();
		String sign = delta > 0 ? "+" : "";
		actionLog.add(0, sign + delta + " " + reason);
		while (actionLog.size() > 8) {
			actionLog.remove(actionLog.size() - 1);
		}
	}

	public String joinedLog() {
		if (actionLog == null || actionLog.isEmpty()) return "";
		return String.join("|", actionLog);
	}

	public void clamp() {
		honorScore = Math.max(-100, Math.min(100, honorScore));
		heroPityCounter = Math.max(0, heroPityCounter);
		dailyBountyPaidToday = Math.max(0, dailyBountyPaidToday);
		if (actionLog == null) actionLog = new ArrayList<>();
		while (actionLog.size() > 8) {
			actionLog.remove(actionLog.size() - 1);
		}
	}
}
