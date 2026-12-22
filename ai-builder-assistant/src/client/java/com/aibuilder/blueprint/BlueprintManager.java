package com.aibuilder.blueprint;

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
	private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
	private static final Path BLUEPRINT_DIR = FabricLoader.getInstance().getConfigDir()
			.resolve("ai-builder").resolve("blueprints");

	private static Blueprint activeBlueprint;
	private static BlockPos anchorPos = BlockPos.ZERO;
	private static int rotation = 0;
	private static boolean visible = true;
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

	public static Blueprint load(String name) {
		ensurePresets();
		Path file = BLUEPRINT_DIR.resolve(name + ".json");
		if (!Files.exists(file)) {
			return null;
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
						st.ifPresent(state -> entries.add(new Blueprint.BlockEntry(dx, dy, dz, id, state)));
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
			Path file = BLUEPRINT_DIR.resolve(name + ".json");
			if (Files.exists(file)) {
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
		activeBlueprint = bp;
		anchorPos = anchor;
		rotation = 0;
		visible = true;
		updateProgress();
	}

	public static Blueprint getActive() {
		return activeBlueprint;
	}

	public static BlockPos getAnchor() {
		return anchorPos;
	}

	public static void setAnchor(BlockPos anchor) {
		anchorPos = anchor;
		updateProgress();
	}

	public static int getRotation() {
		return rotation;
	}

	public static void setRotation(int rot) {
		rotation = ((rot % 360) + 360) % 360;
		updateProgress();
	}

	public static boolean isVisible() {
		return visible;
	}

	public static boolean toggleVisible() {
		visible = !visible;
		return visible;
	}

	public static void clear() {
		activeBlueprint = null;
		placedCount = 0;
		totalCount = 0;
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
		for (Blueprint.BlockEntry entry : bp.blocks) {
			BlockPos pos = anchorPos.offset(entry.rotatedOffset(rotation, bp.size));
			if (mc.level.getBlockState(pos).getBlock() == entry.state().getBlock()) {
				placed++;
			}
		}
		placedCount = placed;
		totalCount = total;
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
