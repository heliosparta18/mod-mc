package com.daffacandi.honor.client;

import com.daffacandi.honor.HonorMod;
import com.daffacandi.honor.ModSounds;
import com.daffacandi.honor.ReputationTier;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.resources.Identifier;

/**
 * Unified KOF '97 / Road to Mythic style HUD elements for mod-honor:
 * 1) Sleek beveled mini Honor bar with tier crest, diamond marker, and highlight sweep.
 * 2) 6-layer top_center tier transition banner (no extra tier sub-ribbon).
 */
public final class HonorHudOverlay {
	private static final Identifier CREST_OUTLAW = id("textures/gui/banners/crest_outlaw.png");
	private static final Identifier CREST_DISTRUSTED = id("textures/gui/banners/crest_distrusted.png");
	private static final Identifier CREST_TRUSTED = id("textures/gui/banners/crest_trusted.png");
	private static final Identifier CREST_HERO = id("textures/gui/banners/crest_hero.png");
	private static final Identifier AURA_SMOKE = id("textures/gui/banners/aura_smoke.png");
	private static final Identifier AURA_FLAME = id("textures/gui/banners/aura_flame_dark.png");
	private static final Identifier AURA_SPARKLE = id("textures/gui/banners/aura_sparkle.png");

	private static final long INTRO_MS = 300L;
	private static final long HOLD_MS = 2600L;
	private static final long OUTRO_MS = 500L;
	private static final long TOTAL_BANNER_MS = INTRO_MS + HOLD_MS + OUTRO_MS;
	private static final long SWEEP_MS = 420L;

	private record Palette(int baseDark, int secondary, int accent, Identifier crest, boolean flame, boolean sparkles) {}

	private static Palette paletteFor(ReputationTier tier) {
		HonorThemeRegistry.ThemeDef d = HonorThemeRegistry.resolve(tier);
		int acc = HonorThemeRegistry.resolveAccent(tier);
		return new Palette(d.bg1(), d.bg2(), acc, d.crest(), d.flame(), d.sparkles());
	}

	private static Identifier id(String path) {
		return Identifier.fromNamespaceAndPath(HonorMod.MOD_ID, path);
	}

	private static float barAlpha = 0.0f;
	private static float displayScore = 0.0f;
	private static long tierBannerStartMs = 0L;
	private static boolean tierBannerSoundPlayed = false;

	// Mini gift / milestone toast (bottom-right, clear of center banners & Honor bar)
	private static String toastTitle = "";
	private static String toastSub = "";
	private static ReputationTier toastTier = ReputationTier.HERO;
	private static long toastStartMs = 0L;
	private static final long TOAST_TOTAL_MS = 5800L; // 400ms intro + 5.0s idle + 400ms outro

	// Configurable real-time honor calculation / test notification preview
	private static String testText = "";
	private static ReputationTier testTier = ReputationTier.HERO;
	private static long testStartMs = 0L;
	private static long testTotalMs = 5800L;

	private HonorHudOverlay() {}

	public static int computeNotifBoxWidth(Font font, String text, boolean hasIcon) {
		int paddingLeft = 8;
		int iconSize = hasIcon ? 14 : 0;
		int iconGap = hasIcon ? 6 : 0;
		int paddingRight = 10;
		return paddingLeft + iconSize + iconGap + HonorFont.boldWidth(font, text) + paddingRight;
	}

	public static int notifBoxHeight() {
		return 24;
	}

