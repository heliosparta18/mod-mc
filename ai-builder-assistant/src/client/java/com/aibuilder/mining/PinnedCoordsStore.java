package com.aibuilder.mining;

import com.aibuilder.config.WorldStorageManager;
import com.aibuilder.ui.AiUiConfig;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.reflect.TypeToken;
import net.minecraft.core.BlockPos;

import java.io.IOException;
import java.lang.reflect.Type;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;

/**
 * Persistent pinned ore coordinates stored at config/ai-builder/pinned_ores.json,
 * scoped by world ID and dimension.
 */
public final class PinnedCoordsStore {
	private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
	private static final Path PATH = AiUiConfig.CONFIG_DIR.resolve("pinned_ores.json");
	private static final Type LIST_TYPE = new TypeToken<List<Pin>>() {}.getType();

	public record Pin(String id, String worldId, String dimension, String oreName,
					  int x, int y, int z, String note) {
		public BlockPos pos() { return new BlockPos(x, y, z); }
	}

	private static List<Pin> pins;

	private PinnedCoordsStore() {}

	private static void ensureLoaded() {
		if (pins != null) return;
		pins = new ArrayList<>();
		try {
			if (Files.isRegularFile(PATH)) {
				List<Pin> loaded = GSON.fromJson(Files.readString(PATH), LIST_TYPE);
				if (loaded != null) {
					for (Pin p : loaded) {
						if (p != null && p.id != null) pins.add(p);
					}
				}
			}
		} catch (Exception ignored) {
			pins = new ArrayList<>();
		}
	}

	public static List<Pin> listForCurrent(String dimension) {
		ensureLoaded();
		String worldId = WorldStorageManager.getCurrentWorldId();
		List<Pin> out = new ArrayList<>();
		for (Pin p : pins) {
			if ((worldId.isEmpty() || p.worldId.equals(worldId))
					&& (dimension == null || dimension.equals(p.dimension))) {
				out.add(p);
			}
		}
		return out;
	}

	public static Pin add(String dimension, String oreName, BlockPos pos, String note) {
		ensureLoaded();
		String worldId = WorldStorageManager.getCurrentWorldId();
		for (Pin p : pins) {
			if (p.worldId.equals(worldId) && p.dimension.equals(dimension)
					&& p.x == pos.getX() && p.y == pos.getY() && p.z == pos.getZ()) {
				return p;
			}
		}
		String id = Long.toHexString(System.nanoTime());
		Pin pin = new Pin(id, worldId, dimension, oreName, pos.getX(), pos.getY(), pos.getZ(), note == null ? "" : note);
		pins.add(0, pin);
		save();
		return pin;
	}

	public static void remove(String id) {
		ensureLoaded();
		if (pins.removeIf(p -> p.id.equals(id))) {
			save();
		}
	}

	private static void save() {
		try {
			Files.createDirectories(PATH.getParent());
			Path tmp = PATH.resolveSibling(PATH.getFileName() + ".tmp");
			Files.writeString(tmp, GSON.toJson(pins));
			try {
				Files.move(tmp, PATH, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
			} catch (IOException ex) {
				Files.move(tmp, PATH, StandardCopyOption.REPLACE_EXISTING);
			}
		} catch (IOException ignored) {
		}
	}
}
