package com.aibuilder.hud;

import com.aibuilder.ai.AssistantRouter;
import com.aibuilder.ai.ChatMemory;
import com.aibuilder.ai.CloudProxyClient;
import com.aibuilder.blueprint.Blueprint;
import com.aibuilder.blueprint.BlueprintLoader;
import com.aibuilder.blueprint.BlueprintManager;
import com.aibuilder.blueprint.BlueprintRegistry;
import com.aibuilder.blueprint.UndoManager;
import com.aibuilder.config.DashboardData;
import com.aibuilder.config.ModConfig;
import com.aibuilder.config.WorldStorageManager;
import com.aibuilder.hud.components.DashboardWidgets;
import com.aibuilder.hud.components.DashboardWidgets.Zone;
import com.aibuilder.hud.components.GlassText;
import com.aibuilder.local.KeywordIntentParser;
import com.aibuilder.render.HologramRenderer;
import com.aibuilder.render.OreScanner;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.options.controls.KeyBindsScreen;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.util.Util;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.function.Consumer;
import java.util.function.Supplier;

public class ClarityDashboardScreen extends Screen {
	public enum Section {
		CHAT("Chat AI", "Asisten pintar untuk dunia Minecraft kamu"),
		BLUEPRINT("Blueprint", "Hologram bangunan, layer & material"),
		FINDER("World Finder", "Scan ore, stash & portal 1:8"),
		TOOLS("Tools & Check", "Checklist survival, kalkulator & timer"),
		NOTES("Notes", "Catatan, waypoint & ringkasan sesi"),
		SETTINGS("Settings", "Tema Liquid Glass, ukuran pop-up & sistem");

		final String label;
		final String subtitle;
		Section(String label, String subtitle) {
			this.label = label;
			this.subtitle = subtitle;
		}
	}

	private static final String[][] SECTION_TABS = {
			{"Chat", "Templates", "Proactive", "AI & Kuota"},
			{"Preview", "Layer", "Material", "Palette"},
			{"Ore & Target", "Stash Chest", "Portal & Biome"},
			{"Checklist", "Kalkulator", "Timer"},
			{"Catatan", "Waypoints", "Sesi"},
			{"Tampilan & Glass", "Chat & AI", "Hologram", "HUD & Finder", "SFX & Data"}
	};

	private interface SettingRow { int tab(); String label(); String desc(); }
	private record ToggleRow(int tab, String label, String desc, Supplier<Boolean> get, Consumer<Boolean> set) implements SettingRow {}
	private record SliderRow(int tab, String label, String desc, float min, float max, float step, boolean isInt, Supplier<Float> get, Consumer<Float> set) implements SettingRow {}
	private record CycleRow(int tab, String label, String desc, List<String> opts, Supplier<String> get, Consumer<String> set) implements SettingRow {}
	private record ActionRow(int tab, String label, String desc, boolean confirm2x, Runnable action) implements SettingRow {}
	private record SliderBox(int x, int y, int w, int h, SliderRow row) {
		boolean contains(double mx, double my) { return mx >= x && mx <= x + w && my >= y && my <= y + h; }
	}
	private record WrappedMsg(int width, float scale, List<FormattedCharSequence> lines, int height, int inlineMaxW) {}

	private static volatile boolean needsReflow = false;
	public static void requestReflow() { needsReflow = true; }

	private Section section;
	private final int[] subTab = new int[Section.values().length];
	private final List<Zone> zones = new ArrayList<>();
	private final List<SliderBox> sliderBoxes = new ArrayList<>();
	private final Map<String, WrappedMsg> wrapCache = new HashMap<>();
	private final Set<String> typewriterDone = new HashSet<>();
	private final List<SettingRow> settingRows = new ArrayList<>();

	private EditBox searchBox;
	private EditBox chatInputBox;
	private String searchQuery = "";
	private boolean busy = false;
	private String activeTypewriterId = null;
	private long activeTypewriterStartMs = 0L;

	private int shellW = 460, shellH = 300;
	private float sidebarSlide = 0f;
	private float scrollTarget = 0f, scrollVisual = 0f, maxScroll = 0f;
	private boolean userScrolledUp = false;
	private long openMs, closeMs, lastFrameNs = System.nanoTime(), pendingSaveMs = 0L;
	private boolean closing = false;
	private float panelAlpha = 1f;
	private SliderRow draggingSlider = null;
	private int dragX = 0, dragW = 1;
	private String confirmKey = null;

	public ClarityDashboardScreen(Section initial) {
		super(Component.literal("Clarity AI Dashboard"));
		this.section = initial == null ? Section.CHAT : initial;
		this.sidebarSlide = this.section.ordinal();
		this.openMs = System.currentTimeMillis();
		DashboardData.loadNotes();
		for (var m : ChatMemory.get().snapshot()) typewriterDone.add(m.id());
		if (ChatMemory.get().snapshot().isEmpty()) {
			ChatMemory.get().add("AI_LOCAL", "Halo! Ketik obrolan, 'buatkan rumah jepang', atau 'cari diamond'.", "LOCAL_BUILD", null);
		}
		buildSettings();
	}

