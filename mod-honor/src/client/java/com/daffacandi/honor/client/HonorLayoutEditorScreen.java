package com.daffacandi.honor.client;

import com.daffacandi.honor.ReputationTier;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.renderer.RenderPipelines;
import org.lwjgl.glfw.GLFW;

/**
 * Fullscreen transparent HUD editor directly over the live Minecraft world.
 * Supports selecting, dragging, scaling, snapping, and nudging ALL 4 notification slots:
 * honorNotif, outlawBanner, eventBanner, and giftToast.
 */
public class HonorLayoutEditorScreen extends Screen {
	private static final String TXT_HONOR = "+15 MENYEMBUHKAN WARGA";
	private static final String TXT_OUTLAW = "BURONAN DESA: WILAYAH MENOLAKMU";
	private static final String TXT_EVENT = "EVENT DESA: SERANGAN PILLAGER";
	private static final String TXT_GIFT = "HADIAH WARGA: +2 EMERALD";

	private final Screen parent;
	private final HonorUiConfig draft;
	private final ReputationTier previewTier;
	private int activeIdx = 0;

	private boolean dragging = false;
	private boolean draggingScale = false;
	private int dragOffX = 0;
	private int dragOffY = 0;
	private boolean snapCenterX = false;
	private boolean snapCenterY = false;
	private String statusMsg = "";
	private long statusUntilMs = 0L;
	private long openStartMs = 0L;
	private boolean closing = false;
	private long closeStartMs = 0L;
	private static final long CLOSE_MS = 135L;

	// Mini-toolbar layout
	private int barX, barY, barW, barH;
	private int sliderX, sliderY, sliderW;
	private int gridX, snapX, saveX, resetPosX, resetThemeX, backX, btnY, btnH;
	private int gridW = 44, snapW = 44, saveW = 42, resetPosW = 54, resetThemeW = 56, backW = 44;

	public HonorLayoutEditorScreen(Screen parent, HonorUiConfig draft, ReputationTier previewTier) {
		super(HonorFont.bold("Editor HUD"));
		this.parent = parent;
		this.draft = draft;
		this.previewTier = previewTier;
		this.openStartMs = System.currentTimeMillis();
	}

	private String activeSlot() {
		return HonorUiConfig.ALL_SLOTS[Math.floorMod(activeIdx, HonorUiConfig.ALL_SLOTS.length)];
	}

	private String textFor(String slot) {
		return switch (slot) {
			case HonorUiConfig.SLOT_OUTLAW_BANNER -> TXT_OUTLAW;
			case HonorUiConfig.SLOT_EVENT_BANNER -> TXT_EVENT;
			case HonorUiConfig.SLOT_GIFT_TOAST -> TXT_GIFT;
			default -> TXT_HONOR;
		};
	}

	private ReputationTier tierFor(String slot) {
		return switch (slot) {
			case HonorUiConfig.SLOT_OUTLAW_BANNER -> ReputationTier.OUTLAW;
			case HonorUiConfig.SLOT_EVENT_BANNER -> ReputationTier.DISTRUSTED;
			case HonorUiConfig.SLOT_GIFT_TOAST -> ReputationTier.HERO;
			default -> previewTier;
		};
	}

	private int baseW(String slot, HonorThemeRegistry.ThemeDef def) {
		return HonorHudOverlay.computeNotifBoxWidth(this.font, textFor(slot), def.crest() != null);
	}

	private int baseH(String slot) {
		return slot.equals(HonorUiConfig.SLOT_OUTLAW_BANNER) ? 28 : HonorHudOverlay.notifBoxHeight();
	}

	private int scaledW(String slot, HonorThemeRegistry.ThemeDef def, HonorUiConfig.LayoutEntry lay) {
		return Math.round(baseW(slot, def) * lay.scale);
	}

	private int scaledH(String slot, HonorUiConfig.LayoutEntry lay) {
		return Math.round(baseH(slot) * lay.scale);
	}

