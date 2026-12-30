package com.aibuilder.ui;

import com.aibuilder.ai.AssistantRouter;
import com.aibuilder.ai.ChatMemory;
import com.aibuilder.blueprint.Blueprint;
import com.aibuilder.blueprint.BlueprintLibrary;
import com.aibuilder.blueprint.BlueprintManager;
import com.aibuilder.blueprint.ContainerStockCache;
import com.aibuilder.config.ModConfig;
import com.aibuilder.mining.MiningOreRenderer;
import com.aibuilder.mining.PinnedCoordsStore;
import com.aibuilder.render.hologram.HoloTransformHistory;
import com.aibuilder.render.hologram.HologramPlacement;
import com.aibuilder.render.hologram.LayerRange;
import com.aibuilder.render.hologram.SchematicWorldRenderer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.CharacterEvent;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.util.Util;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import org.lwjgl.glfw.GLFW;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Architectural Studio / Frosted Slate Monochrome Liquid Glass workspace.
 * - SDF anti-aliased rounded corners (AiUiFx 9-slice)
 * - Calm monochrome hierarchy with whitespace & hairline dividers
 * - Dynamic Grid/Layout (LEFT/RIGHT/TOP rail, Density, Width, Presets, HUD Editor)
 * - Command Palette (Ctrl+K), Zen Mode, Vein Grouping, Undo/Redo, Anchor, Chest Cache, Export
 */
public final class AiBuilderScreen extends Screen {
	public enum Tab { CHAT, BUILD, MINING, PREFS }
	public enum BuildSub { STUDIO, HOLO, BLOCKS }
	private enum BlockFilter { ALL, MISSING, DONE }

	private static final DateTimeFormatter TIME_FMT = DateTimeFormatter.ofPattern("HH:mm").withZone(ZoneId.systemDefault());
	private static final String[] CHAT_STARTERS = {"Ide rumah modern", "Resep crafting penting", "Level Y Diamond 1.21", "Tips mining aman"};
	private static final String[] PRESETS = {"Rumah", "Menara", "Gudang", "Jembatan", "Taman", "Pendopo"};
	private static final String[] CORNERS = {"TOP_LEFT", "TOP_RIGHT", "BOTTOM_LEFT", "BOTTOM_RIGHT"};
	private static final String[] ACCENTS = {"ICE_SILVER", "CRISP_CYAN", "SOFT_EMERALD", "PURE_WHITE"};
	private static final String[] ACCENT_NAMES = {"Silver", "Cyan", "Emerald", "White"};
	private static final String[] ANCHORS = {"CENTER", "FRONT_LEFT", "FRONT_RIGHT", "BACK_LEFT", "BACK_RIGHT"};
	private static final String[] ANCHOR_LABELS = {"CTR", "FL", "FR", "BL", "BR"};
	private static final int MAX_PROMPT_CHARS = 360;
	private static final int HEADER_H = 30;
	private static final int STATUS_H = 18;

	private Tab tab = Tab.CHAT;
	private BuildSub buildSub = BuildSub.STUDIO;
	private BlockFilter blockFilter = BlockFilter.ALL;

	private String chatInput = "";
	private boolean chatFocused = true;
	private String studioPrompt = "";
	private boolean studioFocused = false;
	private boolean generating = false;
	private boolean zenMode = false;
	private boolean paletteOpen = false;
	private String paletteQuery = "";
	private String statusMsg = "";
	private long statusMsgUntil = 0L;

	private float openProgress = 0.0f;
	private boolean closing = false;
	private float closeProgress = 0.0f;
	private long lastFrameNs = System.nanoTime();
	private float navPillPos = -1.0f;
	private float subPillX = -1.0f;
	private float tabFade = 1.0f;
	private float animatedBlockPct = 0.0f;

	private int chatScroll = 0;
	private int studioLibScroll = 0;
	private int blocksScroll = 0;
	private int miningScroll = 0;
	private int prefsScroll = 0;

	private long confirmClearHoloUntil = 0L;
	private long confirmResetPrefsUntil = 0L;
	private String confirmDelBpId = null;
	private long confirmDelBpUntil = 0L;
	private Runnable activeSliderDrag = null;

	private int px, py, pw, ph, cx, cy, cw, ch;
	private final List<ClickZone> clicks = new ArrayList<>();
	private record ClickZone(int x, int y, int w, int h, Runnable action) {
		boolean hit(double mx, double my) { return mx >= x && mx <= x + w && my >= y && my <= y + h; }
	}
	private record PaletteCmd(String label, String hint, Runnable run) {}

	public AiBuilderScreen() {
		super(Component.literal("AI Clarity"));
		AiSounds.panelOpen();
		AiUiConfig cfg = AiUiConfig.get();
		if (cfg.rememberLastTab) {
			try { this.tab = Tab.valueOf(cfg.lastTab); } catch (Exception ignored) { this.tab = Tab.CHAT; }
			try { this.buildSub = BuildSub.valueOf(cfg.lastBuildSubTab); } catch (Exception ignored) { this.buildSub = BuildSub.STUDIO; }
		}
	}

	public AiBuilderScreen(Tab initialTab) { this(); if (initialTab != null) this.tab = initialTab; }
	public AiBuilderScreen(Tab initialTab, BuildSub sub) { this(initialTab); if (sub != null) this.buildSub = sub; }

	@Override public boolean isPauseScreen() { return false; }
	@Override public void renderBackground(GuiGraphics g, int mx, int my, float pt) {}

	@Override
	public void onClose() {
		if (paletteOpen) { paletteOpen = false; paletteQuery = ""; AiSounds.panelClose(); return; }
		if (closing) return;
		AiSounds.panelClose();
		AiUiConfig cfg = AiUiConfig.get();
		cfg.lastTab = tab.name();
		cfg.lastBuildSubTab = buildSub.name();
		cfg.save();
		if (!cfg.animationsEnabled) { super.onClose(); return; }
		closing = true;
		closeProgress = 0.0f;
	}

	private void switchTab(Tab next) {
		if (next == tab || closing) return;
		AiSounds.tabSwitch();
		tab = next;
		tabFade = 0.0f;
		chatFocused = (next == Tab.CHAT);
		studioFocused = (next == Tab.BUILD && buildSub == BuildSub.STUDIO);
		activeSliderDrag = null;
		AiUiConfig.get().lastTab = tab.name();
		AiUiConfig.get().save();
	}

	private void switchBuildSub(BuildSub next) {
		if (next == buildSub) return;
		AiSounds.tabSwitch();
		buildSub = next;
		tabFade = 0.0f;
		studioFocused = (next == BuildSub.STUDIO);
		activeSliderDrag = null;
		AiUiConfig.get().lastBuildSubTab = buildSub.name();
		AiUiConfig.get().save();
	}

	private void notify(String msg) {
		statusMsg = msg;
		statusMsgUntil = System.currentTimeMillis() + 2600L;
		AiMiniHudOverlay.showToast(msg);
	}

	private void sendAiRequest(String text, boolean isChat) {
		String trimmed = text.trim();
		if (trimmed.isEmpty() || generating) return;
		generating = true;
		AiSounds.chatSend();
		ClaritySessionController.detectIntentAndWake(trimmed);
		ChatMemory.get().add("USER", trimmed, "USER", null);
		if (isChat) chatInput = "";
		notify("AI sedang memproses...");
		Minecraft mc = Minecraft.getInstance();
		AssistantRouter.handleInput(trimmed).thenAccept(res -> mc.execute(() -> {
			generating = false;
			AiSounds.chatReceive();
			ChatMemory.get().add(res.fromCloud() ? "AI_CLOUD" : "AI_LOCAL", res.text(), res.sourceTag(), res.blueprintId());
			if (chatScroll < 24) chatScroll = 0; // auto-scroll only when near bottom
			if (BlueprintManager.getActive() != null) {
				SchematicWorldRenderer.markAllDirty();
				if (AiUiConfig.get().autoPreviewAfterGenerate && !BlueprintManager.isVisible()) {
					BlueprintManager.toggleVisible();
				}
				notify("Blueprint siap: " + BlueprintManager.getActive().name);
			}
		}));
	}

	private void moveHoloHere() {
		Minecraft mc = Minecraft.getInstance();
		Blueprint bp = BlueprintManager.getActive();
		if (mc.player == null || bp == null) return;
		ClaritySessionController.touchBuild();
		HoloTransformHistory.pushCurrent();
		BlockPos base = mc.player.blockPosition().relative(mc.player.getDirection(), 3);
		BlockPos origin = HoloTransformHistory.computeOriginForAnchor(base, bp, BlueprintManager.getRotation(), AiUiConfig.get().holoAnchorMode);
		BlueprintManager.setAnchor(origin);
		SchematicWorldRenderer.markAllDirty();
		AiSounds.buildTransform();
		notify("Anchor dipindah (" + AiUiConfig.get().holoAnchorMode + ")");
	}

