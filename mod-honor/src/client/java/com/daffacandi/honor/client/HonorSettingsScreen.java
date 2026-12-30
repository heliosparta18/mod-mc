package com.daffacandi.honor.client;

import com.daffacandi.honor.ReputationTier;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;

import java.util.List;

/**
 * Client-side "PENGATURAN TEMA & LAYOUT" screen:
 * - Left: Interactive drag-and-drop preview canvas, 16x16 grid, magnetic center snap, scale slider.
 * - Right: Scrollable 5-tier x 3-theme selector with custom hex accent color & quick swatches.
 * Responsive: side-by-side on wide screens (>= 480px), tabbed on narrow screens.
 */
public class HonorSettingsScreen extends Screen {
	private static final int[] QUICK_SWATCHES = {0xEF4444, 0xE87A35, 0xF4C95D, 0x2ECC71, 0x62D6C0, 0x38BDF8, 0xC26BFF, 0xFFFFFF};

	private final Screen parent;
	private final HonorUiConfig draft;
	private ReputationTier previewTier;
	private int activeTab = 0; // 0 = Editor Layout, 1 = Pilihan Tema (used on narrow screens)
	private boolean wideMode = true;

	private int themeScroll = 0;
	private int maxThemeScroll = 0;
	private boolean draggingNotif = false;
	private boolean draggingScale = false;
	private int dragOffX = 0;
	private int dragOffY = 0;
	private boolean snappedCenterX = false;
	private boolean snappedCenterY = false;

	private String statusMsg = "";
	private long statusUntilMs = 0L;
	private EditBox hexInput;
	private long openStartMs = 0L;
	private boolean closing = false;
	private long closeStartMs = 0L;
	private Screen pendingNext = null;
	private static final long CLOSE_MS = 135L;

	// Layout rects
	private int leftX, leftY, leftW, leftH;
	private int canvasX, canvasY, canvasW, canvasH;
	private int sliderX, sliderY, sliderW;
	private int gridBtnX, gridBtnY, gridBtnW, btnH;
	private int snapBtnX, snapBtnY, snapBtnW;
	private int fullEditX, fullEditY, fullEditW, fullEditH;
	private int rightX, rightY, rightW, rightH;
	private int tab0X, tab1X, tabY, tabW;
	private int saveX, resetX, testX, actionY, actionW;
	private int hexBoxX, hexBoxY, hexResetX, hexResetY, hexResetW;

	public HonorSettingsScreen(Screen parent) {
		super(HonorFont.bold("Pengaturan Tema & Layout"));
		this.parent = parent;
		this.draft = HonorUiConfig.get().copy();
		this.previewTier = ReputationTier.fromScore(HonorClient.score);
	}

	@Override
	protected void init() {
		openStartMs = System.currentTimeMillis();
		closing = false;
		pendingNext = null;
		computeLayout();
		hexInput = new EditBox(this.font, hexBoxX, hexBoxY, 64, 14, Component.literal("Hex"));
		hexInput.setMaxLength(7);
		hexInput.setValue(draft.getCustomAccent(previewTier));
		hexInput.setHint(Component.literal("#RRGGBB"));
		hexInput.setResponder(text -> {
			String s = text.trim();
			if (s.isEmpty()) {
				draft.setCustomAccent(previewTier, "");
			} else {
				String norm = s.startsWith("#") ? s : "#" + s;
				if (HonorUiConfig.isValidHex(norm)) {
					draft.setCustomAccent(previewTier, norm);
				}
			}
		});
		addRenderableWidget(hexInput);
	}