	private void clampEntry(String slot, HonorThemeRegistry.ThemeDef def, HonorUiConfig.LayoutEntry lay) {
		int sw = scaledW(slot, def, lay);
		int sh = scaledH(slot, lay);
		lay.posX = Math.clamp(lay.posX, 0, Math.max(0, this.width - sw));
		lay.posY = Math.clamp(lay.posY, 0, Math.max(0, this.height - sh));
	}

	@Override
	public void renderBackground(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
		g.fill(0, 0, this.width, this.height, 0x18000000);
	}

	private void computeToolbar(HonorUiConfig.LayoutEntry activeLay, int activeSh) {
		barW = Math.min(this.width - 8, 520);
		barH = 26;
		barX = (this.width - barW) / 2;
		boolean nearBottom = (activeLay.posY + activeSh) >= (this.height - barH - 18);
		barY = nearBottom ? 6 : (this.height - barH - 6);

		btnH = 16;
		btnY = barY + 5;
		backX = barX + barW - backW - 4;
		resetThemeX = backX - resetThemeW - 3;
		resetPosX = resetThemeX - resetPosW - 3;
		saveX = resetPosX - saveW - 3;
		snapX = saveX - snapW - 3;
		gridX = snapX - gridW - 3;
		sliderW = Math.max(32, Math.min(54, gridX - (barX + 124) - 6));
		sliderX = gridX - sliderW - 6;
		sliderY = barY + 8;
	}

	@Override
	public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
		long now = System.currentTimeMillis();
		boolean anim = HonorUiConfig.get().animOn();
		float openT = anim ? Math.min(1.0f, (now - openStartMs) / 180.0f) : 1.0f;
		float eased = anim ? (1.0f - (float) Math.pow(1.0f - openT, 3.0)) : 1.0f;
		if (closing) {
			float ct = Math.min(1.0f, (now - closeStartMs) / (float) CLOSE_MS);
			eased = Math.max(0.0f, 1.0f - ct);
			if (ct >= 1.0f) {
				if (this.minecraft != null) this.minecraft.setScreen(parent);
				return;
			}
		}
		float scOpen = anim ? (0.97f + 0.03f * eased) : 1.0f;
		g.pose().pushMatrix();
		g.pose().translate(this.width * 0.5f, this.height * 0.5f);
		g.pose().scale(scOpen, scOpen);
		g.pose().translate(-this.width * 0.5f, -this.height * 0.5f);
		String activeSlot = activeSlot();
		HonorUiConfig.LayoutEntry activeLay = draft.layout(activeSlot);
		HonorThemeRegistry.ThemeDef activeDef = HonorThemeRegistry.find(tierFor(activeSlot), draft.getThemeId(tierFor(activeSlot)));
		int activeAccent = HonorThemeRegistry.resolveAccent(activeDef, draft.getCustomAccent(tierFor(activeSlot)));
		clampEntry(activeSlot, activeDef, activeLay);
		computeToolbar(activeLay, scaledH(activeSlot, activeLay));

		// Fullscreen 16x16 grid
		if (draft.gridEnabled) {
			int gridCol = 0x20FFFFFF;
			for (int gx = 16; gx < this.width; gx += 16) g.fill(gx, 0, gx + 1, this.height, gridCol);
			for (int gy = 16; gy < this.height; gy += 16) g.fill(0, gy, this.width, gy + 1, gridCol);
		}

		// Dashed screen center guides when snapped
		if (draft.snapToGrid && (snapCenterX || snapCenterY)) {
			int guide = 0xCC000000 | activeAccent;
			if (snapCenterX) {
				int midX = this.width / 2;
				for (int dy = 0; dy < this.height; dy += 8) g.fill(midX, dy, midX + 1, Math.min(this.height, dy + 4), guide);
			}
			if (snapCenterY) {
				int midY = this.height / 2;
				for (int dx = 0; dx < this.width; dx += 8) g.fill(dx, midY, Math.min(this.width, dx + 4), midY + 1, guide);
			}
		}