	@Override
	public void render(GuiGraphics g, int mx, int my, float pt) {
		long nowNs = System.nanoTime();
		float dt = Math.min(0.05f, Math.max(0.001f, (nowNs - lastFrameNs) / 1_000_000_000.0f));
		lastFrameNs = nowNs;

		AiUiConfig cfg = AiUiConfig.get();
		boolean anim = cfg.animationsEnabled;
		if (closing) {
			if (!anim) { super.onClose(); return; }
			closeProgress = Math.min(1.0f, closeProgress + dt / 0.12f);
			if (closeProgress >= 1.0f) { super.onClose(); return; }
		} else {
			openProgress = anim ? Math.min(1.0f, openProgress + dt / 0.18f) : 1.0f;
		}
		tabFade = anim ? Math.min(1.0f, tabFade + dt / 0.14f) : 1.0f;

		float ease = closing ? (1.0f - closeProgress) : (1.0f - (float) Math.pow(1.0 - openProgress, 3.0));
		float scale = closing ? (0.98f + 0.02f * ease) : (0.97f + 0.03f * ease);
		var m = AiGridLayout.metrics();

		clicks.clear();
		pw = AiGridLayout.workspaceWidth(width);
		ph = AiGridLayout.workspaceHeight(height);
		px = (width - pw) / 2;
		py = (height - ph) / 2;

		boolean railTop = !zenMode && "TOP".equals(cfg.navRailPosition);
		boolean railRight = !zenMode && "RIGHT".equals(cfg.navRailPosition);
		int navW = (!zenMode && !railTop) ? 84 : 0;
		int topRailH = railTop ? 26 : 0;

		cx = px + (railRight || zenMode || railTop ? m.pad() : navW + m.pad());
		cy = py + HEADER_H + topRailH + m.pad();
		cw = pw - navW - m.pad() * 2;
		ch = ph - HEADER_H - topRailH - STATUS_H - m.pad() * 2;

		// Soft calm backdrop + procedural vignette
		g.fill(0, 0, width, height, AiTheme.withAlpha(AiTheme.BACKDROP, ease));
		AiUiFx.drawVignette(g, ease * 0.55f);

		g.pose().pushMatrix();
		float midX = px + pw * 0.5f, midY = py + ph * 0.5f;
		g.pose().translate(midX, midY);
		g.pose().scale(scale, scale);
		g.pose().translate(-midX, -midY);

		int accent = AiTheme.accent();
		// Main rounded panel (radius 14) + subtle hairline rounded border
		AiUiFx.drawGlassPanel(g, px, py, pw, ph, 14,
				AiTheme.withAlpha(AiTheme.panelMain(), ease),
				AiTheme.withAlpha(0x1EFFFFFF, ease));
		AiUiFx.drawCornerGlow(g, px + 34, py + 24, 62, AiTheme.withAlpha(accent, 0.06f * ease));

		// Hairline dividers
		g.fill(px + 10, py + HEADER_H, px + pw - 10, py + HEADER_H + 1, 0x16FFFFFF);
		g.fill(px + 10, py + ph - STATUS_H, px + pw - 10, py + ph - STATUS_H + 1, 0x14FFFFFF);

		drawHeader(g, mx, my, accent);
		if (!zenMode) drawNavRail(g, mx, my, dt, accent, navW, railTop, railRight);

		int slideOff = Math.round((1.0f - tabFade) * 5.0f);
		g.enableScissor(cx - 2, cy - 2, cx + cw + 2, cy + ch + 2);
		g.pose().pushMatrix();
		g.pose().translate(0, slideOff);
		switch (tab) {
			case CHAT -> drawChat(g, mx, my, accent, dt);
			case BUILD -> drawBuild(g, mx, my, accent, dt);
			case MINING -> drawMining(g, mx, my, accent);
			case PREFS -> drawPrefs(g, mx, my, accent);
		}
		g.pose().popMatrix();
		g.disableScissor();

		drawStatusBar(g, accent);
		if (paletteOpen) drawCommandPalette(g, mx, my, accent);

		g.pose().popMatrix();
	}

	private void drawHeader(GuiGraphics g, int mx, int my, int accent) {
		AiFont.drawBold(g, font, "AI Clarity", px + 14, py + 11, AiTheme.TEXT_PRIMARY);
		int titleW = AiFont.boldWidth(font, "AI Clarity");

		boolean hasBp = BlueprintManager.getActive() != null;
		boolean mining = AiUiConfig.get().miningEnabled && ModConfig.isSingleplayerAllowed();
		int dotCol = generating ? AiTheme.STATUS_WARN : (mining ? 0xFF4CE6F5 : (hasBp ? AiTheme.STATUS_READY : AiTheme.TEXT_MUTED));
		String st = generating ? "Memproses" : (mining ? "Mining aktif" : (hasBp ? "Blueprint aktif" : "Studio siap"));
		if (System.currentTimeMillis() < statusMsgUntil && !statusMsg.isEmpty()) st = statusMsg;
		AiUiFx.drawRoundedRect(g, px + 22 + titleW, py + 13, 5, 5, 2, dotCol);
		AiFont.draw(g, font, AiFont.ellipsize(font, st, pw - titleW - 140), px + 31 + titleW, py + 11, AiTheme.TEXT_SECONDARY);

		// Master Toggle pill (always accessible; Chat remains active when OFF)
		boolean masterOn = ClaritySessionController.isMasterOn();
		drawBtn(g, px + pw - 118, py + 6, 40, 18, 6, masterOn ? "ON" : "OFF", mx, my,
				masterOn ? AiTheme.STATUS_READY : AiTheme.STATUS_ERROR, () -> ClaritySessionController.setMasterEnabled(!masterOn));
		// Zen Mode toggle
		drawBtn(g, px + pw - 74, py + 6, 44, 18, 6, zenMode ? "Normal" : "Zen", mx, my,
				zenMode ? accent : AiTheme.TEXT_SECONDARY, () -> zenMode = !zenMode);
		// Close button
		drawBtn(g, px + pw - 26, py + 6, 18, 18, 6, "×", mx, my, AiTheme.TEXT_SECONDARY, this::onClose);
	}

	private void drawNavRail(GuiGraphics g, int mx, int my, float dt, int accent, int navW, boolean railTop, boolean railRight) {
		Tab[] tabs = Tab.values();
		String[] labels = {"Chat", "Build", "Mining", "Prefs"};
		if (railTop) {
			int ry = py + HEADER_H + 5;
			int bw = (pw - 24 - 12) / 4;
			float targetX = px + 12 + tab.ordinal() * (bw + 4);
			navPillPos = (navPillPos < 0 || !AiUiConfig.get().animationsEnabled) ? targetX : navPillPos + (targetX - navPillPos) * Math.min(1f, dt * 14f);
			AiUiFx.drawGlassPanel(g, Math.round(navPillPos), ry, bw, 18, 9, AiTheme.SURFACE_HOVER, AiTheme.borderActive());
			for (int i = 0; i < tabs.length; i++) {
				int bx = px + 12 + i * (bw + 4);
				Tab t = tabs[i];
				AiFont.drawCentered(g, font, labels[i], bx + bw / 2, ry + 5, t == tab ? AiTheme.TEXT_PRIMARY : AiTheme.TEXT_SECONDARY);
				clicks.add(new ClickZone(bx, ry, bw, 18, () -> switchTab(t)));
			}
			g.fill(px + 10, ry + 21, px + pw - 10, ry + 22, 0x14FFFFFF);
			return;
		}

		int rx = railRight ? (px + pw - navW) : px;
		if (railRight) g.fill(rx, py + HEADER_H + 6, rx + 1, py + ph - STATUS_H - 6, 0x14FFFFFF);
		else g.fill(rx + navW, py + HEADER_H + 6, rx + navW + 1, py + ph - STATUS_H - 6, 0x14FFFFFF);

		int startY = py + HEADER_H + 8;
		int itemH = 24, gap = 4;
		float targetY = startY + tab.ordinal() * (itemH + gap);
		navPillPos = (navPillPos < 0 || !AiUiConfig.get().animationsEnabled) ? targetY : navPillPos + (targetY - navPillPos) * Math.min(1f, dt * 14f);
		int pillX = rx + 8, pillW = navW - 16;
		AiUiFx.drawGlassPanel(g, pillX, Math.round(navPillPos), pillW, itemH, 8, AiTheme.SURFACE_HOVER, AiTheme.borderActive());

		for (int i = 0; i < tabs.length; i++) {
			Tab t = tabs[i];
			int iy = startY + i * (itemH + gap);
			boolean act = t == tab;
			boolean h = mx >= pillX && mx <= pillX + pillW && my >= iy && my <= iy + itemH;
			if (h && !act) AiUiFx.drawRoundedRect(g, pillX, iy, pillW, itemH, 8, 0x0FFFFFFF);
			AiFont.draw(g, font, labels[i], pillX + 10, iy + 8, act ? AiTheme.TEXT_PRIMARY : (h ? AiTheme.ACCENT_SOFT : AiTheme.TEXT_SECONDARY));
			clicks.add(new ClickZone(pillX, iy, pillW, itemH, () -> switchTab(t)));
		}
	}

	private void drawStatusBar(GuiGraphics g, int accent) {
		int sy = py + ph - STATUS_H + 5;
		String sp = ModConfig.isSingleplayerAllowed() ? "Singleplayer" : "Multiplayer (Mining off)";
		int bpCount = BlueprintLibrary.listEntries().size();
		AiFont.draw(g, font, sp + "  •  " + bpCount + " blueprint", px + 14, sy, AiTheme.TEXT_MUTED);
		String right = "Ctrl+K Perintah";
		AiFont.draw(g, font, right, px + pw - 14 - AiFont.width(font, right), sy, AiTheme.TEXT_MUTED);
	}