	public static void renderNotifCard(GuiGraphics g, Font font, int x, int y, float scale,
									   HonorThemeRegistry.ThemeDef def, int accent, String text, float alpha) {
		boolean hasIcon = def.crest() != null;
		int bw = computeNotifBoxWidth(font, text, hasIcon);
		int bh = notifBoxHeight();
		g.pose().pushMatrix();
		g.pose().translate(x, y);
		g.pose().scale(scale, scale);
		drawBeveledGradient(g, 0, 0, bw, bh, 3,
				(Math.round(alpha * 235.0f) << 24) | def.bg1(),
				(Math.round(alpha * 235.0f) << 24) | def.bg2(),
				(Math.round(alpha * 245.0f) << 24) | accent);
		if (def.stripes()) {
			for (int sx = 4; sx < bw - 4; sx += 12) {
				g.fill(sx, 1, Math.min(bw - 4, sx + 6), 3, (Math.round(alpha * 220.0f) << 24) | accent);
				g.fill(sx, bh - 3, Math.min(bw - 4, sx + 6), bh - 1, (Math.round(alpha * 220.0f) << 24) | accent);
			}
		}
		int tx = 8;
		if (hasIcon) {
			g.blit(RenderPipelines.GUI_TEXTURED, def.crest(), 8, (bh - 14) / 2,
					0.0f, 0.0f, 14, 14, 14, 14, (Math.round(alpha * 255.0f) << 24) | 0xFFFFFF);
			tx = 8 + 14 + 6;
		}
		HonorFont.drawBold(g, font, text, tx, (bh - 9) / 2, (Math.round(alpha * 255.0f) << 24) | def.textAccent(), true);
		g.pose().popMatrix();
	}

	public static void triggerTestNotification(ReputationTier tier, String text) {
		triggerTestNotification(tier, text, 5800L);
	}

	public static void triggerTestNotification(ReputationTier tier, String text, long totalMs) {
		testTier = tier == null ? ReputationTier.HERO : tier;
		testText = (text == null || text.isEmpty()) ? "+15 MENYEMBUHKAN WARGA" : text;
		testTotalMs = Math.max(1200L, totalMs);
		testStartMs = System.currentTimeMillis();
	}

	public static void showToast(int tierOrdinal, String title, String subtitle) {
		ReputationTier[] vals = ReputationTier.values();
		ReputationTier t = (tierOrdinal >= 0 && tierOrdinal < vals.length) ? vals[tierOrdinal] : ReputationTier.HERO;
		if (toastStartMs > 0L) {
			HonorNotificationQueue.enqueue(new HonorNotificationQueue.Entry(
					HonorNotificationQueue.Kind.GIFT_TOAST, t, 0, false, title, subtitle, TOAST_TOTAL_MS));
			return;
		}
		startToastNow(t, title, subtitle);
	}

	private static void startToastNow(ReputationTier t, String title, String subtitle) {
		toastTier = t;
		toastTitle = (title == null || title.isEmpty()) ? "Hadiah Desa" : title;
		toastSub = subtitle == null ? "" : subtitle;
		toastStartMs = System.currentTimeMillis();
		HonorNotifAudio.playGiftToast();
	}

	public static void triggerTierBanner() {
		tierBannerStartMs = System.currentTimeMillis();
		tierBannerSoundPlayed = false;
	}

	public static void reset() {
		barAlpha = 0.0f;
		tierBannerStartMs = 0L;
		tierBannerSoundPlayed = false;
		toastStartMs = 0L;
		toastTitle = "";
		toastSub = "";
	}

