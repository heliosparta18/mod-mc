package com.aibuilder.hud;

import com.aibuilder.ai.AssistantRouter;
import com.aibuilder.ai.ChatMemory;
import com.aibuilder.ai.CloudProxyClient;
import com.aibuilder.blueprint.Blueprint;
import com.aibuilder.blueprint.BlueprintLoader;
import com.aibuilder.blueprint.BlueprintManager;
import com.aibuilder.blueprint.BlueprintRegistry;
import com.aibuilder.config.ModConfig;
import com.aibuilder.local.KeywordIntentParser;
import com.aibuilder.render.HologramRenderer;
import com.aibuilder.render.OreScanner;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractButton;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.narration.NarrationElementOutput;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.InputWithModifiers;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

public class AssistantScreen extends Screen {
	private static final long ANIM_MS = 220L;
	private static volatile boolean needsWrapReset = false;

	public static void requestWrapReset() {
		needsWrapReset = true;
	}

	private int panelW = 384;
	private int panelH = 276;

	private enum Tab {
		CHAT,
		BLUEPRINT,
		FINDER
	}

	private record WrappedCache(int width, List<FormattedCharSequence> lines, int height, int inlineMaxW) {
	}

	private record ClickZone(int x, int y, int w, int h, Runnable action) {
		boolean contains(double mx, double my) {
			return mx >= x && mx <= x + w && my >= y && my <= y + h;
		}
	}

	private final Map<String, WrappedCache> wrapCache = new HashMap<>();
	private final List<ClickZone> chatClickZones = new ArrayList<>();
	private final List<ClickZone> chipClickZones = new ArrayList<>();
	private final List<ClickZone> bpClickZones = new ArrayList<>();
	private final Set<String> typewriterDoneIds = new HashSet<>();
	private String activeTypewriterId = null;
	private long activeTypewriterStartMs = 0L;

	private EditBox inputBox;
	private GlassBtn sendBtn;
	private GlassBtn tabChatBtn;
	private GlassBtn tabBpBtn;
	private GlassBtn tabFinderBtn;
	private GlassBtn settingsBtn;
	private GlassBtn closeBtn;
	private GlassBtn scrollBottomBtn;
	private final List<GlassBtn> finderButtons = new ArrayList<>();
	private final List<GlassBtn> categoryButtons = new ArrayList<>();

	private Tab tab = Tab.CHAT;
	private String selectedCategory = "ALL";
	private String bpSearch = "";
	private boolean confirmClear = false;
	private boolean busy = false;

	private long openTimeMs;
	private boolean closing = false;
	private long closeStartMs;
	private long lastActivityMs = System.currentTimeMillis();
	private long lastScrollMs = 0L;
	private long lastFrameNanos = System.nanoTime();

	private float scrollTarget = 0.0f;
	private float scrollVisual = 0.0f;
	private float maxScroll = 0.0f;
	private boolean userScrolledUp = false;

	private float bpScrollTarget = 0.0f;
	private float bpScrollVisual = 0.0f;
	private float bpMaxScroll = 0.0f;
	private float panelAlpha = 1.0f;

	public AssistantScreen() {
		super(Component.literal("Clarity AI"));
		this.openTimeMs = System.currentTimeMillis();
		if (ChatMemory.get().snapshot().isEmpty()) {
			if (!ModConfig.isSingleplayerAllowed()) {
				ChatMemory.get().add("SYSTEM", "Mode Multiplayer: Hologram & World Finder nonaktif otomatis.", "ERROR", null);
			} else {
				ChatMemory.get().add("AI_LOCAL", "Halo! Ketik obrolan bebas, 'buatkan rumah jepang', atau 'cari diamond'.", "LOCAL_BUILD", null);
			}
		}
	}