	// ==================== TAB 1: CHAT ====================
	private void drawChat(GuiGraphics g, int mx, int my, int accent, float dt) {
		AiFont.drawBold(g, font, "Asisten AI", cx, cy + 2, AiTheme.TEXT_PRIMARY);
		drawBtn(g, cx + cw - 64, cy - 1, 64, 17, 7, "Clear Chat", mx, my, AiTheme.TEXT_SECONDARY, () -> {
			ChatMemory.get().clear();
			chatScroll = 0;
			notify("Riwayat chat dihapus");
		});

		int listY = cy + 20;
		int inputH = 26;
		int listH = cy + ch - inputH - listY - 8;
		List<ChatMemory.Message> msgs = ChatMemory.get().snapshot();
		int maxBubbleW = Math.round(cw * 0.78f);

		int totalH = generating ? 34 : 0;
		List<List<String>> wrapped = new ArrayList<>();
		for (ChatMemory.Message m : msgs) {
			List<String> ls = wrapLines(m.content(), maxBubbleW - 18, 12);
			wrapped.add(ls);
			int bh = 16 + ls.size() * 10 + (m.blueprint_id() != null && !m.isUser() ? 18 : 0);
			totalH += bh + 7;
		}
		int maxScroll = Math.max(0, totalH - listH);
		chatScroll = Math.max(0, Math.min(chatScroll, maxScroll));

		g.enableScissor(cx, listY, cx + cw, listY + listH);
		if (msgs.isEmpty() && !generating) {
			int midY = listY + listH / 2 - 36;
			AiFont.drawCenteredBold(g, font, "Mulai percakapan", cx + cw / 2, midY, AiTheme.TEXT_PRIMARY);
			AiFont.drawCentered(g, font, "Pilih topik cepat atau tulis pertanyaan di bawah.", cx + cw / 2, midY + 13, AiTheme.TEXT_MUTED);
			int cardW = (cw - 24) / 2;
			for (int i = 0; i < CHAT_STARTERS.length; i++) {
				int col = i % 2, row = i / 2;
				int sx = cx + 8 + col * (cardW + 8);
				int sy = midY + 30 + row * 26;
				String q = CHAT_STARTERS[i];
				drawBtn(g, sx, sy, cardW, 21, 9, q, mx, my, AiTheme.TEXT_SECONDARY, () -> sendAiRequest(q, true));
			}
		} else {
			int y = listY + listH - 4 + chatScroll - totalH;
			for (int i = 0; i < msgs.size(); i++) {
				ChatMemory.Message m = msgs.get(i);
				List<String> ls = wrapped.get(i);
				boolean hasBp = m.blueprint_id() != null && !m.isUser();
				int bw = Math.min(maxBubbleW, Math.max(96, longestWidth(ls) + 18));
				int bh = 16 + ls.size() * 10 + (hasBp ? 18 : 0);
				int bx = m.isUser() ? (cx + cw - bw - 6) : (cx + 2);
				if (y + bh >= listY && y <= listY + listH) {
					int bg = m.isUser() ? AiTheme.withAlpha(accent, 0.14f) : AiTheme.surfaceCard();
					int bd = m.isUser() ? AiTheme.withAlpha(accent, 0.28f) : 0x16FFFFFF;
					AiUiFx.drawGlassPanel(g, bx, y, bw, bh, 11, bg, bd);

					String hhmm = TIME_FMT.format(Instant.ofEpochMilli(m.timestamp_epoch_ms()));
					String sender = m.isUser() ? "Kamu" : "AI Studio";
					AiFont.draw(g, font, sender + "  " + hhmm, bx + 9, y + 4, AiTheme.TEXT_MUTED);

					boolean hoverBubble = mx >= bx && mx <= bx + bw && my >= y && my <= y + bh;
					if (!m.isUser() && hoverBubble) {
						String txt = m.content();
						drawBtn(g, bx + bw - 40, y + 2, 34, 12, 5, "Salin", mx, my, accent, () -> {
							Minecraft.getInstance().keyboardHandler.setClipboard(txt);
							notify("Teks disalin");
						});
					}
					for (int li = 0; li < ls.size(); li++) {
						renderRichLine(g, ls.get(li), bx + 9, y + 14 + li * 10, m.isUser() ? AiTheme.TEXT_PRIMARY : AiTheme.ACCENT_SOFT);
					}
					if (hasBp) {
						String bpId = m.blueprint_id();
						drawBtn(g, bx + 9, y + bh - 19, 82, 15, 6, "Preview Holo", mx, my, accent, () -> {
							Blueprint bp = BlueprintManager.load(bpId);
							if (bp != null) {
								Minecraft mc = Minecraft.getInstance();
								BlockPos a = mc.player != null ? mc.player.blockPosition().relative(mc.player.getDirection(), 3) : BlockPos.ZERO;
								BlueprintManager.setActive(bp, a);
							}
							switchTab(Tab.BUILD);
							switchBuildSub(BuildSub.HOLO);
						});
					}
				}
				y += bh + 7;
			}
			if (generating) {
				AiUiFx.drawGlassPanel(g, cx + 2, y, 56, 22, 10, AiTheme.surfaceCard(), 0x16FFFFFF);
				long phase = (System.currentTimeMillis() / 220L) % 3L;
				for (int d = 0; d < 3; d++) {
					int dc = d == phase ? accent : 0x559BA6B2;
					AiUiFx.drawRoundedRect(g, cx + 16 + d * 11, y + 9, 4, 4, 2, dc);
				}
			}
		}
		g.disableScissor();

		if (maxScroll > 0) {
			int sbH = Math.max(16, Math.round(listH * (listH / (float) totalH)));
			int sbY = listY + Math.round((listH - sbH) * (1.0f - chatScroll / (float) maxScroll));
			AiUiFx.drawRoundedRect(g, cx + cw - 3, sbY, 3, sbH, 2, AiTheme.withAlpha(accent, 0.45f));
		}

		// Soft rounded capsule input bar
		int iy = cy + ch - inputH;
		int iw = cw - 58;
		AiUiFx.drawGlassPanel(g, cx, iy, iw, inputH, 12, AiTheme.SURFACE_INPUT, chatFocused ? AiTheme.borderActive() : 0x1CFFFFFF);
		clicks.add(new ClickZone(cx, iy, iw, inputH, () -> { chatFocused = true; studioFocused = false; }));
		String show = chatInput.isEmpty() && !chatFocused ? "Ketik pesan..." : AiFont.ellipsize(font, chatInput, iw - 20);
		AiFont.draw(g, font, show, cx + 11, iy + 9, chatInput.isEmpty() && !chatFocused ? AiTheme.TEXT_MUTED : AiTheme.TEXT_PRIMARY);
		if (chatFocused && (System.currentTimeMillis() / 500L) % 2L == 0L) {
			int curX = cx + 11 + (chatInput.isEmpty() ? 0 : AiFont.width(font, show));
			g.fill(curX, iy + 7, curX + 1, iy + 18, accent);
		}
		boolean hasText = !chatInput.trim().isEmpty();
		drawBtn(g, cx + iw + 5, iy, 53, inputH, 12, generating ? "..." : "Kirim", mx, my,
				generating ? AiTheme.STATUS_WARN : (hasText ? accent : AiTheme.TEXT_MUTED), () -> sendAiRequest(chatInput, true));
	}

	private void renderRichLine(GuiGraphics g, String line, int x, int y, int baseCol) {
		if (line.startsWith("- ")) {
			AiUiFx.drawRoundedRect(g, x, y + 3, 3, 3, 1, AiTheme.TEXT_MUTED);
			x += 7;
			line = line.substring(2);
		}
		boolean bold = line.startsWith("**") && line.endsWith("**") && line.length() > 4;
		if (bold) {
			AiFont.drawBold(g, font, line.substring(2, line.length() - 2), x, y, AiTheme.TEXT_PRIMARY);
		} else {
			AiFont.draw(g, font, line.replace("`", ""), x, y, baseCol);
		}
	}

	// ==================== TAB 2: BUILD ====================
	private void drawBuild(GuiGraphics g, int mx, int my, int accent, float dt) {
		String[] sLabels = {"Studio", "Holo", "Blocks"};
		BuildSub[] sVals = BuildSub.values();
		int sw = (cw - 8) / 3;
		float targetX = cx + buildSub.ordinal() * (sw + 4);
		subPillX = (subPillX < 0 || !AiUiConfig.get().animationsEnabled) ? targetX : subPillX + (targetX - subPillX) * Math.min(1f, dt * 14f);

		AiUiFx.drawRoundedRect(g, cx, cy, cw, 21, 10, AiTheme.withAlpha(AiTheme.SURFACE_INPUT, 0.7f));
		AiUiFx.drawGlassPanel(g, Math.round(subPillX) + 2, cy + 2, sw - 2, 17, 8, AiTheme.SURFACE_HOVER, AiTheme.borderActive());
		for (int i = 0; i < 3; i++) {
			int sx = cx + i * (sw + 4);
			BuildSub target = sVals[i];
			AiFont.drawCentered(g, font, sLabels[i], sx + sw / 2, cy + 7, buildSub == target ? AiTheme.TEXT_PRIMARY : AiTheme.TEXT_SECONDARY);
			clicks.add(new ClickZone(sx, cy, sw, 21, () -> switchBuildSub(target)));
		}

		int subY = cy + 28, subH = ch - 28;
		switch (buildSub) {
			case STUDIO -> drawStudio(g, mx, my, subY, subH, accent);
			case HOLO -> drawHolo(g, mx, my, subY, accent);
			case BLOCKS -> drawBlocks(g, mx, my, subY, subH, accent, dt);
		}
	}