	private void buildSettings() {
		settingRows.clear();
		// Tab 0: Tampilan & Glass
		settingRows.add(new CycleRow(0, "Theme Preset", "Tema panel Liquid Glass", List.of("Liquid Glass Berwarna", "Monokrom Gelap", "Slate Biru", "Minimal Terang", "High Contrast"), () -> ModConfig.get().themePreset, v -> ModConfig.get().themePreset = v));
		settingRows.add(new CycleRow(0, "Popup Size Preset", "Ukuran cepat pop-up dashboard", List.of("Kecil", "Normal", "Besar", "Lebar"), () -> ModConfig.get().popupSizePreset, v -> { ModConfig.get().popupSizePreset = v; needsReflow = true; }));
		settingRows.add(new SliderRow(0, "Panel Width Ratio", "Lebar pop-up terhadap layar", 0.35f, 0.78f, 0.01f, false, () -> ModConfig.get().panelWidthRatio, v -> ModConfig.get().panelWidthRatio = v));
		settingRows.add(new SliderRow(0, "Panel Height Ratio", "Tinggi pop-up terhadap layar", 0.55f, 0.92f, 0.01f, false, () -> ModConfig.get().panelHeightRatio, v -> ModConfig.get().panelHeightRatio = v));
		settingRows.add(new SliderRow(0, "Toast Popup Scale", "Ukuran pop-up toast HUD", 0.8f, 1.35f, 0.05f, false, () -> ModConfig.get().toastPopupScale, v -> ModConfig.get().toastPopupScale = v));
		settingRows.add(new ToggleRow(0, "Auto Scale Text", "Skala teks ikuti ukuran pop-up", () -> ModConfig.get().autoScaleTextWithPopup, v -> ModConfig.get().autoScaleTextWithPopup = v));
		settingRows.add(new SliderRow(0, "Glass Opacity", "Transparansi permukaan kaca", 0.25f, 0.92f, 0.01f, false, () -> ModConfig.get().glassOpacity, v -> ModConfig.get().glassOpacity = v));
		settingRows.add(new SliderRow(0, "Border Opacity", "Ketajaman garis kilau kaca", 0.05f, 0.40f, 0.01f, false, () -> ModConfig.get().glassBorderOpacity, v -> ModConfig.get().glassBorderOpacity = v));
		settingRows.add(new SliderRow(0, "Corner Radius", "Lengkungan sudut panel", 2, 18, 1, true, () -> (float) ModConfig.get().cornerRadius, v -> ModConfig.get().cornerRadius = Math.round(v)));
		settingRows.add(new SliderRow(0, "Blur Intensity", "Kekuatan frost latar (0=off)", 0, 10, 1, true, () -> (float) ModConfig.get().blurIntensity, v -> ModConfig.get().blurIntensity = Math.round(v)));
		settingRows.add(new SliderRow(0, "UI Font Scale", "Skala ukuran teks UI", 0.8f, 1.35f, 0.05f, false, () -> ModConfig.get().uiFontScale, v -> ModConfig.get().uiFontScale = v));
		settingRows.add(new ToggleRow(0, "Low Effects Mode", "Mode ringan untuk shader berat", () -> ModConfig.get().lowEffectsMode, v -> ModConfig.get().lowEffectsMode = v));
		settingRows.add(new SliderRow(0, "Animation Speed", "0 = instan tanpa animasi", 0.0f, 1.5f, 0.1f, false, () -> ModConfig.get().animationSpeed, v -> ModConfig.get().animationSpeed = v));
		settingRows.add(new CycleRow(0, "Toast Position", "Lokasi notifikasi toast HUD", List.of("Atas Hotbar", "Kanan Bawah", "Kanan Atas"), () -> ModConfig.get().toastPosition, v -> ModConfig.get().toastPosition = v));

		// Tab 1: Chat & AI
		settingRows.add(new ToggleRow(1, "Typewriter Effect", "Teks balasan muncul bertahap", () -> ModConfig.get().enableTypewriterEffect, v -> ModConfig.get().enableTypewriterEffect = v));
		settingRows.add(new SliderRow(1, "Typewriter Speed", "Interval per kata (ms)", 15, 90, 5, true, () -> (float) ModConfig.get().typewriterSpeedMs, v -> ModConfig.get().typewriterSpeedMs = Math.round(v)));
		settingRows.add(new ToggleRow(1, "Auto Scroll", "Gulir otomatis ke pesan baru", () -> ModConfig.get().autoScrollOnMessage, v -> ModConfig.get().autoScrollOnMessage = v));
		settingRows.add(new ToggleRow(1, "Badge Lokal 0 Kuota", "Tampilkan label lokal pada bubble", () -> ModConfig.get().showLocalZeroQuotaBadge, v -> ModConfig.get().showLocalZeroQuotaBadge = v));
		settingRows.add(new ToggleRow(1, "Message Timestamp", "Tampilkan jam di bubble chat", () -> ModConfig.get().showMessageTimestamp, v -> ModConfig.get().showMessageTimestamp = v));
		settingRows.add(new SliderRow(1, "Multi-Turn Context", "Pesan terakhir ke Clarity AI", 0, 10, 1, true, () -> (float) ModConfig.get().multiTurnContextCount, v -> ModConfig.get().multiTurnContextCount = Math.round(v)));
		settingRows.add(new ToggleRow(1, "World Context", "Kirim info biome/HP/gear ke AI", () -> ModConfig.get().enableWorldContext, v -> ModConfig.get().enableWorldContext = v));
		settingRows.add(new ToggleRow(1, "Proactive Triggers", "Notif pasif bahaya/pickaxe/bahan", () -> ModConfig.get().enableProactiveTriggers, v -> ModConfig.get().enableProactiveTriggers = v));
		settingRows.add(new ActionRow(1, "Hapus Riwayat Chat", "Klik 2x untuk hapus chat world ini", true, () -> { ChatMemory.get().clear(); wrapCache.clear(); }));

		// Tab 2: Hologram
		settingRows.add(new SliderRow(2, "Render Distance", "Jarak render hologram (blok)", 8, 64, 2, true, () -> (float) ModConfig.get().renderDistance, v -> ModConfig.get().renderDistance = Math.round(v)));
		settingRows.add(new SliderRow(2, "Max Blocks/Frame", "Batas blok per frame", 200, 4000, 100, true, () -> (float) ModConfig.get().hologramMaxRenderedBlocks, v -> ModConfig.get().hologramMaxRenderedBlocks = Math.round(v)));
		settingRows.add(new SliderRow(2, "Ghost Opacity", "Transparansi blok hologram", 0.10f, 0.85f, 0.05f, false, () -> ModConfig.get().hologramOpacity, v -> ModConfig.get().hologramOpacity = v));
		settingRows.add(new ToggleRow(2, "Default Layer-by-Layer", "Mulai dari 1 layer Y saat pin", () -> ModConfig.get().defaultLayerByLayer, v -> ModConfig.get().defaultLayerByLayer = v));
		settingRows.add(new ToggleRow(2, "Auto Advance Layer", "Naik layer otomatis saat lengkap", () -> ModConfig.get().autoAdvanceLayer, v -> ModConfig.get().autoAdvanceLayer = v));
		settingRows.add(new ToggleRow(2, "Hide Completed", "Sembunyikan outline blok benar", () -> ModConfig.get().hideCompletedBlocks, v -> ModConfig.get().hideCompletedBlocks = v));
		settingRows.add(new ToggleRow(2, "Wrong Block Highlight", "Tandai blok/arah salah merah", () -> ModConfig.get().showWrongBlockHighlight, v -> ModConfig.get().showWrongBlockHighlight = v));
		settingRows.add(new ToggleRow(2, "Terrain Preview", "Highlight area gali/timbun", () -> ModConfig.get().showTerrainPreview, v -> ModConfig.get().showTerrainPreview = v));
		settingRows.add(new ToggleRow(2, "Support Indicator", "Tandai blok butuh tumpuan", () -> ModConfig.get().showSupportOrder, v -> ModConfig.get().showSupportOrder = v));
		settingRows.add(new ToggleRow(2, "Auto Pick-Block", "Pilih blok otomatis dari tas", () -> ModConfig.get().enableAutoPickBlock, v -> ModConfig.get().enableAutoPickBlock = v));

		// Tab 3: HUD & Finder
		settingRows.add(new ToggleRow(3, "Show Quota Pill", "Pill kuota AI di pojok kiri atas", () -> ModConfig.get().showHudPill, v -> ModConfig.get().showHudPill = v));
		settingRows.add(new ToggleRow(3, "Show Progress Pill", "Pill progres blueprint aktif", () -> ModConfig.get().showBuildProgressPill, v -> ModConfig.get().showBuildProgressPill = v));
		settingRows.add(new ToggleRow(3, "Auto Hide HUD Idle", "Sembunyikan pill saat idle", () -> ModConfig.get().autoHideHudWhenIdle, v -> ModConfig.get().autoHideHudWhenIdle = v));
		settingRows.add(new SliderRow(3, "Finder Chunk Radius", "Radius chunk scan World Finder", 1, 6, 1, true, () -> (float) ModConfig.get().finderMaxChunkRadius, v -> ModConfig.get().finderMaxChunkRadius = Math.round(v)));
		settingRows.add(new SliderRow(3, "Finder Clear Dist", "Jarak auto-hapus marker (blok)", 1.5f, 5.0f, 0.5f, false, () -> ModConfig.get().finderClearDistance, v -> ModConfig.get().finderClearDistance = v));
		settingRows.add(new ToggleRow(3, "Offscreen Arrow", "Panah penunjuk di tepi layar", () -> ModConfig.get().finderShowOffscreenArrow, v -> ModConfig.get().finderShowOffscreenArrow = v));

		// Tab 4: SFX & Data
		settingRows.add(new ToggleRow(4, "Enable UI Sounds", "Efek suara UI ringan (non-TTS)", () -> ModConfig.get().enableUiSounds, v -> ModConfig.get().enableUiSounds = v));
		settingRows.add(new SliderRow(4, "UI Sound Volume", "Volume SFX UI", 0.0f, 1.0f, 0.05f, false, () -> ModConfig.get().uiSoundVolume, v -> ModConfig.get().uiSoundVolume = v));
		settingRows.add(new ToggleRow(4, "Isolate Per World", "Pisahkan riwayat & notes per world", () -> ModConfig.get().isolateStoragePerWorld, v -> { ModConfig.get().isolateStoragePerWorld = v; ChatMemory.get().load(); BlueprintManager.loadPinnedFromWorld(); DashboardData.loadNotes(); }));
		settingRows.add(new ToggleRow(4, "Debug Logs", "Catat routing ke latest.log", () -> ModConfig.get().enableDebugLogs, v -> ModConfig.get().enableDebugLogs = v));
		settingRows.add(new ActionRow(4, "Buka Keybind MC", "Atur tombol pintas di Controls", false, () -> { if (this.minecraft != null) this.minecraft.setScreen(new KeyBindsScreen(this, this.minecraft.options)); }));
		settingRows.add(new ActionRow(4, "Buka Folder Blueprint", "Buka config/ai-builder/blueprints", false, () -> openDir(FabricLoader.getInstance().getConfigDir().resolve("ai-builder").resolve("blueprints"))));
		settingRows.add(new ActionRow(4, "Panic Reset Overlay", "Matikan semua overlay & reset render", false, () -> { HologramRenderer.panicReset(); MiningHudOverlay.showToast("Panic Reset dijalankan."); }));
		settingRows.add(new ActionRow(4, "Copy Error Terakhir", "Salin error terakhir ke clipboard", false, () -> { if (this.minecraft != null) { this.minecraft.keyboardHandler.setClipboard(ModConfig.lastError.isEmpty() ? "Tidak ada error." : ModConfig.lastError); MiningHudOverlay.showToast("Error disalin."); } }));
		settingRows.add(new ActionRow(4, "Reset Semua Settings", "Klik 2x kembalikan semua ke default", true, () -> { ModConfig.get().resetAll(); needsReflow = true; MiningHudOverlay.showToast("Settings direset."); }));
	}