		// Render all 4 notification slots simultaneously
		for (String slot : HonorUiConfig.ALL_SLOTS) {
			boolean isActive = slot.equals(activeSlot);
			ReputationTier t = tierFor(slot);
			HonorThemeRegistry.ThemeDef def = HonorThemeRegistry.find(t, draft.getThemeId(t));
			int acc = HonorThemeRegistry.resolveAccent(def, draft.getCustomAccent(t));
			HonorUiConfig.LayoutEntry lay = draft.layout(slot);
			clampEntry(slot, def, lay);
			int bw = baseW(slot, def);
			int bh = baseH(slot);
			int sw = Math.round(bw * lay.scale);
			int sh = Math.round(bh * lay.scale);
			String txt = textFor(slot);

			if (isActive) {
				// Full looping cinematic idle FX ONLY on the currently active/selected slot
				HonorUiConfig prev = HonorUiConfig.get();
				HonorUiConfig.EffectQuality oldQ = prev.effectQuality;
				boolean oldAnim = prev.enableAnimations, oldPart = prev.enableParticles, oldFx = prev.enableScreenEffects;
				prev.effectQuality = draft.effectQuality;
				prev.enableAnimations = draft.enableAnimations;
				prev.enableParticles = draft.enableParticles;
				prev.enableScreenEffects = draft.enableScreenEffects;
				long loopElapsed = 600L + (System.currentTimeMillis() % 6000L);
				HonorCinematicFx.renderBanner(g, this.font, lay.posX, lay.posY, lay.scale,
						def, acc, t, txt, slot.equals(HonorUiConfig.SLOT_EVENT_BANNER), loopElapsed, 10000L);
				prev.effectQuality = oldQ;
				prev.enableAnimations = oldAnim;
				prev.enableParticles = oldPart;
				prev.enableScreenEffects = oldFx;

				int rx = lay.posX, ry = lay.posY, hc = 0xFFFFFFFF;
				g.fill(rx - 1, ry - 1, rx + 5, ry, hc);
				g.fill(rx - 1, ry - 1, rx, ry + 5, hc);
				g.fill(rx + sw - 5, ry - 1, rx + sw + 1, ry, hc);
				g.fill(rx + sw, ry - 1, rx + sw + 1, ry + 5, hc);
				g.fill(rx - 1, ry + sh, rx + 5, ry + sh + 1, hc);
				g.fill(rx - 1, ry + sh - 5, rx, ry + sh + 1, hc);
				g.fill(rx + sw - 5, ry + sh, rx + sw + 1, ry + sh + 1, hc);
				g.fill(rx + sw, ry + sh - 5, rx + sw + 1, ry + sh + 1, hc);
				int ly = Math.max(0, ry - 10);
				HonorFont.draw(g, this.font, HonorUiConfig.slotLabel(slot), rx, ly, 0xFF000000 | acc, true);
			} else {
				// Inactive elements stay dim & static as clean alignment guides
				g.pose().pushMatrix();
				g.pose().translate(lay.posX, lay.posY);
				g.pose().scale(lay.scale, lay.scale);
				int bg1 = slot.equals(HonorUiConfig.SLOT_OUTLAW_BANNER) ? 0x1A0B0E : def.bg1();
				int bg2 = slot.equals(HonorUiConfig.SLOT_OUTLAW_BANNER) ? 0x3D1216 : def.bg2();
				HonorHudOverlay.drawBeveledGradient(g, 0, 0, bw, bh, 3, 0xAA000000 | bg1, 0xAA000000 | bg2, 0x55FFFFFF);
				int tx = 8;
				if (def.crest() != null) {
					g.blit(RenderPipelines.GUI_TEXTURED, def.crest(), 8, (bh - 14) / 2,
							0.0f, 0.0f, 14, 14, 14, 14, 0xBBFFFFFF);
					tx = 8 + 14 + 6;
				}
				HonorFont.drawBold(g, this.font, txt, tx, (bh - 9) / 2, 0xBB000000 | def.textAccent(), false);
				g.pose().popMatrix();
			}
		}

