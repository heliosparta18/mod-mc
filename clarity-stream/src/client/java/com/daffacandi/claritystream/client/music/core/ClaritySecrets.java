package com.daffacandi.claritystream.client.music.core;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import net.fabricmc.loader.api.FabricLoader;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

/**
 * Stores private API keys separately from clarity-music.json so users can safely share configs.
 */
public final class ClaritySecrets {
	private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
	private static final Path PATH = FabricLoader.getInstance().getConfigDir().resolve("clarity-secrets.json");
	private static ClaritySecrets instance;

	public String scClientId = "";
	public String jamendoClientId = "";
	public String spotifyClientId = "";
	public String spotifyClientSecret = "";
	public String resolverApiKey = "";

	public static ClaritySecrets get() {
		if (instance == null) {
			instance = load();
		}
		return instance;
	}

	private static ClaritySecrets load() {
		ClaritySecrets s = null;
		try {
			if (Files.isRegularFile(PATH)) {
				s = GSON.fromJson(Files.readString(PATH), ClaritySecrets.class);
			}
		} catch (Exception ignored) {
		}
		if (s == null) {
			s = new ClaritySecrets();
			// One-time migration from legacy clarity-music.json fields
			MusicConfig mc = MusicConfig.get();
			boolean migrated = false;
			if (!isBlank(mc.scClientId)) { s.scClientId = mc.scClientId; migrated = true; }
			if (!isBlank(mc.jamendoClientId)) { s.jamendoClientId = mc.jamendoClientId; migrated = true; }
			if (!isBlank(mc.spotifyClientId)) { s.spotifyClientId = mc.spotifyClientId; migrated = true; }
			if (!isBlank(mc.spotifyClientSecret)) { s.spotifyClientSecret = mc.spotifyClientSecret; migrated = true; }
			if (!isBlank(mc.resolverApiKey)) { s.resolverApiKey = mc.resolverApiKey; migrated = true; }
			if (migrated) {
				s.save();
			}
		}
		s.sanitize();
		return s;
	}

	private void sanitize() {
		if (scClientId == null) scClientId = "";
		if (jamendoClientId == null) jamendoClientId = "";
		if (spotifyClientId == null) spotifyClientId = "";
		if (spotifyClientSecret == null) spotifyClientSecret = "";
		if (resolverApiKey == null) resolverApiKey = "";
	}

	public void save() {
		sanitize();
		try {
			Files.createDirectories(PATH.getParent());
			Path tmp = PATH.resolveSibling(PATH.getFileName() + ".tmp");
			Files.writeString(tmp, GSON.toJson(this));
			try {
				Files.move(tmp, PATH, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
			} catch (IOException atomicEx) {
				Files.move(tmp, PATH, StandardCopyOption.REPLACE_EXISTING);
			}
		} catch (IOException ignored) {
		}
	}

	private static boolean isBlank(String v) {
		return v == null || v.isBlank();
	}
}