	private void drawStudio(GuiGraphics g, int mx, int my, int sy, int sh, int accent) {
		AiFont.drawBold(g, font, "Prompt Blueprint", cx, sy, AiTheme.TEXT_PRIMARY);
		String cnt = studioPrompt.length() + "/" + MAX_PROMPT_CHARS;
		AiFont.draw(g, font, cnt, cx + cw - AiFont.width(font, cnt), sy + 1, AiTheme.TEXT_MUTED);

		int iy = sy + 13, ih = 40;
		AiUiFx.drawGlassPanel(g, cx, iy, cw, ih, 10, AiTheme.SURFACE_INPUT, studioFocused ? AiTheme.borderActive() : 0x18FFFFFF);
		clicks.add(new ClickZone(cx, iy, cw, ih, () -> { studioFocused = true; chatFocused = false; }));
		String show = studioPrompt.isEmpty() && !studioFocused ? "Contoh: Buat rumah kayu 2 lantai..." : studioPrompt;
		List<String> lines = wrapLines(show, cw - 16, 3);
		for (int i = 0; i < lines.size(); i++) {
			AiFont.draw(g, font, lines.get(i), cx + 8, iy + 6 + i * 10, studioPrompt.isEmpty() && !studioFocused ? AiTheme.TEXT_MUTED : AiTheme.TEXT_PRIMARY);
		}

		int chipY = iy + ih + 5, chipX = cx;
		for (String p : PRESETS) {
			int pwChip = AiFont.width(font, p) + 12;
			if (chipX + pwChip > cx + cw) break;
			String pt = "Buat " + p.toLowerCase() + " Minecraft yang rapi";
			drawBtn(g, chipX, chipY, pwChip, 16, 8, p, mx, my, AiTheme.TEXT_SECONDARY, () -> { studioPrompt = pt; studioFocused = true; });
			chipX += pwChip + 3;
		}

		int gy = chipY + 21;
		drawBtn(g, cx, gy, cw, 20, 9, generating ? "Generating..." : "Generate Blueprint", mx, my,
				generating ? AiTheme.STATUS_WARN : accent, () -> sendAiRequest(studioPrompt, false));
		if (generating && AiUiConfig.get().animationsEnabled) {
			float phase = (System.currentTimeMillis() % 1200L) / 1200.0f;
			AiUiFx.drawHoverSheen(g, cx + Math.round(phase * (cw - 48)), gy + 1, 48, 18, AiTheme.withAlpha(accent, 0.26f));
		}

		int cardY = gy + 26, cardH = 38;
		AiUiFx.drawGlassPanel(g, cx, cardY, cw, cardH, 10, AiTheme.surfaceCard(), 0x16FFFFFF);
		Blueprint active = BlueprintManager.getActive();
		if (active == null) {
			AiFont.draw(g, font, "Belum ada blueprint aktif.", cx + 10, cardY + 14, AiTheme.TEXT_MUTED);
		} else {
			AiFont.drawBold(g, font, AiFont.ellipsize(font, active.name, cw - 156), cx + 10, cardY + 8, AiTheme.TEXT_PRIMARY);
			AiFont.draw(g, font, active.size[0] + "×" + active.size[1] + "×" + active.size[2] + "  •  " + active.blocks.size() + " blok", cx + 10, cardY + 21, AiTheme.TEXT_SECONDARY);
			drawBtn(g, cx + cw - 134, cardY + 10, 52, 18, 7, "Simpan", mx, my, AiTheme.STATUS_READY, () -> {
				String s = BlueprintLibrary.saveActive();
				notify(s != null ? "Disimpan: " + s : "Gagal menyimpan");
			});
			drawBtn(g, cx + cw - 78, cardY + 10, 70, 18, 7, "Preview", mx, my, accent, () -> switchBuildSub(BuildSub.HOLO));
		}

		int libY = cardY + cardH + 7;
		AiFont.drawBold(g, font, "Library Blueprint", cx, libY, AiTheme.TEXT_SECONDARY);
		int listY = libY + 13, listH = Math.max(24, sy + sh - listY);
		List<BlueprintLibrary.Entry> entries = BlueprintLibrary.listEntries();
		int rowH = 22;
		studioLibScroll = Math.max(0, Math.min(studioLibScroll, Math.max(0, entries.size() * rowH - listH)));

		g.enableScissor(cx, listY, cx + cw, listY + listH);
		for (int i = 0; i < entries.size(); i++) {
			int ry = listY + i * rowH - studioLibScroll;
			if (ry + rowH < listY || ry > listY + listH) continue;
			var e = entries.get(i);
			boolean hover = mx >= cx && mx <= cx + cw && my >= ry && my <= ry + rowH - 2;
			if (hover) AiUiFx.drawRoundedRect(g, cx, ry, cw - 4, rowH - 2, 7, 0x0CFFFFFF);
			g.fill(cx + 4, ry + rowH - 2, cx + cw - 8, ry + rowH - 1, 0x10FFFFFF);
			AiFont.draw(g, font, AiFont.ellipsize(font, e.name(), cw - 185), cx + 6, ry + 5, AiTheme.TEXT_PRIMARY);
			AiFont.draw(g, font, e.w() + "×" + e.h() + "×" + e.l(), cx + cw - 168, ry + 5, AiTheme.TEXT_MUTED);
			drawBtn(g, cx + cw - 108, ry + 2, 58, 16, 6, "Muat", mx, my, accent, () -> {
				Minecraft mc = Minecraft.getInstance();
				BlockPos anchor = mc.player != null ? mc.player.blockPosition().relative(mc.player.getDirection(), 3) : BlockPos.ZERO;
				if (BlueprintLibrary.loadToHolo(e.id(), anchor)) { AiSounds.blueprintLoad(); notify("Dimuat: " + e.name()); switchBuildSub(BuildSub.HOLO); }
			});
			boolean armed = e.id().equals(confirmDelBpId) && System.currentTimeMillis() < confirmDelBpUntil;
			drawBtn(g, cx + cw - 46, ry + 2, 40, 16, 6, armed ? "Yakin?" : "Hapus", mx, my,
					armed ? AiTheme.STATUS_ERROR : 0xAA94A0B2, () -> {
						if (e.id().equals(confirmDelBpId) && System.currentTimeMillis() < confirmDelBpUntil) {
							BlueprintLibrary.delete(e.id()); confirmDelBpId = null; notify("Dihapus: " + e.name());
						} else { confirmDelBpId = e.id(); confirmDelBpUntil = System.currentTimeMillis() + 3000L; }
					});
		}
		g.disableScissor();
	}

	private void drawHolo(GuiGraphics g, int mx, int my, int y, int accent) {
		AiUiConfig cfg = AiUiConfig.get();
		int colW = (cw - 6) / 2;

		drawSwitch(g, cx, y, colW, "Hologram", BlueprintManager.isVisible(), mx, my, () -> {
			BlueprintManager.toggleVisible(); AiSounds.holoToggle(BlueprintManager.isVisible());
		});
		drawSwitch(g, cx + colW + 6, y, colW, "Crosshair Inspector", cfg.crosshairInspector, mx, my, () -> {
			cfg.crosshairInspector = !cfg.crosshairInspector; cfg.save(); AiUiAudio.playToggle(cfg.crosshairInspector);
		});
		y += 22;
		drawSwitch(g, cx, y, colW, "Bounding Box", cfg.showBoundingBox, mx, my, () -> {
			cfg.showBoundingBox = !cfg.showBoundingBox; cfg.applyToRenderer(); cfg.save();
		});
		drawSwitch(g, cx + colW + 6, y, colW, "Extra Block", cfg.showExtraBlocks, mx, my, () -> {
			cfg.showExtraBlocks = !cfg.showExtraBlocks; cfg.applyToRenderer(); cfg.save();
		});
		y += 26;

		// Layer mode + Undo/Redo
		HologramPlacement pl = SchematicWorldRenderer.getPlacement();
		LayerRange.Mode curMode = pl != null ? pl.getLayerRange().getMode() : LayerRange.Mode.ALL;
		int curY = pl != null ? pl.getLayerRange().getActiveY() : 0;
		int segW = cw - 92;
		drawSegmented(g, cx, y, segW, new String[]{"ALL", "SINGLE", "BELOW"}, new String[]{"ALL", "SINGLE_LAYER", "ALL_BELOW"}, curMode.name(), accent, v -> {
			HoloTransformHistory.pushCurrent();
			SchematicWorldRenderer.setLayerOverride(LayerRange.Mode.valueOf(v), curY);
		});
		drawBtn(g, cx + segW + 6, y, 40, 18, 7, "Undo", mx, my, HoloTransformHistory.canUndo() ? accent : AiTheme.TEXT_MUTED, () -> {
			if (HoloTransformHistory.undo()) { AiSounds.undo(); notify("Undo transform"); }
		});
		drawBtn(g, cx + segW + 50, y, 42, 18, 7, "Redo", mx, my, HoloTransformHistory.canRedo() ? accent : AiTheme.TEXT_MUTED, () -> {
			if (HoloTransformHistory.redo()) { AiSounds.redo(); notify("Redo transform"); }
		});
		y += 22;

		drawBtn(g, cx, y, 22, 18, 7, "-", mx, my, AiTheme.TEXT_PRIMARY, () -> {
			HoloTransformHistory.pushCurrent();
			SchematicWorldRenderer.setLayerOverride(curMode == LayerRange.Mode.ALL ? LayerRange.Mode.SINGLE_LAYER : curMode, Math.max(0, curY - 1));
			AiSounds.buildLayer();
		});
		AiUiFx.drawGlassPanel(g, cx + 26, y, 56, 18, 7, AiTheme.SURFACE_INPUT, 0x16FFFFFF);
		AiFont.drawCentered(g, font, "Y: " + curY, cx + 54, y + 5, AiTheme.TEXT_PRIMARY);
		drawBtn(g, cx + 86, y, 22, 18, 7, "+", mx, my, AiTheme.TEXT_PRIMARY, () -> {
			HoloTransformHistory.pushCurrent();
			SchematicWorldRenderer.setLayerOverride(curMode == LayerRange.Mode.ALL ? LayerRange.Mode.SINGLE_LAYER : curMode, curY + 1);
			AiSounds.buildLayer();
		});
		drawBtn(g, cx + 114, y, cw - 114, 18, 7, "Snap ke Kaki", mx, my, AiTheme.ACCENT_SOFT, () -> {
			Minecraft mc = Minecraft.getInstance();
			if (mc.player != null && BlueprintManager.getActive() != null) {
				HoloTransformHistory.pushCurrent();
				int dy = Math.max(0, mc.player.blockPosition().getY() - BlueprintManager.getAnchor().getY());
				SchematicWorldRenderer.setLayerOverride(curMode == LayerRange.Mode.ALL ? LayerRange.Mode.SINGLE_LAYER : curMode, dy);
			}
		});
		y += 24;

		// Alignment anchor
		AiFont.draw(g, font, "Anchor", cx, y + 4, AiTheme.TEXT_SECONDARY);
		drawSegmented(g, cx + 48, y, cw - 48, ANCHOR_LABELS, ANCHORS, cfg.holoAnchorMode, accent, v -> {
			cfg.holoAnchorMode = v; cfg.save(); moveHoloHere();
		});
		y += 23;

		drawSlider(g, cx, y, cw, String.format("Opacity: %.2f", cfg.defaultAlpha), (cfg.defaultAlpha - 0.15f) / 0.85f, accent, v -> {
			cfg.defaultAlpha = 0.15f + v * 0.85f; cfg.applyToRenderer();
		});
		y += 19;

		int tw = (cw - 8) / 3;
		drawBtn(g, cx, y, tw, 19, 8, "Move Here", mx, my, AiTheme.TEXT_PRIMARY, this::moveHoloHere);
		drawBtn(g, cx + tw + 4, y, tw, 19, 8, "Rotate 90°", mx, my, AiTheme.TEXT_PRIMARY, () -> {
			HoloTransformHistory.pushCurrent(); BlueprintManager.rotate90(); SchematicWorldRenderer.markAllDirty();
		});
		drawBtn(g, cx + (tw + 4) * 2, y, tw, 19, 8, "Mirror", mx, my, AiTheme.TEXT_PRIMARY, () -> {
			HoloTransformHistory.pushCurrent(); BlueprintManager.toggleMirror(); SchematicWorldRenderer.markAllDirty();
		});
		y += 23;

		String[] nLabels = {"X-", "X+", "Y-", "Y+", "Z-", "Z+"};
		int[][] nDirs = {{-1,0,0},{1,0,0},{0,-1,0},{0,1,0},{0,0,-1},{0,0,1}};
		int nw = (cw - 20) / 6;
		for (int i = 0; i < 6; i++) {
			int[] d = nDirs[i];
			drawBtn(g, cx + i * (nw + 4), y, nw, 17, 6, nLabels[i], mx, my, AiTheme.TEXT_SECONDARY, () -> {
				HoloTransformHistory.pushCurrent(); BlueprintManager.nudge(d[0], d[1], d[2]); SchematicWorldRenderer.markAllDirty();
			});
		}
		y += 24;

		boolean armed = System.currentTimeMillis() < confirmClearHoloUntil;
		drawBtn(g, cx, y, cw, 20, 8, armed ? "Yakin Hapus Hologram?" : "Clear Hologram", mx, my,
				armed ? AiTheme.STATUS_ERROR : AiTheme.TEXT_SECONDARY, () -> {
					if (System.currentTimeMillis() < confirmClearHoloUntil) {
						SchematicWorldRenderer.clearAll(); BlueprintManager.clear(); HoloTransformHistory.clear();
						confirmClearHoloUntil = 0L; notify("Hologram dihapus");
					} else confirmClearHoloUntil = System.currentTimeMillis() + 3000L;
				});
	}

