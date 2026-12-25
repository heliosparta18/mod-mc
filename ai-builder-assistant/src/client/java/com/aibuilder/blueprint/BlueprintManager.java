package com.aibuilder.blueprint;

import com.aibuilder.config.ModConfig;
import com.aibuilder.config.WorldStorageManager;
import com.aibuilder.hud.UiSounds;
import com.aibuilder.render.HologramRenderer;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Stream;

public final class BlueprintManager {
	private static final Logger LOGGER = LoggerFactory.getLogger("ai-builder-assistant");
	private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
	private static final Path BLUEPRINT_DIR = FabricLoader.getInstance().getConfigDir()
			.resolve("ai-builder").resolve("blueprints");

	private static final int MAX_PINNED = 5;

	public static final class PinnedBlueprint {
		public Blueprint blueprint;
		public BlockPos anchor;
		public int rotation;
		public boolean mirrored;
		public boolean visible = true;
		public boolean locked;
		public boolean layerOnly;
		public int currentLayer;
		public String palette = "default";

		public PinnedBlueprint(Blueprint blueprint, BlockPos anchor) {
			this.blueprint = blueprint;
			this.anchor = anchor;
		}
	}

	private record SavedPin(String name, int x, int y, int z, int rotation, boolean mirrored,
							boolean visible, boolean locked, boolean layerOnly, int currentLayer, String palette) {
	}

	private static final List<PinnedBlueprint> PINNED = new ArrayList<>();
	private static int activeIndex = -1;
	private static Blueprint activeBlueprint;
	private static BlockPos anchorPos = BlockPos.ZERO;
	private static int rotation = 0;
	private static boolean mirrored = false;
	private static boolean visible = true;
	private static boolean locked = false;
	private static boolean layerOnly = false;
	private static int currentLayer = 0;
	private static int placedCount = 0;
	private static int totalCount = 0;

	public record MaterialLine(String blockId, String displayName, int required, int owned, int missing) {
	}

	private BlueprintManager() {
	}

	public static void ensurePresets() {
		try {
			Files.createDirectories(BLUEPRINT_DIR);
			try (Stream<Path> s = Files.list(BLUEPRINT_DIR)) {
				if (s.anyMatch(p -> p.toString().endsWith(".json"))) {
					return;
				}
			}
			save(createStarterHouse());
			save(createWatchtower());
		} catch (IOException ignored) {
		}
	}

	public static List<String> listNames() {
		ensurePresets();
		List<String> names = new ArrayList<>();
		try (Stream<Path> s = Files.list(BLUEPRINT_DIR)) {
			s.filter(p -> p.toString().endsWith(".json"))
					.sorted()
					.forEach(p -> {
						String file = p.getFileName().toString();
						names.add(file.substring(0, file.length() - 5));
					});
		} catch (IOException ignored) {
		}
		return names;
	}

	private static Path resolveSafe(String name) {
		if (name == null || name.isBlank()) return null;
		Path p = BLUEPRINT_DIR.resolve(name.trim() + ".json").normalize();
		return p.startsWith(BLUEPRINT_DIR.normalize()) ? p : null;
	}

	public static Blueprint load(String name) {
		ensurePresets();
		Path file = resolveSafe(name);
		if (file == null || !Files.exists(file)) {
			var reg = BlueprintRegistry.get(name);
			return reg != null ? reg.blueprint() : null;
		}
		try {
			JsonObject obj = JsonParser.parseString(Files.readString(file)).getAsJsonObject();
			String bpName = obj.has("name") ? obj.get("name").getAsString() : name;
			int[] size = new int[]{1, 1, 1};
			if (obj.has("size") && obj.get("size").isJsonArray()) {
				JsonArray sa = obj.getAsJsonArray("size");
				if (sa.size() >= 3) {
					size = new int[]{sa.get(0).getAsInt(), sa.get(1).getAsInt(), sa.get(2).getAsInt()};
				}
			}
			List<Blueprint.BlockEntry> entries = new ArrayList<>();
			if (obj.has("blocks") && obj.get("blocks").isJsonArray()) {
				for (JsonElement el : obj.getAsJsonArray("blocks")) {
					JsonArray arr = el.getAsJsonArray();
					if (arr.size() >= 4) {
						int dx = arr.get(0).getAsInt();
						int dy = arr.get(1).getAsInt();
						int dz = arr.get(2).getAsInt();
						String id = arr.get(3).getAsString();
						Optional<BlockState> st = Blueprint.tryResolveState(id);
						if (st.isPresent()) {
							entries.add(new Blueprint.BlockEntry(dx, dy, dz, id, st.get()));
						} else {
							LOGGER.warn("[AI Builder] Melewati blockId tidak valid pada blueprint {}: {}", name, id);
						}
					}
				}
			}
			return new Blueprint(bpName, size, entries);
		} catch (Exception e) {
			return null;
		}
	}