	private static void openDir(Path dir) {
		try { Files.createDirectories(dir); Util.getPlatform().openPath(dir); } catch (Exception ignored) {}
	}

	private int calcShellW() { return Math.min(Math.max(360, GlassStyle.panelWidth(this.width) + 90), this.width - 16); }
	private int calcShellH() { return Math.min(Math.max(240, GlassStyle.panelHeight(this.height) + 16), this.height - 14); }
	private int sidebarW() { return Math.max(106, Math.min(156, Math.round(shellW * 0.23f))); }

	@Override
	protected void init() {
		UiSounds.playOpen();
		clearWidgets();
		shellW = calcShellW();
		shellH = calcShellH();
		this.searchBox = new EditBox(this.font, 0, 0, 160, 16, Component.literal("Search"));
		this.searchBox.setBordered(false);
		this.searchBox.setValue(searchQuery);
		this.searchBox.setResponder(s -> { this.searchQuery = s; this.scrollTarget = 0f; });
		addWidget(this.searchBox);

		this.chatInputBox = new EditBox(this.font, 0, 0, 160, 16, Component.literal("Input"));
		this.chatInputBox.setMaxLength(240);
		this.chatInputBox.setBordered(false);
		addWidget(this.chatInputBox);

		repositionWidgets();
	}

	private void repositionWidgets() {
		shellW = calcShellW();
		shellH = calcShellH();
		int px = (this.width - shellW) / 2;
		int py = Math.max(6, (this.height - shellH) / 2);
		int sbW = sidebarW();
		int mainX = px + sbW + 12;
		int mainW = shellW - sbW - 22;

		if (searchBox != null) {
			int sw = Math.max(50, mainW - 44);
			searchBox.setPosition(mainX + 10, py + 14);
			searchBox.setWidth(sw);
			searchBox.setTextColor(GlassStyle.textPrimary(1f));
			String hint = GlassText.trimToWidthWithEllipsis(this.font, "Cari blueprint, item, atau setting...", sw - 4);
			searchBox.setHint(Component.literal(hint).withColor(GlassStyle.textSecondary(1f)));
		}
		boolean showInput = (section == Section.CHAT && subTab[0] == 0) || (section == Section.NOTES && subTab[4] == 0);
		if (chatInputBox != null) {
			chatInputBox.visible = showInput;
			chatInputBox.setEditable(showInput);
			String sLbl = section == Section.NOTES ? "Simpan" : "Kirim";
			int kirimW = Math.max(48, this.font.width(sLbl) + 18);
			int iw = Math.max(50, mainW - kirimW - 22);
			chatInputBox.setPosition(mainX + 10, py + shellH - 70);
			chatInputBox.setWidth(iw);
			chatInputBox.setTextColor(GlassStyle.textPrimary(1f));
			String rawHint = section == Section.NOTES ? "Tulis catatan baru..." : "Ketik pesan, 'buatkan rumah', atau 'cari diamond'...";
			String hint = GlassText.trimToWidthWithEllipsis(this.font, rawHint, iw - 4);
			chatInputBox.setHint(Component.literal(hint).withColor(GlassStyle.textSecondary(1f)));
		}
	}

	@Override
	public void onClose() {
		pendingSaveMs = 0L;
		ModConfig.get().save();
		if (!closing) {
			closing = true;
			closeMs = System.currentTimeMillis();
			UiSounds.playClose();
		}
	}

	@Override
	public boolean keyPressed(net.minecraft.client.input.KeyEvent event) {
		if (event.key() == 257 && chatInputBox != null && chatInputBox.isFocused()) {
			submitChatOrNote();
			return true;
		}
		return super.keyPressed(event);
	}

	@Override
	public boolean mouseScrolled(double mx, double my, double sx, double sy) {
		if (maxScroll > 0f) {
			boolean invert = (section == Section.CHAT && subTab[0] == 0);
			scrollTarget = Math.max(0f, Math.min(maxScroll, scrollTarget + (float) (sy * (invert ? 24.0 : -24.0))));
			userScrolledUp = invert && scrollTarget > 4f;
			return true;
		}
		return super.mouseScrolled(mx, my, sx, sy);
	}

	@Override
	public boolean mouseClicked(net.minecraft.client.input.MouseButtonEvent event, boolean dbl) {
		if (event.button() == 0) {
			for (SliderBox sb : sliderBoxes) {
				if (sb.contains(event.x(), event.y())) {
					draggingSlider = sb.row();
					dragX = sb.x();
					dragW = sb.w();
					applySlider(event.x());
					return true;
				}
			}
			for (Zone z : zones) {
				if (z.contains(event.x(), event.y())) {
					z.action().run();
					return true;
				}
			}
		}
		return super.mouseClicked(event, dbl);
	}

	@Override
	public boolean mouseDragged(net.minecraft.client.input.MouseButtonEvent event, double dx, double dy) {
		if (draggingSlider != null && event.button() == 0) {
			applySlider(event.x());
			return true;
		}
		return super.mouseDragged(event, dx, dy);
	}

	@Override
	public boolean mouseReleased(net.minecraft.client.input.MouseButtonEvent event) {
		if (draggingSlider != null) {
			draggingSlider = null;
			pendingSaveMs = System.currentTimeMillis() + 250L;
			return true;
		}
		return super.mouseReleased(event);
	}

	private void applySlider(double mx) {
		float ratio = Math.max(0f, Math.min(1f, (float) ((mx - dragX) / (double) Math.max(1, dragW))));
		float raw = draggingSlider.min() + ratio * (draggingSlider.max() - draggingSlider.min());
		float snapped = Math.round(raw / draggingSlider.step()) * draggingSlider.step();
		snapped = Math.max(draggingSlider.min(), Math.min(draggingSlider.max(), snapped));
		draggingSlider.set().accept(snapped);
		pendingSaveMs = System.currentTimeMillis() + 250L;
		needsReflow = true;
	}

	@Override
	public void renderBackground(GuiGraphics g, int mx, int my, float pt) {}