	public static void render(GuiGraphics g, DeltaTracker deltaTracker) {
		Minecraft mc = Minecraft.getInstance();
		if (mc.options.hideGui || mc.font == null) return;

		long now = System.currentTimeMillis();
		ReputationTier tier = ReputationTier.fromScore(HonorClient.score);
		Palette pal = paletteFor(tier);

		// === Element 2: KOF '97 Style 6-Layer Tier Transition Banner (top_center) ===
		if (tierBannerStartMs > 0L) {
			long elapsed = now - tierBannerStartMs;
			if (elapsed >= TOTAL_BANNER_MS) {
				tierBannerStartMs = 0L;
			} else {
				renderTierBanner(g, mc, tier, pal, elapsed);
			}
		}

		// Witness alert pill (beveled crimson matching Outlaw aesthetic)
		if (now < HonorClient.witnessAlertUntilMs) {
			String alert = "TERLIHAT SAKSI";
			int aw = HonorFont.width(mc.font, alert) + 22;
			int ax = (g.guiWidth() - aw) / 2;
			int ay = g.guiHeight() - 88;
			drawBeveledGradient(g, ax, ay, aw, 15, 3, 0xDE181014, 0xDE5E2318, 0xDDE87A35);
			HonorFont.drawCenteredBold(g, mc.font, alert, g.guiWidth() / 2, ay + 3, 0xFFFFD6B8, false);
		}

		// === Process bounded notification queue with 150ms gap after Outro ===
		if (testStartMs <= 0L && toastStartMs <= 0L && HonorNotificationQueue.canStartNext(now)) {
			HonorNotificationQueue.Entry next = HonorNotificationQueue.pollNext();
			if (next != null) {
				switch (next.kind()) {
					case GIFT_TOAST -> startToastNow(next.tier(), next.title(), next.subtitle());
					case HONOR_NOTIF -> triggerTestNotification(next.tier(), next.title(), next.totalMs());
					case EVENT_BANNER -> EventBannerHudRenderer.show(next.eventOrdinal(), next.tier().ordinal(), next.isVictory(), next.title());
					case OUTLAW_ENTRY -> EventBannerHudRenderer.showOutlawEntry(next.title(), next.subtitle());
				}
			}
		}

		// === Configurable Real-Time Notification Preview (Cinematic Brush-Stroke Intro/Idle/Outro) ===
		if (testStartMs > 0L && !testText.isEmpty()) {
			long tElapsed = now - testStartMs;
			if (tElapsed >= testTotalMs) {
				testStartMs = 0L;
				HonorNotificationQueue.markFinished(now);
			} else {
				HonorUiConfig.LayoutEntry lay = HonorUiConfig.get().layout(HonorUiConfig.SLOT_HONOR_NOTIF);
				HonorThemeRegistry.ThemeDef def = HonorThemeRegistry.resolve(testTier);
				int accent = HonorThemeRegistry.resolveAccent(testTier);
				float sc = lay.scale;
				int scaledW = Math.round(computeNotifBoxWidth(mc.font, testText, def.crest() != null) * sc);
				int scaledH = Math.round(notifBoxHeight() * sc);
				int nx = Math.clamp(lay.posX, 0, Math.max(0, g.guiWidth() - scaledW));
				int ny = Math.clamp(lay.posY, 0, Math.max(0, g.guiHeight() - scaledH));
				HonorCinematicFx.renderBanner(g, mc.font, nx, ny, sc, def, accent, testTier, testText, false, tElapsed, testTotalMs);
			}
		}

		// === Mini Gift / Milestone Toast (uses layouts.giftToast) ===
		if (toastStartMs > 0L && !toastTitle.isEmpty()) {
			long tElapsed = now - toastStartMs;
			if (tElapsed >= TOAST_TOTAL_MS) {
				toastStartMs = 0L;
				HonorNotificationQueue.markFinished(now);
			} else {
				HonorUiConfig.LayoutEntry tLay = HonorUiConfig.get().layout(HonorUiConfig.SLOT_GIFT_TOAST);
				float ta = tElapsed < 220L ? tElapsed / 220.0f
						: (tElapsed > TOAST_TOTAL_MS - 350L ? (TOAST_TOTAL_MS - tElapsed) / 350.0f : 1.0f);
				ta = Math.max(0.0f, Math.min(1.0f, ta));
				Palette tp = paletteFor(toastTier);
				boolean hasIcon = tp.crest != null;
				int contentW = Math.max(HonorFont.boldWidth(mc.font, toastTitle), HonorFont.width(mc.font, toastSub));
				int tw = 8 + (hasIcon ? 14 + 6 : 0) + contentW + 10;
				int th = toastSub.isEmpty() ? 20 : 28;
				float sc = tLay.scale;
				int scaledW = Math.round(tw * sc);
				int scaledH = Math.round(th * sc);
				int tx = Math.clamp(tLay.posX, 0, Math.max(0, g.guiWidth() - scaledW));
				int ty = Math.clamp(tLay.posY, 0, Math.max(0, g.guiHeight() - scaledH));
				g.pose().pushMatrix();
				g.pose().translate(tx, ty);
				g.pose().scale(sc, sc);
				drawBeveledGradient(g, 0, 0, tw, th, 3,
						(Math.round(ta * 230.0f) << 24) | tp.baseDark,
						(Math.round(ta * 230.0f) << 24) | tp.secondary,
						(Math.round(ta * 235.0f) << 24) | tp.accent);
				int textX = 8;
				if (hasIcon) {
					g.blit(RenderPipelines.GUI_TEXTURED, tp.crest, 8, (th - 14) / 2,
							0.0f, 0.0f, 14, 14, 14, 14, (Math.round(ta * 255.0f) << 24) | 0xFFFFFF);
					textX = 8 + 14 + 6;
				}
				HonorFont.drawBold(g, mc.font, toastTitle, textX, 4, (Math.round(ta * 255.0f) << 24) | tp.accent, false);
				if (!toastSub.isEmpty()) {
					HonorFont.draw(g, mc.font, toastSub, textX, 15, (Math.round(ta * 240.0f) << 24) | 0xF1F5F9, false);
				}
				g.pose().popMatrix();
			}
		}

		// === Element 1: Mini HUD Bar Reputasi (5-tier EffectQuality: OFF / LOW / MEDIUM / HIGH / ULTRA) ===
		HonorUiConfig uiCfg = HonorUiConfig.get();
		HonorUiConfig.EffectQuality q = uiCfg.effectQuality == null ? HonorUiConfig.EffectQuality.ULTRA : uiCfg.effectQuality;
		boolean qOff = q == HonorUiConfig.EffectQuality.OFF;
		boolean qLow = q == HonorUiConfig.EffectQuality.LOW;
		boolean qMed = q == HonorUiConfig.EffectQuality.MEDIUM;
		boolean qHigh = q == HonorUiConfig.EffectQuality.HIGH;
		boolean qUltra = q == HonorUiConfig.EffectQuality.ULTRA;
		boolean anim = uiCfg.animOn();
		boolean particles = uiCfg.particlesOn();
		boolean bloom = uiCfg.bloomOn();

		boolean visible = HonorClient.alwaysShowHud || now < HonorClient.showHudUntilMs;
		if (qOff) {
			barAlpha = visible ? 1.0f : 0.0f;
		} else {
			float fadeSpeed = qLow ? 0.24f : 0.14f;
			barAlpha += ((visible ? 1.0f : 0.0f) - barAlpha) * fadeSpeed;
		}
		if (barAlpha <= 0.02f) return;

		float scoreDiff = Math.abs(HonorClient.score - displayScore);
		displayScore += qOff ? (HonorClient.score - displayScore) : (HonorClient.score - displayScore) * 0.15f;
		float markerPulse = Math.min(1.0f, scoreDiff * 0.35f);
		float eased = 1.0f - (float) Math.pow(1.0f - barAlpha, 3.0);
		int slideY = (anim && (qMed || qHigh || qUltra)) ? Math.round((1.0f - eased) * 10.0f) : 0;

		int cx = g.guiWidth() / 2;
		int panelW = 186;
		int panelH = 26;
		int px = cx - panelW / 2;
		int py = g.guiHeight() - 62 + slideY;
		float breathe = anim ? (0.82f + 0.18f * (float) Math.sin(now * 0.0045)) : 0.9f;

		// Outer smooth radial bloom (kept tight vertically so it stays clear of the hotbar)
		if (bloom && (qMed || qHigh || qUltra)) {
			if (qUltra) {
				float bScale = 1.0f + 0.06f * (float) Math.sin(now * 0.003);
				HonorSoftTextures.drawRadialGlow(g, cx, py + panelH * 0.5f,
						(panelW * 0.66f + 16.0f) * bScale, (panelH * 0.95f + 8.0f) * bScale,
						(Math.round(barAlpha * breathe * 120.0f) << 24) | pal.accent);
				HonorSoftTextures.drawRadialGlow(g, cx, py + panelH * 0.5f,
						panelW * 0.54f + 8.0f, panelH * 0.72f + 5.0f,
						(Math.round(barAlpha * breathe * 175.0f) << 24) | pal.accent);
			} else if (qHigh) {
				HonorSoftTextures.drawRadialGlow(g, cx, py + panelH * 0.5f,
						panelW * 0.56f + 10.0f, panelH * 0.78f + 6.0f,
						(Math.round(barAlpha * breathe * 130.0f) << 24) | pal.accent);
			} else {
				HonorSoftTextures.drawRadialGlow(g, cx, py + panelH * 0.5f,
						panelW * 0.52f + 6.0f, panelH * 0.66f + 4.0f,
						(Math.round(barAlpha * 75.0f) << 24) | pal.accent);
			}
		}

		if (qOff) {
			g.fill(px, py, px + panelW, py + panelH, 0xEE000000 | pal.baseDark);
			g.fill(px, py, px + panelW, py + 1, 0xFF000000 | pal.accent);
			g.fill(px, py + panelH - 1, px + panelW, py + panelH, 0xFF000000 | pal.accent);
			g.fill(px, py, px + 1, py + panelH, 0xFF000000 | pal.accent);
			g.fill(px + panelW - 1, py, px + panelW, py + panelH, 0xFF000000 | pal.accent);
		} else {
			int bgTop = (Math.round(barAlpha * 234.0f) << 24) | pal.baseDark;
			int bgBot = (Math.round(barAlpha * 234.0f) << 24) | pal.secondary;
			float brdMod = (qUltra && anim) ? (0.80f + 0.20f * (float) Math.abs(Math.sin(now * 0.008))) : 1.0f;
			int brdCol = (Math.round(barAlpha * brdMod * 240.0f) << 24) | pal.accent;
			drawBeveledGradient(g, px, py, panelW, panelH, 3, bgTop, bgBot, brdCol);

			// LOW: subtle inner glow only (~0.18 alpha)
			if (qLow && bloom) {
				HonorSoftTextures.drawRadialGlow(g, cx, py + panelH * 0.5f,
						panelW * 0.44f, panelH * 0.48f, (Math.round(barAlpha * 46.0f) << 24) | pal.accent);
			}
			// ULTRA: flowing aura energy highlight on top/bottom border
			if (qUltra && anim) {
				float flow = (now % 1800L) / 1800.0f;
				int fx = px + 4 + Math.round(flow * (panelW - 28));
				int fxA = Math.round(barAlpha * 225.0f);
				g.fill(fx, py, Math.min(px + panelW - 4, fx + 22), py + 1, (fxA << 24) | 0xFFFFFF);
				g.fill(px + panelW - (fx - px) - 22, py + panelH - 1, px + panelW - (fx - px), py + panelH, (fxA << 24) | pal.accent);
			}
		}

		// Label + crown/crest icon (bobbing & exact-centered radial halo)
		String deltaStr = HonorClient.lastDelta > 0 ? ("+" + HonorClient.lastDelta) : String.valueOf(HonorClient.lastDelta);
		String label = tier.label + "  " + HonorClient.score + (HonorClient.lastDelta != 0 ? " (" + deltaStr + ")" : "");
		int labelW = HonorFont.width(mc.font, label);
		int iconSize = (pal.crest != null) ? 10 : 0;
		int contentW = labelW + (iconSize > 0 ? iconSize + 4 : 0);
		int contentX = cx - contentW / 2;

		if (pal.crest != null) {
			float bob = (anim && (qMed || qHigh || qUltra))
					? (float) Math.sin(now * 0.0028) * (qUltra ? 1.8f : (qHigh ? 1.3f : 0.9f)) : 0.0f;
			int iy = py + 3 + Math.round(bob);
			float icx = contentX + iconSize * 0.5f;
			float icy = iy + iconSize * 0.5f;
			if (bloom && (qHigh || qUltra)) {
				if (qUltra) {
					float hP = 1.0f + 0.18f * (float) Math.sin(now * 0.007);
					HonorSoftTextures.drawRadialGlow(g, icx, icy, 12.0f * hP, 12.0f * hP,
							(Math.round(barAlpha * breathe * 120.0f) << 24) | pal.accent);
					HonorSoftTextures.drawRadialGlow(g, icx, icy, 6.0f, 6.0f,
							(Math.round(barAlpha * 130.0f) << 24) | 0xFFFFFF);
				}
				HonorSoftTextures.drawRadialGlow(g, icx, icy, 9.0f, 9.0f,
						(Math.round(barAlpha * breathe * 135.0f) << 24) | pal.accent);
			}
			g.blit(RenderPipelines.GUI_TEXTURED, pal.crest, contentX, iy,
					0.0f, 0.0f, iconSize, iconSize, iconSize, iconSize,
					(Math.round(barAlpha * 255.0f) << 24) | 0xFFFFFF);
			// ULTRA 4-point cross-glint near icon for Respected/Hero
			if (qUltra && particles && (tier == ReputationTier.HERO || tier == ReputationTier.RESPECTED)) {
				int gx = contentX + 1;
				int gy = iy + 1;
				int ga = Math.round(barAlpha * (0.4f + 0.6f * (float) Math.abs(Math.sin(now * 0.006))) * 220.0f);
				g.fill(gx - 3, gy, gx + 4, gy + 1, (ga << 24) | 0xFFFFFF);
				g.fill(gx, gy - 3, gx + 1, gy + 4, (ga << 24) | 0xFFFFFF);
			}
			contentX += iconSize + 4;
		}
		HonorFont.draw(g, mc.font, label, contentX, py + 4, (Math.round(barAlpha * 255.0f) << 24) | pal.accent, !qOff);

		// Progress bar (flat on OFF/LOW, shimmer on MEDIUM, glow + needle flash on HIGH, energy bar + dual sweep + sparks on ULTRA)
		int barX = px + 12;
		int barY = py + 17;
		int barW = panelW - 24;
		int barH = 4;
		float ratio = Math.max(0.0f, Math.min(1.0f, (displayScore + 100.0f) / 200.0f));
		int fillW = Math.max(2, Math.round(ratio * (barW - 2)));

		g.fill(barX, barY, barX + barW, barY + barH, (Math.round(barAlpha * 200.0f) << 24) | pal.baseDark);
		if (qOff || qLow) {
			g.fill(barX + 1, barY + 1, barX + 1 + fillW, barY + barH - 1, (Math.round(barAlpha * 245.0f) << 24) | pal.accent);
		} else {
			g.fillGradient(barX + 1, barY + 1, barX + 1 + fillW, barY + barH - 1,
					(Math.round(barAlpha * 240.0f) << 24) | pal.secondary,
					(Math.round(barAlpha * 255.0f) << 24) | pal.accent);
			if (qUltra) {
				// White-hot energy core along filled bar center
				g.fill(barX + 1, barY + 2, barX + 1 + fillW, barY + 3, (Math.round(barAlpha * 145.0f) << 24) | 0xFFFFFF);
			}
			// Highlight sweeps (1 on MEDIUM/HIGH, 2 on ULTRA)
			if (anim) {
				g.enableScissor(barX + 1, barY + 1, barX + 1 + fillW, barY + barH - 1);
				try {
					float s1 = (now % (qUltra ? 1900L : 2800L)) / (qUltra ? 1900.0f : 2800.0f);
					int sx1 = barX + 1 + Math.round(s1 * (fillW + 24)) - 12;
					g.fill(sx1, barY + 1, sx1 + 12, barY + barH - 1, (Math.round(barAlpha * (qUltra ? 160.0f : 95.0f)) << 24) | 0xFFFFFF);
					if (qUltra) {
						float s2 = ((now + 950L) % 1900L) / 1900.0f;
						int sx2 = barX + 1 + Math.round(s2 * (fillW + 20)) - 10;
						g.fill(sx2, barY + 1, sx2 + 8, barY + barH - 1, (Math.round(barAlpha * 115.0f) << 24) | pal.accent);
					}
				} finally {
					g.disableScissor();
				}
			}
		}

		// Marker needle (smooth radial glow at needle tip on HIGH/ULTRA + pulse when score changes)
		int mx = barX + 1 + fillW;
		if (bloom && (qHigh || qUltra)) {
			float mr = qUltra ? (9.0f + markerPulse * 5.0f) : (6.0f + markerPulse * 3.0f);
			int ma = Math.round(barAlpha * (qUltra ? 175.0f : 115.0f) * (0.75f + 0.25f * markerPulse));
			HonorSoftTextures.drawRadialGlow(g, mx, barY + barH * 0.5f, mr, mr, (ma << 24) | pal.accent);
		}
		g.fill(mx - 1, barY - 1, mx + 1, barY + barH + 1, (Math.round(barAlpha * 255.0f) << 24) | 0xFFFFFF);

		// Tier-specific ambient particles around the Honor bar (MEDIUM: ~5, HIGH: ~12, ULTRA: ~22)
		if (particles) {
			int pCount = qUltra ? 22 : (qHigh ? 12 : 5);
			boolean isEmber = tier == ReputationTier.OUTLAW || tier == ReputationTier.DISTRUSTED;
			for (int i = 0; i < pCount; i++) {
				float p = ((now * (isEmber ? 0.0010f : 0.0007f)) + i * (1.0f / pCount) + i * 0.17f) % 1.0f;
				int ppx = (qUltra && i % 4 == 0)
						? (mx + Math.round((float) Math.sin(p * Math.PI * 2.0 + i) * 6.0f)) // sparks at needle tip
						: (px + 6 + ((i * 29 + (int) (p * 10)) % Math.max(10, panelW - 12)));
				int ppy = isEmber
						? (py + panelH - Math.round(p * (panelH + 10)))
						: (py + 2 - Math.round(p * 11.0f));
				int pa = Math.round(barAlpha * (float) Math.sin(p * Math.PI) * (qUltra ? 225.0f : 175.0f));
				if (pa < 10) continue;
				int pCol = (pa << 24) | ((qUltra && tier == ReputationTier.HERO && i % 2 == 0) ? 0xFFF1C1 : pal.accent);
				g.fill(ppx, ppy, ppx + 2, ppy + 2, pCol);
				if (qUltra && tier == ReputationTier.HERO && i % 3 == 0) {
					int ga = (Math.round(pa * 0.8f) << 24) | 0xFFFFFF;
					g.fill(ppx - 2, ppy + 1, ppx + 4, ppy + 1, ga);
					g.fill(ppx + 1, ppy - 2, ppx + 1, ppy + 4, ga);
				}
			}
		}
	}