	private void drawBlocks(GuiGraphics g, int mx, int my, int sy, int sh, int accent, float dt) {
		AiUiConfig cfg = AiUiConfig.get();
		var summary = SchematicWorldRenderer.getVerifierSummary();
		int total = summary.matched() + summary.missing() + summary.wrongState() + summary.wrongBlock();
		float targetPct = total > 0 ? summary.matched() / (float) total : 0.0f;
		animatedBlockPct += (targetPct - animatedBlockPct) * Math.min(1f, dt * 8f);

		AiFont.drawBold(g, font, "Material", cx, sy + 1, AiTheme.TEXT_PRIMARY);
		drawBtn(g, cx + cw - 170, sy - 2, 86, 16, 7, cfg.includeOpenedContainers ? "Chest: ON" : "Chest: OFF", mx, my,
				cfg.includeOpenedContainers ? AiTheme.STATUS_READY : AiTheme.TEXT_MUTED, () -> {
					cfg.includeOpenedContainers = !cfg.includeOpenedContainers; cfg.save();
				});
		drawBtn(g, cx + cw - 80, sy - 2, 80, 16, 7, "Salin Kurang", mx, my, accent, () -> exportMissingMaterials());

		AiUiFx.drawRoundedRect(g, cx, sy + 17, cw, 5, 2, 0x22FFFFFF);
		if (animatedBlockPct > 0.01f) {
			AiUiFx.drawRoundedRect(g, cx, sy + 17, Math.max(4, Math.round(cw * animatedBlockPct)), 5, 2,
					targetPct >= 0.999f && total > 0 ? AiTheme.STATUS_READY : accent);
		}

		int fy = sy + 26;
		drawSegmented(g, cx, fy, cw, new String[]{"Semua", "Kurang Saja", "Selesai"},
				new String[]{"ALL", "MISSING", "DONE"}, blockFilter.name(), accent, v -> { blockFilter = BlockFilter.valueOf(v); blocksScroll = 0; });

		int listY = fy + 23, listH = sy + sh - listY;
		if (BlueprintManager.getActive() == null) {
			AiFont.drawCentered(g, font, "Belum ada blueprint aktif.", cx + cw / 2, listY + 24, AiTheme.TEXT_MUTED);
			return;
		}
		List<BlueprintManager.MaterialLine> mats = BlueprintManager.calculateMaterials().stream()
				.filter(m -> {
					int totalOwned = m.owned() + (cfg.includeOpenedContainers ? ContainerStockCache.countInOpenedContainers(m.blockId()) : 0);
					int miss = Math.max(0, m.required() - totalOwned);
					return switch (blockFilter) { case ALL -> true; case MISSING -> miss > 0; case DONE -> miss == 0; };
				}).toList();
		int rowH = 23;
		blocksScroll = Math.max(0, Math.min(blocksScroll, Math.max(0, mats.size() * rowH - listH)));

		g.enableScissor(cx, listY, cx + cw, listY + listH);
		for (int i = 0; i < mats.size(); i++) {
			int ry = listY + i * rowH - blocksScroll;
			if (ry + rowH < listY || ry > listY + listH) continue;
			var m = mats.get(i);
			int inChest = cfg.includeOpenedContainers ? ContainerStockCache.countInOpenedContainers(m.blockId()) : 0;
			int owned = m.owned() + inChest;
			int miss = Math.max(0, m.required() - owned);
			g.fill(cx + 2, ry + rowH - 1, cx + cw - 6, ry + rowH, 0x10FFFFFF);
			g.renderItem(resolveItemStack(m.blockId()), cx + 2, ry + 2);
			AiFont.draw(g, font, AiFont.ellipsize(font, m.displayName() + (inChest > 0 ? " (+" + inChest + " chest)" : ""), cw - 115), cx + 22, ry + 4, AiTheme.TEXT_PRIMARY);
			int cCol = miss == 0 ? AiTheme.STATUS_READY : AiTheme.STATUS_WARN;
			String count = owned + " / " + m.required();
			AiFont.draw(g, font, count, cx + cw - 8 - AiFont.width(font, count), ry + 4, cCol);
			float mp = m.required() > 0 ? Math.min(1f, owned / (float) m.required()) : 1f;
			AiUiFx.drawRoundedRect(g, cx + 22, ry + 15, cw - 30, 3, 1, 0x20FFFFFF);
			if (mp > 0.01f) AiUiFx.drawRoundedRect(g, cx + 22, ry + 15, Math.max(2, Math.round((cw - 30) * mp)), 3, 1, cCol);
		}
		g.disableScissor();
	}

	private void exportMissingMaterials() {
		Blueprint bp = BlueprintManager.getActive();
		if (bp == null) { notify("Belum ada blueprint aktif"); return; }
		AiUiConfig cfg = AiUiConfig.get();
		StringBuilder sb = new StringBuilder("[AI Clarity] Material Kurang - ").append(bp.name).append("\n");
		int missingCount = 0;
		for (var m : BlueprintManager.calculateMaterials()) {
			int owned = m.owned() + (cfg.includeOpenedContainers ? ContainerStockCache.countInOpenedContainers(m.blockId()) : 0);
			int miss = Math.max(0, m.required() - owned);
			if (miss > 0) {
				sb.append("- ").append(m.displayName()).append(": ").append(miss).append("\n");
				missingCount++;
			}
		}
		if (missingCount == 0) { notify("Semua material cukup"); return; }
		Minecraft.getInstance().keyboardHandler.setClipboard(sb.toString());
		notify("Daftar material disalin");
	}