		// Compact floating mini-toolbar
		HonorHudOverlay.drawBeveledGradient(g, barX, barY, barW, barH, 3, 0xCC0D1117, 0xCC161B22, 0xCC000000 | activeAccent);
		String activeTxt = "AKTIF: " + HonorUiConfig.slotLabel(activeSlot);
		String posTxt = "X:" + activeLay.posX + " Y:" + activeLay.posY;
		HonorFont.draw(g, this.font, activeTxt, barX + 6, barY + 4, 0xFF000000 | activeAccent, false);
		HonorFont.draw(g, this.font, posTxt, barX + 6, barY + 14, 0xFFE2E8F0, false);

		int pct = Math.round(activeLay.scale * 100.0f);
		HonorFont.draw(g, this.font, pct + "%", sliderX - 24, barY + 9, 0xFF000000 | activeAccent, false);
		g.fill(sliderX, sliderY + 3, sliderX + sliderW, sliderY + 7, 0xFF2D3748);
		int fillW = Math.round(((activeLay.scale - 0.75f) / 0.75f) * sliderW);
		g.fill(sliderX, sliderY + 3, sliderX + fillW, sliderY + 7, 0xFF000000 | activeAccent);
		int kx = sliderX + Math.max(2, Math.min(sliderW - 2, fillW));
		g.fill(kx - 2, sliderY, kx + 2, sliderY + 10, 0xFFFFFFFF);

		drawBtn(g, gridX, btnY, gridW, btnH, draft.gridEnabled ? "GRID:ON" : "GRID:OFF",
				isInside(mouseX, mouseY, gridX, btnY, gridW, btnH), draft.gridEnabled ? activeAccent : 0x64748B);
		drawBtn(g, snapX, btnY, snapW, btnH, draft.snapToGrid ? "SNAP:ON" : "SNAP:OFF",
				isInside(mouseX, mouseY, snapX, btnY, snapW, btnH), draft.snapToGrid ? activeAccent : 0x64748B);
		drawBtn(g, saveX, btnY, saveW, btnH, "SIMPAN",
				isInside(mouseX, mouseY, saveX, btnY, saveW, btnH), 0x22C55E);
		drawBtn(g, resetPosX, btnY, resetPosW, btnH, "RESET POS",
				isInside(mouseX, mouseY, resetPosX, btnY, resetPosW, btnH), 0xF59E0B);
		drawBtn(g, resetThemeX, btnY, resetThemeW, btnH, "RESET TEMA",
				isInside(mouseX, mouseY, resetThemeX, btnY, resetThemeW, btnH), 0xE87A35);
		drawBtn(g, backX, btnY, backW, btnH, "KEMBALI",
				isInside(mouseX, mouseY, backX, btnY, backW, btnH), 0x94A3B8);

