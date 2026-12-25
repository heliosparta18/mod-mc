package com.aibuilder.hud;

import com.aibuilder.ai.ChatMemory;
import com.aibuilder.blueprint.BlueprintManager;
import com.aibuilder.blueprint.BlueprintRegistry;
import com.aibuilder.config.ModConfig;
import com.aibuilder.config.WorldStorageManager;
import com.aibuilder.render.HologramRenderer;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractButton;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.narration.NarrationElementOutput;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.options.controls.KeyBindsScreen;
import net.minecraft.client.input.InputWithModifiers;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Util;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;
import java.util.function.Supplier;

public class AssistantSettingsScreen extends Screen {
	private static final String[] CATEGORIES = {
			"Tampilan & Glass",
			"Chat & AI",
			"Hologram & Build",
			"HUD & World Finder",
			"Audio SFX",
			"Blueprint & Data",
			"Kontrol & Debug"
	};

	private interface SettingItem {
		int category();
		String label();
		String desc();
	}

	private record ToggleItem(int category, String label, String desc, Supplier<Boolean> get, Consumer<Boolean> set) implements SettingItem {}
	private record SliderItem(int category, String label, String desc, float min, float max, float step, boolean isInt, Supplier<Float> get, Consumer<Float> set) implements SettingItem {}
	private record CycleItem(int category, String label, String desc, List<String> options, Supplier<String> get, Consumer<String> set) implements SettingItem {}
	private record ActionItem(int category, String label, String desc, boolean confirm2x, Runnable action) implements SettingItem {}

	private record HitBox(int x, int y, int w, int h, Runnable onClick) {
		boolean contains(double mx, double my) { return mx >= x && mx <= x + w && my >= y && my <= y + h; }
	}
	private record SliderDragBox(int x, int y, int w, int h, SliderItem item) {
		boolean contains(double mx, double my) { return mx >= x && mx <= x + w && my >= y && my <= y + h; }
	}

	private final Screen parent;
	private final List<SettingItem> items = new ArrayList<>();
	private final List<HitBox> hitBoxes = new ArrayList<>();
	private final List<SliderDragBox> sliderBoxes = new ArrayList<>();

	private int selectedCat = 0;
	private String search = "";
	private EditBox searchBox;
	private SmallBtn backBtn, resetCatBtn, resetAllBtn, doneBtn;
	private float scrollTarget = 0f;
	private float scrollVisual = 0f;
	private float maxScroll = 0f;
	private long lastFrameNanos = System.nanoTime();
	private SliderItem draggingSlider = null;
	private int dragX = 0, dragW = 1;
	private String confirmKey = null;
	private long pendingSaveAtMs = 0L;
	private int lastPanelW = 0, lastPanelH = 0;

	public AssistantSettingsScreen(Screen parent) {
		super(Component.literal("Pengaturan Clarity AI"));
		this.parent = parent;
		buildItems();
	}