	@Override
	public void render(GuiGraphics g, int mx, int my, float pt) {
		if (pendingSaveMs > 0L && System.currentTimeMillis() >= pendingSaveMs) {
			pendingSaveMs = 0L;
			ModConfig.get().save();
		}
		long nowNs = System.nanoTime();
		float dt = Math.max(0.001f, Math.min(0.05f, (nowNs - lastFrameNs) / 1_000_000_000.0f));
		lastFrameNs = nowNs;
		long now = System.currentTimeMillis();

		long animMs = GlassStyle.animDurationMs(200L);
		if (closing) {
			float t = (now - closeMs) / (float) animMs;
			if (t >= 1f) { if (this.minecraft != null) this.minecraft.setScreen(null); return; }
			panelAlpha = 1f - GlassUiHelper.easeOutCubic(t);
		} else {
			panelAlpha = GlassUiHelper.easeOutCubic((now - openMs) / (float) animMs);
		}

		if (needsReflow || calcShellW() != shellW || calcShellH() != shellH) {
			needsReflow = false;
			wrapCache.clear();
			repositionWidgets();
		}
		sidebarSlide = GlassUiHelper.lerpDt(sidebarSlide, section.ordinal(), 16f, dt);
		scrollVisual = GlassUiHelper.lerpDt(scrollVisual, scrollTarget, 16f, dt);

		int px = (this.width - shellW) / 2;
		int py = Math.max(6, (this.height - shellH) / 2);
		float scale = GlassStyle.lowEffects() ? 1f : (0.96f + 0.04f * panelAlpha);

		g.pose().pushMatrix();
		g.pose().translate(this.width * 0.5f, this.height * 0.5f);
		g.pose().scale(scale, scale);
		g.pose().translate(-this.width * 0.5f, -this.height * 0.5f);

		// Outer Liquid Glass Shell
		GlassUiHelper.drawGlassPanel(g, px, py, shellW, shellH, GlassStyle.cornerRadius(), panelAlpha,
				GlassStyle.surfaceArgb(1f), GlassStyle.borderAlpha(1f), !GlassStyle.lowEffects());

		zones.clear();
		sliderBoxes.clear();

		int sbW = sidebarW();
		String[] sbLabels = Arrays.stream(Section.values()).map(s -> s.label).toArray(String[]::new);
		DashboardWidgets.drawSidebar(g, this.font, px + 6, py + 6, sbW, shellH - 12,
				sbLabels, section.ordinal(), sidebarSlide, panelAlpha, mx, my, zones, idx -> {
					section = Section.values()[idx];
					scrollTarget = 0f;
					scrollVisual = 0f;
					repositionWidgets();
				});

		int mainX = px + sbW + 12;
		int mainW = shellW - sbW - 20;

		// Top Search Bar + Close
		int searchBoxW = mainW - 26;
		GlassUiHelper.drawRoundedBox(g, mainX, py + 8, searchBoxW, 20, 10f,
				GlassUiHelper.scaleAlpha(0x18FFFFFF, panelAlpha), GlassStyle.borderAlpha(panelAlpha));
		if (searchBox != null) {
			searchBox.setPosition(mainX + 10, py + 14);
			searchBox.setWidth(Math.max(50, searchBoxW - 18));
			GlassText.withScissor(g, mainX + 8, py + 8, mainX + searchBoxW - 8, py + 28,
					() -> searchBox.render(g, mx, my, pt));
		}
		int closeX = mainX + mainW - 20;
		GlassUiHelper.drawRoundedBox(g, closeX, py + 8, 20, 20, 10f,
				GlassUiHelper.scaleAlpha(0x22FFFFFF, panelAlpha), GlassStyle.borderAlpha(panelAlpha));
		GlassText.drawCenteredTrimmed(g, this.font, "×", closeX, py + 8, 20, 20, GlassStyle.textPrimary(panelAlpha), true);
		zones.add(new Zone(closeX, py + 8, 20, 20, this::onClose));

		// Header Row + Segmented Tabs
		String stText = ModConfig.isSingleplayerAllowed()
				? (CloudProxyClient.isQuotaExhausted() ? "Lokal" : "Ready") : "Multiplayer";
		int curY = py + 34;
		curY += DashboardWidgets.drawHeaderRow(g, this.font, mainX, curY, mainW,
				section.label, section.subtitle, stText, ModConfig.isSingleplayerAllowed(),
				ModConfig.get().enabled, panelAlpha, zones, () -> {
					ModConfig.get().enabled = !ModConfig.get().enabled;
					ModConfig.get().save();
				});
		curY += 4;
		String[] tabs = SECTION_TABS[section.ordinal()];
		curY += DashboardWidgets.drawSegmentedTabs(g, this.font, mainX, curY, mainW, tabs,
				subTab[section.ordinal()], panelAlpha, zones, idx -> {
					subTab[section.ordinal()] = idx;
					scrollTarget = 0f;
					scrollVisual = 0f;
					repositionWidgets();
				});

		// Bottom Floating Bar
		int botH = 34;
		int botY = py + shellH - botH - 8;
		int viewTop = curY + 4;
		int viewBot = botY - 6;

		// Input bar inside Chat/Notes
		boolean showInput = (section == Section.CHAT && subTab[0] == 0) || (section == Section.NOTES && subTab[4] == 0);
		if (showInput) {
			int inY = botY - 26;
			viewBot = inY - 6;
			if (section == Section.CHAT) {
				renderQuickChips(g, mainX, inY - 19, mainW);
				viewBot -= 20;
			}
			String sLbl = section == Section.NOTES ? "Simpan" : "Kirim";
			int kirimW = Math.max(48, this.font.width(Component.literal(sLbl).withStyle(MiningHudOverlay.CLEAN_FONT)) + 18);
			int sendX = mainX + mainW - kirimW;
			int inW = Math.max(50, sendX - 6 - mainX);
			GlassUiHelper.drawRoundedBox(g, mainX, inY, inW, 20, 7f,
					GlassUiHelper.scaleAlpha(0x18FFFFFF, panelAlpha), GlassStyle.borderAlpha(panelAlpha));
			if (chatInputBox != null) {
				chatInputBox.setPosition(mainX + 10, inY + 6);
				chatInputBox.setWidth(Math.max(40, inW - 18));
				GlassText.withScissor(g, mainX + 8, inY, mainX + inW - 8, inY + 20,
						() -> chatInputBox.render(g, mx, my, pt));
			}
			GlassUiHelper.drawRoundedBox(g, sendX, inY, kirimW, 20, 7f,
					GlassUiHelper.scaleAlpha(0x3838BDF8, panelAlpha), GlassStyle.borderAlpha(panelAlpha));
			GlassText.drawCenteredTrimmed(g, this.font, sLbl, sendX, inY, kirimW, 20, GlassStyle.textPrimary(panelAlpha), true);
			zones.add(new Zone(sendX, inY, kirimW, 20, this::submitChatOrNote));
		}

		// Viewport
		renderSectionBody(g, mainX, viewTop, mainW, Math.max(40, viewBot - viewTop), mx, my, now);

		// Bottom Floating Bar Context
		renderBottomContext(g, mainX, botY, mainW, botH);

		super.render(g, mx, my, pt);
		g.pose().popMatrix();
	}

	private void renderQuickChips(GuiGraphics g, int x, int y, int maxW) {
		String[] chips = {"Cari Diamond", "Cek Bahan", "Putar 90°", "Next Layer", "Save Waypoint", "Evaluasi Hardcore"};
		int cx = x;
		for (String lbl : chips) {
			Component c = Component.literal(lbl).withStyle(MiningHudOverlay.CLEAN_FONT);
			int tw = this.font.width(c);
			int w = tw + 14;
			if (cx + w > x + maxW) break;
			GlassUiHelper.drawRoundedBox(g, cx, y, w, 15, 6f, GlassUiHelper.scaleAlpha(0x18FFFFFF, panelAlpha), GlassStyle.borderAlpha(panelAlpha));
			g.drawString(this.font, c, cx + 7, y + 4, GlassStyle.textPrimary(panelAlpha), true);
			zones.add(new Zone(cx, y, w, 15, () -> sendChat(lbl)));
			cx += w + 4;
		}
	}

	private void renderBottomContext(GuiGraphics g, int x, int y, int w, int h) {
		Blueprint bp = BlueprintManager.getActive();
		if (bp != null) {
			String st = GlassText.humanizeBlueprintName(bp.name) + " • Y" + BlueprintManager.getCurrentLayer() + " • " + BlueprintManager.getProgressPercent() + "%";
			String[] btns = {BlueprintManager.isLocked() ? "Unlock" : "Lock", "L-", "L+", BlueprintManager.isVisible() ? "Hide" : "Show"};
			boolean[] hl = {BlueprintManager.isLocked(), false, false, BlueprintManager.isVisible()};
			Runnable[] acts = {
					BlueprintManager::toggleLocked,
					BlueprintManager::prevLayer,
					BlueprintManager::nextLayer,
					BlueprintManager::toggleVisible
			};
			DashboardWidgets.drawFloatingBottomBar(g, this.font, x, y, w, h, st, panelAlpha, zones, btns, hl, acts);
		} else if (OreScanner.hasTarget()) {
			String st = "Finder: " + OreScanner.getTargetKey() + " (" + OreScanner.getCachedPositions().size() + ")";
			DashboardWidgets.drawFloatingBottomBar(g, this.font, x, y, w, h, st, panelAlpha, zones,
					new String[]{"Scan", "Clear"}, new boolean[]{true, false},
					new Runnable[]{() -> OreScanner.scanNow(true), OreScanner::clear});
		} else {
			String st = "Siap • Kuota " + (CloudProxyClient.getLastRemaining() >= 0 ? CloudProxyClient.getLastRemaining() + "/20" : "Lokal");
			DashboardWidgets.drawFloatingBottomBar(g, this.font, x, y, w, h, st, panelAlpha, zones,
					new String[]{"Undo", "Panic"}, new boolean[]{false, false},
					new Runnable[]{UndoManager::undo, HologramRenderer::panicReset});
		}
	}