	@Override
	protected void init() {
		UiSounds.playOpen();
		this.lastActivityMs = System.currentTimeMillis();
		this.confirmClear = false;
		clearWidgets();
		finderButtons.clear();
		categoryButtons.clear();

		this.panelW = GlassStyle.panelWidth(this.width);
		this.panelH = GlassStyle.panelHeight(this.height);
		int px = (this.width - panelW) / 2;
		int py = Math.max(8, (this.height - panelH) / 2);

		int rightX = px + panelW - 10;
		int closeW = 20;
		rightX -= closeW;
		this.closeBtn = addRenderableWidget(new GlassBtn(rightX, py + 8, closeW, 18, Component.literal("×"), this::onClose));
		int gearW = 22;
		rightX -= (gearW + 3);
		this.settingsBtn = addRenderableWidget(new GlassBtn(rightX, py + 8, gearW, 18, Component.literal("⚙"), () -> {
			touch();
			if (this.minecraft != null) this.minecraft.setScreen(new AssistantSettingsScreen(this));
		}));
		int finderW = Math.max(40, this.font.width("Finder") + 14);
		rightX -= (finderW + 3);
		this.tabFinderBtn = addRenderableWidget(new GlassBtn(rightX, py + 8, finderW, 18, Component.literal("Finder"), () -> switchTab(Tab.FINDER)));
		int bpW = Math.max(52, this.font.width("Blueprint") + 14);
		rightX -= (bpW + 3);
		this.tabBpBtn = addRenderableWidget(new GlassBtn(rightX, py + 8, bpW, 18, Component.literal("Blueprint"), () -> switchTab(Tab.BLUEPRINT)));
		int chatW = Math.max(36, this.font.width("Chat") + 14);
		rightX -= (chatW + 3);
		this.tabChatBtn = addRenderableWidget(new GlassBtn(rightX, py + 8, chatW, 18, Component.literal("Chat"), () -> switchTab(Tab.CHAT)));

		this.inputBox = new EditBox(this.font, px + 14, py + panelH - 28, panelW - 80, 18, Component.literal("Input"));
		this.inputBox.setMaxLength(240);
		this.inputBox.setBordered(false);
		this.inputBox.setTextColor(0xFFF5F5F7);
		if (tab == Tab.BLUEPRINT) {
			this.inputBox.setValue(bpSearch);
			this.inputBox.setResponder(s -> {
				this.bpSearch = s;
				this.bpScrollTarget = 0.0f;
			});
		}
		addRenderableWidget(this.inputBox);
		setInitialFocus(this.inputBox);

		this.sendBtn = addRenderableWidget(new GlassBtn(
				px + panelW - 60, py + panelH - 30, 48, 22,
				Component.literal(tab == Tab.FINDER ? "Cari" : (tab == Tab.BLUEPRINT ? "Filter" : "Kirim")),
				this::submitInput
		));

		this.scrollBottomBtn = addRenderableWidget(new GlassBtn(
				px + panelW - 86, py + panelH - 72, 74, 16,
				Component.literal("↓ Terbaru"),
				() -> {
					touch();
					scrollToBottom();
				}
		));

		if (tab == Tab.BLUEPRINT) {
			String[][] cats = {
					{"Semua", "ALL"}, {"Starter", "STARTER"}, {"Modern", "MODERN"},
					{"Jepang", "JAPANESE"}, {"Medieval", "MEDIEVAL"}, {"Utility", "UTILITY"}
			};
			int cw = (panelW - 34) / 6;
			for (int i = 0; i < cats.length; i++) {
				String lbl = cats[i][0];
				String cat = cats[i][1];
				categoryButtons.add(addRenderableWidget(new GlassBtn(px + 10 + i * (cw + 3), py + 32, cw, 18, Component.literal(lbl), () -> {
					touch();
					this.selectedCategory = cat;
					this.bpScrollTarget = 0.0f;
				})));
			}
		} else if (tab == Tab.FINDER) {
			String[][] presets = {
					{"Diamond Ore", "diamond_ore"},
					{"Diamond Block", "diamond_block"},
					{"Ancient Debris", "ancient_debris"},
					{"Iron Ore", "iron_ore"},
					{"Gold Ore", "gold_ore"},
					{"Clear Finder", "clear"}
			};
			int bw = (panelW - 36) / 3;
			for (int i = 0; i < presets.length; i++) {
				String label = presets[i][0];
				String target = presets[i][1];
				finderButtons.add(addRenderableWidget(new GlassBtn(px + 12 + (i % 3) * (bw + 6), py + 50 + (i / 3) * 24, bw, 20, Component.literal(label), () -> {
					touch();
					if (!ModConfig.isSingleplayerAllowed()) return;
					if ("clear".equals(target)) OreScanner.clear();
					else OreScanner.setTarget(target);
				})));
			}
		}

		if (tab == Tab.CHAT) {
			for (var m : ChatMemory.get().snapshot()) {
				typewriterDoneIds.add(m.id());
			}
			scrollToBottom();
		}
		updateControls();
	}

	private void switchTab(Tab next) {
		touch();
		this.tab = next;
		init();
	}

	private void updateControls() {
		boolean sp = ModConfig.isSingleplayerAllowed();
		if (scrollBottomBtn != null) scrollBottomBtn.visible = tab == Tab.CHAT && userScrolledUp && maxScroll > 4.0f;
		if (inputBox != null) inputBox.setEditable(true);
		if (sendBtn != null) sendBtn.active = tab == Tab.CHAT || sp || tab == Tab.BLUEPRINT;
		for (GlassBtn b : finderButtons) b.active = sp;
	}

	private void submitInput() {
		touch();
		String msg = this.inputBox.getValue().trim();
		if (msg.isEmpty() || this.busy) return;

		if (this.tab == Tab.BLUEPRINT) {
			this.bpSearch = msg;
			return;
		}
		if (this.tab == Tab.FINDER) {
			this.inputBox.setValue("");
			if (!ModConfig.isSingleplayerAllowed()) return;
			OreScanner.setTarget(msg);
			return;
		}

		this.inputBox.setValue("");
		sendChatText(msg);
	}

	private void sendChatText(String msg) {
		if (msg == null || msg.isBlank() || this.busy) return;
		this.confirmClear = false;
		UiSounds.playSend();
		boolean isLocal = KeywordIntentParser.classify(msg) != KeywordIntentParser.Intent.CLOUD_CHAT;
		ChatMemory.get().add("USER", msg, "USER", null);
		scrollToBottom();
		this.busy = !isLocal;

		AssistantRouter.handleInput(msg).thenAccept(res -> {
			if (this.minecraft != null) {
				this.minecraft.execute(() -> {
					this.busy = false;
					ChatMemory.get().add(res.fromCloud() ? "AI_CLOUD" : "AI_LOCAL", res.text(), res.sourceTag(), res.blueprintId());
					List<ChatMemory.Message> snap = ChatMemory.get().snapshot();
					if (!snap.isEmpty()) {
						this.activeTypewriterId = snap.get(snap.size() - 1).id();
						this.activeTypewriterStartMs = System.currentTimeMillis();
					}
					UiSounds.playReceive();
					if (ModConfig.get().autoScrollOnMessage && !userScrolledUp) scrollToBottom();
					updateControls();
				});
			}
		});
	}

	private void scrollToBottom() {
		this.scrollTarget = 0.0f;
		this.userScrolledUp = false;
	}

	private void touch() {
		this.lastActivityMs = System.currentTimeMillis();
	}

	@Override
	public void onClose() {
		if (!closing) {
			closing = true;
			closeStartMs = System.currentTimeMillis();
			UiSounds.playClose();
		}
	}