	private void buildItems() {
		items.clear();
		ModConfig c = ModConfig.get();

		// 0: Tampilan & Glass
		items.add(new SliderItem(0, "Glass Opacity", "Transparansi latar panel & bubble", 0.25f, 0.92f, 0.01f, false, () -> ModConfig.get().glassOpacity, v -> ModConfig.get().glassOpacity = v));
		items.add(new SliderItem(0, "Border Opacity", "Ketebalan/cahaya border kaca", 0.05f, 0.40f, 0.01f, false, () -> ModConfig.get().glassBorderOpacity, v -> ModConfig.get().glassBorderOpacity = v));
		items.add(new SliderItem(0, "Corner Radius", "Lengkungan sudut panel & kartu", 2, 18, 1, true, () -> (float) ModConfig.get().cornerRadius, v -> ModConfig.get().cornerRadius = Math.round(v)));
		items.add(new SliderItem(0, "Blur Intensity", "Kekuatan efek blur latar", 0, 10, 1, true, () -> (float) ModConfig.get().blurIntensity, v -> ModConfig.get().blurIntensity = Math.round(v)));
		items.add(new CycleItem(0, "Theme Preset", "Tema warna panel Liquid Glass", List.of("Monokrom Gelap", "Slate Biru", "Minimal Terang", "High Contrast", "Liquid Glass Berwarna"), () -> ModConfig.get().themePreset, v -> ModConfig.get().themePreset = v));
		items.add(new CycleItem(0, "Popup Size Preset", "Ubah cepat ukuran pop-up panel", List.of("Kecil", "Normal", "Besar", "Lebar"), () -> ModConfig.get().popupSizePreset, v -> { ModConfig.get().popupSizePreset = v; AssistantScreen.requestWrapReset(); }));
		items.add(new SliderItem(0, "UI Font Scale", "Ukuran font UI chat & toast", 0.8f, 1.35f, 0.05f, false, () -> ModConfig.get().uiFontScale, v -> ModConfig.get().uiFontScale = v));
		items.add(new SliderItem(0, "Panel Width Ratio", "Lebar aktual pop-up terhadap layar", 0.35f, 0.78f, 0.01f, false, () -> ModConfig.get().panelWidthRatio, v -> ModConfig.get().panelWidthRatio = v));
		items.add(new SliderItem(0, "Panel Height Ratio", "Tinggi aktual pop-up terhadap layar", 0.55f, 0.92f, 0.01f, false, () -> ModConfig.get().panelHeightRatio, v -> ModConfig.get().panelHeightRatio = v));
		items.add(new SliderItem(0, "Toast Popup Scale", "Ukuran pop-up toast notifikasi HUD", 0.8f, 1.35f, 0.05f, false, () -> ModConfig.get().toastPopupScale, v -> ModConfig.get().toastPopupScale = v));
		items.add(new ToggleItem(0, "Auto Scale Text", "Sesuaikan teks mengikuti ukuran pop-up", () -> ModConfig.get().autoScaleTextWithPopup, v -> ModConfig.get().autoScaleTextWithPopup = v));
		items.add(new ToggleItem(0, "Low Effects Mode", "Matikan blur & shadow berat untuk FPS tinggi", () -> ModConfig.get().lowEffectsMode, v -> ModConfig.get().lowEffectsMode = v));
		items.add(new SliderItem(0, "Animation Speed", "0 = instan tanpa animasi, 1 = normal", 0.0f, 1.5f, 0.1f, false, () -> ModConfig.get().animationSpeed, v -> ModConfig.get().animationSpeed = v));
		items.add(new CycleItem(0, "Toast Position", "Posisi notifikasi toast AI", List.of("Atas Hotbar", "Kanan Bawah", "Kanan Atas"), () -> ModConfig.get().toastPosition, v -> ModConfig.get().toastPosition = v));
		items.add(new SliderItem(0, "Toast Duration (s)", "Lama tampil toast di layar", 2, 12, 1, true, () -> (float) ModConfig.get().toastDurationSeconds, v -> ModConfig.get().toastDurationSeconds = Math.round(v)));

		// 1: Chat & AI
		items.add(new ToggleItem(1, "Typewriter Effect", "Teks balasan muncul bertahap per kata", () -> ModConfig.get().enableTypewriterEffect, v -> ModConfig.get().enableTypewriterEffect = v));
		items.add(new SliderItem(1, "Typewriter Speed (ms)", "Kecepatan muncul per kata", 15, 90, 5, true, () -> (float) ModConfig.get().typewriterSpeedMs, v -> ModConfig.get().typewriterSpeedMs = Math.round(v)));
		items.add(new ToggleItem(1, "Auto Scroll", "Otomatis gulir ke pesan terbaru", () -> ModConfig.get().autoScrollOnMessage, v -> ModConfig.get().autoScrollOnMessage = v));
		items.add(new ToggleItem(1, "Badge Lokal 0 Kuota", "Tampilkan label 'Lokal • 0 Kuota'", () -> ModConfig.get().showLocalZeroQuotaBadge, v -> ModConfig.get().showLocalZeroQuotaBadge = v));
		items.add(new ToggleItem(1, "Message Timestamp", "Tampilkan waktu pada bubble chat", () -> ModConfig.get().showMessageTimestamp, v -> ModConfig.get().showMessageTimestamp = v));
		items.add(new SliderItem(1, "Multi-Turn Context", "Jumlah pesan terakhir ke Cloud AI", 0, 10, 1, true, () -> (float) ModConfig.get().multiTurnContextCount, v -> ModConfig.get().multiTurnContextCount = Math.round(v)));
		items.add(new ToggleItem(1, "World Context", "Kirim info biome, HP, tool & inventory ke AI", () -> ModConfig.get().enableWorldContext, v -> ModConfig.get().enableWorldContext = v));
		items.add(new ToggleItem(1, "Proactive Triggers", "Notif tipis pickaxe/bahaya/bahan kurang", () -> ModConfig.get().enableProactiveTriggers, v -> ModConfig.get().enableProactiveTriggers = v));
		items.add(new SliderItem(1, "Proactive Cooldown (s)", "Jeda minimal antar notif proaktif", 30, 300, 10, true, () -> (float) ModConfig.get().proactiveCooldownSeconds, v -> ModConfig.get().proactiveCooldownSeconds = Math.round(v)));
		items.add(new ActionItem(1, "Paste Worker URL", "Klik untuk tempel URL Worker dari clipboard", false, () -> {
			if (this.minecraft != null) {
				String clip = this.minecraft.keyboardHandler.getClipboard().trim();
				if (clip.startsWith("http")) {
					ModConfig.get().chatProxyUrl = clip;
					MiningHudOverlay.showToast("Worker URL diperbarui.");
				} else {
					ModConfig.get().chatProxyUrl = "https://clarity-ai.heliosparta18.workers.dev/";
					MiningHudOverlay.showToast("Worker URL direset ke default.");
				}
			}
		}));
		items.add(new ActionItem(1, "Hapus Riwayat Chat World Ini", "Klik 2x untuk mengosongkan chat history", true, () -> {
			ChatMemory.get().clear();
			MiningHudOverlay.showToast("Riwayat chat world ini dihapus.");
		}));
		items.add(new ActionItem(1, "Export Riwayat ke .md", "Simpan log chat ke folder config/ai-builder", false, () -> {
			try {
				StringBuilder sb = new StringBuilder("# Clarity AI Chat Export\n\n");
				for (var m : ChatMemory.get().snapshot()) {
					sb.append("**[").append(m.role()).append("]** ").append(m.content()).append("\n\n");
				}
				Path out = FabricLoader.getInstance().getConfigDir().resolve("ai-builder").resolve("chat-export.md");
				WorldStorageManager.atomicWrite(out, sb.toString());
				MiningHudOverlay.showToast("Exported ke config/ai-builder/chat-export.md");
			} catch (Exception ignored) {}
		}));
		items.add(new ActionItem(1, "Tampilkan Ulang Onboarding", "Munculkan panduan singkat saat buka chat", false, () -> {
			ModConfig.get().hasSeenOnboarding = false;
			ModConfig.get().save();
			MiningHudOverlay.showToast("Onboarding akan tampil saat buka panel chat.");
		}));

		// 2: Hologram & Build
		items.add(new SliderItem(2, "Render Distance", "Jarak render hologram dalam blok", 8, 64, 2, true, () -> (float) ModConfig.get().renderDistance, v -> ModConfig.get().renderDistance = Math.round(v)));
		items.add(new SliderItem(2, "Max Rendered Blocks", "Batas blok per frame demi FPS stabil", 200, 4000, 100, true, () -> (float) ModConfig.get().hologramMaxRenderedBlocks, v -> ModConfig.get().hologramMaxRenderedBlocks = Math.round(v)));
		items.add(new SliderItem(2, "Ghost Opacity", "Kepekatan ghost block hologram", 0.10f, 0.85f, 0.05f, false, () -> ModConfig.get().hologramOpacity, v -> ModConfig.get().hologramOpacity = v));
		items.add(new ToggleItem(2, "Default Layer-by-Layer", "Tampilkan satu layer Y per tahap", () -> ModConfig.get().defaultLayerByLayer, v -> ModConfig.get().defaultLayerByLayer = v));
		items.add(new ToggleItem(2, "Auto Advance Layer", "Otomatis naik layer saat selesai", () -> ModConfig.get().autoAdvanceLayer, v -> ModConfig.get().autoAdvanceLayer = v));
		items.add(new ToggleItem(2, "Hide Completed Blocks", "Sembunyikan outline pada blok yang sudah benar", () -> ModConfig.get().hideCompletedBlocks, v -> ModConfig.get().hideCompletedBlocks = v));
		items.add(new ToggleItem(2, "Wrong Block Highlight", "Tandai blok salah ID / salah arah hadap", () -> ModConfig.get().showWrongBlockHighlight, v -> ModConfig.get().showWrongBlockHighlight = v));
		items.add(new ToggleItem(2, "Terrain Leveling Preview", "Tandai area perlu digali / ditimbun", () -> ModConfig.get().showTerrainPreview, v -> ModConfig.get().showTerrainPreview = v));
		items.add(new ToggleItem(2, "Support Needed Indicator", "Tandai blok butuh tumpuan (pintu, lentera, dll.)", () -> ModConfig.get().showSupportOrder, v -> ModConfig.get().showSupportOrder = v));
		items.add(new ToggleItem(2, "Auto Pick-Block", "Pindah blok sesuai hologram dari hotbar", () -> ModConfig.get().enableAutoPickBlock, v -> ModConfig.get().enableAutoPickBlock = v));
		items.add(new ToggleItem(2, "Ignore Pick When Sneaking", "Nonaktifkan auto pick-block saat jongkok", () -> ModConfig.get().autoPickIgnoreWhenSneaking, v -> ModConfig.get().autoPickIgnoreWhenSneaking = v));
		items.add(new SliderItem(2, "Max Pinned Blueprints", "Maksimal hologram aktif bersamaan", 1, 5, 1, true, () -> (float) ModConfig.get().maxPinnedBlueprints, v -> ModConfig.get().maxPinnedBlueprints = Math.round(v)));

		// 3: HUD & World Finder
		items.add(new ToggleItem(3, "Show Quota Pill", "Tampilkan pill kecil AI Kuota di pojok atas", () -> ModConfig.get().showHudPill, v -> ModConfig.get().showHudPill = v));
		items.add(new ToggleItem(3, "Show Build Progress Pill", "Tampilkan 'Progres: X% (a/b)' saat membangun", () -> ModConfig.get().showBuildProgressPill, v -> ModConfig.get().showBuildProgressPill = v));
		items.add(new ToggleItem(3, "Auto Hide HUD When Idle", "Sembunyikan pill HUD saat tidak aktif", () -> ModConfig.get().autoHideHudWhenIdle, v -> ModConfig.get().autoHideHudWhenIdle = v));
		items.add(new SliderItem(3, "Finder Chunk Radius", "Radius chunk scan World Finder", 1, 6, 1, true, () -> (float) ModConfig.get().finderMaxChunkRadius, v -> ModConfig.get().finderMaxChunkRadius = Math.round(v)));
		items.add(new SliderItem(3, "Finder Max Cached", "Batas target ore tersimpan", 4, 24, 2, true, () -> (float) ModConfig.get().finderMaxCachedTargets, v -> ModConfig.get().finderMaxCachedTargets = Math.round(v)));
		items.add(new SliderItem(3, "Finder Clear Distance", "Jarak otomatis hapus marker saat didekati", 1.5f, 5.0f, 0.5f, false, () -> ModConfig.get().finderClearDistance, v -> ModConfig.get().finderClearDistance = v));
		items.add(new ToggleItem(3, "Finder Offscreen Arrow", "Panah penunjuk saat target di luar kamera", () -> ModConfig.get().finderShowOffscreenArrow, v -> ModConfig.get().finderShowOffscreenArrow = v));
		items.add(new ToggleItem(3, "Singleplayer Only Guard", "Cegah hologram & finder aktif di multiplayer", () -> ModConfig.get().singleplayerOnly, v -> ModConfig.get().singleplayerOnly = v));

		// 4: Audio SFX
		items.add(new ToggleItem(4, "Enable UI Sounds", "Efek suara UI ringan (tanpa TTS/voice)", () -> ModConfig.get().enableUiSounds, v -> ModConfig.get().enableUiSounds = v));
		items.add(new SliderItem(4, "UI Sound Volume", "Volume efek suara UI", 0.0f, 1.0f, 0.05f, false, () -> ModConfig.get().uiSoundVolume, v -> ModConfig.get().uiSoundVolume = v));
		items.add(new ToggleItem(4, "SFX On Send", "Suara saat mengirim pesan", () -> ModConfig.get().sfxOnSend, v -> ModConfig.get().sfxOnSend = v));
		items.add(new ToggleItem(4, "SFX On Receive", "Suara saat menerima balasan", () -> ModConfig.get().sfxOnReceive, v -> ModConfig.get().sfxOnReceive = v));
		items.add(new ToggleItem(4, "SFX On Finder Lock", "Suara sonar saat target ditemukan", () -> ModConfig.get().sfxOnFinderLock, v -> ModConfig.get().sfxOnFinderLock = v));
		items.add(new ToggleItem(4, "SFX On Layer Complete", "Suara saat 1 layer selesai dipasang", () -> ModConfig.get().sfxOnLayerComplete, v -> ModConfig.get().sfxOnLayerComplete = v));

		// 5: Blueprint & Data
		items.add(new ToggleItem(5, "Isolate Per World", "Pisahkan riwayat & waypoint tiap world/server", () -> ModConfig.get().isolateStoragePerWorld, v -> {
			ModConfig.get().isolateStoragePerWorld = v;
			ChatMemory.get().load();
			BlueprintManager.loadPinnedFromWorld();
		}));
		items.add(new SliderItem(5, "Max Chat Messages", "Batas pesan tersimpan di riwayat", 25, 300, 25, true, () -> (float) ModConfig.get().maxStoredChatMessages, v -> ModConfig.get().maxStoredChatMessages = Math.round(v)));
		items.add(new ActionItem(5, "Buka Folder Blueprint Custom", "Buka config/ai-builder/blueprints/", false, () -> openDir(FabricLoader.getInstance().getConfigDir().resolve("ai-builder").resolve("blueprints"))));
		items.add(new ActionItem(5, "Reload Blueprint & Config", "Muat ulang file JSON custom tanpa restart", false, () -> {
			BlueprintRegistry.reload();
			ModConfig.load();
			MiningHudOverlay.showToast("Blueprint & config dimuat ulang.");
		}));
		items.add(new ActionItem(5, "Buka Folder Config Mod", "Buka config/ai-builder/", false, () -> openDir(FabricLoader.getInstance().getConfigDir().resolve("ai-builder"))));

		// 6: Kontrol & Debug
		items.add(new ActionItem(6, "Buka Keybind Minecraft", "Atur tombol pintas di menu Controls", false, () -> {
			if (this.minecraft != null) {
				this.minecraft.setScreen(new KeyBindsScreen(this, this.minecraft.options));
			}
		}));
		items.add(new ToggleItem(6, "Enable Debug Logs", "Catat detail routing ke latest.log", () -> ModConfig.get().enableDebugLogs, v -> ModConfig.get().enableDebugLogs = v));
		items.add(new ActionItem(6, "Panic Reset Overlay", "Matikan semua overlay & reset renderer", false, () -> {
			HologramRenderer.panicReset();
			MiningHudOverlay.showToast("Panic Reset dijalankan.");
		}));
		items.add(new ActionItem(6, "Copy Error Terakhir", "Salin log error terakhir ke clipboard", false, () -> {
			if (this.minecraft != null) {
				String err = ModConfig.lastError.isEmpty() ? "Tidak ada error tercatat." : ModConfig.lastError;
				this.minecraft.keyboardHandler.setClipboard(err);
				MiningHudOverlay.showToast("Error disalin ke clipboard.");
			}
		}));
		if (c.enableDebugLogs) { /* keeps c referenced */ }
	}