	private void submitChatOrNote() {
		if (chatInputBox == null) return;
		String txt = chatInputBox.getValue().trim();
		if (txt.isEmpty()) return;
		chatInputBox.setValue("");
		if (section == Section.NOTES) {
			DashboardData.addNote(txt);
			UiSounds.playSend();
			return;
		}
		sendChat(txt);
	}

	private void sendChat(String msg) {
		if (msg == null || msg.isBlank() || busy) return;
		UiSounds.playSend();
		boolean isLocal = KeywordIntentParser.classify(msg) != KeywordIntentParser.Intent.CLOUD_CHAT;
		ChatMemory.get().add("USER", msg, "USER", null);
		scrollTarget = 0f;
		userScrolledUp = false;
		busy = !isLocal;
		AssistantRouter.handleInput(msg).thenAccept(res -> {
			if (this.minecraft != null) {
				this.minecraft.execute(() -> {
					busy = false;
					ChatMemory.get().add(res.fromCloud() ? "AI_CLOUD" : "AI_LOCAL", res.text(), res.sourceTag(), res.blueprintId());
					var snap = ChatMemory.get().snapshot();
					if (!snap.isEmpty()) {
						activeTypewriterId = snap.get(snap.size() - 1).id();
						activeTypewriterStartMs = System.currentTimeMillis();
					}
					UiSounds.playReceive();
					if (ModConfig.get().autoScrollOnMessage && !userScrolledUp) scrollTarget = 0f;
				});
			}
		});
	}

	private void renderSectionBody(GuiGraphics g, int x, int y, int w, int h, int mx, int my, long now) {
		GlassText.withScissor(g, x, y, x + w, y + h, () -> {
			switch (section) {
				case CHAT -> renderChatSection(g, x, y, w, h, mx, my, now);
				case BLUEPRINT -> renderBlueprintSection(g, x, y, w, h);
				case FINDER -> renderFinderSection(g, x, y, w, h);
				case TOOLS -> renderToolsSection(g, x, y, w, h);
				case NOTES -> renderNotesSection(g, x, y, w, h);
				case SETTINGS -> renderSettingsSection(g, x, y, w, h, mx, my);
			}
		});
	}

	private void renderChatSection(GuiGraphics g, int x, int y, int w, int h, int mx, int my, long now) {
		int t = subTab[0];
		if (t == 0) {
			int maxBubbleW = Math.round((w - 12) * 0.76f);
			int maxTextW = Math.max(40, maxBubbleW - 16);
			var msgs = ChatMemory.get().snapshot();
			int totalH = busy ? 26 : 4;
			for (var m : msgs) totalH += getWrapped(m, maxTextW).height + 6;
			maxScroll = Math.max(0f, totalH - h);
			scrollTarget = Math.min(scrollTarget, maxScroll);

			float curBot = y + h - 4 + scrollVisual;
			if (busy) {
				int dots = (int) ((now / 300L) % 4);
				Component c = Component.literal("AI mengetik" + ".".repeat(Math.max(1, dots))).withStyle(MiningHudOverlay.CLEAN_FONT);
				GlassUiHelper.drawRoundedBox(g, x + 4, Math.round(curBot - 18), this.font.width(c) + 14, 18, 7f, GlassStyle.aiBubbleArgb(panelAlpha), GlassStyle.borderAlpha(panelAlpha));
				g.drawString(this.font, c, x + 11, Math.round(curBot - 13), GlassStyle.textMuted(panelAlpha), false);
				curBot -= 24;
			}
			ModConfig cfg = ModConfig.get();
			float fScale = GlassStyle.fontScale();
			int lineStep = Math.max(9, Math.round(10 * fScale));
			for (int i = msgs.size() - 1; i >= 0; i--) {
				var m = msgs.get(i);
				WrappedMsg wc = getWrapped(m, maxTextW);
				float top = curBot - wc.height;
				if (curBot >= y && top <= y + h) {
					int padX = 8;
					int maxLW = 0;
					for (var l : wc.lines) maxLW = Math.max(maxLW, Math.round(this.font.width(l) * fScale));
					boolean showLoc = cfg.showLocalZeroQuotaBadge && m.isLocalZeroQuota();
					boolean showCloud = "CLOUD".equals(m.source_tag());
					int copyW = this.font.width("Copy") + 16;
					int badgeW = showLoc ? this.font.width("Clarity AI • 0 Kuota") : (showCloud ? this.font.width("Clarity AI • -1 Kuota") : 0);
					int bw = Math.min(maxBubbleW, Math.max(maxLW, Math.max(badgeW + copyW + 10, wc.inlineMaxW)) + padX * 2);
					int bx = m.isUser() ? (x + w - 6 - bw) : (x + 4);
					int by = Math.round(top);
					int col = m.isUser() ? GlassStyle.userBubbleArgb(panelAlpha) : (m.isLocalZeroQuota() ? GlassStyle.aiLocalBubbleArgb(panelAlpha) : GlassStyle.aiBubbleArgb(panelAlpha));
					GlassUiHelper.drawRoundedBox(g, bx, by, bw, wc.height, Math.min(10f, GlassStyle.cornerRadius()), col, GlassStyle.borderAlpha(panelAlpha));

					if (mx >= bx && mx <= bx + bw && my >= Math.max(y, by) && my <= Math.min(y + h, by + wc.height)) {
						int cx = bx + bw - copyW - 6;
						int cy = by + 3;
						GlassUiHelper.drawRoundedBox(g, cx, cy, copyW, 12, 4f, 0x33FFFFFF, 0.2f);
						g.drawString(this.font, Component.literal("Copy").withStyle(MiningHudOverlay.CLEAN_FONT), cx + 8, cy + 2, GlassStyle.textPrimary(panelAlpha), true);
						zones.add(new Zone(cx, Math.max(y, cy), copyW, 12, () -> { if (this.minecraft != null) this.minecraft.keyboardHandler.setClipboard(m.content()); }));
					}
					int ly = by + 5;
					if (showLoc) { g.drawString(this.font, Component.literal("Clarity AI • 0 Kuota").withStyle(MiningHudOverlay.CLEAN_FONT), bx + 8, ly, GlassStyle.textMuted(panelAlpha), false); ly += 10; }
					else if (showCloud) { g.drawString(this.font, Component.literal("Clarity AI • -1 Kuota").withStyle(MiningHudOverlay.CLEAN_FONT), bx + 8, ly, GlassStyle.textMuted(panelAlpha), false); ly += 10; }

					List<FormattedCharSequence> drawL = wc.lines;
					if (cfg.enableTypewriterEffect && !m.isUser() && m.id().equals(activeTypewriterId) && !typewriterDone.contains(m.id())) {
						String[] words = m.content().split(" ");
						int shown = Math.max(1, 1 + (int) ((now - activeTypewriterStartMs) / Math.max(15L, cfg.typewriterSpeedMs)));
						if (shown >= words.length) { typewriterDone.add(m.id()); activeTypewriterId = null; }
						else drawL = this.font.split(Component.literal(String.join(" ", Arrays.copyOf(words, shown))).withStyle(MiningHudOverlay.CLEAN_FONT), Math.max(36, Math.round(maxTextW / fScale)));
					}
					g.pose().pushMatrix();
					g.pose().translate(bx + 8, ly);
					g.pose().scale(fScale, fScale);
					int sy = 0;
					for (var l : drawL) { g.drawString(this.font, l, 0, sy, GlassStyle.textPrimary(panelAlpha), true); sy += 10; }
					g.pose().popMatrix();
					ly += drawL.size() * lineStep;

					if (m.blueprint_id() != null) {
						int ay = ly + 2, ax = bx + padX, lim = bx + bw - padX;
						String[] lbls = {"Hologram", "Putar 90°", "Cek Bahan"};
						Runnable[] acts = { BlueprintManager::toggleVisible, BlueprintManager::rotate90, () -> { subTab[0] = 0; section = Section.BLUEPRINT; subTab[1] = 2; } };
						for (int bi = 0; bi < lbls.length; bi++) {
							int btnW = this.font.width(lbls[bi]) + 16;
							if (ax > bx + padX && ax + btnW > lim) { ax = bx + padX; ay += 18; }
							GlassUiHelper.drawRoundedBox(g, ax, ay, btnW, 15, 5f, 0x2C38BDF8, 0.2f);
							g.drawString(this.font, Component.literal(lbls[bi]).withStyle(MiningHudOverlay.CLEAN_FONT), ax + 8, ay + 4, GlassStyle.textPrimary(panelAlpha), true);
							int ct = Math.max(y, ay), ch = Math.max(0, Math.min(y + h, ay + 15) - ct);
							if (ch > 0) zones.add(new Zone(ax, ct, btnW, ch, acts[bi]));
							ax += btnW + 4;
						}
					}
				}
				curBot -= (wc.height + 6);
			}
		} else if (t == 1) {
			String[] tpls = {"Buatkan rumah minimalis 5x5", "Buatkan rumah jepang pagoda", "Cari diamond ore", "Cari ancient debris", "Cek bahan kurang", "Evaluasi gear survival hardcore saya"};
			drawSimpleList(g, x, y, w, h, tpls, lbl -> { subTab[0] = 0; sendChat(lbl); });
		} else if (t == 2) {
			var log = DashboardData.getProactiveLog();
			String[] arr = log.isEmpty() ? new String[]{"Belum ada notifikasi pasif sesi ini."} : log.toArray(String[]::new);
			drawSimpleList(g, x, y, w, h, arr, s -> {});
		} else {
			String[] info = {
					"Kuota Clarity AI: " + (CloudProxyClient.getLastRemaining() >= 0 ? CloudProxyClient.getLastRemaining() + "/20" : "Belum dipakai"),
					"Reset Kuota: " + CloudProxyClient.getQuotaResetCountdown() + " (00:00 UTC)",
					"World Context: " + (ModConfig.get().enableWorldContext ? "ON" : "OFF"),
					"Multi-Turn History: " + ModConfig.get().multiTurnContextCount + " pesan"
			};
			drawSimpleList(g, x, y, w, h, info, s -> {});
		}
	}