	private void computeLayout() {
		wideMode = this.width >= 480;
		int margin = 12;
		tabY = 26;
		tabW = 148;
		tab0X = this.width / 2 - tabW - 4;
		tab1X = this.width / 2 + 4;

		int bodyTop = 46;
		int bodyH = Math.max(120, this.height - bodyTop - 54);
		btnH = 16;

		if (wideMode) {
			int gap = 10;
			int availW = Math.min(620, this.width - margin * 2);
			int startX = (this.width - availW) / 2;
			leftW = (availW - gap) * 52 / 100;
			rightW = availW - gap - leftW;
			leftX = startX;
			leftY = bodyTop;
			leftH = bodyH;
			rightX = leftX + leftW + gap;
			rightY = bodyTop;
			rightH = bodyH;
		} else {
			int availW = Math.min(340, this.width - margin * 2);
			int startX = (this.width - availW) / 2;
			leftX = startX; leftY = bodyTop; leftW = availW; leftH = bodyH;
			rightX = startX; rightY = bodyTop; rightW = availW; rightH = bodyH;
		}

		canvasX = leftX + 8;
		canvasY = leftY + 18;
		canvasW = leftW - 16;
		canvasH = Math.max(54, leftH - 110);

		sliderX = canvasX;
		sliderY = canvasY + canvasH + 16;
		sliderW = canvasW;

		gridBtnX = canvasX;
		gridBtnY = sliderY + 16;
		gridBtnW = (canvasW - 4) / 2;
		snapBtnX = gridBtnX + gridBtnW + 4;
		snapBtnY = gridBtnY;
		snapBtnW = canvasW - gridBtnW - 4;

		fullEditX = canvasX;
		fullEditY = gridBtnY + btnH + 4;
		fullEditW = canvasW;
		fullEditH = 20;

		hexBoxX = rightX + 8;
		hexBoxY = rightY + rightH - 22;
		hexResetW = 34;
		hexResetX = rightX + rightW - hexResetW - 8;
		hexResetY = hexBoxY;
		if (hexInput != null) {
			hexInput.setX(hexBoxX);
			hexInput.setY(hexBoxY);
			hexInput.visible = wideMode || activeTab == 1;
		}

		actionW = 104;
		int aGap = 8;
		int totalA = actionW * 3 + aGap * 2;
		saveX = (this.width - totalA) / 2;
		resetX = saveX + actionW + aGap;
		testX = resetX + actionW + aGap;
		actionY = this.height - 26;
	}