		if (System.currentTimeMillis() < statusUntilMs && !statusMsg.isEmpty()) {
			int sy = barY > this.height / 2 ? barY - 12 : barY + barH + 4;
			HonorFont.drawCentered(g, this.font, statusMsg, this.width / 2, sy, 0xFF86EFAC, true);
		}
		g.pose().popMatrix();
	}

	private void drawBtn(GuiGraphics g, int x, int y, int w, int h, String label, boolean hover, int accent) {
		int bg = hover ? 0xEE1F2937 : 0xCC111827;
		int brd = hover ? (0xFF000000 | accent) : (0x99000000 | accent);
		HonorHudOverlay.drawBeveledGradient(g, x, y, w, h, 2, bg, 0xCC0B0F19, brd);
		HonorFont.drawCentered(g, this.font, label, x + w / 2, y + (h - 9) / 2, hover ? 0xFFFFFFFF : 0xFFE2E8F0, false);
	}

	@Override
	public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
		if (event.button() == 0) {
			double mx = event.x(), my = event.y();
			String activeSlot = activeSlot();
			HonorUiConfig.LayoutEntry activeLay = draft.layout(activeSlot);
			HonorThemeRegistry.ThemeDef activeDef = HonorThemeRegistry.find(tierFor(activeSlot), draft.getThemeId(tierFor(activeSlot)));
			computeToolbar(activeLay, scaledH(activeSlot, activeLay));

			if (isInside(mx, my, sliderX, sliderY - 3, sliderW, 16)) {
				draggingScale = true;
				updateScale(mx, activeLay);
				return true;
			}
			if (isInside(mx, my, gridX, btnY, gridW, btnH)) { draft.gridEnabled = !draft.gridEnabled; return true; }
			if (isInside(mx, my, snapX, btnY, snapW, btnH)) { draft.snapToGrid = !draft.snapToGrid; return true; }
			if (isInside(mx, my, saveX, btnY, saveW, btnH)) {
				HonorNotifAudio.playUiClick();
				draft.sanitize();
				HonorUiConfig.get().applyFrom(draft);
				HonorUiConfig.get().save();
				statusMsg = "Tersimpan";
				statusUntilMs = System.currentTimeMillis() + 2200L;
				return true;
			}
			if (isInside(mx, my, resetPosX, btnY, resetPosW, btnH)) {
				HonorNotifAudio.playUiClick();
				HonorUiConfig.LayoutEntry defLay = HonorUiConfig.defaultLayouts().get(activeSlot);
				draft.layouts.put(activeSlot, defLay.copy());
				HonorUiConfig.get().applyFrom(draft);
				HonorUiConfig.get().save();
				statusMsg = "Reset posisi: " + HonorUiConfig.slotLabel(activeSlot);
				statusUntilMs = System.currentTimeMillis() + 2000L;
				return true;
			}
			if (isInside(mx, my, resetThemeX, btnY, resetThemeW, btnH)) {
				HonorNotifAudio.playUiClick();
				ReputationTier t = tierFor(activeSlot);
				draft.setThemeId(t, HonorThemeRegistry.defaultFor(t).id());
				draft.setCustomAccent(t, "");
				HonorUiConfig.get().applyFrom(draft);
				HonorUiConfig.get().save();
				statusMsg = "Reset tema: " + t.label;
				statusUntilMs = System.currentTimeMillis() + 2000L;
				return true;
			}
			if (isInside(mx, my, backX, btnY, backW, btnH)) {
				HonorNotifAudio.playUiClick();
				onClose();
				return true;
			}

			// Click-to-select any of the 4 notification slots (check top-most active first)
			for (int i = HonorUiConfig.ALL_SLOTS.length - 1; i >= 0; i--) {
				String slot = HonorUiConfig.ALL_SLOTS[i];
				HonorUiConfig.LayoutEntry lay = draft.layout(slot);
				HonorThemeRegistry.ThemeDef def = HonorThemeRegistry.find(tierFor(slot), draft.getThemeId(tierFor(slot)));
				int sw = scaledW(slot, def, lay);
				int sh = scaledH(slot, lay);
				if (isInside(mx, my, lay.posX, lay.posY, sw, sh)) {
					activeIdx = i;
					dragging = true;
					dragOffX = (int) mx - lay.posX;
					dragOffY = (int) my - lay.posY;
					return true;
				}
			}
			clampEntry(activeSlot, activeDef, activeLay);
		}
		return super.mouseClicked(event, doubleClick);
	}

	@Override
	public boolean mouseDragged(MouseButtonEvent event, double dx, double dy) {
		String activeSlot = activeSlot();
		HonorUiConfig.LayoutEntry lay = draft.layout(activeSlot);
		if (draggingScale) {
			updateScale(event.x(), lay);
			return true;
		}
		if (dragging) {
			HonorThemeRegistry.ThemeDef def = HonorThemeRegistry.find(tierFor(activeSlot), draft.getThemeId(tierFor(activeSlot)));
			int sw = scaledW(activeSlot, def, lay);
			int sh = scaledH(activeSlot, lay);
			int rawX = (int) event.x() - dragOffX;
			int rawY = (int) event.y() - dragOffY;
			snapCenterX = false;
			snapCenterY = false;
			if (draft.snapToGrid) {
				int gx = Math.round(rawX / 16.0f) * 16;
				int gy = Math.round(rawY / 16.0f) * 16;
				if (Math.abs(rawX - gx) <= 5) rawX = gx;
				if (Math.abs(rawY - gy) <= 5) rawY = gy;
				int centerX = (this.width - sw) / 2;
				int centerY = (this.height - sh) / 2;
				if (Math.abs(rawX - centerX) <= 6) { rawX = centerX; snapCenterX = true; }
				if (Math.abs(rawY - centerY) <= 6) { rawY = centerY; snapCenterY = true; }
				// Snap lightly to edges/centers of other notification boxes
				for (String other : HonorUiConfig.ALL_SLOTS) {
					if (other.equals(activeSlot)) continue;
					HonorUiConfig.LayoutEntry ol = draft.layout(other);
					if (Math.abs(rawX - ol.posX) <= 6) rawX = ol.posX;
					if (Math.abs(rawY - ol.posY) <= 6) rawY = ol.posY;
				}
			}
			lay.posX = Math.clamp(rawX, 0, Math.max(0, this.width - sw));
			lay.posY = Math.clamp(rawY, 0, Math.max(0, this.height - sh));
			return true;
		}
		return super.mouseDragged(event, dx, dy);
	}

	@Override
	public boolean mouseReleased(MouseButtonEvent event) {
		dragging = false;
		draggingScale = false;
		snapCenterX = false;
		snapCenterY = false;
		return super.mouseReleased(event);
	}

	@Override
	public boolean keyPressed(KeyEvent event) {
		if (event.key() == GLFW.GLFW_KEY_TAB) {
			activeIdx = (activeIdx + 1) % HonorUiConfig.ALL_SLOTS.length;
			return true;
		}
		int step = (event.modifiers() & GLFW.GLFW_MOD_SHIFT) != 0 ? 16 : 1;
		String slot = activeSlot();
		HonorUiConfig.LayoutEntry lay = draft.layout(slot);
		boolean moved = false;
		switch (event.key()) {
			case GLFW.GLFW_KEY_LEFT -> { lay.posX -= step; moved = true; }
			case GLFW.GLFW_KEY_RIGHT -> { lay.posX += step; moved = true; }
			case GLFW.GLFW_KEY_UP -> { lay.posY -= step; moved = true; }
			case GLFW.GLFW_KEY_DOWN -> { lay.posY += step; moved = true; }
			default -> {}
		}
		if (moved) {
			HonorThemeRegistry.ThemeDef def = HonorThemeRegistry.find(tierFor(slot), draft.getThemeId(tierFor(slot)));
			clampEntry(slot, def, lay);
			return true;
		}
		return super.keyPressed(event);
	}

	private void updateScale(double mx, HonorUiConfig.LayoutEntry lay) {
		float t = (float) Math.max(0.0, Math.min(1.0, (mx - sliderX) / Math.max(1, sliderW)));
		float raw = 0.75f + t * 0.75f;
		lay.scale = Math.max(0.75f, Math.min(1.50f, Math.round(raw * 20.0f) / 20.0f));
	}

	private static boolean isInside(double mx, double my, int x, int y, int w, int h) {
		return mx >= x && mx <= x + w && my >= y && my <= y + h;
	}

	@Override
	public void onClose() {
		if (closing) return;
		if (!HonorUiConfig.get().animOn()) {
			if (this.minecraft != null) this.minecraft.setScreen(parent);
			return;
		}
		closing = true;
		closeStartMs = System.currentTimeMillis();
	}

	@Override
	public boolean isPauseScreen() {
		return false;
	}
}