	public static void save(Blueprint bp) {
		try {
			Files.createDirectories(BLUEPRINT_DIR);
			JsonObject obj = new JsonObject();
			obj.addProperty("name", bp.name);
			JsonArray sizeArr = new JsonArray();
			sizeArr.add(bp.size[0]);
			sizeArr.add(bp.size[1]);
			sizeArr.add(bp.size[2]);
			obj.add("size", sizeArr);

			JsonArray blocksArr = new JsonArray();
			for (Blueprint.BlockEntry entry : bp.blocks) {
				JsonArray item = new JsonArray();
				item.add(entry.dx());
				item.add(entry.dy());
				item.add(entry.dz());
				item.add(entry.blockId());
				blocksArr.add(item);
			}
			obj.add("blocks", blocksArr);
			Files.writeString(BLUEPRINT_DIR.resolve(bp.name + ".json"), GSON.toJson(obj));
		} catch (IOException ignored) {
		}
	}

	public static boolean delete(String name) {
		try {
			Path file = resolveSafe(name);
			if (file != null && Files.exists(file)) {
				Files.delete(file);
				if (activeBlueprint != null && activeBlueprint.name.equals(name)) {
					clear();
				}
				return true;
			}
		} catch (IOException ignored) {
		}
		return false;
	}

	public static void setActive(Blueprint bp, BlockPos anchor) {
		HologramRenderer.resetCircuitBreaker();
		activeBlueprint = bp;
		anchorPos = anchor;
		rotation = 0;
		mirrored = false;
		visible = true;
		locked = false;
		layerOnly = ModConfig.get().defaultLayerByLayer;
		currentLayer = 0;
		syncPinFromActive(true);
		updateProgress();
		savePinnedToWorld();
	}

	public static void pin(Blueprint bp, BlockPos anchor) {
		if (bp == null) return;
		HologramRenderer.resetCircuitBreaker();
		int maxPins = ModConfig.get().maxPinnedBlueprints;
		while (PINNED.size() >= maxPins && !PINNED.isEmpty()) {
			PINNED.remove(0);
		}
		PinnedBlueprint p = new PinnedBlueprint(bp, anchor);
		p.layerOnly = ModConfig.get().defaultLayerByLayer;
		PINNED.add(p);
		activeIndex = PINNED.size() - 1;
		loadActiveFromPin(p);
		updateProgress();
		savePinnedToWorld();
	}

	public static List<PinnedBlueprint> getPinned() {
		return java.util.Collections.unmodifiableList(PINNED);
	}

	private static void syncPinFromActive(boolean replaceIfPresent) {
		if (activeBlueprint == null) return;
		if (activeIndex >= 0 && activeIndex < PINNED.size() && replaceIfPresent) {
			PinnedBlueprint p = PINNED.get(activeIndex);
			p.blueprint = activeBlueprint;
			p.anchor = anchorPos;
			p.rotation = rotation;
			p.mirrored = mirrored;
			p.visible = visible;
			p.locked = locked;
			p.layerOnly = layerOnly;
			p.currentLayer = currentLayer;
		} else if (activeIndex < 0 || activeIndex >= PINNED.size()) {
			if (PINNED.size() >= MAX_PINNED) PINNED.remove(0);
			PinnedBlueprint p = new PinnedBlueprint(activeBlueprint, anchorPos);
			PINNED.add(p);
			activeIndex = PINNED.size() - 1;
		}
	}

	private static void loadActiveFromPin(PinnedBlueprint p) {
		activeBlueprint = p.blueprint;
		anchorPos = p.anchor;
		rotation = p.rotation;
		mirrored = p.mirrored;
		visible = p.visible;
		locked = p.locked;
		layerOnly = p.layerOnly;
		currentLayer = p.currentLayer;
	}

