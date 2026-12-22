package com.aibuilder.ai;

import com.aibuilder.blueprint.Blueprint;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.world.level.block.state.BlockState;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class ResponseParser {
	private static final Pattern BLUEPRINT_BLOCK = Pattern.compile("```blueprint\\s*([\\s\\S]*?)```", Pattern.CASE_INSENSITIVE);
	private static final int MAX_DIM = 32;
	private static final int MAX_BLOCKS = 2000;

	public record ParsedResult(String chatText, Blueprint blueprint, int skippedBlocks, boolean blueprintFailed) {
	}

	private ResponseParser() {
	}

	public static ParsedResult parse(String rawResponse) {
		if (rawResponse == null || rawResponse.isBlank()) {
			return new ParsedResult("AI tidak memberikan balasan.", null, 0, false);
		}
		Matcher m = BLUEPRINT_BLOCK.matcher(rawResponse);
		if (!m.find()) {
			return new ParsedResult(rawResponse.trim(), null, 0, false);
		}

		String chatOnly = (rawResponse.substring(0, m.start()) + rawResponse.substring(m.end())).trim();
		String jsonStr = m.group(1).trim();

		try {
			JsonObject obj = JsonParser.parseString(jsonStr).getAsJsonObject();
			String name = obj.has("name") ? sanitizeName(obj.get("name").getAsString()) : "ai_build";

			int[] size = new int[]{1, 1, 1};
			if (obj.has("size") && obj.get("size").isJsonArray()) {
				JsonArray sa = obj.getAsJsonArray("size");
				if (sa.size() >= 3) {
					size[0] = clamp(sa.get(0).getAsInt(), 1, MAX_DIM);
					size[1] = clamp(sa.get(1).getAsInt(), 1, MAX_DIM);
					size[2] = clamp(sa.get(2).getAsInt(), 1, MAX_DIM);
				}
			}

			if (!obj.has("blocks") || !obj.get("blocks").isJsonArray()) {
				return new ParsedResult(chatOnly, null, 0, true);
			}

			List<Blueprint.BlockEntry> entries = new ArrayList<>();
			int skipped = 0;
			int maxX = 1, maxY = 1, maxZ = 1;

			for (JsonElement el : obj.getAsJsonArray("blocks")) {
				if (entries.size() >= MAX_BLOCKS) {
					skipped++;
					continue;
				}
				if (!el.isJsonArray()) {
					skipped++;
					continue;
				}
				JsonArray arr = el.getAsJsonArray();
				if (arr.size() < 4) {
					skipped++;
					continue;
				}
				int dx = arr.get(0).getAsInt();
				int dy = arr.get(1).getAsInt();
				int dz = arr.get(2).getAsInt();
				String blockId = arr.get(3).getAsString();
				if (dx < 0 || dy < 0 || dz < 0 || dx >= MAX_DIM || dy >= MAX_DIM || dz >= MAX_DIM) {
					skipped++;
					continue;
				}
				Optional<BlockState> resolved = Blueprint.tryResolveState(blockId);
				if (resolved.isEmpty() || resolved.get().isAir()) {
					skipped++;
					continue;
				}
				entries.add(new Blueprint.BlockEntry(dx, dy, dz, blockId, resolved.get()));
				maxX = Math.max(maxX, dx + 1);
				maxY = Math.max(maxY, dy + 1);
				maxZ = Math.max(maxZ, dz + 1);
			}

			if (entries.isEmpty()) {
				return new ParsedResult(chatOnly, null, skipped, true);
			}
			size[0] = Math.max(size[0], maxX);
			size[1] = Math.max(size[1], maxY);
			size[2] = Math.max(size[2], maxZ);
			return new ParsedResult(chatOnly, new Blueprint(name, size, entries), skipped, false);
		} catch (Exception e) {
			return new ParsedResult(chatOnly, null, 0, true);
		}
	}

	private static String sanitizeName(String raw) {
		String s = raw.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9_]+", "_").replaceAll("^_+|_+$", "");
		return s.isEmpty() ? "ai_build" : s;
	}

	private static int clamp(int v, int min, int max) {
		return Math.max(min, Math.min(max, v));
	}
}
