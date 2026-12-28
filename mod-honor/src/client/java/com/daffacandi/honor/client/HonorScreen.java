package com.daffacandi.honor.client;

import com.daffacandi.honor.HonorNetworking;
import com.daffacandi.honor.ReputationTier;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.MouseButtonEvent;

/**
 * Clean Liquid Glass Honor UI opened via /honor.
 * Features sliding tabs, smooth gradient Honor bar, action log subcard,
 * custom glass buttons, and ESC hint outside the panel.
 */
public class HonorScreen extends Screen {
	private int tab = 0; // 0 = Profil, 1 = Leaderboard
	private float openAnim = 0.0f;
	private float tabSlide = 0.0f;
	private float displayScore = 0.0f;

	// Layout bounds cached for crisp hit-testing
	private int px, py, pw, ph;
	private int tabX, tabY, tabW, tabH;
	private int payX, payY, payW, payH;
	private int hudX, hudY, hudW, hudH;

	public HonorScreen() {
		super(HonorFont.bold("Honor"));
	}

	@Override
	protected void init() {
		displayScore = HonorClient.score;
		computeLayout();
	}

	private void computeLayout() {
		pw = 276;
		ph = 246;
		px = (this.width - pw) / 2;
		py = (this.height - ph) / 2 - 4;

		tabW = pw - 36;
		tabH = 22;
		tabX = px + 18;
		tabY = py + 48;

		payW = 148;
		payH = 22;
		hudW = 86;
		hudH = 22;
		int btnGap = 8;
		int totalBtnW = payW + btnGap + hudW;
		payX = px + (pw - totalBtnW) / 2;
		payY = py + ph - 34;
		hudX = payX + payW + btnGap;
		hudY = payY;
	}

	@Override
	public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
		computeLayout();
		openAnim = Math.min(1.0f, openAnim + 0.14f);
		float eased = 1.0f - (float) Math.pow(1.0f - openAnim, 3.0);
		tabSlide += (tab - tabSlide) * 0.22f;
		displayScore += (HonorClient.score - displayScore) * 0.14f;

		int slideY = Math.round((1.0f - eased) * 12.0f);
		int ry = py + slideY;
		int cx = px + pw / 2;

		ReputationTier tier = ReputationTier.fromScore(HonorClient.score);
		int accent = HonorHudOverlay.accentFor(tier);

		// Subtle backdrop dim
		g.fill(0, 0, this.width, this.height, HonorHudOverlay.withAlpha(0x5A000000, eased));

		// Single clean Liquid Glass panel (dark translucent, 1px subtle border, no double border)
		HonorHudOverlay.drawGlassPanel(g, px, ry, pw, ph, 10,
				HonorHudOverlay.withAlpha(0xCC101319, eased),
				HonorHudOverlay.withAlpha(0x2EFFFFFF, eased));

		// Thin top specular accent line
		g.fill(px + 24, ry, px + pw - 24, ry + 1, HonorHudOverlay.withAlpha(accent, eased * 0.75f));

		// Header with dynamic subtitle
		String sub = (HonorClient.dynamicSubtitle != null && !HonorClient.dynamicSubtitle.isEmpty())
				? HonorClient.dynamicSubtitle
				: tier.subtitle;
		if (HonorClient.truceActive) sub = sub + "  •  Gencatan";
		HonorFont.drawCenteredBold(g, font, tier.rdrTitle, cx, ry + 14, HonorHudOverlay.withAlpha(accent, eased), true);
		HonorFont.drawCentered(g, font, sub, cx, ry + 29, HonorHudOverlay.withAlpha(0xFFC8CDD6, eased), false);

		// Sliding segmented tabs
		int rTabY = tabY + slideY;
		int halfW = tabW / 2;
		HonorHudOverlay.drawGlassPanel(g, tabX, rTabY, tabW, tabH, 6,
				HonorHudOverlay.withAlpha(0x22FFFFFF, eased),
				HonorHudOverlay.withAlpha(0x1CFFFFFF, eased));

		int indX = tabX + 2 + Math.round(tabSlide * (halfW - 2));
		HonorHudOverlay.drawGlassPanel(g, indX, rTabY + 2, halfW - 2, tabH - 4, 5,
				HonorHudOverlay.withAlpha(0x38FFFFFF, eased),
				HonorHudOverlay.withAlpha(accent, eased * 0.65f));

