package com.aibuilder.blueprint;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.world.level.block.state.BlockState;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

public final class BlueprintLoader {
	private static final Logger LOGGER = LoggerFactory.getLogger("ai-builder-assistant");

	public record LoadedBlueprint(
			String id,
			String name,
			String category,
			List<String> tags,
			Blueprint blueprint
	) {
	}

	private BlueprintLoader() {
	}

	public static LoadedBlueprint loadFromResource(String id) {
		String path = "/assets/ai-builder-assistant/blueprints/" + id + ".json";
		try (InputStream is = BlueprintLoader.class.getResourceAsStream(path)) {
			if (is == null) {
				LOGGER.warn("[AI Builder] Blueprint resource tidak ditemukan: {}", path);
				return null;
			}
			JsonObject obj = JsonParser.parseReader(new InputStreamReader(is, StandardCharsets.UTF_8)).getAsJsonObject();
			String name = obj.has("name") ? obj.get("name").getAsString() : id;
			String category = obj.has("category") ? obj.get("category").getAsString() : "STARTER";

			List<String> tags = new ArrayList<>();
			if (obj.has("tags") && obj.get("tags").isJsonArray()) {
				for (JsonElement t : obj.getAsJsonArray("tags")) {
					tags.add(t.getAsString().toLowerCase());
				}
			}

			Map<Character, String> paletteIds = new HashMap<>();
			Map<Character, BlockState> paletteStates = new HashMap<>();
			if (obj.has("palette") && obj.get("palette").isJsonObject()) {
				for (Map.Entry<String, JsonElement> e : obj.getAsJsonObject("palette").entrySet()) {
					if (e.getKey().isEmpty()) continue;
					char sym = e.getKey().charAt(0);
					String blockId = e.getValue().getAsString();
					String cleanId = blockId.contains("[") ? blockId.substring(0, blockId.indexOf('[')) : blockId;
					Optional<BlockState> state = Blueprint.tryResolveState(cleanId);
					if (state.isPresent()) {
						paletteIds.put(sym, cleanId);
						paletteStates.put(sym, state.get());
					} else {
						LOGGER.warn("[AI Builder] Palette blockId tidak valid di {}: {}", id, blockId);
					}
				}
			}

			List<Blueprint.BlockEntry> entries = new ArrayList<>();
			int maxX = 1, maxY = 1, maxZ = 1;
			if (obj.has("layers") && obj.get("layers").isJsonArray()) {
				JsonArray layers = obj.getAsJsonArray("layers");
				maxY = Math.max(1, layers.size());
				for (int y = 0; y < layers.size(); y++) {
					JsonArray rows = layers.get(y).getAsJsonArray();
					maxZ = Math.max(maxZ, rows.size());
					for (int z = 0; z < rows.size(); z++) {
						String row = rows.get(z).getAsString();
						maxX = Math.max(maxX, row.length());
						for (int x = 0; x < row.length(); x++) {
							char ch = row.charAt(x);
							if (ch == '.' || ch == ' ') continue;
							BlockState st = paletteStates.get(ch);
							if (st != null) {
								entries.add(new Blueprint.BlockEntry(x, y, z, paletteIds.get(ch), st));
							}
						}
					}
				}
			}

			if (entries.isEmpty()) {
				return null;
			}
			Blueprint bp = new Blueprint(id, new int[]{maxX, maxY, maxZ}, entries);
			return new LoadedBlueprint(id, name, category, List.copyOf(tags), bp);
		} catch (Exception e) {
			LOGGER.warn("[AI Builder] Gagal memuat blueprint {}: {}", id, e.getMessage());
			return null;
		}
	}
}