	public static Blueprint getActive() {
		return activeBlueprint;
	}

	public static BlockPos getAnchor() {
		return anchorPos;
	}

	public static void setAnchor(BlockPos anchor) {
		if (locked || anchor == null) return;
		BlockPos prev = anchorPos;
		UndoManager.push("Geser Hologram", () -> {
			anchorPos = prev;
			syncPinFromActive(true);
			updateProgress();
			savePinnedToWorld();
		});
		anchorPos = anchor;
		syncPinFromActive(true);
		updateProgress();
		savePinnedToWorld();
	}

	public static void nudge(int dx, int dy, int dz) {
		if (locked) return;
		BlockPos prev = anchorPos;
		UndoManager.push("Nudge Hologram", () -> {
			anchorPos = prev;
			syncPinFromActive(true);
			updateProgress();
			savePinnedToWorld();
		});
		anchorPos = anchorPos.offset(dx, dy, dz);
		syncPinFromActive(true);
		updateProgress();
		savePinnedToWorld();
	}

	public static boolean isLocked() {
		return locked;
	}

	public static boolean toggleLocked() {
		locked = !locked;
		syncPinFromActive(true);
		savePinnedToWorld();
		return locked;
	}

	public static boolean isLayerOnly() {
		return layerOnly;
	}

	public static boolean toggleLayerMode() {
		layerOnly = !layerOnly;
		syncPinFromActive(true);
		savePinnedToWorld();
		return layerOnly;
	}

	public static int getCurrentLayer() {
		return currentLayer;
	}

	public static int nextLayer() {
		if (activeBlueprint != null && currentLayer < activeBlueprint.size[1] - 1) {
			currentLayer++;
			syncPinFromActive(true);
			savePinnedToWorld();
		}
		return currentLayer;
	}

	public static int prevLayer() {
		if (currentLayer > 0) {
			currentLayer--;
			syncPinFromActive(true);
			savePinnedToWorld();
		}
		return currentLayer;
	}

	public static int getRotation() {
		return rotation;
	}

	public static void setRotation(int rot) {
		int prev = rotation;
		UndoManager.push("Putar Hologram", () -> {
			rotation = prev;
			syncPinFromActive(true);
			updateProgress();
			savePinnedToWorld();
		});
		rotation = ((rot % 360) + 360) % 360;
		syncPinFromActive(true);
		updateProgress();
		savePinnedToWorld();
	}

	public static int rotate90() {
		setRotation(rotation + 90);
		return rotation;
	}

	public static boolean isMirrored() {
		return mirrored;
	}

	public static boolean toggleMirror() {
		mirrored = !mirrored;
		syncPinFromActive(true);
		updateProgress();
		savePinnedToWorld();
		return mirrored;
	}

	public static boolean isVisible() {
		return visible;
	}

	public static boolean toggleVisible() {
		visible = !visible;
		syncPinFromActive(true);
		savePinnedToWorld();
		return visible;
	}

	public static void swapPalette(String preset) {
		if (activeBlueprint == null) return;
		Blueprint prev = activeBlueprint;
		UndoManager.push("Palette Swap", () -> {
			activeBlueprint = prev;
			syncPinFromActive(true);
			updateProgress();
			savePinnedToWorld();
		});
		activeBlueprint = "cycle".equals(preset)
				? PaletteSwapper.cycleNext(activeBlueprint)
				: PaletteSwapper.swapPreset(activeBlueprint, preset);
		syncPinFromActive(true);
		updateProgress();
		savePinnedToWorld();
	}

	public static void unloadInMemory() {
		HologramRenderer.resetCircuitBreaker();
		PINNED.clear();
		activeIndex = -1;
		activeBlueprint = null;
		placedCount = 0;
		totalCount = 0;
	}

	public static void clear() {
		HologramRenderer.resetCircuitBreaker();
		if (activeBlueprint != null) {
			Blueprint prevBp = activeBlueprint;
			BlockPos prevAnchor = anchorPos;
			int prevRot = rotation;
			UndoManager.push("Hapus Hologram", () -> {
				activeBlueprint = prevBp;
				anchorPos = prevAnchor;
				rotation = prevRot;
				syncPinFromActive(true);
				updateProgress();
				savePinnedToWorld();
			});
		}
		PINNED.clear();
		activeIndex = -1;
		activeBlueprint = null;
		placedCount = 0;
		totalCount = 0;
		savePinnedToWorld();
	}

