package com.aibuilder.config;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.reflect.TypeToken;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;

import java.lang.reflect.Type;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;

public final class WorldStorageManager {
	private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
	private static final Path WORLDS_ROOT = FabricLoader.getInstance().getConfigDir()
			.resolve("ai-builder").resolve("worlds");
	private static final Type WP_LIST_TYPE = new TypeToken<List<ModConfig.Waypoint>>() {
	}.getType();

	private static String currentWorldId = "default";

	private record WaypointStore(String activeWaypoint, List<ModConfig.Waypoint> waypoints) {
	}

	private WorldStorageManager() {
	}

	public static String resolveWorldId() {
		Minecraft mc = Minecraft.getInstance();
		String raw = "default";
		if (mc.getSingleplayerServer() != null) {
			raw = mc.getSingleplayerServer().getWorldData().getLevelName();
		} else if (mc.getCurrentServer() != null) {
			raw = mc.getCurrentServer().ip;
		}
		String clean = raw == null ? "default" : raw.replaceAll("[^a-zA-Z0-9._-]", "_");
		return clean.isBlank() ? "default" : clean;
	}

	public static Path getWorldDir() {
		if (!ModConfig.get().isolateStoragePerWorld) {
			return WORLDS_ROOT.resolve("global");
		}
		return WORLDS_ROOT.resolve(currentWorldId);
	}

	public static boolean syncWorldIfChanged() {
		String next = resolveWorldId();
		if (next.equals(currentWorldId)) {
			return false;
		}
		currentWorldId = next;
		loadWaypoints();
		return true;
	}

	public static void resetWorldId() {
		currentWorldId = "";
	}

	public static String getCurrentWorldId() {
		return currentWorldId;
	}

	public static void atomicWrite(Path path, String content) {
		try {
			Files.createDirectories(path.getParent());
			Path tmp = path.resolveSibling(path.getFileName() + ".tmp");
			Files.writeString(tmp, content);
			try {
				Files.move(tmp, path, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
			} catch (Exception ignored) {
				Files.move(tmp, path, StandardCopyOption.REPLACE_EXISTING);
			}
		} catch (Exception e) {
			ModConfig.lastError = "Write error (" + path.getFileName() + "): " + e.getMessage();
		}
	}

	public static void loadWaypoints() {
		Path file = getWorldDir().resolve("waypoints.json");
		ModConfig cfg = ModConfig.get();
		if (!Files.exists(file)) {
			return;
		}
		try {
			WaypointStore store = GSON.fromJson(Files.readString(file), WaypointStore.class);
			if (store != null) {
				cfg.waypoints = store.waypoints != null ? new ArrayList<>(store.waypoints) : new ArrayList<>();
				cfg.activeWaypoint = store.activeWaypoint != null ? store.activeWaypoint : "";
			}
		} catch (Exception e) {
			backupCorrupt(file);
		}
	}

	public static void saveWaypoints() {
		ModConfig cfg = ModConfig.get();
		Path file = getWorldDir().resolve("waypoints.json");
		atomicWrite(file, GSON.toJson(new WaypointStore(cfg.activeWaypoint, cfg.waypoints)));
	}

	public static void backupCorrupt(Path file) {
		try {
			Path bak = file.resolveSibling(file.getFileName() + ".bak");
			Files.move(file, bak, StandardCopyOption.REPLACE_EXISTING);
		} catch (Exception ignored) {
		}
	}
}