	private static void openDir(Path dir) {
		try {
			Files.createDirectories(dir);
			Util.getPlatform().openPath(dir);
		} catch (Exception ignored) {}
	}

	private int calcW() {
		return Math.min(Math.max(300, GlassStyle.panelWidth(this.width) + 70), this.width - 20);
	}

	private int calcH() {
		return Math.min(Math.max(220, GlassStyle.panelHeight(this.height) + 18), this.height - 16);
	}

	@Override
	protected void init() {
		clearWidgets();
		int pw = calcW();
		int ph = calcH();
		lastPanelW = pw;
		lastPanelH = ph;
		int px = (this.width - pw) / 2;
		int py = (this.height - ph) / 2;

		this.searchBox = new EditBox(this.font, px + 14, py + 10, pw - 96, 16, Component.literal("Cari setting..."));
		this.searchBox.setBordered(false);
		this.searchBox.setTextColor(ModConfig.get().themeTextColor());
		this.searchBox.setValue(search);
		this.searchBox.setHint(Component.literal("Cari pengaturan..."));
		this.searchBox.setResponder(s -> {
			this.search = s;
			this.scrollTarget = 0f;
		});
		addRenderableWidget(this.searchBox);

		this.backBtn = addRenderableWidget(new SmallBtn(px + pw - 74, py + 8, 64, 18, Component.literal("← Kembali"), this::onClose));
		this.resetCatBtn = addRenderableWidget(new SmallBtn(px + 10, py + ph - 26, 94, 18, Component.literal("Reset Kategori"), () -> {
			ModConfig.get().resetCategory(selectedCat);
			confirmKey = null;
			scrollTarget = 0f;
			AssistantScreen.requestWrapReset();
		}));
		this.resetAllBtn = addRenderableWidget(new SmallBtn(px + 108, py + ph - 26, 80, 18, Component.literal("Reset Semua"), () -> {
			ModConfig.get().resetAll();
			confirmKey = null;
			scrollTarget = 0f;
			AssistantScreen.requestWrapReset();
		}));
		this.doneBtn = addRenderableWidget(new SmallBtn(px + pw - 78, py + ph - 26, 68, 18, Component.literal("Selesai"), this::onClose));
	}