	private int[] previewRect() {
		HonorThemeRegistry.ThemeDef def = HonorThemeRegistry.find(previewTier, draft.getThemeId(previewTier));
		HonorUiConfig.LayoutEntry lay = draft.honorNotif();
		float sc = lay.scale;
		int w = Math.round(HonorHudOverlay.computeNotifBoxWidth(this.font, "+15 MENYEMBUHKAN WARGA", def.crest() != null) * sc);
		int h = Math.round(HonorHudOverlay.notifBoxHeight() * sc);
		int maxScreenW = Math.max(1, this.width - w);
		int maxScreenH = Math.max(1, this.height - h);
		int rx = canvasX + 2 + Math.round((Math.clamp(lay.posX, 0, maxScreenW) / (float) maxScreenW) * Math.max(0, canvasW - w - 4));
		int ry = canvasY + 2 + Math.round((Math.clamp(lay.posY, 0, maxScreenH) / (float) maxScreenH) * Math.max(0, canvasH - h - 4));
		int x = Math.clamp(rx, canvasX + 2, Math.max(canvasX + 2, canvasX + canvasW - w - 2));
		int y = Math.clamp(ry, canvasY + 2, Math.max(canvasY + 2, canvasY + canvasH - h - 2));
		return new int[]{x, y, w, h};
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
	public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
		computeLayout();
		long now = System.currentTimeMillis();
		boolean anim = HonorUiConfig.get().animOn();
		float t = anim ? Math.min(1.0f, (now - openStartMs) / 200.0f) : 1.0f;
		float eased = anim ? (1.0f - (float) Math.pow(1.0f - t, 3.0)) : 1.0f;
		if (closing) {
			float ct = Math.min(1.0f, (now - closeStartMs) / (float) CLOSE_MS);
			eased = Math.max(0.0f, 1.0f - ct);
			if (ct >= 1.0f) {
				Screen next = pendingNext;
				pendingNext = null;
				if (this.minecraft != null) this.minecraft.setScreen(next);
				return;
			}
		}
		float scale = anim ? (0.96f + 0.04f * eased) : 1.0f;

		HonorThemeRegistry.ThemeDef activeDef = HonorThemeRegistry.find(previewTier, draft.getThemeId(previewTier));
		int activeAccent = HonorThemeRegistry.resolveAccent(activeDef, draft.getCustomAccent(previewTier));

		// Layered dark tinted backdrop
		g.fill(0, 0, this.width, this.height, (Math.round(eased * 204.0f) << 24) | 0x0A0D14);
		g.pose().pushMatrix();
		g.pose().translate(this.width * 0.5f, this.height * 0.5f);
		g.pose().scale(scale, scale);
		g.pose().translate(-this.width * 0.5f, -this.height * 0.5f);

		// Metallic-accent header title
		int cx = this.width / 2;
		String title = "PENGATURAN TEMA & LAYOUT";
		int tw = HonorFont.boldWidth(font, title) + 28;
		HonorHudOverlay.drawBeveledGradient(g, cx - tw / 2, 5, tw, 17, 3, 0xEE181C24, 0xEE2B313E, 0xFF000000 | activeAccent);
		HonorFont.drawCenteredBold(g, font, title, cx, 9, 0xFFFFFFFF, true);

		// 2 compact tabs
		drawTab(g, tab0X, tabY, tabW, 14, "[EDITOR LAYOUT & NOTIFIKASI]", wideMode || activeTab == 0, activeAccent);
		drawTab(g, tab1X, tabY, tabW, 14, "[PILIHAN TEMA TIER]", wideMode || activeTab == 1, activeAccent);

		if (wideMode || activeTab == 0) {
			renderLeftPanel(g, mouseX, mouseY, activeDef, activeAccent, now);
		}
		if (wideMode || activeTab == 1) {
			renderRightPanel(g, mouseX, mouseY, activeAccent);
		}

		// Quality preset selector + fine-tune chips just above bottom actions
		int fxW = 70;
		int fxGap = 4;
		int fxTotal = fxW * 4 + fxGap * 3;
		int fxX = (this.width - fxTotal) / 2;
		int fxY = actionY - 19;
		String qLabel = "EFEK: " + (draft.isCustomEffectState() ? "CUSTOM"
				: (draft.effectQuality == null ? "ULTRA" : draft.effectQuality.label));
		int qCol = draft.isCustomEffectState() ? 0xF59E0B
				: (draft.effectQuality == HonorUiConfig.EffectQuality.OFF ? 0x64748B : activeAccent);
		drawBtn(g, fxX, fxY, fxW, 14, qLabel, isInside(mouseX, mouseY, fxX, fxY, fxW, 14), qCol);
		drawBtn(g, fxX + fxW + fxGap, fxY, fxW, 14, draft.enableAnimations ? "ANIM: ON" : "ANIM: OFF",
				isInside(mouseX, mouseY, fxX + fxW + fxGap, fxY, fxW, 14), draft.enableAnimations ? activeAccent : 0x64748B);
		drawBtn(g, fxX + (fxW + fxGap) * 2, fxY, fxW, 14, draft.enableParticles ? "PART: ON" : "PART: OFF",
				isInside(mouseX, mouseY, fxX + (fxW + fxGap) * 2, fxY, fxW, 14), draft.enableParticles ? activeAccent : 0x64748B);
		drawBtn(g, fxX + (fxW + fxGap) * 3, fxY, fxW, 14, draft.enableScreenEffects ? "FX: ON" : "FX: OFF",
				isInside(mouseX, mouseY, fxX + (fxW + fxGap) * 3, fxY, fxW, 14), draft.enableScreenEffects ? activeAccent : 0x64748B);

		// Bottom action buttons
		drawBtn(g, saveX, actionY, actionW, 18, "SIMPAN PERUBAHAN", isInside(mouseX, mouseY, saveX, actionY, actionW, 18), 0x22C55E);
		drawBtn(g, resetX, actionY, actionW, 18, "RESET DEFAULT", isInside(mouseX, mouseY, resetX, actionY, actionW, 18), 0x94A3B8);
		drawBtn(g, testX, actionY, actionW, 18, "UJI NOTIFIKASI (TEST)", isInside(mouseX, mouseY, testX, actionY, actionW, 18), activeAccent);

		if (now < statusUntilMs && !statusMsg.isEmpty()) {
			HonorFont.drawCentered(g, font, statusMsg, cx, fxY - 10, 0xFF86EFAC, false);
		}

		super.render(g, mouseX, mouseY, partialTick);
		g.pose().popMatrix();
	}