	// ==================== TAB 3: MINING ====================
	private void drawMining(GuiGraphics g, int mx, int my, int accent) {
		AiUiConfig cfg = AiUiConfig.get();
		if (!ModConfig.isSingleplayerAllowed()) {
			AiUiFx.drawGlassPanel(g, cx, cy, cw, 44, 10, AiTheme.surfaceCard(), AiTheme.withAlpha(AiTheme.STATUS_WARN, 0.5f));
			AiFont.drawBold(g, font, "Khusus Singleplayer", cx + 10, cy + 10, AiTheme.STATUS_WARN);
			AiFont.draw(g, font, "Pemindai ore nonaktif di server multiplayer.", cx + 10, cy + 24, AiTheme.TEXT_SECONDARY);
			return;
		}
		int y = cy, colW = (cw - 6) / 2;
		drawSwitch(g, cx, y, colW, "Ore Highlight", cfg.miningEnabled, mx, my, () -> {
			cfg.miningEnabled = !cfg.miningEnabled; cfg.save(); MiningOreRenderer.forceRescan(); AiSounds.miningToggle(cfg.miningEnabled);
		});
		drawSwitch(g, cx + colW + 6, y, colW, "Group Vein", cfg.miningGroupVeins, mx, my, () -> {
			cfg.miningGroupVeins = !cfg.miningGroupVeins; cfg.save(); AiUiAudio.playToggle(cfg.miningGroupVeins);
		});
		y += 22;

		// 3x3 monochrome ore tiles with 2px colored stripe only (anti-slop!)
		int gw = (cw - 8) / 3;
		for (int i = 0; i < MiningOreRenderer.ORES.size(); i++) {
			var spec = MiningOreRenderer.ORES.get(i);
			int ox = cx + (i % 3) * (gw + 4), oy = y + (i / 3) * 21;
			boolean sel = cfg.selectedOres.contains(spec.id());
			AiUiFx.drawGlassPanel(g, ox, oy, gw, 19, 8, sel ? AiTheme.SURFACE_HOVER : AiTheme.surfaceCard(), sel ? 0x2FFFFFFF : 0x12FFFFFF);
			if (sel) AiUiFx.drawRoundedRect(g, ox + 2, oy + 4, 2, 11, 1, spec.argb(240));
			g.renderItem(new ItemStack(spec.iconItem()), ox + 5, oy + 1);
			AiFont.draw(g, font, AiFont.ellipsize(font, spec.label(), gw - 26), ox + 24, oy + 6, sel ? AiTheme.TEXT_PRIMARY : AiTheme.TEXT_MUTED);
			clicks.add(new ClickZone(ox, oy, gw, 19, () -> {
				if (cfg.selectedOres.contains(spec.id())) cfg.selectedOres.remove(spec.id()); else cfg.selectedOres.add(spec.id());
				cfg.save(); MiningOreRenderer.forceRescan(); ClaritySessionController.touchMining(); AiSounds.miningFilterTick();
			}));
		}
		y += 65;

		drawSlider(g, cx, y, colW, "Radius: " + cfg.miningHorizontalRadius + "b", (cfg.miningHorizontalRadius - 8) / 56.0f, accent, v -> {
			cfg.miningHorizontalRadius = Math.round(8 + v * 56); MiningOreRenderer.forceRescan();
		});
		drawSlider(g, cx + colW + 6, y, colW, "Bawah: " + cfg.miningDepthDown + "b", (cfg.miningDepthDown - 4) / 44.0f, accent, v -> {
			cfg.miningDepthDown = Math.round(4 + v * 44); MiningOreRenderer.forceRescan();
		});
		y += 18;
		drawSwitch(g, cx, y, colW, "Tracer", cfg.miningTracer, mx, my, () -> { cfg.miningTracer = !cfg.miningTracer; cfg.save(); });
		drawSwitch(g, cx + colW + 6, y, colW, "Peringatan Lava", cfg.miningLavaWarning, mx, my, () -> { cfg.miningLavaWarning = !cfg.miningLavaWarning; cfg.save(); MiningOreRenderer.forceRescan(); });
		y += 23;

		Minecraft mc = Minecraft.getInstance();
		String dim = mc.level != null ? mc.level.dimension().identifier().toString() : "minecraft:overworld";
		var veins = MiningOreRenderer.getVeinsSnapshot();
		var found = MiningOreRenderer.getFoundSnapshot();
		var pins = PinnedCoordsStore.listForCurrent(dim);
		int countItems = cfg.miningGroupVeins ? Math.min(20, veins.size()) : Math.min(20, found.size());
		int headerY = y;
		AiFont.drawBold(g, font, (cfg.miningGroupVeins ? "Vein Terdekat (" + veins.size() + ")" : "Ore Terdekat (" + found.size() + ")")
				+ "  •  Ditambang: " + MiningOreRenderer.getSessionMinedCount(), cx, headerY + 1, AiTheme.TEXT_SECONDARY);
		int listY = headerY + 15;
		int listH = Math.max(20, cy + ch - listY);
		int rowH = 20;
		miningScroll = Math.max(0, Math.min(miningScroll, Math.max(0, 4 + Math.max(1, countItems) * rowH + 18 + pins.size() * rowH - listH)));

		g.enableScissor(cx, listY, cx + cw, listY + listH);
		int ry = listY + 2 - miningScroll;
		for (int i = 0; i < countItems; i++) {
			BlockPos pos; MiningOreRenderer.OreSpec spec; int cnt; double dist; boolean lava;
			if (cfg.miningGroupVeins) {
				var v = veins.get(i); pos = v.nearestPos(); spec = v.spec(); cnt = v.count(); dist = v.dist(); lava = v.nearLava();
			} else {
				var f = found.get(i); pos = f.pos(); spec = f.spec(); cnt = 1; dist = f.dist(); lava = f.nearLava();
			}
			if (ry + rowH >= listY && ry <= listY + listH) {
				boolean focused = pos.equals(MiningOreRenderer.getFocusedPos());
				if (focused) AiUiFx.drawRoundedRect(g, cx, ry, cw - 4, rowH - 2, 7, AiTheme.withAlpha(spec.argb(255), 0.14f));
				g.fill(cx + 2, ry + rowH - 1, cx + cw - 6, ry + rowH, 0x10FFFFFF);
				g.renderItem(new ItemStack(spec.iconItem()), cx + 2, ry + 1);
				String label = spec.label() + (cnt > 1 ? " Vein • " + cnt + " blok" : "") + " • " + Math.round(dist) + "m";
				AiFont.draw(g, font, AiFont.ellipsize(font, label, cw - 122), cx + 21, ry + 5, AiTheme.TEXT_PRIMARY);
				if (lava && cfg.miningLavaWarning) {
					AiUiFx.drawRoundedRect(g, cx + cw - 104, ry + 4, 28, 11, 5, AiTheme.withAlpha(AiTheme.LAVA_WARN, 0.22f));
					AiFont.drawCentered(g, font, "LAVA", cx + cw - 90, ry + 5, AiTheme.LAVA_WARN);
				}
				BlockPos fp = pos; String fl = spec.label(); int fc = spec.colorRgb();
				drawBtn(g, cx + cw - 72, ry + 2, 34, 15, 6, focused ? "Aktif" : "Fokus", mx, my, focused ? spec.argb(255) : AiTheme.TEXT_SECONDARY, () -> { MiningOreRenderer.setFocus(fp, fl, fc); ClaritySessionController.touchMining(); });
				drawBtn(g, cx + cw - 35, ry + 2, 28, 15, 6, "Pin", mx, my, AiTheme.STATUS_READY, () -> { PinnedCoordsStore.add(dim, fl, fp, ""); ClaritySessionController.touchMining(); notify("Dipin: " + fl); });
			}
			ry += rowH;
		}
		ry += 4;
		AiFont.drawBold(g, font, "Pinned (" + pins.size() + ")", cx, ry + 1, AiTheme.TEXT_SECONDARY);
		ry += 13;
		for (var pin : pins) {
			if (ry + rowH >= listY && ry <= listY + listH) {
				g.fill(cx + 2, ry + rowH - 1, cx + cw - 6, ry + rowH, 0x10FFFFFF);
				AiFont.draw(g, font, AiFont.ellipsize(font, pin.oreName() + "  (" + pin.x() + "," + pin.y() + "," + pin.z() + ")", cw - 82), cx + 6, ry + 5, AiTheme.TEXT_PRIMARY);
				drawBtn(g, cx + cw - 72, ry + 2, 34, 15, 6, "Fokus", mx, my, accent, () -> MiningOreRenderer.setFocus(pin.pos(), pin.oreName(), accent & 0xFFFFFF));
				drawBtn(g, cx + cw - 35, ry + 2, 28, 15, 6, "Hapus", mx, my, 0xAA94A0B2, () -> PinnedCoordsStore.remove(pin.id()));
			}
			ry += rowH;
		}
		g.disableScissor();
	}

