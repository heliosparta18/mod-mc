package com.aibuilder.ai;

import com.aibuilder.config.ModConfig;
import com.aibuilder.config.WorldStorageManager;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.reflect.TypeToken;
import org.jetbrains.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.lang.reflect.Type;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class ChatMemory {
	private static final Logger LOGGER = LoggerFactory.getLogger("ai-builder-assistant");
	private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
	private static final Type LIST_TYPE = new TypeToken<List<Message>>() {
	}.getType();
	private static final int MAX_MESSAGES = 100;
	private static final ExecutorService IO_POOL = Executors.newSingleThreadExecutor(r -> {
		Thread t = new Thread(r, "aibuilder-history-io");
		t.setDaemon(true);
		return t;
	});
	private static ChatMemory instance;

	private final List<Message> messages = new ArrayList<>();

	public record Message(
			String id,
			String role,
			String content,
			String source_tag,
			long timestamp_epoch_ms,
			@Nullable String blueprint_id
	) {
		public boolean isUser() {
			return "USER".equals(role);
		}

		public boolean isLocalZeroQuota() {
			return "LOCAL_BUILD".equals(source_tag) || "LOCAL_FINDER".equals(source_tag) || "LOCAL_CHAT".equals(source_tag);
		}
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
		Path path = WorldStorageManager.getWorldDir().resolve("chat-history.json");
		if (!Files.exists(path)) {
			return;
		}
		try {
			List<Message> loaded = GSON.fromJson(Files.readString(path), LIST_TYPE);
			if (loaded != null) {
				for (Message m : loaded) {
					if (m != null && m.content != null && !m.content.isBlank()) {
						messages.add(m);
					}
				}
				trim();
			}
		} catch (Exception e) {
			LOGGER.warn("[AI Builder] chat-history.json rusak, backup ke .bak", e);
			WorldStorageManager.backupCorrupt(path);
			messages.clear();
		}
	}

	public synchronized Message add(String role, String content, String sourceTag, @Nullable String blueprintId) {
		Message msg = new Message(
				UUID.randomUUID().toString(),
				role,
				content == null ? "" : content,
				sourceTag,
				System.currentTimeMillis(),
				blueprintId
		);
		messages.add(msg);
		trim();
		saveAsync();
		return msg;
	}

	public synchronized List<Message> snapshot() {
		return Collections.unmodifiableList(new ArrayList<>(messages));
	}

	public synchronized void clear() {
		messages.clear();
		saveAsync();
	}

	private void trim() {
		int max = ModConfig.get().maxStoredChatMessages;
		while (messages.size() > max) {
			messages.remove(0);
		}
	}

	private void saveAsync() {
		String json = GSON.toJson(new ArrayList<>(messages));
		Path path = WorldStorageManager.getWorldDir().resolve("chat-history.json");
		IO_POOL.submit(() -> WorldStorageManager.atomicWrite(path, json));
	}

	public static void shutdown() {
		IO_POOL.shutdownNow();
	}
}
