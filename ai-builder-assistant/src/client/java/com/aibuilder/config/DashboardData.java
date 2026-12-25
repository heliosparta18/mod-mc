package com.aibuilder.config;

import com.aibuilder.hud.MiningHudOverlay;
import com.aibuilder.hud.UiSounds;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.reflect.TypeToken;

import java.lang.reflect.Type;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.UUID;

public final class DashboardData {
	private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
	private static final Type NOTES_TYPE = new TypeToken<List<NoteEntry>>() {}.getType();

	public record NoteEntry(String id, String text, long createdMs) {}
	public record TimerEntry(String id, String label, long endMs) {}

	private static final List<NoteEntry> NOTES = new ArrayList<>();
	private static final List<TimerEntry> TIMERS = new ArrayList<>();
	private static final List<String> PROACTIVE_LOG = new ArrayList<>();

	private DashboardData() {}

	public static synchronized void loadNotes() {
		NOTES.clear();
		Path p = WorldStorageManager.getWorldDir().resolve("notes.json");
		if (!Files.exists(p)) return;
		try {
			List<NoteEntry> loaded = GSON.fromJson(Files.readString(p), NOTES_TYPE);
			if (loaded != null) NOTES.addAll(loaded);
		} catch (Exception e) {
			WorldStorageManager.backupCorrupt(p);
		}
	}

	public static synchronized List<NoteEntry> getNotes() {
		return List.copyOf(NOTES);
	}

	public static synchronized void addNote(String text) {
		if (text == null || text.isBlank()) return;
		NOTES.add(0, new NoteEntry(UUID.randomUUID().toString(), text.trim(), System.currentTimeMillis()));
		if (NOTES.size() > 50) NOTES.remove(NOTES.size() - 1);
		WorldStorageManager.atomicWrite(WorldStorageManager.getWorldDir().resolve("notes.json"), GSON.toJson(NOTES));
	}

	public static synchronized void removeNote(String id) {
		if (NOTES.removeIf(n -> n.id().equals(id))) {
			WorldStorageManager.atomicWrite(WorldStorageManager.getWorldDir().resolve("notes.json"), GSON.toJson(NOTES));
		}
	}

	public static synchronized List<TimerEntry> getTimers() {
		return List.copyOf(TIMERS);
	}

	public static synchronized void addTimer(String label, int seconds) {
		TIMERS.add(new TimerEntry(UUID.randomUUID().toString(), label, System.currentTimeMillis() + seconds * 1000L));
	}

	public static synchronized void removeTimer(String id) {
		TIMERS.removeIf(t -> t.id().equals(id));
	}

	public static synchronized void tickTimers() {
		long now = System.currentTimeMillis();
		Iterator<TimerEntry> it = TIMERS.iterator();
		while (it.hasNext()) {
			TimerEntry t = it.next();
			if (now >= t.endMs()) {
				it.remove();
				MiningHudOverlay.showToast("Timer selesai: " + t.label());
				UiSounds.playReceive();
			}
		}
	}

	public static synchronized void logProactive(String msg) {
		if (msg == null || msg.isBlank()) return;
		PROACTIVE_LOG.add(0, msg);
		if (PROACTIVE_LOG.size() > 20) PROACTIVE_LOG.remove(PROACTIVE_LOG.size() - 1);
	}

	public static synchronized List<String> getProactiveLog() {
		return List.copyOf(PROACTIVE_LOG);
	}
}