	// ==================== TAB 4: PREFS ====================
	private void drawPrefs(GuiGraphics g, int mx, int my, int accent) {
		AiUiConfig cfg = AiUiConfig.get();
		Minecraft mc = Minecraft.getInstance();
		int playerY = mc.player != null ? mc.player.blockPosition().getY() : 64;
		int colW = (cw - 14) / 2;
		prefsScroll = Math.max(0, Math.min(prefsScroll, Math.max(0, 760 - ch)));

		g.enableScissor(cx, cy, cx + cw, cy + ch);
		int y = cy - prefsScroll;

		y = drawCardHeader(g, y, "Master Toggle & Auto-Hide", accent);
		drawSwitch(g, cx + 4, y, cw - 12, "Mod Aktif (ON/OFF — Chat tetap aktif)", cfg.masterEnabled, mx, my, () -> {
			ClaritySessionController.setMasterEnabled(!cfg.masterEnabled);
			AiUiAudio.playToggle(cfg.masterEnabled);
		});
		y += 22;
		drawSlider(g, cx + 4, y, cw - 12, "Mining Timeout: " + cfg.miningAutoHideSec + "d", (cfg.miningAutoHideSec - 30) / 570.0f, accent, v -> {
			cfg.miningAutoHideSec = Math.round(30 + v * 570);
		});
		y += 18;
		drawSlider(g, cx + 4, y, cw - 12, "Build Timeout: " + cfg.buildAutoHideSec + "d", (cfg.buildAutoHideSec - 30) / 570.0f, accent, v -> {
			cfg.buildAutoHideSec = Math.round(30 + v * 570);
		});
		y += 24;

		y = drawCardHeader(g, y, "Layout & Preset", accent);
		drawSegmented(g, cx + 4, y, cw - 12, new String[]{"Default", "Minimal", "Wide Chat", "Mining"},
				new String[]{"DEFAULT_STUDIO", "MINIMAL_CORNER", "WIDE_CHAT", "MINING_FOCUS"}, cfg.layoutPreset, accent, cfg::applyLayoutPreset);
		y += 22;
		drawSegmented(g, cx + 4, y, cw - 12, new String[]{"Kiri", "Kanan", "Atas"}, new String[]{"LEFT", "RIGHT", "TOP"}, cfg.navRailPosition, accent, v -> { cfg.navRailPosition = v; cfg.save(); });
		y += 22;
		drawSegmented(g, cx + 4, y, colW, new String[]{"Compact", "Balanced", "Spacious"}, new String[]{"COMPACT", "BALANCED", "SPACIOUS"}, cfg.layoutDensity, accent, v -> { cfg.layoutDensity = v; cfg.save(); });
		drawSegmented(g, cx + 10 + colW, y, colW, new String[]{"Default", "Lebar", "Penuh"}, new String[]{"DEFAULT", "WIDE", "FULL"}, cfg.workspaceWidth, accent, v -> { cfg.workspaceWidth = v; cfg.save(); });
		y += 22;
		drawBtn(g, cx + 4, y, cw - 12, 19, 8, "Atur Posisi HUD (Drag & Snap)", mx, my, accent, () -> minecraft.setScreen(new AiHudEditorScreen(this)));
		y += 26;

		y = drawCardHeader(g, y, "Tampilan & UI", accent);
		drawSlider(g, cx + 4, y, cw - 12, String.format("Glass Opacity: %.0f%%", cfg.glassOpacity * 100), (cfg.glassOpacity - 0.55f) / 0.43f, accent, v -> cfg.glassOpacity = 0.55f + v * 0.43f);
		y += 18;
		drawSegmented(g, cx + 4, y, cw - 12, ACCENT_NAMES, ACCENTS, cfg.accentPreset, accent, v -> { cfg.accentPreset = v; cfg.save(); });
		y += 22;
		drawSwitch(g, cx + 4, y, colW, "Efek Glow/Vignette", cfg.fxEnabled, mx, my, () -> { cfg.fxEnabled = !cfg.fxEnabled; cfg.save(); });
		drawSwitch(g, cx + 10 + colW, y, colW, "Animasi UI", cfg.animationsEnabled, mx, my, () -> { cfg.animationsEnabled = !cfg.animationsEnabled; cfg.save(); });
		y += 26;

		y = drawCardHeader(g, y, "Audio & Notifikasi", accent);
		drawSwitch(g, cx + 4, y, colW, "Suara UI (SFX)", cfg.soundsEnabled, mx, my, () -> { cfg.soundsEnabled = !cfg.soundsEnabled; cfg.save(); if (cfg.soundsEnabled) AiSounds.previewVolume(); });
		drawSwitch(g, cx + 10 + colW, y, colW, "Toast", cfg.toastEnabled, mx, my, () -> { cfg.toastEnabled = !cfg.toastEnabled; cfg.save(); AiSounds.toggle(cfg.toastEnabled); });
		y += 21;
		drawSlider(g, cx + 4, y, cw - 78, String.format("Volume SFX: %.0f%%", cfg.soundVolume * 100), cfg.soundVolume, accent, v -> { cfg.soundVolume = v; AiSounds.sliderTick(); });
		drawBtn(g, cx + cw - 70, y - 3, 62, 16, 6, "Tes Suara", mx, my, accent, () -> { cfg.save(); AiSounds.previewVolume(); notify("Tes suara SFX"); });
		y += 24;

		y = drawCardHeader(g, y, "Mini HUD Overlay", accent);
		drawSwitch(g, cx + 4, y, colW, "Mini HUD", cfg.miniHudEnabled, mx, my, () -> { cfg.miniHudEnabled = !cfg.miniHudEnabled; cfg.save(); });
		drawSwitch(g, cx + 10 + colW, y, colW, "Sembunyi saat F3", cfg.hudHideOnF3, mx, my, () -> { cfg.hudHideOnF3 = !cfg.hudHideOnF3; cfg.save(); });
		y += 22;
		drawSegmented(g, cx + 4, y, cw - 12, new String[]{"TL", "TR", "BL", "BR"}, CORNERS, cfg.miniHudCorner, accent, v -> { cfg.miniHudCorner = v; cfg.hudCustomX = -1; cfg.hudCustomY = -1; cfg.save(); });
		y += 22;
		drawSlider(g, cx + 4, y, cw - 12, String.format("Skala HUD: %.2fx", cfg.miniHudScale), (cfg.miniHudScale - 0.75f) / 0.60f, accent, v -> cfg.miniHudScale = 0.75f + v * 0.60f);
		y += 24;

		y = drawCardHeader(g, y, "Mining & Batas Scan", accent);
		drawSlider(g, cx + 4, y, cw - 12, "Jarak Samping: " + cfg.miningHorizontalRadius + "b", (cfg.miningHorizontalRadius - 8) / 56.0f, accent, v -> { cfg.miningHorizontalRadius = Math.round(8 + v * 56); MiningOreRenderer.forceRescan(); });
		y += 18;
		drawSlider(g, cx + 4, y, cw - 12, "Batas Bawah: " + cfg.miningDepthDown + "b (Y: " + (playerY - cfg.miningDepthDown) + ")", (cfg.miningDepthDown - 4) / 44.0f, accent, v -> { cfg.miningDepthDown = Math.round(4 + v * 44); MiningOreRenderer.forceRescan(); });
		y += 18;
		drawSlider(g, cx + 4, y, cw - 12, "Batas Atas: " + cfg.miningHeightUp + "b (Y: " + (playerY + cfg.miningHeightUp) + ")", (cfg.miningHeightUp - 2) / 22.0f, accent, v -> { cfg.miningHeightUp = Math.round(2 + v * 22); MiningOreRenderer.forceRescan(); });
		y += 18;
		drawSlider(g, cx + 4, y, cw - 12, "Max Ore: " + cfg.miningMaxRenderedOres, (cfg.miningMaxRenderedOres - 20) / 130.0f, accent, v -> cfg.miningMaxRenderedOres = Math.round(20 + v * 130));
		y += 20;
		drawSegmented(g, cx + 4, y, cw - 12, new String[]{"Cepat 10t", "Normal 20t", "Hemat 40t"}, new String[]{"10", "20", "40"}, String.valueOf(cfg.miningScanIntervalTicks), accent, v -> { cfg.miningScanIntervalTicks = Integer.parseInt(v); cfg.save(); });
		y += 26;

		y = drawCardHeader(g, y, "Hologram & Sistem", accent);
		drawSwitch(g, cx + 4, y, colW, "Auto-Preview AI", cfg.autoPreviewAfterGenerate, mx, my, () -> { cfg.autoPreviewAfterGenerate = !cfg.autoPreviewAfterGenerate; cfg.save(); });
		drawSwitch(g, cx + 10 + colW, y, colW, "Enter = Kirim", cfg.chatEnterToSend, mx, my, () -> { cfg.chatEnterToSend = !cfg.chatEnterToSend; cfg.save(); });
		y += 24;
		int bw3 = (cw - 20) / 3;
		drawBtn(g, cx + 4, y, bw3, 19, 7, "Folder Config", mx, my, AiTheme.TEXT_PRIMARY, () -> { try { Util.getPlatform().openPath(AiUiConfig.CONFIG_DIR); } catch (Exception ignored) {} });
		drawBtn(g, cx + 8 + bw3, y, bw3, 19, 7, "Reload", mx, my, accent, () -> { AiUiConfig.reload(); notify("Config dimuat ulang"); });
		boolean armed = System.currentTimeMillis() < confirmResetPrefsUntil;
		drawBtn(g, cx + 12 + bw3 * 2, y, bw3, 19, 7, armed ? "Yakin Reset?" : "Reset Semua", mx, my, armed ? AiTheme.STATUS_ERROR : AiTheme.STATUS_WARN, () -> {
			if (System.currentTimeMillis() < confirmResetPrefsUntil) { cfg.resetToDefaults(); confirmResetPrefsUntil = 0L; notify("Semua pengaturan direset"); }
			else confirmResetPrefsUntil = System.currentTimeMillis() + 3000L;
		});
		g.disableScissor();
	}

	// ==================== COMMAND PALETTE (Ctrl+K) ====================
	private void drawCommandPalette(GuiGraphics g, int mx, int my, int accent) {
		g.fill(px, py, px + pw, py + ph, 0x88000000);
		int mw = Math.min(280, pw - 40), mh = 180;
		int x = (width - mw) / 2, y = (height - mh) / 2;
		AiUiFx.drawGlassPanel(g, x, y, mw, mh, 12, AiTheme.panelMain(), AiTheme.borderActive());
		AiUiFx.drawRoundedRect(g, x + 8, y + 8, mw - 16, 22, 8, AiTheme.SURFACE_INPUT);
		AiFont.draw(g, font, paletteQuery.isEmpty() ? "Cari perintah..." : paletteQuery, x + 15, y + 15,
				paletteQuery.isEmpty() ? AiTheme.TEXT_MUTED : AiTheme.TEXT_PRIMARY);

		List<PaletteCmd> cmds = List.of(
				new PaletteCmd("Buka Chat", "Tab", () -> switchTab(Tab.CHAT)),
				new PaletteCmd("Buka Build Studio", "Tab", () -> { switchTab(Tab.BUILD); switchBuildSub(BuildSub.STUDIO); }),
				new PaletteCmd("Toggle Hologram", "Aksi", () -> { BlueprintManager.toggleVisible(); notify("Hologram: " + (BlueprintManager.isVisible() ? "ON" : "OFF")); }),
				new PaletteCmd("Toggle Mining Highlighter", "Aksi", () -> { var c = AiUiConfig.get(); c.miningEnabled = !c.miningEnabled; c.save(); MiningOreRenderer.forceRescan(); notify("Mining: " + (c.miningEnabled ? "ON" : "OFF")); }),
				new PaletteCmd("Simpan Blueprint Aktif", "Build", () -> { String s = BlueprintLibrary.saveActive(); notify(s != null ? "Disimpan: " + s : "Tidak ada blueprint"); }),
				new PaletteCmd("Atur Posisi HUD", "Layout", () -> minecraft.setScreen(new AiHudEditorScreen(this))),
				new PaletteCmd("Reset Layout", "Layout", () -> { AiUiConfig.get().resetLayoutOnly(); notify("Layout direset"); })
		);
		String q = paletteQuery.toLowerCase(Locale.ROOT);
		int ry = y + 36;
		for (PaletteCmd cmd : cmds) {
			if (!q.isEmpty() && !cmd.label.toLowerCase(Locale.ROOT).contains(q)) continue;
			if (ry + 19 > y + mh - 8) break;
			boolean h = mx >= x + 8 && mx <= x + mw - 8 && my >= ry && my <= ry + 18;
			if (h) AiUiFx.drawRoundedRect(g, x + 8, ry, mw - 16, 18, 6, 0x16FFFFFF);
			AiFont.draw(g, font, cmd.label, x + 14, ry + 5, AiTheme.TEXT_PRIMARY);
			AiFont.draw(g, font, cmd.hint, x + mw - 14 - AiFont.width(font, cmd.hint), ry + 5, AiTheme.TEXT_MUTED);
			clicks.add(new ClickZone(x + 8, ry, mw - 16, 18, () -> { paletteOpen = false; paletteQuery = ""; cmd.run.run(); }));
			ry += 20;
		}
	}

	// ==================== HELPERS ====================
	private int drawCardHeader(GuiGraphics g, int y, String title, int accent) {
		AiFont.drawBold(g, font, title, cx + 4, y + 1, AiTheme.TEXT_MUTED);
		g.fill(cx + 4, y + 12, cx + cw - 8, y + 13, 0x14FFFFFF);
		return y + 17;
	}

	private void drawSegmented(GuiGraphics g, int x, int y, int w, String[] labels, String[] vals, String current, int accent, java.util.function.Consumer<String> onPick) {
		int gap = 3, sw = (w - gap * (labels.length - 1)) / labels.length;
		for (int i = 0; i < labels.length; i++) {
			int sx = x + i * (sw + gap);
			boolean act = vals[i].equals(current);
			AiUiFx.drawGlassPanel(g, sx, y, sw, 18, 8, act ? AiTheme.SURFACE_HOVER : AiTheme.surfaceCard(), act ? AiTheme.borderActive() : 0x12FFFFFF);
			AiFont.drawCentered(g, font, labels[i], sx + sw / 2, y + 5, act ? accent : AiTheme.TEXT_SECONDARY);
			String v = vals[i];
			clicks.add(new ClickZone(sx, y, sw, 18, () -> { AiUiAudio.playClick(); onPick.accept(v); }));
		}
	}