	private void renderBlueprintSection(GuiGraphics g, int x, int y, int w, int h) {
		int t = subTab[1];
		if (t == 0) {
			String q = searchQuery.toLowerCase(Locale.ROOT).trim();
			var list = BlueprintRegistry.all().stream().filter(b -> q.isEmpty() || b.name().toLowerCase(Locale.ROOT).contains(q) || b.category().toLowerCase(Locale.ROOT).contains(q)).toList();
			int rowH = 32;
			maxScroll = Math.max(0f, list.size() * (rowH + 4) - h);
			scrollTarget = Math.min(scrollTarget, maxScroll);
			float cy = y + 2 - scrollVisual;
			int pinW = this.font.width(Component.literal("Pin").withStyle(MiningHudOverlay.CLEAN_FONT)) + 16;
			int pasangW = this.font.width(Component.literal("Pasang").withStyle(MiningHudOverlay.CLEAN_FONT)) + 16;
			for (BlueprintLoader.LoadedBlueprint it : list) {
				int ry = Math.round(cy);
				if (ry + rowH >= y && ry <= y + h) {
					GlassUiHelper.drawRoundedBox(g, x, ry, w - 4, rowH, 6f, GlassStyle.aiBubbleArgb(panelAlpha), GlassStyle.borderAlpha(panelAlpha * 0.7f));
					int bx2 = x + w - pinW - 8;
					int bx1 = bx2 - pasangW - 6;
					int maxTxtW = Math.max(40, bx1 - x - 14);
					String cleanName = GlassText.humanizeBlueprintName(it.name());
					String subMeta = it.blueprint().size[0] + "x" + it.blueprint().size[1] + "x" + it.blueprint().size[2] + " • " + it.category();
					GlassText.drawTrimmed(g, this.font, cleanName, x + 8, ry + 5, maxTxtW, GlassStyle.textPrimary(panelAlpha), true);
					GlassText.drawTrimmed(g, this.font, subMeta, x + 8, ry + 17, maxTxtW, GlassStyle.textSecondary(panelAlpha), false);

					int ct = Math.max(y, ry + 7), ch = Math.max(0, Math.min(y + h, ry + 25) - ct);
					GlassUiHelper.drawRoundedBox(g, bx1, ry + 7, pasangW, 18, 5f, 0x3338BDF8, 0.2f);
					GlassText.drawCenteredTrimmed(g, this.font, "Pasang", bx1, ry + 7, pasangW, 18, GlassStyle.textPrimary(panelAlpha), true);
					if (ch > 0) zones.add(new Zone(bx1, ct, pasangW, ch, () -> {
						if (ModConfig.isSingleplayerAllowed() && this.minecraft != null && this.minecraft.player != null) {
							BlueprintManager.setActive(it.blueprint(), this.minecraft.player.blockPosition().relative(this.minecraft.player.getDirection(), 3));
						}
					}));
					GlassUiHelper.drawRoundedBox(g, bx2, ry + 7, pinW, 18, 5f, 0x22FFFFFF, 0.2f);
					GlassText.drawCenteredTrimmed(g, this.font, "Pin", bx2, ry + 7, pinW, 18, GlassStyle.textPrimary(panelAlpha), true);
					if (ch > 0) zones.add(new Zone(bx2, ct, pinW, ch, () -> {
						if (ModConfig.isSingleplayerAllowed() && this.minecraft != null && this.minecraft.player != null) {
							BlueprintManager.pin(it.blueprint(), this.minecraft.player.blockPosition().relative(this.minecraft.player.getDirection(), 3));
						}
					}));
				}
				cy += rowH + 4;
			}
		} else if (t == 1) {
			String[] opts = {
					"Mode Layer: " + (BlueprintManager.isLayerOnly() ? "1 Layer (Y=" + BlueprintManager.getCurrentLayer() + ")" : "Semua Layer"),
					"Naik 1 Layer (L+)", "Turun 1 Layer (L-)", "Putar 90° (R)",
					"Terrain Preview: " + (ModConfig.get().showTerrainPreview ? "ON" : "OFF"),
					"Auto Pick-Block: " + (ModConfig.get().enableAutoPickBlock ? "ON" : "OFF")
			};
			Runnable[] acts = { BlueprintManager::toggleLayerMode, BlueprintManager::nextLayer, BlueprintManager::prevLayer, BlueprintManager::rotate90,
					() -> { ModConfig.get().showTerrainPreview = !ModConfig.get().showTerrainPreview; ModConfig.get().save(); },
					() -> { ModConfig.get().enableAutoPickBlock = !ModConfig.get().enableAutoPickBlock; ModConfig.get().save(); } };
			drawActionList(g, x, y, w, h, opts, acts);
		} else if (t == 2) {
			var mats = BlueprintManager.calculateMaterials();
			String[] arr = mats.isEmpty() ? new String[]{"Pasang blueprint dulu untuk hitung bahan."}
					: mats.stream().map(m -> m.displayName() + " — Ada " + m.owned() + " / Butuh " + m.required() + (m.missing() > 0 ? " (Kurang " + m.missing() + ")" : " ✓")).toArray(String[]::new);
			drawSimpleList(g, x, y, w, h, arr, s -> {});
		} else {
			String[] pals = {"Siklus Kayu (Oak → Spruce → Birch)", "Oak → Spruce", "Spruce → Birch", "Cobble → Stone Bricks", "Stone Bricks → Deepslate"};
			String[] keys = {"cycle", "oak_to_spruce", "spruce_to_birch", "cobble_to_bricks", "bricks_to_deepslate"};
			Runnable[] acts = new Runnable[pals.length];
			for (int i = 0; i < pals.length; i++) { final String k = keys[i]; acts[i] = () -> BlueprintManager.swapPalette(k); }
			drawActionList(g, x, y, w, h, pals, acts);
		}
	}

