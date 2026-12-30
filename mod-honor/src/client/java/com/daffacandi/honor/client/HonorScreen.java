package com.daffacandi.honor.client;

import com.daffacandi.honor.HonorMod;
import com.daffacandi.honor.HonorNetworking;
import com.daffacandi.honor.ReputationTier;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.resources.Identifier;

/**
 * Animated Hero Showcase UI for /honor (Road to Mythic inspired, 100% Minecraft pixel-art).
 * Reuses EventBannerHudRenderer's crest/aura PNG textures with zero blur shaders.
 */
public class HonorScreen extends Screen {
	private static final Identifier CREST_OUTLAW = id("textures/gui/banners/crest_outlaw.png");
	private static final Identifier CREST_DISTRUSTED = id("textures/gui/banners/crest_distrusted.png");
	private static final Identifier CREST_TRUSTED = id("textures/gui/banners/crest_trusted.png");
	private static final Identifier CREST_HERO = id("textures/gui/banners/crest_hero.png");
	private static final Identifier AURA_SMOKE = id("textures/gui/banners/aura_smoke.png");
	private static final Identifier AURA_FLAME = id("textures/gui/banners/aura_flame_dark.png");
	private static final Identifier AURA_SPARKLE = id("textures/gui/banners/aura_sparkle.png");

	private record Theme(int bg1, int bg2, int accent, int textAccent, Identifier crest, boolean flame, boolean sparkles) {}

	private static Theme themeFor(ReputationTier t) {
		HonorThemeRegistry.ThemeDef d = HonorThemeRegistry.resolve(t);
		int acc = HonorThemeRegistry.resolveAccent(t);
		return new Theme(d.bg1(), d.bg2(), acc, d.textAccent(), d.crest(), d.flame(), d.sparkles());
	}

	private static Identifier id(String path) {
		return Identifier.fromNamespaceAndPath(HonorMod.MOD_ID, path);
	}

	private long openStartMs;
	private float displayScore = 0.0f;
	private int logScroll = 0;

	// Layout cache (responsive to GUI scale & resolution)
	private int px, py, pw;
	private int tabBarY, tab0X, tab1X, tabItemW;
	private int pay1X, pay5X, payMaxX, payBtnW, payY, payH;
	private int hudX, hudY, hudW, hudH;

	private boolean closing = false;
	private long closeStartMs = 0L;
	private Screen pendingNext = null;
	private static final long CLOSE_MS = 135L;

	public HonorScreen() {
		super(HonorFont.bold("Honor"));
	}

	private void beginClose(Screen next) {
		if (closing) return;
		if (!HonorUiConfig.get().animOn()) {
			if (this.minecraft != null) this.minecraft.setScreen(next);
			return;
		}
		closing = true;
		closeStartMs = System.currentTimeMillis();
		pendingNext = next;
	}

	@Override
	public void onClose() {
		beginClose(null);
	}

	@Override
	protected void init() {
		openStartMs = System.currentTimeMillis();
		displayScore = HonorClient.score;
		logScroll = 0;
		computeLayout();
	}

	private void computeLayout() {
		pw = Math.min(316, Math.max(240, this.width - 28));
		int totalH = 238;
		px = (this.width - pw) / 2;
		py = Math.max(8, (this.height - totalH) / 2 - 2);

		tabBarY = py;
		tabItemW = 92;
		tab0X = px + pw / 2 - tabItemW - 6;
		tab1X = px + pw / 2 + 6;

		int gap = 5;
		payBtnW = 48;
		hudW = 76;
		payH = 20;
		hudH = 20;
		int totalBtnW = (payBtnW * 3) + hudW + (gap * 3);
		pay1X = px + (pw - totalBtnW) / 2;
		pay5X = pay1X + payBtnW + gap;
		payMaxX = pay5X + payBtnW + gap;
		payY = py + 206;
		hudX = payMaxX + payBtnW + gap;
		hudY = payY;
	}

	private static String nextTierText(int score) {
		if (score < -49) return ((-49) - score) + " poin lagi menuju Distrusted";
		if (score < -14) return ((-14) - score) + " poin lagi menuju Neutral";
		if (score < 15) return (15 - score) + " poin lagi menuju Respected";
		if (score < 60) return (60 - score) + " poin lagi menuju Hero";
		return "Tier Tertinggi Tercapai";
	}