	private void renderLeftPanel(GuiGraphics g, int mouseX, int mouseY,
								 HonorThemeRegistry.ThemeDef def, int accent, long now) {
		HonorHudOverlay.drawBeveledGradient(g, leftX, leftY, leftW, leftH, 4, 0xDD10131A, 0xDD181D27, 0x88000000 | accent);
		HonorFont.draw(g, font, "Preview Notifikasi (" + previewTier.label + ")", leftX + 8, leftY + 6, 0xFFE2E8F0, false);

		// Canvas background
		g.fill(canvasX, canvasY, canvasX + canvasW, canvasY + canvasH, 0xBB090C12);
		g.fill(canvasX, canvasY, canvasX + canvasW, canvasY + 1, 0x44FFFFFF);
		g.fill(canvasX, canvasY + canvasH - 1, canvasX + canvasW, canvasY + canvasH, 0x44FFFFFF);
		g.fill(canvasX, canvasY, canvasX + 1, canvasY + canvasH, 0x44FFFFFF);
		g.fill(canvasX + canvasW - 1, canvasY, canvasX + canvasW, canvasY + canvasH, 0x44FFFFFF);

		// Optional 16x16 grid
		if (draft.gridEnabled) {
			int gridCol = 0x22FFFFFF;
			for (int gx = canvasX + 16; gx < canvasX + canvasW; gx += 16) {
				g.fill(gx, canvasY + 1, gx + 1, canvasY + canvasH - 1, gridCol);
			}
			for (int gy = canvasY + 16; gy < canvasY + canvasH; gy += 16) {
				g.fill(canvasX + 1, gy, canvasX + canvasW - 1, gy + 1, gridCol);
			}
		}

		// Dashed center guide lines when magnetically snapped
		if (draft.snapToGrid && (snappedCenterX || snappedCenterY)) {
			int guide = 0xBB000000 | accent;
			if (snappedCenterX) {
				int midX = canvasX + canvasW / 2;
				for (int dy = canvasY + 2; dy < canvasY + canvasH - 2; dy += 6) {
					g.fill(midX, dy, midX + 1, Math.min(canvasY + canvasH - 2, dy + 3), guide);
				}
			}
			if (snappedCenterY) {
				int midY = canvasY + canvasH / 2;
				for (int dx = canvasX + 2; dx < canvasX + canvasW - 2; dx += 6) {
					g.fill(dx, midY, Math.min(canvasX + canvasW - 2, dx + 3), midY + 1, guide);
				}
			}
		}

		// Draggable preview card using shared dynamic boxWidth renderer
		int[] r = previewRect();
		int rx = r[0], ry = r[1], rw = r[2], rh = r[3];
		HonorUiConfig.LayoutEntry lay = draft.honorNotif();
		HonorHudOverlay.renderNotifCard(g, this.font, rx, ry, lay.scale, def, accent, "+15 MENYEMBUHKAN WARGA", 1.0f);

		// Corner selection handles while hovering/dragging
		boolean hov = isInside(mouseX, mouseY, rx, ry, rw, rh);
		if (draggingNotif || hov) {
			int hCol = 0xFFFFFFFF;
			g.fill(rx - 1, ry - 1, rx + 4, ry, hCol);
			g.fill(rx - 1, ry - 1, rx, ry + 4, hCol);
			g.fill(rx + rw - 4, ry - 1, rx + rw + 1, ry, hCol);
			g.fill(rx + rw, ry - 1, rx + rw + 1, ry + 4, hCol);
			g.fill(rx - 1, ry + rh, rx + 4, ry + rh + 1, hCol);
			g.fill(rx - 1, ry + rh - 4, rx, ry + rh + 1, hCol);
			g.fill(rx + rw - 4, ry + rh, rx + rw + 1, ry + rh + 1, hCol);
			g.fill(rx + rw, ry + rh - 4, rx + rw + 1, ry + rh + 1, hCol);
		}

		// Live coordinates
		String posTxt = "POSISI: X: " + lay.posX + ", Y: " + lay.posY;
		HonorFont.draw(g, font, posTxt, canvasX, canvasY + canvasH + 4, 0xFFCBD5E1, false);

		// Scale slider (75% - 150%)
		int pct = Math.round(lay.scale * 100.0f);
		String scTxt = "SKALA: " + pct + "% (75% - 150%)";
		HonorFont.draw(g, font, scTxt, sliderX + sliderW - HonorFont.width(font, scTxt), canvasY + canvasH + 4, 0xFF000000 | accent, false);
		g.fill(sliderX, sliderY + 3, sliderX + sliderW, sliderY + 7, 0xFF27303F);
		float st = (lay.scale - 0.75f) / 0.75f;
		int fillW = Math.round(st * sliderW);
		g.fill(sliderX, sliderY + 3, sliderX + fillW, sliderY + 7, 0xFF000000 | accent);
		int knobX = sliderX + Math.max(2, Math.min(sliderW - 2, fillW));
		g.fill(knobX - 3, sliderY, knobX + 3, sliderY + 10, 0xFFFFFFFF);

		// Grid & Snap toggles + Fullscreen HUD editor button
		String gridTxt = draft.gridEnabled ? "GRID: AKTIF (16x16)" : "GRID: NONAKTIF";
		String snapTxt = draft.snapToGrid ? "SNAP: AKTIF (RINGAN)" : "SNAP: NONAKTIF";
		drawBtn(g, gridBtnX, gridBtnY, gridBtnW, btnH, gridTxt, isInside(mouseX, mouseY, gridBtnX, gridBtnY, gridBtnW, btnH),
				draft.gridEnabled ? accent : 0x64748B);
		drawBtn(g, snapBtnX, snapBtnY, snapBtnW, btnH, snapTxt, isInside(mouseX, mouseY, snapBtnX, snapBtnY, snapBtnW, btnH),
				draft.snapToGrid ? accent : 0x64748B);
		drawBtn(g, fullEditX, fullEditY, fullEditW, fullEditH, "EDIT DI LAYAR UTAMA",
				isInside(mouseX, mouseY, fullEditX, fullEditY, fullEditW, fullEditH), accent);
	}

