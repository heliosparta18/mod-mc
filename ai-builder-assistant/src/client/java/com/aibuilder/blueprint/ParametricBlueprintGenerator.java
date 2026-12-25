package com.aibuilder.blueprint;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

public final class ParametricBlueprintGenerator {
	private ParametricBlueprintGenerator() {
	}

	public static Blueprint generateFromText(String input) {
		String p = input.toLowerCase(Locale.ROOT);

		String type = "starter_house";
		if (p.contains("tingkat") || p.contains("2 lantai") || p.contains("two_story") || p.contains("two story")) {
			type = "two_story_house";
		} else if (p.contains("gudang") || p.contains("storage") || p.contains("chest")) {
			type = "storage_room";
		} else if (p.contains("menara") || p.contains("tower") || p.contains("watchtower")) {
			type = "watchtower";
		} else if (p.contains("jembatan") || p.contains("bridge")) {
			type = "bridge";
		} else if (p.contains("farm") || p.contains("kebun")) {
			type = "farm";
		}

		String mat = "oak";
		if (p.contains("spruce") || p.contains("cemara")) mat = "spruce";
		else if (p.contains("stone_brick") || p.contains("stone brick") || p.contains("bata batu")) mat = "stone_bricks";
		else if (p.contains("cobble") || p.contains("batu")) mat = "cobblestone";

		int scale = 0; // 0=kecil, 1=sedang, 2=besar
		if (p.contains("besar") || p.contains("large")) scale = 2;
		else if (p.contains("sedang") || p.contains("medium")) scale = 1;

		String wall = switch (mat) {
			case "spruce" -> "minecraft:spruce_planks";
			case "cobblestone" -> "minecraft:cobblestone";
			case "stone_bricks" -> "minecraft:stone_bricks";
			default -> "minecraft:oak_planks";
		};
		String frame = switch (mat) {
			case "spruce" -> "minecraft:spruce_log";
			case "cobblestone" -> "minecraft:cobblestone";
			case "stone_bricks" -> "minecraft:polished_andesite";
			default -> "minecraft:oak_log";
		};
		String roof = switch (mat) {
			case "spruce" -> "minecraft:spruce_slab";
			case "cobblestone" -> "minecraft:cobblestone_slab";
			case "stone_bricks" -> "minecraft:stone_brick_slab";
			default -> "minecraft:oak_slab";
		};

		return switch (type) {
			case "two_story_house" -> buildTwoStory(mat, scale, wall, frame, roof);
			case "storage_room" -> buildStorageRoom(mat, scale, wall, frame, roof);
			case "watchtower" -> buildWatchtower(mat, scale, wall, frame);
			case "bridge" -> buildBridge(mat, scale, wall, roof);
			case "farm" -> buildFarm(mat, scale, frame);
			default -> buildStarterHouse(mat, scale, wall, frame, roof);
		};
	}

	private static Blueprint buildBridge(String mat, int scale, String wall, String slab) {
		int w = 5;
		int d = 9 + scale * 4;
		List<Blueprint.BlockEntry> list = new ArrayList<>();
		for (int z = 0; z < d; z++) {
			for (int x = 1; x < w - 1; x++) add(list, x, 0, z, wall);
			add(list, 0, 1, z, slab);
			add(list, w - 1, 1, z, slab);
		}
		return new Blueprint("bridge_" + mat, new int[]{w, 2, d}, list);
	}

	private static Blueprint buildFarm(String mat, int scale, String frame) {
		int w = 7 + scale * 2;
		int d = 7 + scale * 2;
		List<Blueprint.BlockEntry> list = new ArrayList<>();
		for (int x = 0; x < w; x++) {
			for (int z = 0; z < d; z++) {
				if (x == 0 || x == w - 1 || z == 0 || z == d - 1) {
					add(list, x, 0, z, frame);
					if (!(x == w / 2 && z == 0)) add(list, x, 1, z, "minecraft:oak_fence");
				} else if (x == w / 2 && z == d / 2) {
					add(list, x, 0, z, "minecraft:water");
				} else {
					add(list, x, 0, z, "minecraft:farmland");
				}
			}
		}
		return new Blueprint("farm_" + mat, new int[]{w, 2, d}, list);
	}