	@Override
	public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
		touch();
		if (tab == Tab.CHAT && maxScroll > 0.0f) {
			this.scrollTarget = Math.max(0.0f, Math.min(maxScroll, this.scrollTarget + (float) (scrollY * 24.0)));
			this.userScrolledUp = this.scrollTarget > 4.0f;
			this.lastScrollMs = System.currentTimeMillis();
			updateControls();
			return true;
		}
		if (tab == Tab.BLUEPRINT && bpMaxScroll > 0.0f) {
			this.bpScrollTarget = Math.max(0.0f, Math.min(bpMaxScroll, this.bpScrollTarget - (float) (scrollY * 22.0)));
			return true;
		}
		return super.mouseScrolled(mouseX, mouseY, scrollX, scrollY);
	}

	@Override
	public boolean mouseClicked(net.minecraft.client.input.MouseButtonEvent event, boolean doubleClick) {
		touch();
		if (event.button() == 0) {
			if (!ModConfig.get().hasSeenOnboarding) {
				for (ClickZone z : chipClickZones) {
					if (z.contains(event.x(), event.y())) {
						z.action().run();
						return true;
					}
				}
				return true;
			}
			if (tab == Tab.CHAT) {
				for (ClickZone z : chipClickZones) {
					if (z.contains(event.x(), event.y())) {
						z.action().run();
						return true;
					}
				}
			}
			List<ClickZone> zones = tab == Tab.CHAT ? chatClickZones : (tab == Tab.BLUEPRINT ? bpClickZones : List.of());
			for (ClickZone z : zones) {
				if (z.contains(event.x(), event.y())) {
					z.action().run();
					return true;
				}
			}
		}
		return super.mouseClicked(event, doubleClick);
	}

	@Override
	public boolean keyPressed(net.minecraft.client.input.KeyEvent event) {
		touch();
		if (event.key() == 257 && this.inputBox.isFocused()) {
			submitInput();
			return true;
		}
		return super.keyPressed(event);
	}

	@Override
	public void renderBackground(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
	}

	@Override
	public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
		long nowNs = System.nanoTime();
		float dt = Math.max(0.001f, Math.min(0.05f, (nowNs - lastFrameNanos) / 1_000_000_000.0f));
		lastFrameNanos = nowNs;

		long now = System.currentTimeMillis();
		long animMs = GlassStyle.animDurationMs(ANIM_MS);
		if (closing) {
			float t = (now - closeStartMs) / (float) animMs;
			if (t >= 1.0f) {
				if (this.minecraft != null) this.minecraft.setScreen(null);
				return;
			}
			panelAlpha = 1.0f - GlassUiHelper.easeOutCubic(t);
		} else {
			float t = (now - openTimeMs) / (float) animMs;
			float openEase = GlassUiHelper.easeOutCubic(t);
			float idleSec = (now - lastActivityMs) / 1000.0f;
			float idleFade = idleSec > 8.0f ? Math.max(0.45f, 1.0f - (idleSec - 8.0f) * 0.25f) : 1.0f;
			panelAlpha = openEase * idleFade;
		}

		if (needsWrapReset || GlassStyle.panelWidth(this.width) != this.panelW || GlassStyle.panelHeight(this.height) != this.panelH) {
			needsWrapReset = false;
			wrapCache.clear();
			init();
		}

		this.scrollVisual = GlassUiHelper.lerpDt(this.scrollVisual, this.scrollTarget, 16.0f, dt);
		this.bpScrollVisual = GlassUiHelper.lerpDt(this.bpScrollVisual, this.bpScrollTarget, 16.0f, dt);

		int px = (this.width - panelW) / 2;
		int py = Math.max(8, (this.height - panelH) / 2);
		float scale = GlassStyle.lowEffects() ? 1.0f : (0.95f + 0.05f * Math.min(1.0f, panelAlpha));
		float slideY = GlassStyle.lowEffects() ? 0.0f : ((1.0f - Math.min(1.0f, panelAlpha)) * 8.0f);

		g.pose().pushMatrix();
		g.pose().translate(this.width * 0.5f, this.height * 0.5f + slideY);
		g.pose().scale(scale, scale);
		g.pose().translate(-this.width * 0.5f, -this.height * 0.5f);

		ModConfig cfg = ModConfig.get();
		GlassUiHelper.drawGlassPanel(g, px, py, panelW, panelH, GlassStyle.cornerRadius(), panelAlpha,
				GlassStyle.surfaceArgb(1.0f), GlassStyle.borderAlpha(1.0f), !cfg.lowEffectsMode);

		Component titleComp = Component.literal("Clarity AI").withStyle(MiningHudOverlay.CLEAN_FONT);
		g.drawString(this.font, titleComp, px + 12, py + 13, GlassStyle.textPrimary(panelAlpha), true);

		String quotaBadge = CloudProxyClient.isQuotaExhausted()
				? "Kuota 0"
				: (CloudProxyClient.getLastRemaining() >= 0 ? CloudProxyClient.getLastRemaining() + "/20" : "Lokal");
		int quotaColor = CloudProxyClient.isQuotaExhausted() ? 0xFFF87171 : GlassStyle.accentArgb(1.0f);
		int badgeX = px + 12 + this.font.width(titleComp) + 6;
		int titleLimit = (tabChatBtn != null ? tabChatBtn.getX() - 6 : px + panelW - 180);
		Component badgeComp = Component.literal(quotaBadge).withStyle(MiningHudOverlay.CLEAN_FONT);
		if (badgeX + this.font.width(badgeComp) <= titleLimit) {
			g.drawString(this.font, badgeComp, badgeX, py + 13, GlassUiHelper.scaleAlpha(quotaColor, panelAlpha), false);
		} else if (badgeX + 8 <= titleLimit) {
			GlassUiHelper.drawRoundedBox(g, badgeX, py + 14, 6, 6, 3.0f, GlassUiHelper.scaleAlpha(quotaColor, panelAlpha), 0.0f);
		}

		GlassUiHelper.drawRoundedBox(g, px + 10, py + panelH - 32, panelW - 74, 22, Math.min(8.0f, GlassStyle.cornerRadius()),
				GlassUiHelper.scaleAlpha(0x18FFFFFF, panelAlpha),
				(this.inputBox.isFocused() ? 0.35f : GlassStyle.borderAlpha(1.0f)) * panelAlpha);

		if (tab == Tab.CHAT) {
			renderChatViewport(g, px, py, mouseX, mouseY, now);
		} else if (tab == Tab.BLUEPRINT) {
			renderBlueprintViewport(g, px, py, mouseX, mouseY);
		} else {
			renderFinderArea(g, px, py);
		}

		updateControls();
		super.render(g, mouseX, mouseY, partialTick);

		if (settingsBtn != null && settingsBtn.isHovered()) {
			Component tc = Component.literal("Pengaturan").withStyle(MiningHudOverlay.CLEAN_FONT);
			int tw = this.font.width(tc) + 10;
			GlassUiHelper.drawRoundedBox(g, mouseX - tw / 2, mouseY + 12, tw, 14, 4.0f, 0xD8141418, 0.25f);
			g.drawString(this.font, tc, mouseX - tw / 2 + 5, mouseY + 15, 0xFFF5F5F7, false);
		}

		if (!ModConfig.get().hasSeenOnboarding) {
			renderOnboardingCard(g, px, py);
		}
		g.pose().popMatrix();
	}

	private void renderOnboardingCard(GuiGraphics g, int px, int py) {
		int cw = 260;
		int ch = 76;
		int cx = px + (panelW - cw) / 2;
		int cy = py + (panelH - ch) / 2;
		GlassUiHelper.drawGlassPanel(g, cx, cy, cw, ch, 8.0f, panelAlpha, 0xE6141418, 0.35f, true);
		g.drawString(this.font, Component.literal("Clarity AI • Panduan Singkat").withStyle(MiningHudOverlay.CLEAN_FONT),
				cx + 10, cy + 8, 0xFF7DD3FC, false);
		g.drawString(this.font, Component.literal("• Build, Finder, Layer & Bahan = Lokal (0 Kuota)").withStyle(MiningHudOverlay.CLEAN_FONT),
				cx + 10, cy + 22, 0xFFF5F5F7, false);
		g.drawString(this.font, Component.literal("• Tanya strategi / obrolan bebas = Cloud AI (-1 Kuota)").withStyle(MiningHudOverlay.CLEAN_FONT),
				cx + 10, cy + 34, 0xFFA1A1AA, false);
		int bx = cx + cw - 68;
		int by = cy + ch - 22;
		GlassUiHelper.drawRoundedBox(g, bx, by, 58, 15, 4.0f, 0x3838BDF8, 0.3f);
		g.drawString(this.font, Component.literal("Mengerti").withStyle(MiningHudOverlay.CLEAN_FONT), bx + 8, by + 4, 0xFFF5F5F7, false);
		chipClickZones.add(new ClickZone(bx, by, 58, 15, () -> {
			ModConfig cfg = ModConfig.get();
			cfg.hasSeenOnboarding = true;
			cfg.save();
		}));
	}

	private void renderChatViewport(GuiGraphics g, int px, int py, int mouseX, int mouseY, long now) {
		chatClickZones.clear();
		chipClickZones.clear();
		boolean hasActiveBp = BlueprintManager.getActive() != null && ModConfig.isSingleplayerAllowed();
		int ctrlH = 0;
		if (hasActiveBp) {
			ctrlH = renderBlueprintControlBar(g, px + 10, py + 30, panelW - 20);
		}
		renderQuickChips(g, px + 10, py + panelH - 50, panelW - 20);

		int viewX = px + 10;
		int viewY = py + 30 + ctrlH;
		int viewW = panelW - 20;
		int viewBottom = py + panelH - 54;
		int viewH = viewBottom - viewY;

		int maxBubbleW = Math.round((viewW - 12) * 0.72f);
		int maxTextW = maxBubbleW - 16;

		List<ChatMemory.Message> msgs = ChatMemory.get().snapshot();
		int totalContentH = 4;
		if (busy) totalContentH += 22;
		for (ChatMemory.Message m : msgs) {
			totalContentH += getWrapped(m, maxTextW).height + 6;
		}
		this.maxScroll = Math.max(0.0f, totalContentH - viewH);
		this.scrollTarget = Math.min(this.scrollTarget, this.maxScroll);

		g.enableScissor(viewX, viewY, viewX + viewW, viewBottom);

		float curBottom = viewBottom - 4 + this.scrollVisual;
		if (busy) {
			int dots = (int) ((now / 320L) % 4);
			Component comp = Component.literal("AI mengetik" + ".".repeat(Math.max(1, dots))).withStyle(MiningHudOverlay.CLEAN_FONT);
			int bw = this.font.width(comp) + 14;
			int by = Math.round(curBottom - 18);
			GlassUiHelper.drawRoundedBox(g, viewX + 4, by, bw, 18, 7.0f,
					GlassUiHelper.scaleAlpha(0x12FFFFFF, panelAlpha), 0.12f * panelAlpha);
			g.drawString(this.font, comp, viewX + 11, by + 5, GlassUiHelper.scaleAlpha(0xFFA1A1AA, panelAlpha), false);
			curBottom -= 24;
		}

		for (int i = msgs.size() - 1; i >= 0; i--) {
			ChatMemory.Message m = msgs.get(i);
			WrappedCache wc = getWrapped(m, maxTextW);
			int bh = wc.height;
			float top = curBottom - bh;

			if (curBottom >= viewY && top <= viewBottom) {
				ModConfig cfg = ModConfig.get();
				int padX = 8;
				int maxLineW = 0;
				for (var l : wc.lines) maxLineW = Math.max(maxLineW, this.font.width(l));
				boolean showLocalBadge = cfg.showLocalZeroQuotaBadge && m.isLocalZeroQuota();
				boolean isCloudBadge = "CLOUD".equals(m.source_tag());
				int copyW = this.font.width("Copy") + 16;
				int badgeW = showLocalBadge ? this.font.width("Lokal • 0 Kuota") : (isCloudBadge ? this.font.width("Clarity AI • -1 Kuota") : 0);
				int headerW = badgeW > 0 ? (badgeW + copyW + 10) : (copyW + 16);
				int contentW = Math.max(maxLineW, Math.max(headerW, wc.inlineMaxW));
				int bw = Math.min(maxBubbleW, contentW + padX * 2);

				float dur = (float) GlassStyle.animDurationMs(m.isUser() ? 240L : 200L);
				float ease = GlassUiHelper.easeOutCubic((now - m.timestamp_epoch_ms()) / dur);
				int slideX = m.isUser() ? 0 : Math.round((1.0f - ease) * -12.0f);
				int slideY = m.isUser() ? Math.round((1.0f - ease) * 20.0f) : 0;

				int bx = (m.isUser() ? (viewX + viewW - 6 - bw) : (viewX + 4 + slideX));
				int by = Math.round(top) + slideY;
				int baseColor = m.isUser() ? GlassStyle.userBubbleArgb(1.0f)
						: (m.isLocalZeroQuota() ? GlassStyle.aiLocalBubbleArgb(1.0f) : GlassStyle.aiBubbleArgb(1.0f));

				GlassUiHelper.drawRoundedBox(g, bx, by, bw, bh, Math.min(10.0f, GlassStyle.cornerRadius()),
						GlassUiHelper.scaleAlpha(baseColor, ease * panelAlpha), GlassStyle.borderAlpha(ease * panelAlpha));

				boolean hovered = mouseX >= bx && mouseX <= bx + bw && mouseY >= by && mouseY <= by + bh
						&& mouseY >= viewY && mouseY <= viewBottom;
				if (hovered) {
					int copyX = bx + bw - copyW - 6;
					int copyY = by + 3;
					GlassUiHelper.drawRoundedBox(g, copyX, copyY, copyW, 12, 4.0f, 0x33FFFFFF, 0.2f);
					Component copyComp = Component.literal("Copy").withStyle(MiningHudOverlay.CLEAN_FONT);
					g.drawString(this.font, copyComp,
							copyX + (copyW - this.font.width(copyComp)) / 2, copyY + 2, GlassStyle.textPrimary(1.0f), true);
					chatClickZones.add(new ClickZone(copyX, copyY, copyW, 12, () -> {
						if (this.minecraft != null) this.minecraft.keyboardHandler.setClipboard(m.content());
					}));
				}

				boolean isTypewriting = cfg.enableTypewriterEffect && !m.isUser()
						&& m.id().equals(activeTypewriterId) && !typewriterDoneIds.contains(m.id());
				List<FormattedCharSequence> drawLines = wc.lines;
				if (isTypewriting) {
					String[] words = m.content().split(" ");
					int wordsShown = Math.max(1, 1 + (int) ((now - activeTypewriterStartMs) / Math.max(15L, cfg.typewriterSpeedMs)));
					if (wordsShown >= words.length) {
						typewriterDoneIds.add(m.id());
						activeTypewriterId = null;
					} else {
						String partial = String.join(" ", java.util.Arrays.copyOf(words, wordsShown));
						drawLines = this.font.split(Component.literal(partial).withStyle(MiningHudOverlay.CLEAN_FONT), Math.max(40, maxTextW));
						chatClickZones.add(new ClickZone(bx, by, bw, bh, () -> {
							typewriterDoneIds.add(m.id());
							activeTypewriterId = null;
						}));
					}
				}

				int ly = by + 5;
				if (showLocalBadge) {
					g.drawString(this.font, Component.literal("Clarity AI • 0 Kuota").withStyle(MiningHudOverlay.CLEAN_FONT),
							bx + 8, ly, GlassStyle.textMuted(ease * panelAlpha), false);
					ly += 10;
				} else if (isCloudBadge) {
					g.drawString(this.font, Component.literal("Clarity AI • -1 Kuota").withStyle(MiningHudOverlay.CLEAN_FONT),
							bx + 8, ly, GlassStyle.textMuted(ease * panelAlpha), false);
					ly += 10;
				}
				int textCol = GlassStyle.textPrimary(ease * panelAlpha);
				float fScale = GlassStyle.fontScale();
				int lineStep = Math.max(9, Math.round(10 * fScale));
				g.pose().pushMatrix();
				g.pose().translate(bx + 8, ly);
				g.pose().scale(fScale, fScale);
				int sy = 0;
				for (var l : drawLines) {
					g.drawString(this.font, l, 0, sy, textCol, true);
					sy += 10;
				}
				g.pose().popMatrix();
				ly += drawLines.size() * lineStep;
				if (cfg.showMessageTimestamp) {
					String timeStr = java.time.Instant.ofEpochMilli(m.timestamp_epoch_ms())
							.atZone(java.time.ZoneId.systemDefault()).toLocalTime()
							.format(java.time.format.DateTimeFormatter.ofPattern("HH:mm"));
					g.drawString(this.font, Component.literal(timeStr).withStyle(MiningHudOverlay.CLEAN_FONT),
							bx + bw - 28, by + bh - 10, GlassStyle.timestampColor(ease * panelAlpha), false);
				}

				if (m.blueprint_id() != null) {
					int ay = ly + 2;
					int ax = bx + padX;
					int rightLim = bx + bw - padX;
					String[] labels = {"Hologram", "Putar 90°", "Cek Bahan"};
					Runnable[] acts = {
							() -> { if (ModConfig.isSingleplayerAllowed()) BlueprintManager.toggleVisible(); },
							() -> { if (ModConfig.isSingleplayerAllowed()) BlueprintManager.rotate90(); },
							() -> showMaterialsInChat(m.blueprint_id())
					};
					for (int bi = 0; bi < labels.length; bi++) {
						int btnW = this.font.width(labels[bi]) + 16;
						if (ax > bx + padX && ax + btnW > rightLim) {
							ax = bx + padX;
							ay += 18;
						}
						ax += drawInlineAction(g, ax, ay, labels[bi], acts[bi]) + 4;
					}
				}
			}
			curBottom -= (bh + 6);
		}

		if (this.maxScroll > 1.0f) {
			float scrollAge = (now - lastScrollMs) / 1000.0f;
			float barAlpha = scrollAge < 1.5f ? 0.55f : Math.max(0.12f, 0.55f - (scrollAge - 1.5f) * 0.25f);
			int barH = Math.max(16, Math.round(viewH * (viewH / (float) totalContentH)));
			float ratio = this.scrollVisual / this.maxScroll;
			int barY = viewY + Math.round((viewH - barH) * (1.0f - ratio));
			GlassUiHelper.drawRoundedBox(g, viewX + viewW - 3, barY, 2, barH, 1.0f,
					GlassUiHelper.scaleAlpha(0xFFFFFFFF, barAlpha * panelAlpha), 0.0f);
		}

		g.disableScissor();
	}

	private int drawInlineAction(GuiGraphics g, int x, int y, String label, Runnable action) {
		Component c = Component.literal(label).withStyle(MiningHudOverlay.CLEAN_FONT);
		int tw = this.font.width(c);
		int w = tw + 16;
		int bg = GlassStyle.isColored() ? 0x3038BDF8 : 0x2438BDF8;
		GlassUiHelper.drawRoundedBox(g, x, y, w, 15, 5.0f, GlassUiHelper.scaleAlpha(bg, panelAlpha), 0.22f * panelAlpha);
		g.drawString(this.font, c, x + (w - tw) / 2, y + 4, GlassStyle.textPrimary(panelAlpha), true);
		chatClickZones.add(new ClickZone(x, y, w, 15, action));
		return w;
	}

	private void showMaterialsInChat(String bpId) {
		Blueprint bp = BlueprintManager.load(bpId);
		if (bp == null) bp = BlueprintManager.getActive();
		if (bp == null) return;
		if (BlueprintManager.getActive() == null && this.minecraft != null && this.minecraft.player != null) {
			BlueprintManager.setActive(bp, this.minecraft.player.blockPosition().relative(this.minecraft.player.getDirection(), 3));
		}
		List<BlueprintManager.MaterialLine> mats = BlueprintManager.calculateMaterials();
		StringBuilder sb = new StringBuilder("Bahan ").append(bp.name).append(": ");
		for (int i = 0; i < Math.min(6, mats.size()); i++) {
			var ml = mats.get(i);
			if (i > 0) sb.append(", ");
			sb.append(ml.displayName()).append(" ").append(ml.required()).append(" (-").append(ml.missing()).append(")");
		}
		ChatMemory.get().add("AI_LOCAL", sb.toString(), "LOCAL_BUILD", bp.name);
		scrollToBottom();
	}

	private void renderQuickChips(GuiGraphics g, int x, int y, int maxW) {
		String[] chips = {"Cari Diamond", "Cek Bahan", "Putar 90°", "Next Layer", "Save Waypoint", "Evaluasi Hardcore"};
		int cx = x;
		for (String label : chips) {
			Component c = Component.literal(label).withStyle(MiningHudOverlay.CLEAN_FONT);
			int tw = this.font.width(c);
			int w = tw + 16;
			if (cx + w > x + maxW) break;
			int bg = GlassStyle.isColored() ? 0x2238BDF8 : 0x16FFFFFF;
			GlassUiHelper.drawRoundedBox(g, cx, y, w, 16, 6.0f, GlassUiHelper.scaleAlpha(bg, panelAlpha), GlassStyle.borderAlpha(panelAlpha));
			g.drawString(this.font, c, cx + (w - tw) / 2, y + 4, GlassStyle.textPrimary(panelAlpha), true);
			chipClickZones.add(new ClickZone(cx, y, w, 16, () -> sendChatText(label)));
			cx += w + 4;
		}
	}

	private int renderBlueprintControlBar(GuiGraphics g, int x, int y, int maxW) {
		boolean locked = BlueprintManager.isLocked();
		boolean layerOnly = BlueprintManager.isLayerOnly();
		String[][] btns = {
				{locked ? "Unlock" : "Lock", "lock"},
				{layerOnly ? "1L:Y" + BlueprintManager.getCurrentLayer() : "All L", "mode"},
				{"L-", "l-"}, {"L+", "l+"}, {"R90", "r90"}, {"Swap", "swap"},
				{"X-", "x-"}, {"X+", "x+"}, {"Z-", "z-"}, {"Z+", "z+"}
		};
		int cx = x;
		int cy = y;
		int rows = 1;
		for (String[] b : btns) {
			Component c = Component.literal(b[0]).withStyle(MiningHudOverlay.CLEAN_FONT);
			int tw = this.font.width(c);
			int w = tw + 12;
			if (cx + w > x + maxW) {
				cx = x;
				cy += 18;
				rows++;
			}
			boolean hl = ("lock".equals(b[1]) && locked) || ("mode".equals(b[1]) && layerOnly);
			int bg = hl ? 0x3438BDF8 : (GlassStyle.isColored() ? 0x1E6366F1 : 0x16FFFFFF);
			GlassUiHelper.drawRoundedBox(g, cx, cy, w, 16, 4.0f, GlassUiHelper.scaleAlpha(bg, panelAlpha), 0.18f * panelAlpha);
			g.drawString(this.font, c, cx + (w - tw) / 2, cy + 4, GlassStyle.textPrimary(panelAlpha), true);
			String act = b[1];
			chipClickZones.add(new ClickZone(cx, cy, w, 16, () -> {
				switch (act) {
					case "lock" -> BlueprintManager.toggleLocked();
					case "mode" -> BlueprintManager.toggleLayerMode();
					case "l-" -> BlueprintManager.prevLayer();
					case "l+" -> BlueprintManager.nextLayer();
					case "r90" -> BlueprintManager.rotate90();
					case "swap" -> BlueprintManager.swapPalette("cycle");
					case "x-" -> BlueprintManager.nudge(-1, 0, 0);
					case "x+" -> BlueprintManager.nudge(1, 0, 0);
					case "z-" -> BlueprintManager.nudge(0, 0, -1);
					case "z+" -> BlueprintManager.nudge(0, 0, 1);
				}
			}));
			cx += w + 3;
		}
		return rows * 18 + 2;
	}

	private WrappedCache getWrapped(ChatMemory.Message m, int maxTextW) {
		WrappedCache c = wrapCache.get(m.id());
		if (c != null && c.width == maxTextW) {
			return c;
		}
		float fScale = GlassStyle.fontScale();
		int wrapW = Math.max(36, Math.round(maxTextW / Math.max(0.8f, fScale)));
		Component comp = Component.literal(m.content()).withStyle(MiningHudOverlay.CLEAN_FONT);
		List<FormattedCharSequence> lines = this.font.split(comp, wrapW);
		boolean hasBadge = (ModConfig.get().showLocalZeroQuotaBadge && m.isLocalZeroQuota()) || "CLOUD".equals(m.source_tag());
		int inlineRows = 0;
		int inlineMaxW = 0;
		if (m.blueprint_id() != null) {
			inlineRows = 1;
			int cx = 0;
			for (String lbl : new String[]{"Hologram", "Putar 90°", "Cek Bahan"}) {
				int w = this.font.width(lbl) + 16;
				if (cx > 0 && cx + w > maxTextW) {
					inlineRows++;
					cx = 0;
				}
				cx += w + 4;
				inlineMaxW = Math.max(inlineMaxW, cx - 4);
			}
		}
		int lineStep = Math.max(9, Math.round(10 * fScale));
		int h = lines.size() * lineStep + 10 + (hasBadge ? 10 : 0) + (inlineRows * 18)
				+ (ModConfig.get().showMessageTimestamp ? 6 : 0);
		c = new WrappedCache(maxTextW, lines, h, inlineMaxW);
		wrapCache.put(m.id(), c);
		return c;
	}

	private void renderBlueprintViewport(GuiGraphics g, int px, int py, int mouseX, int mouseY) {
		bpClickZones.clear();
		int viewX = px + 10;
		int viewY = py + 54;
		int viewW = panelW - 20;
		int viewBottom = py + panelH - 38;
		int viewH = viewBottom - viewY;

		String q = bpSearch.toLowerCase(Locale.ROOT).trim();
		List<BlueprintLoader.LoadedBlueprint> filtered = new ArrayList<>();
		for (BlueprintLoader.LoadedBlueprint item : BlueprintRegistry.all()) {
			if (!selectedCategory.equals("ALL") && !item.category().equals(selectedCategory)) continue;
			if (!q.isEmpty() && !item.name().toLowerCase(Locale.ROOT).contains(q)
					&& !item.id().contains(q) && item.tags().stream().noneMatch(t -> t.contains(q))) {
				continue;
			}
			filtered.add(item);
		}

		int rowH = 34;
		int totalH = filtered.size() * (rowH + 4);
		this.bpMaxScroll = Math.max(0.0f, totalH - viewH);
		this.bpScrollTarget = Math.min(this.bpScrollTarget, this.bpMaxScroll);

		g.enableScissor(viewX, viewY, viewX + viewW, viewBottom);
		float curY = viewY + 2 - this.bpScrollVisual;

		if (filtered.isEmpty()) {
			g.drawString(this.font, Component.literal("Tidak ada blueprint cocok.").withStyle(MiningHudOverlay.CLEAN_FONT),
					viewX + 10, viewY + 12, GlassStyle.textMuted(panelAlpha), false);
		}

		for (BlueprintLoader.LoadedBlueprint item : filtered) {
			int ry = Math.round(curY);
			if (ry + rowH >= viewY && ry <= viewBottom) {
				GlassUiHelper.drawRoundedBox(g, viewX + 2, ry, viewW - 8, rowH, 7.0f,
						GlassUiHelper.scaleAlpha(GlassStyle.aiBubbleArgb(1.0f), panelAlpha), GlassStyle.borderAlpha(panelAlpha));

				Blueprint bp = item.blueprint();
				int btnX1 = viewX + viewW - 144;
				int btnX2 = viewX + viewW - 68;
				int maxTxtW = Math.max(40, btnX1 - viewX - 18);
				String nameFit = this.font.plainSubstrByWidth(item.name(), maxTxtW);
				String infoRaw = String.format("%s • %dx%dx%d • %d blok",
						item.category(), bp.size[0], bp.size[1], bp.size[2], bp.blocks.size());
				String infoFit = this.font.plainSubstrByWidth(infoRaw, maxTxtW);
				g.drawString(this.font, Component.literal(nameFit).withStyle(MiningHudOverlay.CLEAN_FONT),
						viewX + 10, ry + 5, GlassStyle.textPrimary(panelAlpha), true);
				g.drawString(this.font, Component.literal(infoFit).withStyle(MiningHudOverlay.CLEAN_FONT),
						viewX + 10, ry + 18, GlassStyle.textMuted(panelAlpha), false);

				int clipTop = Math.max(viewY, ry + 8);
				int clipBot = Math.min(viewBottom, ry + 26);
				int clipH = Math.max(0, clipBot - clipTop);

				GlassUiHelper.drawRoundedBox(g, btnX1, ry + 8, 72, 18, 5.0f, 0x3338BDF8, 0.25f);
				g.drawString(this.font, Component.literal("Pasang").withStyle(MiningHudOverlay.CLEAN_FONT),
						btnX1 + 18, ry + 13, GlassStyle.textPrimary(panelAlpha), true);
				if (clipH > 0) bpClickZones.add(new ClickZone(btnX1, clipTop, 72, clipH, () -> {
					if (!ModConfig.isSingleplayerAllowed() || this.minecraft == null || this.minecraft.player == null) return;
					BlockPos anchor = this.minecraft.player.blockPosition().relative(this.minecraft.player.getDirection(), 3);
					BlueprintManager.setActive(bp, anchor);
					ChatMemory.get().add("AI_LOCAL", "Blueprint '" + item.name() + "' dipasang di " + anchor.toShortString(), "LOCAL_BUILD", item.id());
					UiSounds.playReceive();
					switchTab(Tab.CHAT);
				}));

				GlassUiHelper.drawRoundedBox(g, btnX2, ry + 8, 56, 18, 5.0f, 0x22FFFFFF, 0.2f);
				g.drawString(this.font, Component.literal("Bahan").withStyle(MiningHudOverlay.CLEAN_FONT),
						btnX2 + 12, ry + 13, GlassStyle.textPrimary(panelAlpha), true);
				if (clipH > 0) bpClickZones.add(new ClickZone(btnX2, clipTop, 56, clipH, () -> {
					if (this.minecraft != null && this.minecraft.player != null) {
						BlueprintManager.setActive(bp, this.minecraft.player.blockPosition().relative(this.minecraft.player.getDirection(), 3));
					}
					showMaterialsInChat(item.id());
					switchTab(Tab.CHAT);
				}));
			}
			curY += rowH + 4;
		}
		g.disableScissor();
	}

	private void renderFinderArea(GuiGraphics g, int px, int py) {
		int maxY = py + panelH - 42;
		g.enableScissor(px + 8, py + 30, px + panelW - 8, maxY);
		g.drawString(this.font, Component.literal("World Finder (Lokal • 0 Kuota):").withStyle(MiningHudOverlay.CLEAN_FONT),
				px + 12, py + 34, GlassStyle.textPrimary(panelAlpha), true);
		String status = OreScanner.hasTarget()
				? "Aktif: " + OreScanner.getTargetKey() + " (" + OreScanner.getCachedPositions().size() + " terdeteksi)"
				: "Belum ada target aktif.";
		g.drawString(this.font, Component.literal(status).withStyle(MiningHudOverlay.CLEAN_FONT),
				px + 12, py + 106, GlassStyle.accentArgb(panelAlpha), true);
		if (py + 163 < maxY) {
			g.drawString(this.font, Component.literal("Referensi Ketinggian Ore (1.21.11):").withStyle(MiningHudOverlay.CLEAN_FONT),
					px + 12, py + 126, GlassStyle.textMuted(panelAlpha), false);
			g.drawString(this.font, Component.literal("• Diamond: Y=-59 | Redstone: Y=-59 | Gold: Y=-16").withStyle(MiningHudOverlay.CLEAN_FONT),
					px + 12, py + 139, GlassStyle.textPrimary(panelAlpha), false);
			g.drawString(this.font, Component.literal("• Iron: Y=16 / 232 | Coal: Y=95 | Ancient Debris: Y=15").withStyle(MiningHudOverlay.CLEAN_FONT),
					px + 12, py + 151, GlassStyle.textPrimary(panelAlpha), false);
			g.drawString(this.font, Component.literal("• Copper: Y=48 | Lapis: Y=-1 | Emerald: Y=236").withStyle(MiningHudOverlay.CLEAN_FONT),
					px + 12, py + 163, GlassStyle.textPrimary(panelAlpha), false);
		}
		g.disableScissor();
	}

	@Override
	public boolean isPauseScreen() {
		return false;
	}

	private final class GlassBtn extends AbstractButton {
		private final Runnable onPress;

		GlassBtn(int x, int y, int w, int h, Component message, Runnable onPress) {
			super(x, y, w, h, message);
			this.onPress = onPress;
		}

		@Override
		public void onPress(InputWithModifiers modifiers) {
			this.onPress.run();
		}

		@Override
		protected void renderContents(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
			float dim = this.active ? 1.0f : 0.45f;
			int bg = isHoveredOrFocused() && this.active ? 0x28FFFFFF : 0x14FFFFFF;
			float rim = (isHoveredOrFocused() && this.active ? 0.35f : 0.16f) * panelAlpha * dim;
			GlassUiHelper.drawRoundedBox(g, getX(), getY(), getWidth(), getHeight(), 6.0f,
					GlassUiHelper.scaleAlpha(bg, panelAlpha * dim), rim);
			int textCol = GlassStyle.textPrimary(panelAlpha);
			if (!this.active) textCol = GlassStyle.textMuted(panelAlpha);
			Component comp = Component.literal(getMessage().getString()).withStyle(MiningHudOverlay.CLEAN_FONT);
			int tx = getX() + (getWidth() - AssistantScreen.this.font.width(comp)) / 2;
			int ty = getY() + (getHeight() - 8) / 2;
			g.drawString(AssistantScreen.this.font, comp, tx, ty, textCol, true);
		}

		@Override
		protected void updateWidgetNarration(NarrationElementOutput narration) {
			defaultButtonNarrationText(narration);
		}
	}
}
