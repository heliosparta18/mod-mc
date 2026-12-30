package com.daffacandi.honor.client;

import com.daffacandi.honor.HonorMod;
import com.daffacandi.honor.ModSounds;
import com.daffacandi.honor.ReputationTier;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.resources.Identifier;

/**
 * KOF '97 inspired 6-layer event notification banner anchored at top_center.
 * Uses crisp 2D pixel-art PNG textures, beveled panel geometry, tier-specific
 * palettes, and a scissor-clipped diagonal sword-shine sweep ("Sringg").
 */
public final class EventBannerHudRenderer {
	private static final long INTRO_MS = 400L;
	private static final long HOLD_MS = 7000L;
	private static final long OUTRO_MS = 400L;
	private static final long TOTAL_MS = INTRO_MS + HOLD_MS + OUTRO_MS; // 7800ms (7.0s idle)
	private static final long SWEEP_MS = 420L;

	private static final Identifier CREST_OUTLAW = id("textures/gui/banners/crest_outlaw.png");
	private static final Identifier CREST_DISTRUSTED = id("textures/gui/banners/crest_distrusted.png");
	private static final Identifier CREST_TRUSTED = id("textures/gui/banners/crest_trusted.png");
	private static final Identifier CREST_HERO = id("textures/gui/banners/crest_hero.png");
	private static final Identifier AURA_SMOKE = id("textures/gui/banners/aura_smoke.png");
	private static final Identifier AURA_FLAME = id("textures/gui/banners/aura_flame_dark.png");
	private static final Identifier AURA_SPARKLE = id("textures/gui/banners/aura_sparkle.png");

	private static String text = "";
	private static ReputationTier tier = ReputationTier.NEUTRAL;
	private static boolean isVictory = false;
	private static long startMs = 0L;
	private static boolean shineSoundPlayed = false;

	// KOF '97 MLBB Outlaw village entry banner state
	private static String outlawTitle = "";
	private static String outlawSub = "";
	private static long outlawStartMs = 0L;
	private static boolean outlawSoundPlayed = false;
	private static final long OUTLAW_ENTER_MS = 400L;
	private static final long OUTLAW_HOLD_MS = 7000L;
	private static final long OUTLAW_EXIT_MS = 400L;
	private static final long OUTLAW_TOTAL_MS = OUTLAW_ENTER_MS + OUTLAW_HOLD_MS + OUTLAW_EXIT_MS; // 7800ms (7.0s idle)
	private static final long OUTLAW_SWEEP_DELAY_MS = 180L;
	private static final long OUTLAW_SWEEP_MS = 420L;

	private EventBannerHudRenderer() {}

	private static Identifier id(String path) {
		return Identifier.fromNamespaceAndPath(HonorMod.MOD_ID, path);
	}

	public static void show(int eventOrdinal, int tierOrdinal, boolean victory, String msg) {
		ReputationTier[] tiers = ReputationTier.values();
		tier = (tierOrdinal >= 0 && tierOrdinal < tiers.length) ? tiers[tierOrdinal] : ReputationTier.NEUTRAL;
		isVictory = victory;
		text = (msg == null || msg.isEmpty())
				? (victory ? "Desa Aman: Reputasi Meningkat" : "Peringatan Desa!")
				: msg.replace('\u2014', ':');
		startMs = System.currentTimeMillis();
		shineSoundPlayed = false;
	}

	public static void showOutlawEntry(String title, String subtitle) {
		outlawTitle = (title == null || title.isEmpty()) ? "BURONAN DESA" : title;
		outlawSub = (subtitle == null || subtitle.isEmpty()) ? "WILAYAH INI MENOLAKMU" : subtitle;
		outlawStartMs = System.currentTimeMillis();
		outlawSoundPlayed = false;
		HonorNotifAudio.playLowHonor();
	}

	public static boolean isActive() {
		long now = System.currentTimeMillis();
		return (startMs > 0L && !text.isEmpty() && (now - startMs) < TOTAL_MS)
				|| (outlawStartMs > 0L && !outlawTitle.isEmpty() && (now - outlawStartMs) < OUTLAW_TOTAL_MS);
	}

	public static void reset() {
		startMs = 0L;
		text = "";
		shineSoundPlayed = false;
		outlawStartMs = 0L;
		outlawTitle = "";
		outlawSub = "";
		outlawSoundPlayed = false;
	}

	public static void render(GuiGraphics g, DeltaTracker tracker) {
		Minecraft mc = Minecraft.getInstance();
		if (mc.options.hideGui || mc.font == null) return;
		if (outlawStartMs > 0L && !outlawTitle.isEmpty()) {
			renderOutlawEntry(g, mc);
		}
		if (startMs <= 0L || text.isEmpty()) return;

		long elapsed = System.currentTimeMillis() - startMs;
		if (elapsed >= TOTAL_MS) {
			startMs = 0L;
			text = "";
			shineSoundPlayed = false;
			return;
		}
		if (!shineSoundPlayed) {
			shineSoundPlayed = true;
			if (!isVictory) HonorNotifAudio.playWarEvent();
			else HonorNotifAudio.playHighHonor();
		}
		HonorUiConfig.LayoutEntry eLay = HonorUiConfig.get().layout(HonorUiConfig.SLOT_EVENT_BANNER);
		ReputationTier effTier = isVictory ? ReputationTier.RESPECTED : tier;
		HonorThemeRegistry.ThemeDef def = HonorThemeRegistry.resolve(effTier);
		int acc = HonorThemeRegistry.resolveAccent(effTier);
		int bw = HonorHudOverlay.computeNotifBoxWidth(mc.font, text, def.crest() != null);
		int scaledW = Math.round(bw * eLay.scale);
		int scaledH = Math.round(28 * eLay.scale);
		int bx = Math.clamp(eLay.posX, 0, Math.max(0, g.guiWidth() - scaledW));
		int by = Math.clamp(eLay.posY, 0, Math.max(0, g.guiHeight() - scaledH));
		HonorCinematicFx.renderBanner(g, mc.font, bx, by, eLay.scale, def, acc, effTier, text, !isVictory, elapsed, TOTAL_MS);
	}

	private static void renderOutlawEntry(GuiGraphics g, Minecraft mc) {
		long elapsed = System.currentTimeMillis() - outlawStartMs;
		if (elapsed >= OUTLAW_TOTAL_MS) {
			outlawStartMs = 0L;
			outlawTitle = "";
			outlawSub = "";
			outlawSoundPlayed = false;
			return;
		}
		HonorUiConfig.LayoutEntry oLay = HonorUiConfig.get().layout(HonorUiConfig.SLOT_OUTLAW_BANNER);
		HonorThemeRegistry.ThemeDef def = HonorThemeRegistry.resolve(ReputationTier.OUTLAW);
		int acc = HonorThemeRegistry.resolveAccent(ReputationTier.OUTLAW);
		String fullText = outlawTitle + " - " + outlawSub;
		int bw = HonorHudOverlay.computeNotifBoxWidth(mc.font, fullText, def.crest() != null);
		int scaledW = Math.round(bw * oLay.scale);
		int scaledH = Math.round(HonorHudOverlay.notifBoxHeight() * oLay.scale);
		int bx = Math.clamp(oLay.posX, 0, Math.max(0, g.guiWidth() - scaledW));
		int by = Math.clamp(oLay.posY, 0, Math.max(0, g.guiHeight() - scaledH));
		HonorCinematicFx.renderBanner(g, mc.font, bx, by, oLay.scale, def, acc, ReputationTier.OUTLAW, fullText, false, elapsed, OUTLAW_TOTAL_MS);
	}
}