	private void renderFinderSection(GuiGraphics g, int x, int y, int w, int h) {
		int t = subTab[2];
		if (t == 0) {
			String[] ores = {"diamond", "ancient_debris", "iron", "gold", "emerald", "redstone", "lapis", "copper", "clear"};
			String[] lbls = {"Diamond Ore (Y=-59)", "Ancient Debris (Y=15)", "Iron Ore (Y=16/232)", "Gold Ore (Y=-16)", "Emerald Ore (Y=236)", "Redstone Ore (Y=-59)", "Lapis Ore (Y=-1)", "Copper Ore (Y=48)", "Matikan Finder"};
			Runnable[] acts = new Runnable[ores.length];
			for (int i = 0; i < ores.length; i++) { final String o = ores[i]; acts[i] = () -> { if ("clear".equals(o)) OreScanner.clear(); else OreScanner.setTarget(o); }; }
			drawActionList(g, x, y, w, h, lbls, acts);
		} else if (t == 1) {
			drawSimpleList(g, x, y, w, h, new String[]{"Gunakan /ai f <block_id> untuk scan blok custom apa saja.", "Contoh: /ai f chest atau /ai f barrel"}, s -> {});
		} else {
			int px = this.minecraft != null && this.minecraft.player != null ? this.minecraft.player.blockPosition().getX() : 0;
			int pz = this.minecraft != null && this.minecraft.player != null ? this.minecraft.player.blockPosition().getZ() : 0;
			String dim = this.minecraft != null && this.minecraft.level != null ? this.minecraft.level.dimension().identifier().getPath() : "overworld";
			String conv = dim.contains("nether")
					? "Overworld (1:8): X=" + (px * 8) + ", Z=" + (pz * 8)
					: "Nether (1:8): X=" + (px / 8) + ", Z=" + (pz / 8);
			drawSimpleList(g, x, y, w, h, new String[]{"Dimensi: " + dim, "Koordinat Saat Ini: X=" + px + ", Z=" + pz, conv}, s -> {});
		}
	}

	private void renderToolsSection(GuiGraphics g, int x, int y, int w, int h) {
		int t = subTab[3];
		if (t == 0) {
			boolean flint = hasItem(Items.FLINT_AND_STEEL), obs = hasItem(Items.OBSIDIAN, 10), pearl = hasItem(Items.ENDER_PEARL, 12), rod = hasItem(Items.BLAZE_ROD, 6);
			String[] chk = {
					(obs ? "[✓] " : "[ ] ") + "Nether Ready: 10+ Obsidian",
					(flint ? "[✓] " : "[ ] ") + "Nether Ready: Flint & Steel",
					(rod ? "[✓] " : "[ ] ") + "Bastion/Fortress: 6+ Blaze Rod",
					(pearl ? "[✓] " : "[ ] ") + "End Ready: 12+ Ender Pearl"
			};
			drawSimpleList(g, x, y, w, h, chk, s -> {});
		} else if (t == 1) {
			int lvl = this.minecraft != null && this.minecraft.player != null ? this.minecraft.player.experienceLevel : 0;
			String[] calc = {
					"Level XP Saat Ini: " + lvl + " (Target Lv 30: kurang " + Math.max(0, 30 - lvl) + " level)",
					"Iron Farm Basic: 3 Villager, 3 Bed, 1 Zombie, ~64 Building Blocks",
					"Sugar Cane Auto: Observer + Piston + Redstone Dust per modul"
			};
			drawSimpleList(g, x, y, w, h, calc, s -> {});
		} else {
			List<String> lines = new ArrayList<>();
			long now = System.currentTimeMillis();
			for (var tm : DashboardData.getTimers()) {
				long rem = Math.max(0, (tm.endMs() - now) / 1000L);
				lines.add("⏱ " + tm.label() + " — " + (rem / 60) + "m " + (rem % 60) + "d");
			}
			String[] presets = {"+ Timer Smelting (1m)", "+ Timer Panen (5m)", "+ Timer Potion (3m)", "+ Timer Despawn (5m)"};
			int[] secs = {60, 300, 180, 300};
			String[] all = new String[presets.length + lines.size()];
			Runnable[] acts = new Runnable[all.length];
			for (int i = 0; i < presets.length; i++) { final int s = secs[i]; final String l = presets[i].substring(2); all[i] = presets[i]; acts[i] = () -> DashboardData.addTimer(l, s); }
			for (int i = 0; i < lines.size(); i++) { all[presets.length + i] = lines.get(i); acts[presets.length + i] = () -> {}; }
			drawActionList(g, x, y, w, h, all, acts);
		}
	}

	private void renderNotesSection(GuiGraphics g, int x, int y, int w, int h) {
		int t = subTab[4];
		if (t == 0) {
			String q = searchQuery.toLowerCase(Locale.ROOT).trim();
			var notes = DashboardData.getNotes().stream().filter(n -> q.isEmpty() || n.text().toLowerCase(Locale.ROOT).contains(q)).toList();
			String[] arr = notes.isEmpty() ? new String[]{"Belum ada catatan. Ketik di bawah lalu klik Simpan."}
					: notes.stream().map(n -> "• " + n.text() + "  [klik hapus]").toArray(String[]::new);
			Runnable[] acts = notes.isEmpty() ? new Runnable[]{() -> {}}
					: notes.stream().<Runnable>map(n -> () -> DashboardData.removeNote(n.id())).toArray(Runnable[]::new);
			drawActionList(g, x, y, w, h, arr, acts);
		} else if (t == 1) {
			var wps = ModConfig.get().waypoints;
			String[] arr = new String[wps.size() + 1];
			Runnable[] acts = new Runnable[arr.length];
			arr[0] = "+ Simpan Waypoint Posisi Sekarang";
			acts[0] = () -> sendChat("save waypoint");
			for (int i = 0; i < wps.size(); i++) {
				var wp = wps.get(i);
				arr[i + 1] = wp.name + " (" + wp.x + ", " + wp.y + ", " + wp.z + ") [klik aktifkan]";
				acts[i + 1] = () -> { ModConfig.get().activeWaypoint = wp.name; ModConfig.get().save(); WorldStorageManager.saveWaypoints(); };
			}
			drawActionList(g, x, y, w, h, arr, acts);
		} else {
			drawSimpleList(g, x, y, w, h, new String[]{
					"World ID: " + WorldStorageManager.getCurrentWorldId(),
					"Total Chat Tersimpan: " + ChatMemory.get().snapshot().size(),
					"Total Catatan: " + DashboardData.getNotes().size(),
					"Blueprint Aktif: " + (BlueprintManager.getActive() != null ? BlueprintManager.getActive().name + " (" + BlueprintManager.getProgressPercent() + "%)" : "Tidak ada")
			}, s -> {});
		}
	}