		HonorFont.drawCentered(g, font, "Profil", tabX + halfW / 2, rTabY + 6,
				HonorHudOverlay.withAlpha(tab == 0 ? 0xFFFFFFFF : 0xFF9CA3AF, eased), false);
		HonorFont.drawCentered(g, font, "Leaderboard", tabX + halfW + halfW / 2, rTabY + 6,
				HonorHudOverlay.withAlpha(tab == 1 ? 0xFFFFFFFF : 0xFF9CA3AF, eased), false);

		if (tab == 0) {
			renderProfileTab(g, tier, accent, ry, cx, mouseX, mouseY, slideY, eased);
		} else {
			renderLeaderboardTab(g, accent, ry, cx, eased);
		}

		// ESC hint safely OUTSIDE the panel
		HonorFont.drawCentered(g, font, "Tekan ESC untuk menutup", cx, ry + ph + 8,
				HonorHudOverlay.withAlpha(0xFFA1A1AA, eased), false);
	}

	private void renderProfileTab(GuiGraphics g, ReputationTier tier, int accent, int ry, int cx,
								  int mouseX, int mouseY, int slideY, float alpha) {
		// Score & Honor gradient bar
		String scoreLine = "Skor " + HonorClient.score + " / 100  •  " + tier.label;
		HonorFont.drawCentered(g, font, scoreLine, cx, ry + 80, HonorHudOverlay.withAlpha(accent, alpha), false);

		int bx = px + 24;
		int by = ry + 96;
		int bw = pw - 48;
		HonorHudOverlay.drawSmoothHonorBar(g, bx, by, bw, 5, displayScore, alpha);

		// Tier effect & bounty/pity meta
		HonorFont.drawCentered(g, font, tier.effectSummary, cx, ry + 110, HonorHudOverlay.withAlpha(0xFFD4D4D8, alpha), false);
		String meta = "Sisa tebusan: " + HonorClient.bountyRemaining + "/10 Emerald  •  Pity: " + HonorClient.pityCounter + "/4";
		HonorFont.drawCentered(g, font, meta, cx, ry + 123, HonorHudOverlay.withAlpha(0xFF9CA3AF, alpha), false);

		// Subtle transparent Action Log subcard
		int logX = px + 18;
		int logY = ry + 139;
		int logW = pw - 36;
		int logH = 66;
		HonorHudOverlay.drawGlassPanel(g, logX, logY, logW, logH, 6,
				HonorHudOverlay.withAlpha(0x16FFFFFF, alpha),
				HonorHudOverlay.withAlpha(0x16FFFFFF, alpha));

		HonorFont.draw(g, font, "Catatan Aksi", logX + 10, logY + 6, HonorHudOverlay.withAlpha(0xFFE4E4E7, alpha), false);
		String[] log = HonorClient.recentLog;
		if (log.length == 0) {
			HonorFont.draw(g, font, "Belum ada catatan reputasi.", logX + 10, logY + 22, HonorHudOverlay.withAlpha(0xFF71717A, alpha), false);
		} else {
			int max = Math.min(4, log.length);
			for (int i = 0; i < max; i++) {
				String entry = log[i];
				int col = entry.startsWith("+") ? 0xFF86EFAC : (entry.startsWith("-") ? 0xFFFCA5A5 : 0xFFE4E4E7);
				HonorFont.draw(g, font, entry, logX + 10, logY + 19 + (i * 11), HonorHudOverlay.withAlpha(col, alpha), false);
			}
		}

		// Custom glass buttons with hover & disabled states
		boolean canPay = HonorClient.bountyRemaining > 0 && HonorClient.emeraldCount > 0;
		int rPayY = payY + slideY;
		int rHudY = hudY + slideY;

		String payLabel = HonorClient.bountyRemaining <= 0
				? "Batas Harian Penuh"
				: (HonorClient.emeraldCount <= 0 ? "Butuh 1 Emerald" : "Bayar Tebusan (1 Em)");
		drawGlassButton(g, payX, rPayY, payW, payH, payLabel, canPay,
				isInside(mouseX, mouseY, payX, rPayY, payW, payH), accent, alpha);

		String hudLabel = HonorClient.alwaysShowHud ? "HUD: Selalu" : "HUD: Auto";
		drawGlassButton(g, hudX, rHudY, hudW, hudH, hudLabel, true,
				isInside(mouseX, mouseY, hudX, rHudY, hudW, hudH), 0xFFF4F4F5, alpha);
	}

	private void renderLeaderboardTab(GuiGraphics g, int accent, int ry, int cx, float alpha) {
		int cardX = px + 18;
		int cardY = ry + 82;
		int cardW = pw - 36;
		int cardH = 148;
		HonorHudOverlay.drawGlassPanel(g, cardX, cardY, cardW, cardH, 6,
				HonorHudOverlay.withAlpha(0x16FFFFFF, alpha),
				HonorHudOverlay.withAlpha(0x16FFFFFF, alpha));

		// Personal record strip (singleplayer & multiplayer)
		String rec = "Rekor Tertinggi: " + HonorClient.personalBest + "  •  Terendah: " + HonorClient.personalWorst;
		HonorFont.drawCentered(g, font, rec, cx, cardY + 8, HonorHudOverlay.withAlpha(0xFFD4D4D8, alpha), false);
		g.fill(cardX + 10, cardY + 21, cardX + cardW - 10, cardY + 22, HonorHudOverlay.withAlpha(0x1FFFFFFF, alpha));

		String[] lb = HonorClient.leaderboard;
		if (lb.length == 0) {
			HonorFont.drawCentered(g, font, "Belum ada data pemain.", cx, cardY + 72,
					HonorHudOverlay.withAlpha(0xFF71717A, alpha), false);
			return;
		}
		int max = Math.min(7, lb.length);
		for (int i = 0; i < max; i++) {
			String[] parts = lb[i].split(":", 2);
			String name = parts[0];
			int sc = 0;
			if (parts.length == 2) {
				try { sc = Integer.parseInt(parts[1]); } catch (NumberFormatException ignored) {}
			}
			ReputationTier rowTier = ReputationTier.fromScore(sc);
			int rowAccent = HonorHudOverlay.accentFor(rowTier);
			int rowY = cardY + 28 + (i * 16);
			if (i % 2 == 0) {
				g.fill(cardX + 6, rowY - 2, cardX + cardW - 6, rowY + 11, HonorHudOverlay.withAlpha(0x12FFFFFF, alpha));
			}
			HonorFont.draw(g, font, (i + 1) + ". " + name, cardX + 12, rowY, HonorHudOverlay.withAlpha(0xFFF4F4F5, alpha), false);
			String right = sc + " • " + rowTier.label;
			HonorFont.draw(g, font, right, cardX + cardW - 12 - HonorFont.width(font, right), rowY,
					HonorHudOverlay.withAlpha(rowAccent, alpha), false);
		}
	}

	private void drawGlassButton(GuiGraphics g, int x, int y, int w, int h, String label,
								 boolean enabled, boolean hovered, int accent, float alpha) {
		int bg = !enabled ? 0x10FFFFFF : (hovered ? 0x38FFFFFF : 0x22FFFFFF);
		int brd = !enabled ? 0x14FFFFFF : (hovered ? accent : 0x32FFFFFF);
		int txt = !enabled ? 0xFF71717A : 0xFFF4F4F5;
		HonorHudOverlay.drawGlassPanel(g, x, y, w, h, 6,
				HonorHudOverlay.withAlpha(bg, alpha),
				HonorHudOverlay.withAlpha(brd, alpha));
		HonorFont.drawCentered(g, font, label, x + w / 2, y + (h - 9) / 2,
				HonorHudOverlay.withAlpha(txt, alpha), false);
	}

	@Override
	public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
		if (event.button() == 0) {
			double mx = event.x();
			double my = event.y();
			if (isInside(mx, my, tabX, tabY, tabW / 2, tabH)) {
				tab = 0;
				return true;
			}
			if (isInside(mx, my, tabX + tabW / 2, tabY, tabW / 2, tabH)) {
				tab = 1;
				return true;
			}
			if (tab == 0) {
				if (isInside(mx, my, payX, payY, payW, payH)) {
					if (HonorClient.bountyRemaining > 0 && HonorClient.emeraldCount > 0) {
						ClientPlayNetworking.send(new HonorNetworking.PayBountyPayload(1));
					}
					return true;
				}
				if (isInside(mx, my, hudX, hudY, hudW, hudH)) {
					HonorClient.alwaysShowHud = !HonorClient.alwaysShowHud;
					return true;
				}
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