	private void renderRightPanel(GuiGraphics g, int mouseX, int mouseY, int activeAccent) {
		HonorHudOverlay.drawBeveledGradient(g, rightX, rightY, rightW, rightH, 4, 0xDD10131A, 0xDD181D27, 0x88000000 | activeAccent);
		HonorFont.draw(g, font, "Pilihan Tema (5 Role x 3 Opsi)", rightX + 8, rightY + 6, 0xFFE2E8F0, false);

		int listTop = rightY + 18;
		int listBot = rightY + rightH - 46;
		int listH = Math.max(30, listBot - listTop);
		int tierBlockH = 14 + 3 * 22;
		int totalH = ReputationTier.values().length * (tierBlockH + 4) + 4;
		maxThemeScroll = Math.max(0, totalH - listH);
		themeScroll = Math.max(0, Math.min(themeScroll, maxThemeScroll));

		g.enableScissor(rightX + 4, listTop, rightX + rightW - 4, listBot);
		try {
			int curY = listTop - themeScroll;
			for (ReputationTier tier : ReputationTier.values()) {
				int headerCol = tier == previewTier ? 0xFF000000 | activeAccent : 0xFFCBD5E1;
				HonorFont.drawBold(g, font, tier.label.toUpperCase(), rightX + 10, curY + 2, headerCol, false);
				curY += 14;

				String selectedId = draft.getThemeId(tier);
				String customHex = draft.getCustomAccent(tier);
				List<HonorThemeRegistry.ThemeDef> defs = HonorThemeRegistry.listFor(tier);
				for (HonorThemeRegistry.ThemeDef d : defs) {
					boolean selected = d.id().equals(selectedId);
					int acc = selected ? HonorThemeRegistry.resolveAccent(d, customHex) : d.accent();
					int cardX = rightX + 8;
					int cardW = rightW - 16;
					int cardH = 19;
					int bg = selected ? (0xEE000000 | d.bg2()) : (0xCC000000 | d.bg1());
					int brd = selected ? (0xFF000000 | acc) : 0x44FFFFFF;
					HonorHudOverlay.drawBeveledGradient(g, cardX, curY, cardW, cardH, 2, bg, 0xEE000000 | d.bg1(), brd);
					// Swatch dot
					g.fill(cardX + 5, curY + 4, cardX + 11, curY + 15, 0xFF000000 | acc);
					if (selected) {
						g.fill(cardX + 7, curY + 7, cardX + 9, curY + 12, 0xFFFFFFFF);
					}
					HonorFont.draw(g, font, d.name(), cardX + 16, curY + 5, selected ? 0xFFFFFFFF : 0xFFCBD5E1, false);
					curY += 22;
				}
				curY += 4;
			}
		} finally {
			g.disableScissor();
		}

		// Compact custom accent color bar for currently previewed tier (6px gap below scissor)
		int accentBarY = listBot + 6;
		g.fill(rightX + 8, accentBarY, rightX + rightW - 8, accentBarY + 1, 0x33FFFFFF);
		HonorFont.draw(g, font, "Aksen (" + previewTier.label + "):", rightX + 8, accentBarY + 5, 0xFF94A3B8, false);
		int swStartX = rightX + rightW - 8 - (QUICK_SWATCHES.length * 10);
		for (int i = 0; i < QUICK_SWATCHES.length; i++) {
			int sx = swStartX + i * 10;
			g.fill(sx, accentBarY + 5, sx + 8, accentBarY + 13, 0xFF000000 | QUICK_SWATCHES[i]);
		}
		drawBtn(g, hexResetX, hexResetY, hexResetW, 14, "Reset", isInside(mouseX, mouseY, hexResetX, hexResetY, hexResetW, 14), 0x94A3B8);
	}

