package com.aibuilder.blueprint;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Stream;

public final class BlueprintRegistry {
	private static final Logger LOGGER = LoggerFactory.getLogger("ai-builder-assistant");
	private static final String[] BUILTIN_IDS = {
			"rumah_minimalis_modern_5x5",
			"starter_oak_cottage_7x7",
			"spruce_cabin_taiga_9x7",
			"birch_cozy_house_8x8",
			"desert_sandstone_house_9x7",
			"underground_bunker_base_11x9",
			"modern_glass_villa_13x11",
			"minimalist_two_story_12x10",
			"coastal_beach_house_10x9",
			"cliffside_terrace_house_11x9",
			"nordic_a_frame_cabin_9x13",
			"japanese_pagoda_house_11x11",
			"japanese_tea_house_9x9",
			"medieval_blacksmith_9x11",
			"watchtower_stone_7x7",
			"storage_barn_warehouse_13x9",
			"windmill_farmhouse_9x9",
			"greenhouse_glass_dome_9x9",
			"arched_wooden_bridge_15x5"
	};

	private static final Map<String, BlueprintLoader.LoadedBlueprint> REGISTRY = new LinkedHashMap<>();
	private static boolean initialized = false;

	private BlueprintRegistry() {
	}

	public static void init() {
		if (initialized) return;
		reload();
	}

	public static void reload() {
		initialized = true;
		REGISTRY.clear();
		for (String id : BUILTIN_IDS) {
			BlueprintLoader.LoadedBlueprint loaded = BlueprintLoader.loadFromResource(id);
			if (loaded != null) {
				REGISTRY.put(id, loaded);
			}
		}
		loadCustomBlueprints();
		LOGGER.info("[AI Builder] BlueprintRegistry siap: {} blueprint lolos validasi.", REGISTRY.size());
	}

	private static void loadCustomBlueprints() {
		Path dir = net.fabricmc.loader.api.FabricLoader.getInstance().getConfigDir()
				.resolve("ai-builder").resolve("blueprints");
		if (!Files.isDirectory(dir)) return;
		try (Stream<Path> s = Files.list(dir)) {
			s.filter(p -> p.toString().endsWith(".json")).sorted().forEach(p -> {
				String fn = p.getFileName().toString();
				String id = fn.substring(0, fn.length() - 5);
				if (!REGISTRY.containsKey(id)) {
					Blueprint bp = BlueprintManager.load(id);
					if (bp != null && !bp.blocks.isEmpty()) {
						REGISTRY.put(id, new BlueprintLoader.LoadedBlueprint(
								id, bp.name, "CUSTOM", List.of("custom", id), bp));
					}
				}
			});
		} catch (Exception ignored) {
		}
	}

	public static List<BlueprintLoader.LoadedBlueprint> all() {
		init();
		return new ArrayList<>(REGISTRY.values());
	}

	public static BlueprintLoader.LoadedBlueprint get(String id) {
		init();
		return REGISTRY.get(id);
	}

	public static BlueprintLoader.LoadedBlueprint fuzzyMatch(String query) {
		init();
		if (query == null || query.isBlank()) return null;
		String q = query.toLowerCase(Locale.ROOT);

		BlueprintLoader.LoadedBlueprint best = null;
		int bestScore = 0;

		for (BlueprintLoader.LoadedBlueprint entry : REGISTRY.values()) {
			int score = 0;
			if (q.contains(entry.id())) score += 100;
			String nameLow = entry.name().toLowerCase(Locale.ROOT);
			for (String token : nameLow.split("\\s+")) {
				if (token.length() >= 3 && q.contains(token)) score += 12;
			}
			for (String tag : entry.tags()) {
				if (q.contains(tag)) score += 15;
			}
			if (q.contains("jepang") && entry.category().equals("JAPANESE")) score += 20;
			if (q.contains("modern") && entry.category().equals("MODERN")) score += 10;
			if (q.contains("medieval") && entry.category().equals("MEDIEVAL")) score += 15;
			if (q.contains("minimalis") && entry.id().contains("minimalis")) score += 25;

			if (score > bestScore) {
				bestScore = score;
				best = entry;
			}
		}
		return bestScore > 0 ? best : null;
	}
}
