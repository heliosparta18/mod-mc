package com.aibuilder.ai;

import com.aibuilder.config.ModConfig;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.reflect.TypeToken;
import net.fabricmc.loader.api.FabricLoader;

import java.io.IOException;
import java.lang.reflect.Type;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

public final class ChatMemory {
	private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
	private static final Path HISTORY_PATH = FabricLoader.getInstance().getConfigDir()
			.resolve("ai-builder").resolve("history.json");
	private static final Type LIST_TYPE = new TypeToken<List<Message>>() {
	}.getType();
	private static ChatMemory instance;

	private final List<Message> messages = new ArrayList<>();

	public record Message(String role, String text) {
	}

	private ChatMemory() {
	}

	public static ChatMemory get() {
		if (instance == null) {
			instance = new ChatMemory();
		}
		return instance;
	}

	public synchronized void load() {
		messages.clear();
		if (!ModConfig.get().persistHistory || !Files.exists(HISTORY_PATH)) {
			return;
		}
		try {
			List<Message> loaded = GSON.fromJson(Files.readString(HISTORY_PATH), LIST_TYPE);
			if (loaded != null) {
				messages.addAll(loaded);
				trim();
			}
		} catch (Exception ignored) {
		}
	}

	public synchronized void add(String role, String text) {
		if (text == null || text.isBlank()) {
			return;
		}
		messages.add(new Message(role, text));
		trim();
		save();
	}

	public synchronized List<Message> snapshot() {
		return Collections.unmodifiableList(new ArrayList<>(messages));
	}

	public synchronized void clear() {
		messages.clear();
		save();
	}

	private void trim() {
		int max = ModConfig.get().maxHistoryMessages;
		while (messages.size() > max) {
			messages.remove(0);
		}
	}

	private void save() {
		if (!ModConfig.get().persistHistory) {
			return;
		}
		try {
			Files.createDirectories(HISTORY_PATH.getParent());
			Files.writeString(HISTORY_PATH, GSON.toJson(messages));
		} catch (IOException ignored) {
		}
	}
}