	private static Blueprint buildStarterHouse(String mat, int scale, String wall, String frame, String roof) {
		int w = 5 + scale * 2;
		int d = 5 + scale * 2;
		int h = 4;
		List<Blueprint.BlockEntry> list = new ArrayList<>();
		fillFloor(list, w, d, 0, "minecraft:cobblestone");
		fillWalls(list, w, d, 1, h - 1, wall, frame, true);
		fillFloor(list, w, d, h, roof);
		return new Blueprint("starter_house_" + mat, new int[]{w, h + 1, d}, list);
	}

	private static Blueprint buildTwoStory(String mat, int scale, String wall, String frame, String roof) {
		int w = 6 + scale * 2;
		int d = 6 + scale * 2;
		int h = 8;
		List<Blueprint.BlockEntry> list = new ArrayList<>();
		fillFloor(list, w, d, 0, "minecraft:cobblestone");
		fillWalls(list, w, d, 1, 3, wall, frame, true);
		fillFloor(list, w, d, 4, wall);
		fillWalls(list, w, d, 5, 7, wall, frame, false);
		fillFloor(list, w, d, h, roof);
		return new Blueprint("two_story_house_" + mat, new int[]{w, h + 1, d}, list);
	}

	private static Blueprint buildStorageRoom(String mat, int scale, String wall, String frame, String roof) {
		int w = 5 + scale * 2;
		int d = 7 + scale * 2;
		int h = 4;
		List<Blueprint.BlockEntry> list = new ArrayList<>();
		fillFloor(list, w, d, 0, "minecraft:stone_bricks");
		fillWalls(list, w, d, 1, h - 1, wall, frame, true);
		for (int z = 2; z < d - 2; z += 2) {
			add(list, 1, 1, z, "minecraft:chest");
			add(list, w - 2, 1, z, "minecraft:chest");
		}
		fillFloor(list, w, d, h, roof);
		return new Blueprint("storage_room_" + mat, new int[]{w, h + 1, d}, list);
	}

	private static Blueprint buildWatchtower(String mat, int scale, String wall, String frame) {
		int w = 5 + scale;
		int d = 5 + scale;
		int h = 8 + scale * 2;
		List<Blueprint.BlockEntry> list = new ArrayList<>();
		fillFloor(list, w, d, 0, "minecraft:stone_bricks");
		fillWalls(list, w, d, 1, h - 2, wall, frame, true);
		fillFloor(list, w, d, h - 1, "minecraft:stone_bricks");
		for (int x = 0; x < w; x++) {
			for (int z = 0; z < d; z++) {
				if ((x == 0 || x == w - 1 || z == 0 || z == d - 1) && (x + z) % 2 == 0) {
					add(list, x, h, z, frame);
				}
			}
		}
		return new Blueprint("watchtower_" + mat, new int[]{w, h + 1, d}, list);
	}

	private static void fillFloor(List<Blueprint.BlockEntry> list, int w, int d, int y, String id) {
		for (int x = 0; x < w; x++) {
			for (int z = 0; z < d; z++) {
				add(list, x, y, z, id);
			}
		}
	}

	private static void fillWalls(List<Blueprint.BlockEntry> list, int w, int d, int yStart, int yEnd,
								  String wall, String frame, boolean door) {
		for (int y = yStart; y <= yEnd; y++) {
			for (int x = 0; x < w; x++) {
				for (int z = 0; z < d; z++) {
					boolean edge = x == 0 || x == w - 1 || z == 0 || z == d - 1;
					if (!edge) continue;
					if (door && y <= yStart + 1 && x == w / 2 && z == 0) continue;
					boolean corner = (x == 0 || x == w - 1) && (z == 0 || z == d - 1);
					if (corner) add(list, x, y, z, frame);
					else if (y == yStart + 1 && (x == w / 2 || z == d / 2)) add(list, x, y, z, "minecraft:glass_pane");
					else add(list, x, y, z, wall);
				}
			}
		}
	}

	private static void add(List<Blueprint.BlockEntry> list, int dx, int dy, int dz, String id) {
		Blueprint.tryResolveState(id).ifPresent(st -> list.add(new Blueprint.BlockEntry(dx, dy, dz, id, st)));
	}
}