	private void drawSlider(GuiGraphics g, int x, int y, int w, String label, float norm, int accent, java.util.function.Consumer<Float> onChange) {
		float n = Math.max(0f, Math.min(1f, norm));
		AiFont.draw(g, font, label, x, y, AiTheme.TEXT_SECONDARY);
		int labelW = AiFont.width(font, label);
		int slX = x + Math.max(labelW + 10, Math.min(130, w / 2 + 12));
		int slW = Math.max(28, x + w - slX);
		int slY = y + 3;
		AiUiFx.drawRoundedRect(g, slX, slY, slW, 4, 2, 0x28FFFFFF);
		int fillW = Math.round(slW * n);
		if (fillW >= 2) AiUiFx.drawRoundedRect(g, slX, slY, fillW, 4, 2, accent);
		AiUiFx.drawRoundedRect(g, slX + fillW - 3, slY - 2, 6, 8, 3, AiTheme.TEXT_PRIMARY);
		clicks.add(new ClickZone(slX - 4, slY - 5, slW + 8, 14, () -> {
			activeSliderDrag = () -> {
				double mx = Minecraft.getInstance().mouseHandler.getScaledXPos(Minecraft.getInstance().getWindow());
				onChange.accept((float) Math.max(0, Math.min(1, (mx - slX) / slW)));
			};
			activeSliderDrag.run();
		}));
	}

	private void drawSwitch(GuiGraphics g, int x, int y, int w, String label, boolean on, int mx, int my, Runnable action) {
		boolean hover = mx >= x && mx <= x + w && my >= y && my <= y + 19;
		AiUiFx.drawGlassPanel(g, x, y, w, 19, 8, hover ? AiTheme.SURFACE_HOVER : AiTheme.surfaceCard(), on ? AiTheme.borderActive() : 0x12FFFFFF);
		AiFont.draw(g, font, AiFont.ellipsize(font, label, w - 34), x + 7, y + 6, on ? AiTheme.TEXT_PRIMARY : AiTheme.TEXT_SECONDARY);
		int pxS = x + w - 25, pyS = y + 5;
		AiUiFx.drawRoundedRect(g, pxS, pyS, 19, 9, 4, on ? AiTheme.withAlpha(AiTheme.accent(), 0.32f) : 0x28FFFFFF);
		AiUiFx.drawRoundedRect(g, on ? pxS + 11 : pxS + 2, pyS + 2, 6, 5, 2, on ? AiTheme.accent() : AiTheme.TEXT_MUTED);
		clicks.add(new ClickZone(x, y, w, 19, action));
	}

	private void drawBtn(GuiGraphics g, int x, int y, int w, int h, int radius, String label, int mx, int my, int textCol, Runnable action) {
		boolean hover = mx >= x && mx <= x + w && my >= y && my <= y + h;
		AiUiFx.drawGlassPanel(g, x, y, w, h, radius, hover ? AiTheme.SURFACE_HOVER : AiTheme.surfaceCard(), hover ? AiTheme.borderActive() : 0x14FFFFFF);
		AiFont.drawCentered(g, font, label, x + w / 2, y + (h - 8) / 2, textCol);
		clicks.add(new ClickZone(x, y, w, h, () -> { AiUiAudio.playClick(); action.run(); }));
	}

	private int longestWidth(List<String> lines) {
		int best = 0;
		for (String l : lines) best = Math.max(best, AiFont.width(font, l));
		return best;
	}

	private List<String> wrapLines(String text, int maxW, int maxLines) {
		List<String> out = new ArrayList<>();
		if (text == null || text.isEmpty()) { out.add(""); return out; }
		for (String para : text.split("\n")) {
			StringBuilder cur = new StringBuilder();
			for (String word : para.split(" ")) {
				String next = cur.isEmpty() ? word : cur + " " + word;
				if (AiFont.width(font, next) <= maxW) { cur.setLength(0); cur.append(next); }
				else {
					if (!cur.isEmpty()) { out.add(cur.toString()); if (out.size() >= maxLines) return out; }
					cur.setLength(0); cur.append(word);
				}
			}
			if (!cur.isEmpty() && out.size() < maxLines) out.add(cur.toString());
		}
		if (out.isEmpty()) out.add("");
		return out;
	}

	private ItemStack resolveItemStack(String blockId) {
		try {
			Identifier id = Identifier.tryParse(blockId);
			if (id != null) { Item item = BuiltInRegistries.ITEM.getValue(id); if (item != null && item != Items.AIR) return new ItemStack(item); }
		} catch (Exception ignored) {}
		return new ItemStack(Items.STONE);
	}

	@Override
	public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
		if (closing) return true;
		double mx = event.x(), my = event.y();
		chatFocused = false;
		studioFocused = false;
		for (int i = clicks.size() - 1; i >= 0; i--) {
			ClickZone z = clicks.get(i);
			if (z.hit(mx, my)) { z.action.run(); return true; }
		}
		return super.mouseClicked(event, doubleClick);
	}

	@Override
	public boolean mouseDragged(MouseButtonEvent event, double dx, double dy) {
		if (activeSliderDrag != null) { activeSliderDrag.run(); return true; }
		return super.mouseDragged(event, dx, dy);
	}

	@Override
	public boolean mouseReleased(MouseButtonEvent event) {
		if (activeSliderDrag != null) { activeSliderDrag = null; AiUiConfig.get().save(); }
		return super.mouseReleased(event);
	}

	@Override
	public boolean mouseScrolled(double mx, double my, double scrollX, double scrollY) {
		int step = (int) (scrollY * 18);
		if (tab == Tab.CHAT) { chatScroll += step; return true; }
		if (tab == Tab.BUILD && buildSub == BuildSub.STUDIO) { studioLibScroll = Math.max(0, studioLibScroll - step); return true; }
		if (tab == Tab.BUILD && buildSub == BuildSub.BLOCKS) { blocksScroll = Math.max(0, blocksScroll - step); return true; }
		if (tab == Tab.MINING) { miningScroll = Math.max(0, miningScroll - step); return true; }
		if (tab == Tab.PREFS) { prefsScroll = Math.max(0, prefsScroll - step); return true; }
		return super.mouseScrolled(mx, my, scrollX, scrollY);
	}

	@Override
	public boolean charTyped(CharacterEvent event) {
		if (closing) return true;
		int cp = event.codepoint();
		if (cp >= 32 && cp != 127) {
			String s = new String(Character.toChars(cp));
			if (paletteOpen) { paletteQuery += s; return true; }
			if (tab == Tab.CHAT && chatFocused && chatInput.length() < MAX_PROMPT_CHARS) { chatInput += s; return true; }
			if (tab == Tab.BUILD && buildSub == BuildSub.STUDIO && studioFocused && studioPrompt.length() < MAX_PROMPT_CHARS) { studioPrompt += s; return true; }
		}
		return super.charTyped(event);
	}

	@Override
	public boolean keyPressed(KeyEvent event) {
		if (closing) return true;
		int key = event.key();
		boolean ctrl = (event.modifiers() & GLFW.GLFW_MOD_CONTROL) != 0;
		boolean shift = (event.modifiers() & GLFW.GLFW_MOD_SHIFT) != 0;

		if (ctrl && key == GLFW.GLFW_KEY_K) { paletteOpen = !paletteOpen; paletteQuery = ""; return true; }
		if (key == GLFW.GLFW_KEY_ESCAPE) { onClose(); return true; }
		if (paletteOpen) {
			if (key == GLFW.GLFW_KEY_BACKSPACE && !paletteQuery.isEmpty()) paletteQuery = paletteQuery.substring(0, paletteQuery.length() - 1);
			return true;
		}
		if (tab == Tab.BUILD && !studioFocused && ctrl && key == GLFW.GLFW_KEY_Z) { if (HoloTransformHistory.undo()) notify("Undo transform"); return true; }
		if (tab == Tab.BUILD && !studioFocused && ctrl && key == GLFW.GLFW_KEY_Y) { if (HoloTransformHistory.redo()) notify("Redo transform"); return true; }

		if (tab == Tab.CHAT && chatFocused) {
			if (ctrl && key == GLFW.GLFW_KEY_V) {
				String clip = Minecraft.getInstance().keyboardHandler.getClipboard();
				if (clip != null) chatInput = (chatInput + clip.replace('\r', ' ')).substring(0, Math.min(MAX_PROMPT_CHARS, chatInput.length() + clip.length()));
				return true;
			}
			if (key == GLFW.GLFW_KEY_BACKSPACE && !chatInput.isEmpty()) { chatInput = chatInput.substring(0, chatInput.length() - 1); return true; }
			if (key == GLFW.GLFW_KEY_ENTER || key == GLFW.GLFW_KEY_KP_ENTER) {
				if (AiUiConfig.get().chatEnterToSend && !shift) sendAiRequest(chatInput, true);
				else if (chatInput.length() < MAX_PROMPT_CHARS) chatInput += "\n";
				return true;
			}
		} else if (tab == Tab.BUILD && buildSub == BuildSub.STUDIO && studioFocused) {
			if (ctrl && key == GLFW.GLFW_KEY_V) {
				String clip = Minecraft.getInstance().keyboardHandler.getClipboard();
				if (clip != null) studioPrompt = (studioPrompt + clip.replace('\r', ' ')).substring(0, Math.min(MAX_PROMPT_CHARS, studioPrompt.length() + clip.length()));
				return true;
			}
			if (key == GLFW.GLFW_KEY_BACKSPACE && !studioPrompt.isEmpty()) { studioPrompt = studioPrompt.substring(0, studioPrompt.length() - 1); return true; }
			if ((key == GLFW.GLFW_KEY_ENTER || key == GLFW.GLFW_KEY_KP_ENTER) && !shift) { sendAiRequest(studioPrompt, false); return true; }
		}
		return super.keyPressed(event);
	}
}