	private void drawTab(GuiGraphics g, int x, int y, int w, int h, String label, boolean active, int accent) {
		g.fill(x, y, x + w, y + h, active ? 0xDD1E293B : 0x880F172A);
		g.fill(x, y + h - 1, x + w, y + h, active ? (0xFF000000 | accent) : 0x33FFFFFF);
		HonorFont.drawCentered(g, font, label, x + w / 2, y + 3, active ? 0xFFFFFFFF : 0xFF94A3B8, false);
	}

	private void drawBtn(GuiGraphics g, int x, int y, int w, int h, String label, boolean hover, int accent) {
		int bg = hover ? 0xEE1F2937 : 0xCC111827;
		int brd = hover ? (0xFF000000 | accent) : (0x99000000 | accent);
		HonorHudOverlay.drawBeveledGradient(g, x, y, w, h, 2, bg, 0xCC0B0F19, brd);
		HonorFont.drawCentered(g, font, label, x + w / 2, y + (h - 9) / 2, hover ? 0xFFFFFFFF : 0xFFE2E8F0, false);
	}

	@Override
	public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
		if (event.button() == 0 && !closing) {
			double mx = event.x(), my = event.y();
			if (!wideMode) {
				if (isInside(mx, my, tab0X, tabY, tabW, 14)) { activeTab = 0; computeLayout(); return true; }
				if (isInside(mx, my, tab1X, tabY, tabW, 14)) { activeTab = 1; computeLayout(); return true; }
			}
			// Effect quality preset & fine-tune toggles
			int fxW = 70;
			int fxGap = 4;
			int fxTotal = fxW * 4 + fxGap * 3;
			int fxX = (this.width - fxTotal) / 2;
			int fxY = actionY - 19;
			if (isInside(mx, my, fxX, fxY, fxW, 14)) {
				HonorNotifAudio.playUiClick();
				if (draft.isCustomEffectState()) {
					draft.setEffectQuality(HonorUiConfig.EffectQuality.ULTRA);
				} else {
					HonorUiConfig.EffectQuality curQ = draft.effectQuality == null ? HonorUiConfig.EffectQuality.ULTRA : draft.effectQuality;
					draft.setEffectQuality(curQ.next());
				}
				HonorUiConfig.get().applyFrom(draft);
				HonorUiConfig.get().save();
				statusMsg = "Efek: " + draft.effectQuality.label + " (disimpan)";
				statusUntilMs = System.currentTimeMillis() + 1800L;
				return true;
			}
			if (isInside(mx, my, fxX + fxW + fxGap, fxY, fxW, 14)) {
				HonorNotifAudio.playUiClick();
				draft.enableAnimations = !draft.enableAnimations;
				HonorUiConfig.get().applyFrom(draft);
				HonorUiConfig.get().save();
				return true;
			}
			if (isInside(mx, my, fxX + (fxW + fxGap) * 2, fxY, fxW, 14)) {
				HonorNotifAudio.playUiClick();
				draft.enableParticles = !draft.enableParticles;
				HonorUiConfig.get().applyFrom(draft);
				HonorUiConfig.get().save();
				return true;
			}
			if (isInside(mx, my, fxX + (fxW + fxGap) * 3, fxY, fxW, 14)) {
				HonorNotifAudio.playUiClick();
				draft.enableScreenEffects = !draft.enableScreenEffects;
				HonorUiConfig.get().applyFrom(draft);
				HonorUiConfig.get().save();
				return true;
			}

			// Bottom actions
			if (isInside(mx, my, saveX, actionY, actionW, 18)) {
				HonorNotifAudio.playUiClick();
				HonorUiConfig.get().applyFrom(draft);
				HonorUiConfig.get().save();
				statusMsg = "Tersimpan ke honor_ui_config.json";
				statusUntilMs = System.currentTimeMillis() + 2500L;
				return true;
			}
			if (isInside(mx, my, resetX, actionY, actionW, 18)) {
				HonorNotifAudio.playUiClick();
				draft.resetToDefaults();
				hexInput.setValue("");
				statusMsg = "Reset ke default (belum disimpan)";
				statusUntilMs = System.currentTimeMillis() + 2200L;
				return true;
			}
			if (isInside(mx, my, testX, actionY, actionW, 18)) {
				HonorNotifAudio.playUiClick();
				HonorUiConfig.get().applyFrom(draft);
				HonorNotificationQueue.clear();
				HonorHudOverlay.triggerTestNotification(previewTier, "+15 MENYEMBUHKAN WARGA");
				HonorNotifAudio.playForTier(previewTier);
				statusMsg = "Pratinjau notifikasi ditampilkan";
				statusUntilMs = System.currentTimeMillis() + 1800L;
				return true;
			}

			if (wideMode || activeTab == 0) {
				int[] r = previewRect();
				if (isInside(mx, my, r[0], r[1], r[2], r[3])) {
					draggingNotif = true;
					dragOffX = (int) mx - r[0];
					dragOffY = (int) my - r[1];
					return true;
				}
				if (isInside(mx, my, sliderX, sliderY - 2, sliderW, 14)) {
					draggingScale = true;
					updateScaleFromMouse(mx);
					return true;
				}
				if (isInside(mx, my, gridBtnX, gridBtnY, gridBtnW, btnH)) {
					draft.gridEnabled = !draft.gridEnabled;
					return true;
				}
				if (isInside(mx, my, snapBtnX, snapBtnY, snapBtnW, btnH)) {
					draft.snapToGrid = !draft.snapToGrid;
					return true;
				}
				if (isInside(mx, my, fullEditX, fullEditY, fullEditW, fullEditH)) {
					if (this.minecraft != null) {
						this.minecraft.setScreen(new HonorLayoutEditorScreen(this, draft, previewTier));
					}
					return true;
				}
			}

			if (wideMode || activeTab == 1) {
				int listTop = rightY + 18;
				int listBot = rightY + rightH - 46;
				int accentBarY = listBot + 6;
				// Quick swatches
				int swStartX = rightX + rightW - 8 - (QUICK_SWATCHES.length * 10);
				for (int i = 0; i < QUICK_SWATCHES.length; i++) {
					int sx = swStartX + i * 10;
					if (isInside(mx, my, sx, accentBarY + 5, 8, 8)) {
						String hex = String.format("#%06X", QUICK_SWATCHES[i]);
						draft.setCustomAccent(previewTier, hex);
						hexInput.setValue(hex);
						return true;
					}
				}
				if (isInside(mx, my, hexResetX, hexResetY, hexResetW, 14)) {
					draft.setCustomAccent(previewTier, "");
					hexInput.setValue("");
					return true;
				}
				if (isInside(mx, my, rightX + 4, listTop, rightW - 8, listBot - listTop)) {
					int curY = listTop - themeScroll;
					for (ReputationTier tier : ReputationTier.values()) {
						if (my >= curY && my <= curY + 14) {
							previewTier = tier;
							hexInput.setValue(draft.getCustomAccent(tier));
							return true;
						}
						curY += 14;
						for (HonorThemeRegistry.ThemeDef d : HonorThemeRegistry.listFor(tier)) {
							if (my >= curY && my <= curY + 19) {
								previewTier = tier;
								draft.setThemeId(tier, d.id());
								hexInput.setValue(draft.getCustomAccent(tier));
								return true;
							}
							curY += 22;
						}
						curY += 4;
					}
				}
			}
		}
		return super.mouseClicked(event, doubleClick);
	}

	@Override
	public boolean mouseDragged(MouseButtonEvent event, double dx, double dy) {
		if (draggingScale) {
			updateScaleFromMouse(event.x());
			return true;
		}
		if (draggingNotif) {
			HonorThemeRegistry.ThemeDef def = HonorThemeRegistry.find(previewTier, draft.getThemeId(previewTier));
			HonorUiConfig.LayoutEntry lay = draft.honorNotif();
			float sc = lay.scale;
			int w = Math.round(HonorHudOverlay.computeNotifBoxWidth(this.font, "+15 MENYEMBUHKAN WARGA", def.crest() != null) * sc);
			int h = Math.round(HonorHudOverlay.notifBoxHeight() * sc);
			int targetX = (int) event.x() - dragOffX;
			int targetY = (int) event.y() - dragOffY;
			snappedCenterX = false;
			snappedCenterY = false;
			if (draft.snapToGrid) {
				int gridOffX = Math.round((targetX - canvasX) / 16.0f) * 16;
				int gridOffY = Math.round((targetY - canvasY) / 16.0f) * 16;
				if (Math.abs((targetX - canvasX) - gridOffX) <= 5) targetX = canvasX + gridOffX;
				if (Math.abs((targetY - canvasY) - gridOffY) <= 5) targetY = canvasY + gridOffY;
				int centerX = canvasX + (canvasW - w) / 2;
				int centerY = canvasY + (canvasH - h) / 2;
				if (Math.abs(targetX - centerX) <= 6) { targetX = centerX; snappedCenterX = true; }
				if (Math.abs(targetY - centerY) <= 6) { targetY = centerY; snappedCenterY = true; }
			}
			int availW = Math.max(1, canvasW - w - 4);
			int availH = Math.max(1, canvasH - h - 4);
			targetX = Math.clamp(targetX, canvasX + 2, Math.max(canvasX + 2, canvasX + canvasW - w - 2));
			targetY = Math.clamp(targetY, canvasY + 2, Math.max(canvasY + 2, canvasY + canvasH - h - 2));
			int maxScreenW = Math.max(0, this.width - w);
			int maxScreenH = Math.max(0, this.height - h);
			lay.posX = Math.clamp(Math.round(((targetX - canvasX - 2) / (float) availW) * maxScreenW), 0, maxScreenW);
			lay.posY = Math.clamp(Math.round(((targetY - canvasY - 2) / (float) availH) * maxScreenH), 0, maxScreenH);
			return true;
		}
		return super.mouseDragged(event, dx, dy);
	}

	@Override
	public boolean mouseReleased(MouseButtonEvent event) {
		draggingNotif = false;
		draggingScale = false;
		snappedCenterX = false;
		snappedCenterY = false;
		return super.mouseReleased(event);
	}

	@Override
	public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
		if ((wideMode || activeTab == 1) && isInside(mouseX, mouseY, rightX, rightY, rightW, rightH)) {
			themeScroll = Math.max(0, Math.min(maxThemeScroll, themeScroll + (scrollY < 0 ? 18 : -18)));
			return true;
		}
		return super.mouseScrolled(mouseX, mouseY, scrollX, scrollY);
	}

	private void updateScaleFromMouse(double mx) {
		float t = (float) Math.max(0.0, Math.min(1.0, (mx - sliderX) / Math.max(1, sliderW)));
		float raw = 0.75f + t * 0.75f;
		draft.honorNotif().scale = Math.max(0.75f, Math.min(1.50f, Math.round(raw * 20.0f) / 20.0f));
	}

	private static boolean isInside(double mx, double my, int x, int y, int w, int h) {
		return mx >= x && mx <= x + w && my >= y && my <= y + h;
	}

	@Override
	public void onClose() {
		beginClose(parent);
	}

	@Override
	public boolean isPauseScreen() {
		return false;
	}
}