	private void renderSettingsSection(GuiGraphics g, int x, int y, int w, int h, int mx, int my) {
		int t = subTab[5];
		String q = searchQuery.toLowerCase(Locale.ROOT).trim();
		int listTop = y;
		int listH = Math.max(20, y + h - listTop);
		var visible = settingRows.stream().filter(r -> q.isEmpty() ? r.tab() == t : (r.label().toLowerCase(Locale.ROOT).contains(q) || r.desc().toLowerCase(Locale.ROOT).contains(q))).toList();
		int rowH = 28;
		maxScroll = Math.max(0f, visible.size() * (rowH + 3) - listH);
		scrollTarget = Math.min(scrollTarget, maxScroll);

		final int fListTop = listTop;
		GlassText.withScissor(g, x, fListTop, x + w, y + h, () -> {
			float cy = fListTop + 2 - scrollVisual;
			ModConfig cfg = ModConfig.get();
			for (SettingRow it : visible) {
				int ry = Math.round(cy);
				if (ry + rowH >= fListTop && ry <= y + h) {
					if (mx >= x && mx <= x + w - 4 && my >= Math.max(fListTop, ry) && my <= Math.min(y + h, ry + rowH)) {
						GlassUiHelper.drawRoundedBox(g, x, ry, w - 6, rowH, 6f, 0x12FFFFFF, 0f);
					}
					int ctrlW = Math.max(70, Math.min(92, w / 3));
					int ctrlX = x + w - ctrlW - 10;
					int ctrlY = ry + 5;
					int rightSlotStart = (it instanceof SliderRow) ? (ctrlX - 34) : (it instanceof ToggleRow ? ctrlX + ctrlW - 50 : (it instanceof ActionRow ? ctrlX + ctrlW - 72 : ctrlX));
					int maxTxtW = Math.max(40, rightSlotStart - x - 12);
					GlassText.drawTrimmed(g, this.font, it.label(), x + 6, ry + 4, maxTxtW, GlassStyle.textPrimary(panelAlpha), true);
					GlassText.drawTrimmed(g, this.font, it.desc(), x + 6, ry + 15, maxTxtW, GlassStyle.textSecondary(panelAlpha), false);

					int ct = Math.max(fListTop, ctrlY), ch = Math.max(0, Math.min(y + h, ctrlY + 17) - ct);
					if (it instanceof ToggleRow ti) {
						boolean on = ti.get().get();
						GlassUiHelper.drawRoundedBox(g, ctrlX + ctrlW - 50, ctrlY, 50, 17, 5f, on ? 0x3838BDF8 : 0x18FFFFFF, on ? 0.3f : 0.14f);
						GlassText.drawCenteredTrimmed(g, this.font, on ? "ON" : "OFF", ctrlX + ctrlW - 50, ctrlY, 50, 17, on ? 0xFF7DD3FC : GlassStyle.textMuted(panelAlpha), false);
						if (ch > 0) zones.add(new Zone(ctrlX + ctrlW - 50, ct, 50, ch, () -> { ti.set().accept(!ti.get().get()); cfg.save(); }));
					} else if (it instanceof CycleRow ci) {
						String v = ci.get().get();
						GlassUiHelper.drawRoundedBox(g, ctrlX, ctrlY, ctrlW, 17, 5f, 0x20FFFFFF, 0.2f);
						GlassText.drawCenteredTrimmed(g, this.font, v, ctrlX, ctrlY, ctrlW, 17, GlassStyle.textPrimary(panelAlpha), false);
						if (ch > 0) zones.add(new Zone(ctrlX, ct, ctrlW, ch, () -> { int idx = ci.opts().indexOf(ci.get().get()); ci.set().accept(ci.opts().get((idx + 1) % ci.opts().size())); cfg.save(); }));
					} else if (it instanceof SliderRow si) {
						float v = si.get().get();
						float ratio = (v - si.min()) / Math.max(0.0001f, si.max() - si.min());
						GlassUiHelper.drawRoundedBox(g, ctrlX, ctrlY + 5, ctrlW, 6, 3f, 0x24FFFFFF, 0.1f);
						GlassUiHelper.drawRoundedBox(g, ctrlX, ctrlY + 5, Math.max(4, Math.round(ctrlW * Math.max(0f, Math.min(1f, ratio)))), 6, 3f, 0xAA38BDF8, 0f);
						String num = si.isInt() ? String.valueOf(Math.round(v)) : String.format(Locale.ROOT, "%.2f", v);
						GlassText.drawTrimmed(g, this.font, num, ctrlX - 30, ctrlY + 4, 28, GlassStyle.textPrimary(panelAlpha), false);
						if (ch > 0) sliderBoxes.add(new SliderBox(ctrlX, ct, ctrlW, ch, si));
					} else if (it instanceof ActionRow ai) {
						boolean needC = ai.confirm2x() && ai.label().equals(confirmKey);
						GlassUiHelper.drawRoundedBox(g, ctrlX + ctrlW - 72, ctrlY, 72, 17, 5f, needC ? 0x44F87171 : 0x22FFFFFF, 0.2f);
						GlassText.drawCenteredTrimmed(g, this.font, needC ? "Yakin?" : "Jalankan", ctrlX + ctrlW - 72, ctrlY, 72, 17, GlassStyle.textPrimary(panelAlpha), false);
						if (ch > 0) zones.add(new Zone(ctrlX + ctrlW - 72, ct, 72, ch, () -> { if (ai.confirm2x() && !ai.label().equals(confirmKey)) confirmKey = ai.label(); else { confirmKey = null; ai.action().run(); } }));
					}
				}
				cy += rowH + 3;
			}
		});
	}

	private void drawSimpleList(GuiGraphics g, int x, int y, int w, int h, String[] items, Consumer<String> onClick) {
		Runnable[] acts = new Runnable[items.length];
		for (int i = 0; i < items.length; i++) { final String s = items[i]; acts[i] = () -> onClick.accept(s); }
		drawActionList(g, x, y, w, h, items, acts);
	}

	private void drawActionList(GuiGraphics g, int x, int y, int w, int h, String[] items, Runnable[] acts) {
		int rowH = 22;
		maxScroll = Math.max(0f, items.length * (rowH + 3) - h);
		scrollTarget = Math.min(scrollTarget, maxScroll);
		float cy = y + 2 - scrollVisual;
		for (int i = 0; i < items.length; i++) {
			int ry = Math.round(cy);
			if (ry + rowH >= y && ry <= y + h) {
				GlassUiHelper.drawRoundedBox(g, x, ry, w - 4, rowH, 6f, GlassStyle.aiBubbleArgb(panelAlpha), GlassStyle.borderAlpha(panelAlpha * 0.7f));
				GlassText.drawTrimmed(g, this.font, items[i], x + 8, ry + 7, Math.max(40, w - 20), GlassStyle.textPrimary(panelAlpha), true);
				int ct = Math.max(y, ry), ch = Math.max(0, Math.min(y + h, ry + rowH) - ct);
				if (ch > 0 && acts[i] != null) zones.add(new Zone(x, ct, w - 4, ch, acts[i]));
			}
			cy += rowH + 3;
		}
	}

	private WrappedMsg getWrapped(ChatMemory.Message m, int maxTextW) {
		float fScale = GlassStyle.fontScale();
		WrappedMsg c = wrapCache.get(m.id());
		if (c != null && c.width == maxTextW && Math.abs(c.scale - fScale) < 0.01f) return c;
		int wrapW = Math.max(36, Math.round(maxTextW / Math.max(0.8f, fScale)));
		List<FormattedCharSequence> lines = this.font.split(Component.literal(m.content()).withStyle(MiningHudOverlay.CLEAN_FONT), wrapW);
		boolean hasBadge = (ModConfig.get().showLocalZeroQuotaBadge && m.isLocalZeroQuota()) || "CLOUD".equals(m.source_tag());
		int inlineRows = 0, inlineMaxW = 0;
		if (m.blueprint_id() != null) {
			inlineRows = 1;
			int cx = 0;
			for (String lbl : new String[]{"Hologram", "Putar 90°", "Cek Bahan"}) {
				int bw = this.font.width(lbl) + 16;
				if (cx > 0 && cx + bw > maxTextW) { inlineRows++; cx = 0; }
				cx += bw + 4;
				inlineMaxW = Math.max(inlineMaxW, cx - 4);
			}
		}
		int lineStep = Math.max(9, Math.round(10 * fScale));
		int h = lines.size() * lineStep + 10 + (hasBadge ? 10 : 0) + (inlineRows * 18);
		c = new WrappedMsg(maxTextW, fScale, lines, h, inlineMaxW);
		wrapCache.put(m.id(), c);
		return c;
	}

	private boolean hasItem(Item item) { return hasItem(item, 1); }
	private boolean hasItem(Item item, int minCount) {
		if (this.minecraft == null || this.minecraft.player == null) return false;
		Inventory inv = this.minecraft.player.getInventory();
		int total = 0;
		for (int i = 0; i < inv.getContainerSize(); i++) {
			ItemStack st = inv.getItem(i);
			if (!st.isEmpty() && st.getItem() == item) total += st.getCount();
		}
		return total >= minCount;
	}

	@Override
	public boolean isPauseScreen() { return false; }
}