	private static void renderTierBanner(GuiGraphics g, Minecraft mc, ReputationTier tier, Palette pal, long elapsed) {
		float alpha;
		float scale;
		float crestOffsetY;
		if (elapsed < INTRO_MS) {
			float t = elapsed / (float) INTRO_MS;
			float eased = 1.0f - (float) Math.pow(1.0f - t, 3.0);
			alpha = eased;
			scale = 0.90f + 0.10f * eased;
			crestOffsetY = (1.0f - eased) * 6.0f;
		} else if (elapsed < INTRO_MS + HOLD_MS) {
			alpha = 1.0f;
			scale = 1.0f;
			crestOffsetY = 0.0f;
		} else {
			float t = (elapsed - INTRO_MS - HOLD_MS) / (float) OUTRO_MS;
			alpha = Math.max(0.0f, 1.0f - t);
			scale = 1.0f - 0.04f * t;
			crestOffsetY = t * 5.0f;
		}

		int cx = g.guiWidth() / 2;
		int titleW = HonorFont.boldWidth(mc.font, tier.rdrTitle);
		int subW = HonorFont.width(mc.font, tier.subtitle);
		int bw = Math.max(202, Math.max(titleW, subW) + 46);
		int bh = 30;
		int bx = cx - bw / 2;
		int by = EventBannerHudRenderer.isActive() ? 72 : 40; // Avoid overlapping active event banner

		float pulse = 0.85f + 0.15f * (float) Math.sin(elapsed * 0.010);

		g.pose().pushMatrix();
		g.pose().translate(cx, by + bh * 0.5f);
		g.pose().scale(scale, scale);
		g.pose().translate(-cx, -(by + bh * 0.5f));

		// Layer 1: back_aura_and_burst
		int auraW = bw + 48;
		int shift = Math.round((float) Math.sin(elapsed * 0.002) * 4.0f);
		g.blit(RenderPipelines.GUI_TEXTURED, AURA_SMOKE, cx - auraW / 2 + shift, by - 10,
				0.0f, 0.0f, auraW, 48, auraW, 48, (Math.round(alpha * pulse * 145.0f) << 24) | pal.secondary);
		if (pal.flame) {
			int fw = Math.min(bw, 172);
			g.blit(RenderPipelines.GUI_TEXTURED, AURA_FLAME, cx - fw / 2, by - 16,
					0.0f, 0.0f, fw, 36, fw, 36, (Math.round(alpha * pulse * 175.0f) << 24) | pal.accent);
		}

		// Layer 2: top_crest_ornament (omitted for Neutral)
		if (pal.crest != null) {
			int cs = 22;
			g.blit(RenderPipelines.GUI_TEXTURED, pal.crest, cx - cs / 2, by - 16 + Math.round(crestOffsetY),
					0.0f, 0.0f, cs, cs, cs, cs, (Math.round(alpha * 255.0f) << 24) | 0xFFFFFF);
		}

		// Layer 3: main_banner_panel (beveled 4px chamfer, gradient base_dark -> secondary, 1px accent border)
		int bgTop = (Math.round(alpha * 238.0f) << 24) | pal.baseDark;
		int bgBot = (Math.round(alpha * 238.0f) << 24) | pal.secondary;
		int brdCol = (Math.round(alpha * 240.0f) << 24) | pal.accent;
		drawBeveledGradient(g, bx, by, bw, bh, 4, bgTop, bgBot, brdCol);

		// Layer 4: side_edge_accents
		int notchCol = (Math.round(alpha * 220.0f) << 24) | pal.accent;
		g.fill(bx - 5, by + bh / 2 - 2, bx - 1, by + bh / 2 + 2, notchCol);
		g.fill(bx + bw + 1, by + bh / 2 - 2, bx + bw + 5, by + bh / 2 + 2, notchCol);
		g.fill(bx + 7, by + bh / 2 - 1, bx + 10, by + bh / 2 + 1, notchCol);
		g.fill(bx + bw - 10, by + bh / 2 - 1, bx + bw - 7, by + bh / 2 + 1, notchCol);

		// Layer 5: title_and_subtitle (NO extra tier name ribbon underneath)
		HonorFont.drawCenteredBold(g, mc.font, tier.rdrTitle, cx, by + 6, (Math.round(alpha * 255.0f) << 24) | pal.accent, true);
		HonorFont.drawCentered(g, mc.font, tier.subtitle, cx, by + 18, (Math.round(alpha * 240.0f) << 24) | 0xF1F5F9, false);

		// Layer 6: shine_sweep_and_sparkles
		if (pal.sparkles) {
			for (int i = 0; i < 4; i++) {
				float phase = ((elapsed * 0.0012f) + i * 0.27f) % 1.0f;
				int side = (i % 2 == 0) ? -1 : 1;
				int spX = cx + side * (bw / 3 + i * 8) - 4;
				int spY = by + 12 - Math.round(phase * 22.0f);
				int spA = Math.round(alpha * (float) Math.sin(phase * Math.PI) * 205.0f);
				g.blit(RenderPipelines.GUI_TEXTURED, AURA_SPARKLE, spX, spY,
						0.0f, 0.0f, 8, 8, 8, 8, (spA << 24) | pal.accent);
			}
		}

		long sweepElapsed = elapsed - INTRO_MS;
		if (sweepElapsed >= 0L && sweepElapsed <= SWEEP_MS) {
			if (!tierBannerSoundPlayed) {
				tierBannerSoundPlayed = true;
				if (HonorClient.hasSoundAsset("ui_banner_shine.ogg")) {
					try {
						float pitch = 1.0f + (float) (Math.random() * 0.10);
						mc.getSoundManager().play(SimpleSoundInstance.forUI(ModSounds.UI_BANNER_SHINE, pitch, 0.85f));
					} catch (Exception ignored) {
					}
				}
			}
			float st = sweepElapsed / (float) SWEEP_MS;
			int sweepW = 28;
			int sx = bx - sweepW + Math.round(st * (bw + sweepW * 2));
			int sweepA = Math.round(alpha * (float) Math.sin(st * Math.PI) * 105.0f);
			int sweepCol = (sweepA << 24) | 0xFFFFFF;
			g.enableScissor(bx + 3, by + 2, bx + bw - 3, by + bh - 2);
			try {
				for (int row = 0; row < bh - 4; row++) {
					int sh = row / 2;
					g.fill(sx - sh, by + 2 + row, sx + sweepW - sh, by + 3 + row, sweepCol);
				}
			} finally {
				g.disableScissor();
			}
		}

		g.pose().popMatrix();
	}

	public static void drawBeveledGradient(GuiGraphics g, int x, int y, int w, int h, int c, int top, int bot, int border) {
		g.fillGradient(x + c, y, x + w - c, y + h, top, bot);
		g.fillGradient(x, y + c, x + c, y + h - c, top, bot);
		g.fillGradient(x + w - c, y + c, x + w, y + h - c, top, bot);
		g.fill(x + c, y, x + w - c, y + 1, border);
		g.fill(x + c, y + h - 1, x + w - c, y + h, border);
		g.fill(x, y + c, x + 1, y + h - c, border);
		g.fill(x + w - 1, y + c, x + w, y + h - c, border);
	}
}