	private void repositionWidgets(int pw, int ph) {
		lastPanelW = pw;
		lastPanelH = ph;
		int px = (this.width - pw) / 2;
		int py = (this.height - ph) / 2;
		if (searchBox != null) { searchBox.setPosition(px + 14, py + 10); searchBox.setWidth(pw - 96); }
		if (backBtn != null) backBtn.setPosition(px + pw - 74, py + 8);
		if (resetCatBtn != null) resetCatBtn.setPosition(px + 10, py + ph - 26);
		if (resetAllBtn != null) resetAllBtn.setPosition(px + 108, py + ph - 26);
		if (doneBtn != null) doneBtn.setPosition(px + pw - 78, py + ph - 26);
	}

	@Override
	public void onClose() {
		pendingSaveAtMs = 0L;
		ModConfig.get().save();
		AssistantScreen.requestWrapReset();
		if (this.minecraft != null) this.minecraft.setScreen(parent);
	}

	@Override
	public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
		if (maxScroll > 0f) {
			scrollTarget = Math.max(0f, Math.min(maxScroll, scrollTarget - (float) (scrollY * 22.0)));
			return true;
		}
		return super.mouseScrolled(mouseX, mouseY, scrollX, scrollY);
	}

	@Override
	public boolean mouseClicked(net.minecraft.client.input.MouseButtonEvent event, boolean doubleClick) {
		if (event.button() == 0) {
			for (SliderDragBox sb : sliderBoxes) {
				if (sb.contains(event.x(), event.y())) {
					draggingSlider = sb.item();
					dragX = sb.x();
					dragW = sb.w();
					applySliderDrag(event.x());
					return true;
				}
			}
			for (HitBox hb : hitBoxes) {
				if (hb.contains(event.x(), event.y())) {
					hb.onClick().run();
					return true;
				}
			}
		}
		return super.mouseClicked(event, doubleClick);
	}

	@Override
	public boolean mouseDragged(net.minecraft.client.input.MouseButtonEvent event, double dx, double dy) {
		if (draggingSlider != null && event.button() == 0) {
			applySliderDrag(event.x());
			return true;
		}
		return super.mouseDragged(event, dx, dy);
	}

	@Override
	public boolean mouseReleased(net.minecraft.client.input.MouseButtonEvent event) {
		if (draggingSlider != null) {
			draggingSlider = null;
			pendingSaveAtMs = System.currentTimeMillis() + 250L;
			return true;
		}
		return super.mouseReleased(event);
	}

	private void applySliderDrag(double mx) {
		if (draggingSlider == null) return;
		float ratio = Math.max(0f, Math.min(1f, (float) ((mx - dragX) / (double) Math.max(1, dragW))));
		float raw = draggingSlider.min() + ratio * (draggingSlider.max() - draggingSlider.min());
		float snapped = Math.round(raw / draggingSlider.step()) * draggingSlider.step();
		snapped = Math.max(draggingSlider.min(), Math.min(draggingSlider.max(), snapped));
		draggingSlider.set().accept(snapped);
		pendingSaveAtMs = System.currentTimeMillis() + 250L;
		AssistantScreen.requestWrapReset();
	}

	@Override
	public void renderBackground(GuiGraphics g, int mouseX, int mouseY, float partialTick) {}

	@Override
	public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
		if (pendingSaveAtMs > 0L && System.currentTimeMillis() >= pendingSaveAtMs) {
			pendingSaveAtMs = 0L;
			ModConfig.get().save();
		}
		long nowNs = System.nanoTime();
		float dt = Math.max(0.001f, Math.min(0.05f, (nowNs - lastFrameNanos) / 1_000_000_000.0f));
		lastFrameNanos = nowNs;
		scrollVisual = GlassUiHelper.lerpDt(scrollVisual, scrollTarget, 16.0f, dt);

		ModConfig cfg = ModConfig.get();
		int pw = calcW();
		int ph = calcH();
		if (pw != lastPanelW || ph != lastPanelH) {
			repositionWidgets(pw, ph);
		}
		int px = (this.width - pw) / 2;
		int py = (this.height - ph) / 2;

		GlassUiHelper.drawGlassPanel(g, px, py, pw, ph, GlassStyle.cornerRadius(), 1.0f,
				GlassStyle.surfaceArgb(1.0f), GlassStyle.borderAlpha(1.0f), !cfg.lowEffectsMode);
		GlassUiHelper.drawRoundedBox(g, px + 10, py + 8, pw - 90, 18, 5.0f, 0x16FFFFFF, cfg.glassBorderOpacity);

		hitBoxes.clear();
		sliderBoxes.clear();

		// Sidebar categories (responsive step so all 7 fit above bottom bar)
		int sideW = 114;
		int sideX = px + 10;
		int sideY = py + 32;
		int sideAvail = (py + ph - 32) - sideY;
		int sideStep = Math.min(24, Math.max(17, sideAvail / CATEGORIES.length));
		int sideItemH = Math.max(15, sideStep - 4);
		for (int i = 0; i < CATEGORIES.length; i++) {
			int cy = sideY + i * sideStep;
			boolean sel = search.isBlank() && selectedCat == i;
			boolean hov = mouseX >= sideX && mouseX <= sideX + sideW && mouseY >= cy && mouseY <= cy + sideItemH;
			if (sel || hov) {
				int bg = sel ? 0x2638BDF8 : 0x10FFFFFF;
				GlassUiHelper.drawRoundedBox(g, sideX, cy, sideW, sideItemH, 6.0f, bg, sel ? 0.22f : 0.0f);
			}
			g.drawString(this.font, Component.literal(CATEGORIES[i]).withStyle(MiningHudOverlay.CLEAN_FONT),
					sideX + 7, cy + (sideItemH - 8) / 2, sel ? 0xFF7DD3FC : cfg.themeTextColor(), true);
			int idx = i;
			hitBoxes.add(new HitBox(sideX, cy, sideW, sideItemH, () -> {
				selectedCat = idx;
				searchBox.setValue("");
				scrollTarget = 0f;
			}));
		}

		// Controls pane
		int paneX = sideX + sideW + 8;
		int paneY = py + 32;
		int paneW = pw - sideW - 28;
		int paneBottom = py + ph - 32;

		if (search.isBlank() && selectedCat == 0) {
			renderLivePreviewCard(g, paneX, paneY, paneW - 6);
			paneY += 66;
		}
		int paneH = paneBottom - paneY;

		String q = search.trim().toLowerCase(Locale.ROOT);
		List<SettingItem> visible = new ArrayList<>();
		for (SettingItem it : items) {
			if (q.isEmpty()) {
				if (it.category() == selectedCat) visible.add(it);
			} else if (it.label().toLowerCase(Locale.ROOT).contains(q) || it.desc().toLowerCase(Locale.ROOT).contains(q)) {
				visible.add(it);
			}
		}

		int rowH = 30;
		int totalH = visible.size() * (rowH + 4);
		maxScroll = Math.max(0f, totalH - paneH);
		scrollTarget = Math.min(scrollTarget, maxScroll);

		g.enableScissor(paneX, paneY, paneX + paneW, paneBottom);
		float curY = paneY + 2 - scrollVisual;
		for (SettingItem it : visible) {
			int ry = Math.round(curY);
			if (ry + rowH >= paneY && ry <= paneBottom) {
				boolean rowHover = mouseX >= paneX && mouseX <= paneX + paneW - 6 && mouseY >= ry && mouseY <= ry + rowH
						&& mouseY >= paneY && mouseY <= paneBottom;
				if (rowHover) {
					GlassUiHelper.drawRoundedBox(g, paneX, ry, paneW - 6, rowH, 6.0f, 0x12FFFFFF, 0.0f);
				}
				int ctrlW = Math.max(72, Math.min(92, paneW / 3));
				int ctrlX = paneX + paneW - ctrlW - 12;
				int ctrlY = ry + 6;
				int maxTextW = Math.max(40, ctrlX - paneX - 38);
				String lblStr = this.font.plainSubstrByWidth(it.label(), maxTextW);
				String descStr = this.font.plainSubstrByWidth(it.desc(), maxTextW);
				g.drawString(this.font, Component.literal(lblStr).withStyle(MiningHudOverlay.CLEAN_FONT),
						paneX + 8, ry + 5, cfg.themeTextColor(), true);
				g.drawString(this.font, Component.literal(descStr).withStyle(MiningHudOverlay.CLEAN_FONT),
						paneX + 8, ry + 16, cfg.themeMutedColor(), false);
				int clipTop = Math.max(paneY, ctrlY);
				int clipBot = Math.min(paneBottom, ctrlY + 17);
				int clipH = Math.max(0, clipBot - clipTop);
				if (it instanceof ToggleItem ti) {
					boolean on = ti.get().get();
					GlassUiHelper.drawRoundedBox(g, ctrlX + 38, ctrlY, 54, 17, 5.0f, on ? 0x3838BDF8 : 0x18FFFFFF, on ? 0.35f : 0.14f);
					g.drawString(this.font, Component.literal(on ? "ON" : "OFF").withStyle(MiningHudOverlay.CLEAN_FONT),
							ctrlX + 54, ctrlY + 4, on ? 0xFF7DD3FC : cfg.themeMutedColor(), false);
					if (clipH > 0) hitBoxes.add(new HitBox(ctrlX + 38, clipTop, 54, clipH, () -> {
						ti.set().accept(!ti.get().get());
						cfg.save();
					}));
				} else if (it instanceof CycleItem ci) {
					String val = ci.get().get();
					GlassUiHelper.drawRoundedBox(g, ctrlX, ctrlY, ctrlW, 17, 5.0f, 0x20FFFFFF, 0.2f);
					g.drawString(this.font, Component.literal(this.font.plainSubstrByWidth(val, ctrlW - 10)).withStyle(MiningHudOverlay.CLEAN_FONT),
							ctrlX + 5, ctrlY + 4, cfg.themeTextColor(), false);
					if (clipH > 0) hitBoxes.add(new HitBox(ctrlX, clipTop, ctrlW, clipH, () -> {
						int idx = ci.options().indexOf(ci.get().get());
						ci.set().accept(ci.options().get((idx + 1) % ci.options().size()));
						cfg.save();
					}));
				} else if (it instanceof SliderItem si) {
					float v = si.get().get();
					float ratio = (v - si.min()) / Math.max(0.0001f, si.max() - si.min());
					GlassUiHelper.drawRoundedBox(g, ctrlX, ctrlY + 5, ctrlW, 6, 3.0f, 0x24FFFFFF, 0.1f);
					int fillW = Math.max(4, Math.round(ctrlW * Math.max(0f, Math.min(1f, ratio))));
					GlassUiHelper.drawRoundedBox(g, ctrlX, ctrlY + 5, fillW, 6, 3.0f, 0xAA38BDF8, 0f);
					String numStr = si.isInt() ? String.valueOf(Math.round(v)) : String.format(Locale.ROOT, "%.2f", v);
					g.drawString(this.font, Component.literal(numStr).withStyle(MiningHudOverlay.CLEAN_FONT),
							ctrlX - 30, ctrlY + 4, cfg.themeTextColor(), false);
					if (clipH > 0) sliderBoxes.add(new SliderDragBox(ctrlX, clipTop, ctrlW, clipH, si));
				} else if (it instanceof ActionItem ai) {
					boolean needConfirm = ai.confirm2x() && ai.label().equals(confirmKey);
					GlassUiHelper.drawRoundedBox(g, ctrlX + 16, ctrlY, 76, 17, 5.0f, needConfirm ? 0x44F87171 : 0x22FFFFFF, 0.22f);
					g.drawString(this.font, Component.literal(needConfirm ? "Yakin?" : "Jalankan").withStyle(MiningHudOverlay.CLEAN_FONT),
							ctrlX + 32, ctrlY + 4, cfg.themeTextColor(), false);
					if (clipH > 0) hitBoxes.add(new HitBox(ctrlX + 16, clipTop, 76, clipH, () -> {
						if (ai.confirm2x() && !ai.label().equals(confirmKey)) {
							confirmKey = ai.label();
						} else {
							confirmKey = null;
							ai.action().run();
						}
					}));
				}
			}
			curY += rowH + 4;
		}
		g.disableScissor();

		super.render(g, mouseX, mouseY, partialTick);
	}

	private void renderLivePreviewCard(GuiGraphics g, int x, int y, int w) {
		ModConfig cfg = ModConfig.get();
		GlassUiHelper.drawGlassPanel(g, x, y, w, 60, GlassStyle.cornerRadius(), 1.0f,
				GlassStyle.elevatedSurfaceArgb(1.0f), GlassStyle.borderAlpha(1.2f), !cfg.lowEffectsMode);
		// User bubble preview (right)
		int uw = 92;
		GlassUiHelper.drawRoundedBox(g, x + w - uw - 8, y + 6, uw, 15, Math.min(8.0f, GlassStyle.cornerRadius()),
				GlassStyle.userBubbleArgb(1.0f), GlassStyle.borderAlpha(1.0f));
		g.drawString(this.font, Component.literal("Cari diamond").withStyle(MiningHudOverlay.CLEAN_FONT),
				x + w - uw - 2, y + 10, GlassStyle.textPrimary(1.0f), false);
		// AI bubble preview (left) with Lokal badge
		int aw = 148;
		GlassUiHelper.drawRoundedBox(g, x + 8, y + 23, aw, 22, Math.min(8.0f, GlassStyle.cornerRadius()),
				GlassStyle.aiLocalBubbleArgb(1.0f), GlassStyle.borderAlpha(1.0f));
		g.drawString(this.font, Component.literal("Lokal • 0 Kuota").withStyle(MiningHudOverlay.CLEAN_FONT),
				x + 14, y + 26, GlassStyle.accentArgb(1.0f), false);
		g.drawString(this.font, Component.literal("Diamond di Y=-59").withStyle(MiningHudOverlay.CLEAN_FONT),
				x + 14, y + 35, GlassStyle.textPrimary(1.0f), false);
		// Mini toast preview (right bottom)
		int tw = 110;
		GlassUiHelper.drawGlassPanel(g, x + w - tw - 8, y + 38, tw, 16, Math.min(8.0f, GlassStyle.cornerRadius()), 1.0f,
				GlassStyle.surfaceArgb(1.0f), GlassStyle.borderAlpha(1.0f), !cfg.lowEffectsMode);
		g.drawString(this.font, Component.literal("Toast Preview").withStyle(MiningHudOverlay.CLEAN_FONT),
				x + w - tw - 2, y + 42, GlassStyle.textMuted(1.0f), false);
	}

	private static final class SmallBtn extends AbstractButton {
		private final Runnable onPress;

		SmallBtn(int x, int y, int w, int h, Component msg, Runnable onPress) {
			super(x, y, w, h, msg);
			this.onPress = onPress;
		}

		@Override
		public void onPress(InputWithModifiers input) {
			this.onPress.run();
		}

		@Override
		protected void renderContents(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
			int bg = this.isHoveredOrFocused() ? 0x2CFFFFFF : 0x16FFFFFF;
			GlassUiHelper.drawRoundedBox(g, getX(), getY(), getWidth(), getHeight(), 5.0f, bg, 0.2f);
			var font = net.minecraft.client.Minecraft.getInstance().font;
			Component styled = getMessage().copy().withStyle(MiningHudOverlay.CLEAN_FONT);
			int tw = font.width(styled);
			g.drawString(font, styled, getX() + (getWidth() - tw) / 2, getY() + (getHeight() - 8) / 2, ModConfig.get().themeTextColor(), false);
		}

		@Override
		protected void updateWidgetNarration(NarrationElementOutput output) {
			defaultButtonNarrationText(output);
		}
	}
}