	@Override
	public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
		computeLayout();
		long elapsed = System.currentTimeMillis() - openStartMs;
		boolean anim = HonorUiConfig.get().animOn();
		float openT = anim ? Math.min(1.0f, elapsed / 200.0f) : 1.0f;
		float eased = anim ? (1.0f - (float) Math.pow(1.0f - openT, 3.0)) : 1.0f;
		if (closing) {
			float ct = Math.min(1.0f, (System.currentTimeMillis() - closeStartMs) / (float) CLOSE_MS);
			eased = Math.max(0.0f, 1.0f - ct);
			if (ct >= 1.0f) {
				Screen next = pendingNext;
				pendingNext = null;
				if (this.minecraft != null) this.minecraft.setScreen(next);
				return;
			}
		}
		float scale = anim ? (0.96f + 0.04f * eased) : 1.0f;
		displayScore += (HonorClient.score - displayScore) * 0.14f;

		ReputationTier tier = ReputationTier.fromScore(HonorClient.score);
		Theme th = themeFor(tier);
		int cx = px + pw / 2;

		// Layer 1: screen_backdrop (tinted semi-transparent dark backdrop)
		int backCol = (Math.round(eased * 175.0f) << 24) | th.bg1;
		g.fill(0, 0, this.width, this.height, backCol);

		g.pose().pushMatrix();
		g.pose().translate(cx, py + 112.0f);
		g.pose().scale(scale, scale);
		g.pose().translate(-cx, -(py + 112.0f));

		// Symmetrical 2-tab header: Profil | Tema & Layout
		HonorFont.drawCentered(g, font, "Profil", tab0X + tabItemW / 2, tabBarY + 2, withA(0xFFFFFFFF, eased), false);
		HonorFont.drawCentered(g, font, "Tema & Layout", tab1X + tabItemW / 2, tabBarY + 2, withA(0xFFCBD5E1, eased), false);
		int lineY = tabBarY + 14;
		g.fill(tab0X, lineY, tab1X + tabItemW, lineY + 1, withA(0x28FFFFFF, eased));
		g.fill(tab0X + 8, lineY, tab0X + tabItemW - 8, lineY + 2, (Math.round(eased * 255.0f) << 24) | th.accent);

		renderProfileView(g, tier, th, cx, elapsed, eased, mouseX, mouseY);

		// Subtle ESC hint at the very bottom
		HonorFont.drawCentered(g, font, "Tekan ESC untuk menutup", cx, py + 232, withA(0xFF71717A, eased), false);