	public static void savePinnedToWorld() {
		List<SavedPin> out = new ArrayList<>();
		for (PinnedBlueprint p : PINNED) {
			if (p.blueprint == null) continue;
			out.add(new SavedPin(p.blueprint.name, p.anchor.getX(), p.anchor.getY(), p.anchor.getZ(),
					p.rotation, p.mirrored, p.visible, p.locked, p.layerOnly, p.currentLayer, p.palette));
		}
		WorldStorageManager.atomicWrite(
				WorldStorageManager.getWorldDir().resolve("pinned-blueprints.json"),
				GSON.toJson(out));
	}

	public static void loadPinnedFromWorld() {
		PINNED.clear();
		activeIndex = -1;
		activeBlueprint = null;
		Path file = WorldStorageManager.getWorldDir().resolve("pinned-blueprints.json");
		if (!Files.exists(file)) return;
		try {
			SavedPin[] arr = GSON.fromJson(Files.readString(file), SavedPin[].class);
			if (arr == null) return;
			for (SavedPin sp : arr) {
				if (PINNED.size() >= MAX_PINNED) break;
				Blueprint bp = load(sp.name());
				if (bp == null) continue;
				PinnedBlueprint p = new PinnedBlueprint(bp, new BlockPos(sp.x(), sp.y(), sp.z()));
				p.rotation = sp.rotation();
				p.mirrored = sp.mirrored();
				p.visible = sp.visible();
				p.locked = sp.locked();
				p.layerOnly = sp.layerOnly();
				p.currentLayer = sp.currentLayer();
				p.palette = sp.palette() != null ? sp.palette() : "default";
				PINNED.add(p);
			}
			if (!PINNED.isEmpty()) {
				activeIndex = 0;
				loadActiveFromPin(PINNED.get(0));
				updateProgress();
			}
		} catch (Exception e) {
			WorldStorageManager.backupCorrupt(file);
		}
	}

	public static void updateProgress() {
		Blueprint bp = activeBlueprint;
		Minecraft mc = Minecraft.getInstance();
		if (bp == null || mc.level == null) {
			placedCount = 0;
			totalCount = 0;
			return;
		}
		int placed = 0;
		int total = bp.blocks.size();
		int layerPlaced = 0;
		int layerTotal = 0;
		for (Blueprint.BlockEntry entry : bp.blocks) {
			BlockPos pos = anchorPos.offset(entry.transformedOffset(rotation, mirrored, bp.size));
			boolean match = mc.level.getBlockState(pos).getBlock() == entry.state().getBlock();
			if (match) placed++;
			if (entry.dy() == currentLayer) {
				layerTotal++;
				if (match) layerPlaced++;
			}
		}
		placedCount = placed;
		totalCount = total;

		if (ModConfig.get().autoAdvanceLayer && layerOnly && layerTotal > 0 && layerPlaced == layerTotal && currentLayer < bp.size[1] - 1) {
			currentLayer++;
			UiSounds.playLayerComplete();
		}
	}

	public static boolean isCurrentLayerMissingMaterials() {
		Minecraft mc = Minecraft.getInstance();
		if (activeBlueprint == null || mc.player == null || mc.level == null) return false;
		Map<String, Integer> needed = new LinkedHashMap<>();
		for (Blueprint.BlockEntry entry : activeBlueprint.blocks) {
			if (layerOnly && entry.dy() != currentLayer) continue;
			BlockPos pos = anchorPos.offset(entry.transformedOffset(rotation, mirrored, activeBlueprint.size));
			if (mc.level.getBlockState(pos).getBlock() != entry.state().getBlock()) {
				needed.merge(entry.blockId(), 1, Integer::sum);
			}
		}
		if (needed.isEmpty()) return false;
		Inventory inv = mc.player.getInventory();
		Map<String, Integer> owned = new LinkedHashMap<>();
		for (int i = 0; i < inv.getContainerSize(); i++) {
			ItemStack st = inv.getItem(i);
			if (st.isEmpty()) continue;
			String id = BuiltInRegistries.BLOCK.getKey(Block.byItem(st.getItem())).toString();
			owned.merge(id, st.getCount(), Integer::sum);
		}
		for (var e : needed.entrySet()) {
			if (owned.getOrDefault(e.getKey(), 0) < e.getValue()) return true;
		}
		return false;
	}