		g.pose().popMatrix();
	}

	private void renderProfileView(GuiGraphics g, ReputationTier tier, Theme th, int cx, long elapsed,
								   float alpha, int mouseX, int mouseY) {
		// === Showcase Hero Card ===
		int cardX = px;
		int cardY = py + 24;
		int cardW = pw;
		int cardH = 74;

		float pulse = 0.84f + 0.16f * (float) Math.sin(elapsed * 0.004);

		HonorUiConfig uiCfg = HonorUiConfig.get();
		boolean qOff = uiCfg.effectQuality == HonorUiConfig.EffectQuality.OFF;
		boolean qUltra = uiCfg.effectQuality == HonorUiConfig.EffectQuality.ULTRA;
		// Layer 2: ambient_back_glow (smooth soft radial glow behind card, scaled by EffectQuality)
		if (uiCfg.bloomOn()) {
			float qMul = qUltra ? 1.25f : (uiCfg.effectQuality == HonorUiConfig.EffectQuality.HIGH ? 1.0f
					: (uiCfg.effectQuality == HonorUiConfig.EffectQuality.MEDIUM ? 0.65f : 0.30f));
			int gA = Math.min(200, Math.round(alpha * pulse * 72.0f * qMul));
			if (qUltra) {
				HonorSoftTextures.drawRadialGlow(g, cardX + cardW * 0.5f, cardY + cardH * 0.5f,
						cardW * 0.72f + 22.0f, cardH * 0.95f + 20.0f, (Math.round(gA * 0.45f) << 24) | th.accent);
			}
			HonorSoftTextures.drawRadialGlow(g, cardX + cardW * 0.5f, cardY + cardH * 0.5f,
					cardW * 0.58f + 16.0f, cardH * 0.72f + 14.0f, (gA << 24) | th.accent);
		}

		// Layer 3: card_inner_background (tiered gradient + flowing smoke/flame aura)
		int bgTop = (Math.round(alpha * 240.0f) << 24) | th.bg1;
		int bgBot = (Math.round(alpha * 240.0f) << 24) | th.bg2;
		int brdCol = (Math.round(alpha * 235.0f) << 24) | th.accent;
		drawBeveledGradientBox(g, cardX, cardY, cardW, cardH, 5, bgTop, bgBot, brdCol);

		g.enableScissor(cardX + 2, cardY + 2, cardX + cardW - 2, cardY + cardH - 2);
		try {
			int smokeShift = Math.round((float) Math.sin(elapsed * 0.0014) * 14.0f);
			int smokeCol = (Math.round(alpha * 110.0f) << 24) | th.bg2;
			g.blit(RenderPipelines.GUI_TEXTURED, AURA_SMOKE, cardX - 10 + smokeShift, cardY + cardH - 36,
					0.0f, 0.0f, cardW + 20, 44, cardW + 20, 44, smokeCol);
			if (th.flame) {
				int fCol = (Math.round(alpha * pulse * 135.0f) << 24) | th.accent;
				g.blit(RenderPipelines.GUI_TEXTURED, AURA_FLAME, cardX + cardW - 118, cardY + cardH - 48,
						0.0f, 0.0f, 112, 52, 112, 52, fCol);
			}

			// Layer 5a: moving energy highlight sweep along top & bottom border
			float sweepT = (elapsed % 3200L) / 3200.0f;
			int swX = cardX + Math.round(sweepT * (cardW + 60)) - 30;
			int swCol = (Math.round(alpha * 140.0f) << 24) | th.textAccent;
			g.fill(swX, cardY, swX + 34, cardY + 2, swCol);
			g.fill(cardX + cardW - (swX - cardX) - 34, cardY + cardH - 2, cardX + cardW - (swX - cardX), cardY + cardH, swCol);
		} finally {
			g.disableScissor();
		}

		// Layer 5b: crisp corner energy swirl accents (top-right & bottom-left)
		int swCorner = (Math.round(alpha * 225.0f) << 24) | th.accent;
		g.fill(cardX + cardW - 22, cardY + 2, cardX + cardW - 5, cardY + 3, swCorner);
		g.fill(cardX + cardW - 3, cardY + 5, cardX + cardW - 2, cardY + 20, swCorner);
		g.fill(cardX + 5, cardY + cardH - 3, cardX + 22, cardY + cardH - 2, swCorner);
		g.fill(cardX + 2, cardY + cardH - 20, cardX + 3, cardY + cardH - 5, swCorner);

		// Layer 4: hero_crest_and_emblem (floating sine bobbing 2.5px, cycle 3.0s; smooth circular radial glow)
		if (th.crest != null) {
			float bob = (float) Math.sin((elapsed / 3000.0) * Math.PI * 2.0) * 2.5f;
			int crestSize = 42;
			int crestX = cardX + cardW - crestSize - 18;
			int crestY = cardY + (cardH - crestSize) / 2 + Math.round(bob);
			// Exact-centered circular radial halo (replaces old blocky beveled box)
			int haloA = Math.round(alpha * pulse * 120.0f);
			HonorSoftTextures.drawRadialGlow(g, crestX + crestSize * 0.5f, crestY + crestSize * 0.5f,
					crestSize * 0.85f, crestSize * 0.85f, (haloA << 24) | th.accent);
			int cTint = (Math.round(alpha * 255.0f) << 24) | 0xFFFFFF;
			g.blit(RenderPipelines.GUI_TEXTURED, th.crest, crestX, crestY,
					0.0f, 0.0f, crestSize, crestSize, crestSize, crestSize, cTint);
		}

		// Layer 6: inner_card_header_and_badge (left side)
		Minecraft mc = Minecraft.getInstance();
		String playerName = (mc.player != null) ? mc.player.getName().getString() : "Pemain";
		String sub = (HonorClient.dynamicSubtitle != null && !HonorClient.dynamicSubtitle.isEmpty())
				? HonorClient.dynamicSubtitle
				: tier.subtitle;
		if (HonorClient.truceActive) sub = sub + " | Gencatan";

		HonorFont.draw(g, font, playerName, cardX + 14, cardY + 12, (Math.round(alpha * 210.0f) << 24) | th.textAccent, false);
		HonorFont.drawBold(g, font, tier.rdrTitle, cardX + 14, cardY + 25, (Math.round(alpha * 255.0f) << 24) | 0xFFFFFF, true);
		HonorFont.draw(g, font, sub, cardX + 14, cardY + 40, (Math.round(alpha * 225.0f) << 24) | th.textAccent, false);
		String scoreLine = HonorClient.score + " / 100";
		HonorFont.drawBold(g, font, scoreLine, cardX + 14, cardY + 54, (Math.round(alpha * 255.0f) << 24) | th.accent, false);

		// Layer 7: outer_sparkle_particles (scaled by EffectQuality; cross glints on ULTRA)
		if (th.sparkles && uiCfg.particlesOn()) {
			int pCount = qUltra ? 14 : (uiCfg.effectQuality == HonorUiConfig.EffectQuality.HIGH ? 8 : 4);
			for (int i = 0; i < pCount; i++) {
				float p = ((elapsed * 0.0007f) + i * 0.13f) % 1.0f;
				int sx = cardX + 10 + ((i * 39) % (cardW - 20));
				int sy = (i % 2 == 0)
						? cardY + 4 - Math.round(p * 14.0f)
						: cardY + cardH - 4 + Math.round(p * 10.0f);
				int sa = Math.round(alpha * (float) Math.sin(p * Math.PI) * 195.0f);
				g.blit(RenderPipelines.GUI_TEXTURED, AURA_SPARKLE, sx, sy,
						0.0f, 0.0f, 7, 7, 7, 7, (sa << 24) | th.accent);
				if (qUltra && !qOff && i % 3 == 0) {
					int glint = (Math.round(sa * 0.8f) << 24) | 0xFFFFFF;
					g.fill(sx - 1, sy + 3, sx + 8, sy + 4, glint);
					g.fill(sx + 3, sy - 1, sx + 4, sy + 8, glint);
				}
			}
		}

		// === Layer 8a: Beveled Honor Progress Bar with Floating Crest Above ===
		int barX = px + 6;
		int barW = pw - 12;
		int barY = cardY + cardH + 17;
		int barH = 6;
		float ratio = Math.max(0.0f, Math.min(1.0f, (displayScore + 100.0f) / 200.0f));
		int fillW = Math.max(2, Math.round(ratio * (barW - 2)));

		drawBeveledBox(g, barX, barY, barW, barH, 2, (Math.round(alpha * 215.0f) << 24) | th.bg1, brdCol);
		g.fillGradient(barX + 1, barY + 1, barX + 1 + fillW, barY + barH - 1,
				(Math.round(alpha * 235.0f) << 24) | th.bg2, (Math.round(alpha * 255.0f) << 24) | th.accent);

		// Subtle highlight sweep inside filled bar
		float barSweepT = (elapsed % 2800L) / 2800.0f;
		int bsX = barX + 1 + Math.round(barSweepT * (fillW + 20)) - 10;
		g.enableScissor(barX + 1, barY + 1, barX + 1 + fillW, barY + barH - 1);
		try {
			g.fill(bsX, barY + 1, bsX + 12, barY + barH - 1, (Math.round(alpha * 90.0f) << 24) | 0xFFFFFF);
		} finally {
			g.disableScissor();
		}

		// Marker diamond + tier mini-crest riding cleanly above bar thumb
		int markerX = barX + 1 + fillW;
		int markCol = (Math.round(alpha * 255.0f) << 24) | th.accent;
		g.fill(markerX - 2, barY - 2, markerX + 2, barY + barH + 2, markCol);
		g.fill(markerX - 1, barY - 1, markerX + 1, barY + barH + 1, (Math.round(alpha * 255.0f) << 24) | 0xFFFFFF);
		if (th.crest != null) {
			int mini = 12;
			int mx = Math.max(barX, Math.min(barX + barW - mini, markerX - mini / 2));
			g.blit(RenderPipelines.GUI_TEXTURED, th.crest, mx, barY - mini - 1,
					0.0f, 0.0f, mini, mini, mini, mini, (Math.round(alpha * 255.0f) << 24) | 0xFFFFFF);
		} else {
			g.fill(markerX - 2, barY - 6, markerX + 2, barY - 4, markCol);
		}

		// Next tier progress + benefit/bounty/pity info
		String targetTxt = nextTierText(HonorClient.score);
		HonorFont.drawCentered(g, font, targetTxt, cx, barY + 10, (Math.round(alpha * 245.0f) << 24) | th.textAccent, false);
		String meta = "Tebusan: " + HonorClient.bountyRemaining + "/10 Em  •  Pity: " + HonorClient.pityCounter + "/4";
		HonorFont.drawCentered(g, font, meta, cx, barY + 21, withA(0xFFCBD5E1, alpha), false);

		// === Layer 8b: Lightweight Action Log Panel ===
		int logX = px;
		int logY = barY + 34;
		int logW = pw;
		int logH = 50;
		drawBeveledBox(g, logX, logY, logW, logH, 3,
				(Math.round(alpha * 155.0f) << 24) | th.bg1,
				(Math.round(alpha * 85.0f) << 24) | th.accent);
		HonorFont.draw(g, font, "Catatan Aksi", logX + 10, logY + 5, (Math.round(alpha * 220.0f) << 24) | th.textAccent, false);

		String[] log = HonorClient.recentLog;
		if (log.length == 0) {
			HonorFont.draw(g, font, "Belum ada catatan reputasi.", logX + 10, logY + 20, withA(0xFF71717A, alpha), false);
		} else {
			int visibleRows = 3;
			int maxScroll = Math.max(0, log.length - visibleRows);
			logScroll = Math.max(0, Math.min(logScroll, maxScroll));
			for (int i = 0; i < visibleRows && (i + logScroll) < log.length; i++) {
				String entry = log[i + logScroll];
				int col = entry.startsWith("+") ? 0xFF86EFAC : (entry.startsWith("-") ? 0xFFFCA5A5 : 0xFFE4E4E7);
				HonorFont.draw(g, font, entry, logX + 10, logY + 18 + (i * 10), withA(col, alpha), false);
			}
			if (log.length > visibleRows) {
				HonorFont.draw(g, font, (logScroll + 1) + "-" + Math.min(log.length, logScroll + visibleRows) + "/" + log.length,
						logX + logW - 34, logY + 5, withA(0xFF94A3B8, alpha), false);
			}
		}

		// === Layer 8c: Flexible Bounty Buttons (1 Em / 5 Em / Maks) + HUD Toggle ===
		boolean canPay1 = HonorClient.bountyRemaining > 0 && HonorClient.emeraldCount >= 1;
		boolean canPay5 = HonorClient.bountyRemaining >= 5 && HonorClient.emeraldCount >= 5;
		boolean canPayMax = HonorClient.bountyRemaining > 0 && HonorClient.emeraldCount >= 1;
		drawBevelButton(g, pay1X, payY, payBtnW, payH, "1 Em", canPay1,
				isInside(mouseX, mouseY, pay1X, payY, payBtnW, payH), th, alpha);
		drawBevelButton(g, pay5X, payY, payBtnW, payH, "5 Em", canPay5,
				isInside(mouseX, mouseY, pay5X, payY, payBtnW, payH), th, alpha);
		drawBevelButton(g, payMaxX, payY, payBtnW, payH, "Maks", canPayMax,
				isInside(mouseX, mouseY, payMaxX, payY, payBtnW, payH), th, alpha);

		String hudLabel = HonorClient.alwaysShowHud ? "HUD: Selalu" : "HUD: Auto";
		drawBevelButton(g, hudX, hudY, hudW, hudH, hudLabel, true,
				isInside(mouseX, mouseY, hudX, hudY, hudW, hudH), th, alpha);
	}

	private void drawBevelButton(GuiGraphics g, int x, int y, int w, int h, String label,
								 boolean enabled, boolean hovered, Theme th, float alpha) {
		int bg = !enabled ? ((Math.round(alpha * 110.0f) << 24) | th.bg1)
				: (hovered ? ((Math.round(alpha * 230.0f) << 24) | th.bg2) : ((Math.round(alpha * 200.0f) << 24) | th.bg1));
		int brd = !enabled ? withA(0x33FFFFFF, alpha)
				: (hovered ? ((Math.round(alpha * 255.0f) << 24) | th.accent) : ((Math.round(alpha * 145.0f) << 24) | th.accent));
		int txt = !enabled ? withA(0xFF71717A, alpha) : withA(hovered ? 0xFFFFFFFF : 0xFFE2E8F0, alpha);
		drawBeveledBox(g, x, y, w, h, 3, bg, brd);
		HonorFont.drawCentered(g, font, label, x + w / 2, y + (h - 9) / 2, txt, false);
	}

	private static void drawBeveledBox(GuiGraphics g, int x, int y, int w, int h, int c, int bg, int border) {
		g.fill(x + c, y, x + w - c, y + h, bg);
		g.fill(x, y + c, x + c, y + h - c, bg);
		g.fill(x + w - c, y + c, x + w, y + h - c, bg);
		if ((border >>> 24) == 0) return;
		g.fill(x + c, y, x + w - c, y + 1, border);
		g.fill(x + c, y + h - 1, x + w - c, y + h, border);
		g.fill(x, y + c, x + 1, y + h - c, border);
		g.fill(x + w - 1, y + c, x + w, y + h - c, border);
	}

	private static void drawBeveledGradientBox(GuiGraphics g, int x, int y, int w, int h, int c, int top, int bot, int border) {
		g.fillGradient(x + c, y, x + w - c, y + h, top, bot);
		g.fillGradient(x, y + c, x + c, y + h - c, top, bot);
		g.fillGradient(x + w - c, y + c, x + w, y + h - c, top, bot);
		g.fill(x + c, y, x + w - c, y + 1, border);
		g.fill(x + c, y + h - 1, x + w - c, y + h, border);
		g.fill(x, y + c, x + 1, y + h - c, border);
		g.fill(x + w - 1, y + c, x + w, y + h - c, border);
	}

	private static int withA(int argb, float a) {
		int ai = Math.max(0, Math.min(255, Math.round(((argb >>> 24) & 0xFF) * a)));
		return (ai << 24) | (argb & 0x00FFFFFF);
	}

	@Override
	public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
		if (HonorClient.recentLog.length > 3) {
			logScroll = Math.max(0, Math.min(HonorClient.recentLog.length - 3, logScroll + (scrollY < 0 ? 1 : -1)));
			return true;
		}
		return super.mouseScrolled(mouseX, mouseY, scrollX, scrollY);
	}

	@Override
	public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
		if (event.button() == 0 && !closing) {
			double mx = event.x();
			double my = event.y();
			if (isInside(mx, my, tab1X, tabBarY, tabItemW, 18)) {
				HonorNotifAudio.playUiClick();
				beginClose(new HonorSettingsScreen(this));
				return true;
			}
			if (isInside(mx, my, pay1X, payY, payBtnW, payH)) {
				if (HonorClient.bountyRemaining > 0 && HonorClient.emeraldCount >= 1) {
					HonorNotifAudio.playUiClick();
					ClientPlayNetworking.send(new HonorNetworking.PayBountyPayload(1));
				}
				return true;
			}
			if (isInside(mx, my, pay5X, payY, payBtnW, payH)) {
				if (HonorClient.bountyRemaining >= 5 && HonorClient.emeraldCount >= 5) {
					HonorNotifAudio.playUiClick();
					ClientPlayNetworking.send(new HonorNetworking.PayBountyPayload(5));
				}
				return true;
			}
			if (isInside(mx, my, payMaxX, payY, payBtnW, payH)) {
				if (HonorClient.bountyRemaining > 0 && HonorClient.emeraldCount >= 1) {
					HonorNotifAudio.playUiClick();
					int cap = Math.min(HonorClient.bountyRemaining, HonorClient.emeraldCount);
					int needed = HonorClient.score < -49 ? (int) Math.ceil((-49 - HonorClient.score) / 3.0) : cap;
					ClientPlayNetworking.send(new HonorNetworking.PayBountyPayload(Math.max(1, Math.min(cap, needed))));
				}
				return true;
			}
			if (isInside(mx, my, hudX, hudY, hudW, hudH)) {
				HonorNotifAudio.playUiClick();
				HonorClient.alwaysShowHud = !HonorClient.alwaysShowHud;
				return true;
			}
		}
		return super.mouseClicked(event, doubleClick);
	}

	private static boolean isInside(double mx, double my, int x, int y, int w, int h) {
		return mx >= x && mx <= x + w && my >= y && my <= y + h;
	}

	@Override
	public boolean isPauseScreen() {
		return false;
	}
}