	public static int getPlacedCount() {
		return placedCount;
	}

	public static int getTotalCount() {
		return totalCount;
	}

	public static int getProgressPercent() {
		return totalCount <= 0 ? 0 : Math.round((placedCount * 100.0f) / totalCount);
	}

	public static List<MaterialLine> calculateMaterials() {
		List<MaterialLine> result = new ArrayList<>();
		Minecraft mc = Minecraft.getInstance();
		if (activeBlueprint == null || mc.player == null) {
			return result;
		}
		Map<String, Integer> needed = new LinkedHashMap<>();
		Map<String, String> names = new LinkedHashMap<>();
		for (Blueprint.BlockEntry entry : activeBlueprint.blocks) {
			needed.merge(entry.blockId(), 1, Integer::sum);
			names.putIfAbsent(entry.blockId(), entry.state().getBlock().getName().getString());
		}
		Map<String, Integer> owned = new LinkedHashMap<>();
		Inventory inv = mc.player.getInventory();
		for (int i = 0; i < inv.getContainerSize(); i++) {
			ItemStack stack = inv.getItem(i);
			if (stack.isEmpty()) continue;
			Block b = Block.byItem(stack.getItem());
			String id = BuiltInRegistries.BLOCK.getKey(b).toString();
			owned.merge(id, stack.getCount(), Integer::sum);
		}
		for (Map.Entry<String, Integer> e : needed.entrySet()) {
			String id = e.getKey();
			int req = e.getValue();
			int have = owned.getOrDefault(id, 0);
			result.add(new MaterialLine(id, names.getOrDefault(id, id), req, have, Math.max(0, req - have)));
		}
		return result;
	}

	private static Blueprint createStarterHouse() {
		List<Blueprint.BlockEntry> list = new ArrayList<>();
		int w = 5, h = 4, d = 5;
		for (int x = 0; x < w; x++) {
			for (int z = 0; z < d; z++) {
				add(list, x, 0, z, "minecraft:cobblestone");
			}
		}
		for (int y = 1; y <= 3; y++) {
			for (int x = 0; x < w; x++) {
				for (int z = 0; z < d; z++) {
					boolean edge = x == 0 || x == w - 1 || z == 0 || z == d - 1;
					if (!edge) continue;
					if (x == 2 && z == 0 && y <= 2) continue;
					boolean corner = (x == 0 || x == w - 1) && (z == 0 || z == d - 1);
					if (corner) add(list, x, y, z, "minecraft:oak_log");
					else if (y == 2 && (x == 2 || z == 2)) add(list, x, y, z, "minecraft:glass_pane");
					else add(list, x, y, z, "minecraft:oak_planks");
				}
			}
		}
		for (int x = 0; x < w; x++) {
			for (int z = 0; z < d; z++) {
				add(list, x, h, z, "minecraft:oak_slab");
			}
		}
		return new Blueprint("starter_house", new int[]{w, h + 1, d}, list);
	}

	private static Blueprint createWatchtower() {
		List<Blueprint.BlockEntry> list = new ArrayList<>();
		int w = 5, h = 9, d = 5;
		for (int y = 0; y < h; y++) {
			for (int x = 0; x < w; x++) {
				for (int z = 0; z < d; z++) {
					boolean edge = x == 0 || x == w - 1 || z == 0 || z == d - 1;
					if (y == 0 || y == 7) add(list, x, y, z, "minecraft:stone_bricks");
					else if (y == 8) {
						if (edge && (x + z) % 2 == 0) add(list, x, y, z, "minecraft:stone_bricks");
					} else if (edge) {
						if (y <= 2 && x == 2 && z == 0) continue;
						if (y == 4 && (x == 2 || z == 2)) add(list, x, y, z, "minecraft:glass_pane");
						else add(list, x, y, z, (x == 0 || x == w - 1) && (z == 0 || z == d - 1)
								? "minecraft:cobblestone" : "minecraft:stone_bricks");
					}
				}
			}
		}
		return new Blueprint("watchtower", new int[]{w, h, d}, list);
	}

	private static void add(List<Blueprint.BlockEntry> list, int dx, int dy, int dz, String id) {
		Blueprint.tryResolveState(id).ifPresent(st -> list.add(new Blueprint.BlockEntry(dx, dy, dz, id, st)));
	}
}
