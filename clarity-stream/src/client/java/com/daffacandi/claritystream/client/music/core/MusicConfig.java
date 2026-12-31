package com.daffacandi.claritystream.client.music.core;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import net.fabricmc.loader.api.FabricLoader;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

public final class MusicConfig {
	private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
	private static final Path CONFIG_PATH = FabricLoader.getInstance().getConfigDir().resolve("clarity-music.json");
	private static MusicConfig instance;

	public boolean enabled = true;
	public float volume = 0.75f;
	public String musicFolder = "clarity-music";
	public HudCorner corner = HudCorner.BOTTOM_RIGHT;
	public SourceMode sourceMode = SourceMode.HYBRID;
	public HudStyle hudStyle = HudStyle.VINYL_WAVE;
	public boolean showNowPlayingHud = true;
	public float hudScale = 1.0f;
	public boolean showLyrics = true;
	public boolean showLyricsInIsland = false;
	public int offsetX = 12;
	public int offsetY = 12;
	public boolean hideInF3 = true;
	public boolean dimInMenus = true;
	public boolean performanceMode = false;

	// Streamer Live Chat Panel (independent per platform)
	public boolean chatEnabled = false;
	public ChatPlatform chatPlatform = ChatPlatform.TWITCH;
	public String chatTarget = "";
	public String twitchChannel = "";
	public String youtubeTarget = "";
	public String tiktokTarget = "ws://localhost:21213/";

	public enum ChatPlatform {
		TWITCH, YOUTUBE, TIKTOK
	}

	// SoundCloud client_id cache
	public String scClientId = "";
	// Optional API keys for Jamendo (copyright-free audio) & Spotify Web API (metadata)
	public String jamendoClientId = "";
	public String spotifyClientId = "";
	public String spotifyClientSecret = "";
	// Optional self-hosted Clarity Resolver API (Option 3) — leave blank for local mode
	public String resolverApiUrl = "";
	public String resolverApiKey = "";

	// UI Bubble SFX & Streamer HUD QoL
	public boolean uiBubbleSfx = true;
	public boolean uiHoverSfx = false;
	public float uiSfxVolume = 0.65f;
	public float bubbleSpeed = 1.35f;
	public int bubblePitchShift = 0;
	public String gradientPreset = "Obsidian Glass";
	public float gradientSpeed = 1.0f;
	public boolean gradientTextEnabled = true;
	public boolean useCustomGradient = false;
	public int colorWheelTarget = 0; // 0=Card, 1=Border, 2=Judul, 3=Lirik, 4=Window, 5=Aksen
	public int customGradMode = 1; // 0=Solid, 1=2-Stop, 2=3-Stop, 3=Animated Flow
	public int customColorA = 0xFF38BDF8;
	public int customColorB = 0xFFE879F9;
	public int customColorC = 0xFF6366F1;
	public float customOpacity = 0.85f;
	public java.util.List<TargetGrad> colorTargets = new java.util.ArrayList<>();

	public static final String[] COLOR_TARGET_NAMES = {
			"Card Surface", "Card Border", "Teks Judul", "Teks Lirik", "Window Glass", "Aksen & Tombol"
	};

	public static class TargetGrad {
		public int colorA = 0xFF38BDF8;
		public int colorB = 0xFF6366F1;
		public int colorC = 0xFFE879F9;
		public int mode = 1; // 0=Solid, 1=2-Stop, 2=3-Stop, 3=Animated Flow
		public float opacity = 0.85f;
		public boolean enabled = false;

		public TargetGrad() {}

		public TargetGrad(int a, int b, int c, int mode, float opacity, boolean enabled) {
			this.colorA = a;
			this.colorB = b;
			this.colorC = c;
			this.mode = mode;
			this.opacity = opacity;
			this.enabled = enabled;
		}
	}

	public TargetGrad targetGrad(int idx) {
		ensureColorTargets();
		int i = Math.max(0, Math.min(COLOR_TARGET_NAMES.length - 1, idx));
		return colorTargets.get(i);
	}

	private void ensureColorTargets() {
		if (colorTargets == null) colorTargets = new java.util.ArrayList<>();
		if (colorTargets.size() < COLOR_TARGET_NAMES.length) {
			int[][] defs = {
					{ 0xFF1E293B, 0xFF0F172A, 0xFF334155 }, // Card Surface
					{ 0xFF38BDF8, 0xFF818CF8, 0xFFE879F9 }, // Card Border
					{ 0xFFF8FAFC, 0xFF38BDF8, 0xFFE879F9 }, // Teks Judul
					{ 0xFF38BDF8, 0xFFA855F7, 0xFF22D3EE }, // Teks Lirik
					{ 0xFF0D1017, 0xFF111827, 0xFF0F172A }, // Window Glass
					{ 0xFF38BDF8, 0xFF0EA5E9, 0xFF6366F1 }  // Aksen & Tombol
			};
			while (colorTargets.size() < COLOR_TARGET_NAMES.length) {
				int k = colorTargets.size();
				colorTargets.add(new TargetGrad(defs[k][0], defs[k][1], defs[k][2], 1, k == 0 ? 0.45f : 0.90f, false));
			}
		}
	}
	public boolean autoHideDisconnectedChat = true;
	public boolean autoDucking = true;
	public boolean chatSongRequestEnabled = false;
	public boolean shuffleEnabled = true;
	public java.util.List<String> blockedTrackIds = new java.util.ArrayList<>();
	public RepeatMode repeatMode = RepeatMode.OFF;
	public String eqPreset = "Flat";
	public java.util.List<String> searchHistory = new java.util.ArrayList<>();
	public java.util.List<SavedTrack> playHistory = new java.util.ArrayList<>();

	public enum RepeatMode {
		OFF, ALL, ONE
	}

	public void addSearchHistory(String query) {
		if (query == null) return;
		String clean = query.trim();
		if (clean.isEmpty()) return;
		if (searchHistory == null) searchHistory = new java.util.ArrayList<>();
		searchHistory.removeIf(s -> s != null && s.equalsIgnoreCase(clean));
		searchHistory.add(0, clean);
		while (searchHistory.size() > 10) searchHistory.remove(searchHistory.size() - 1);
		save();
	}

	public void addPlayHistory(SavedTrack track) {
		if (track == null || track.id == null || track.id.isBlank()) return;
		if (playHistory == null) playHistory = new java.util.ArrayList<>();
		long now = System.currentTimeMillis();
		SavedTrack existing = null;
		for (int i = 0; i < playHistory.size(); i++) {
			SavedTrack t = playHistory.get(i);
			if (t != null && track.id.equals(t.id)) {
				existing = playHistory.remove(i);
				break;
			}
		}
		if (existing != null) {
			track.playCount = existing.playCount + 1;
			track.skipCount = existing.skipCount;
		} else {
			track.playCount = Math.max(1, track.playCount + 1);
		}
		track.lastPlayedAt = now;
		playHistory.add(0, track);
		while (playHistory.size() > 50) playHistory.remove(playHistory.size() - 1);
		save();
	}

	public void recordTrackSkip(String trackId) {
		if (trackId == null || trackId.isBlank() || playHistory == null) return;
		for (SavedTrack t : playHistory) {
			if (t != null && trackId.equals(t.id)) {
				t.skipCount++;
				save();
				return;
			}
		}
	}

	public java.util.List<SavedTrack> getRecommendedTracks(int limit) {
		if (playHistory == null || playHistory.isEmpty()) return java.util.List.of();
		long now = System.currentTimeMillis();
		java.util.List<SavedTrack> sorted = new java.util.ArrayList<>(playHistory);
		sorted.sort((a, b) -> Double.compare(scoreTrack(b, now), scoreTrack(a, now)));
		return sorted.size() > limit ? new java.util.ArrayList<>(sorted.subList(0, limit)) : sorted;
	}

	private static double scoreTrack(SavedTrack t, long now) {
		if (t == null) return -999.0;
		double hoursAgo = Math.max(0.0, (now - t.lastPlayedAt) / 3_600_000.0);
		double recencyBoost = hoursAgo < 24.0 ? (3.0 - (hoursAgo / 8.0)) : (hoursAgo > 168.0 ? 1.2 : 0.4);
		return (t.playCount * 2.0) + recencyBoost - (t.skipCount * 1.5);
	}

	// Saved favorite tracks (persistent across sessions)
	public java.util.List<SavedTrack> favorites = new java.util.ArrayList<>();

	public static class SavedTrack {
		public String id = "";
		public String providerId = "yt";
		public String badgeCode = "YT";
		public int badgeColor = 0xFFFF4D4D;
		public String title = "";
		public String artist = "";
		public String url = "";
		public long durationMs = 0L;
		public int playCount = 0;
		public long lastPlayedAt = 0L;
		public int skipCount = 0;

		public SavedTrack() {}

		public SavedTrack(String id, String providerId, String badgeCode, int badgeColor,
						  String title, String artist, String url, long durationMs) {
			this.id = id == null ? "" : id;
			this.providerId = providerId == null ? "yt" : providerId;
			this.badgeCode = badgeCode == null ? "YT" : badgeCode;
			this.badgeColor = badgeColor;
			this.title = title == null ? "" : title;
			this.artist = artist == null ? "" : artist;
			this.url = url == null ? "" : url;
			this.durationMs = Math.max(0L, durationMs);
		}
	}

	public boolean isFavorite(String id) {
		if (id == null || id.isBlank() || favorites == null) return false;
		for (SavedTrack t : favorites) {
			if (t != null && id.equals(t.id)) return true;
		}
		return false;
	}

	public boolean toggleFavorite(SavedTrack track) {
		if (track == null || track.id == null || track.id.isBlank()) return false;
		if (favorites == null) favorites = new java.util.ArrayList<>();
		for (int i = 0; i < favorites.size(); i++) {
			SavedTrack t = favorites.get(i);
			if (t != null && track.id.equals(t.id)) {
				favorites.remove(i);
				save();
				return false;
			}
		}
		favorites.add(0, track);
		save();
		return true;
	}

	// SociaBuzz Alert, MediaShare, Indonesian TTS & Donation Goal Bar
	public MediaPosition mediaPosition = MediaPosition.TOP_CENTER;
	public float mediaScale = 1.0f;
	public boolean mediaBadgeEnabled = true;
	public BadgeStyle mediaBadgeStyle = BadgeStyle.CLEAN_TEXT;
	public BadgePosition mediaBadgePosition = BadgePosition.TOP_RIGHT;
	public AlertPosition alertPosition = AlertPosition.RIGHT;
	public String alertBannerText = "NEW DONATION!";
	public boolean ttsEnabled = true;
	public float ttsVolume = 0.85f;
	public String ttsTemplate = "SociaBuzz, {amount} dari {name}. Pesan: {message}.";
	public boolean goalEnabled = true;
	public boolean goalBoxBg = false;
	public GoalPosition goalPosition = GoalPosition.BOTTOM_LEFT;
	public String goalTitle = "Upgrade Device";
	public long goalCurrent = 0L;
	public long goalTarget = 500000L;

	public enum BadgeStyle {
		CLEAN_TEXT, GLASS_PILL
	}

	public enum BadgePosition {
		TOP_RIGHT, TOP_LEFT, BOTTOM_RIGHT
	}

	public enum GoalPosition {
		BOTTOM_LEFT, RIGHT_HOTBAR, TOP_RIGHT, BOTTOM_RIGHT
	}

	public enum MediaPosition {
		TOP_CENTER, TOP_LEFT, TOP_RIGHT
	}

	public enum AlertPosition {
		RIGHT, LEFT, CENTER
	}

	public String currentChatTarget() {
		return switch (chatPlatform) {
			case TWITCH -> twitchChannel;
			case YOUTUBE -> youtubeTarget;
			case TIKTOK -> tiktokTarget;
		};
	}

	public void setCurrentChatTarget(String val) {
		String clean = val == null ? "" : val.trim();
		switch (chatPlatform) {
			case TWITCH -> twitchChannel = clean;
			case YOUTUBE -> youtubeTarget = clean;
			case TIKTOK -> tiktokTarget = clean.isEmpty() ? "ws://localhost:21213/" : clean;
		}
		chatTarget = clean;
	}

	// 3-Band EQ (-12 dB .. +12 dB) & Audio Effects
	public float eqBassDb = 0.0f;
	public float eqMidDb = 0.0f;
	public float eqTrebleDb = 0.0f;
	public float preampDb = 0.0f;
	public float balance = 0.0f;       // -1.0 (Left) .. +1.0 (Right)
	public float virtualizer = 0.0f;   // 0.0 .. 1.0
	public float reverb = 0.0f;        // 0.0 .. 1.0
	public boolean vocalBoost = false;

	// Karaoke Lyrics Style & Sync
	public static final java.util.List<String> LYRIC_FONTS = java.util.List.of(
			"Default", "Bold", "Italic", "Bold Italic", "Uniform",
			"Illager", "Modern Sans", "Monospace", "Pixel Retro", "Rounded"
	);

	public ShadowMode lyricShadow = ShadowMode.SOFT;
	public boolean lyricAllCaps = true;
	public int lyricColor = 0xFFFFFFFF;
	public boolean lyricGlowBeat = true;
	public String lyricFont = "Default";
	public long lyricOffsetMs = 0L;
	public float lyricBgOpacity = 0.90f;
	public LyricAnchor lyricAnchor = LyricAnchor.TOP_CENTER;
	public int lyricOffsetY = 8;

	public enum LyricAnchor {
		TOP_CENTER, TOP_LEFT, TOP_RIGHT
	}

	public enum ShadowMode {
		OFF, SOFT, STRONG, OUTLINE, NEON
	}

	public enum HudCorner {
		TOP_LEFT,
		TOP_RIGHT,
		BOTTOM_LEFT,
		BOTTOM_RIGHT
	}

	public enum SourceMode {
		HYBRID,
		LOCAL,
		WINDOWS_MEDIA
	}

	public enum HudStyle {
		VINYL_WAVE,
		MINIMAL_CARD
	}

	public static MusicConfig get() {
		if (instance == null) {
			instance = load();
		}
		return instance;
	}

	public static MusicConfig load() {
		if (!Files.exists(CONFIG_PATH)) {
			MusicConfig cfg = new MusicConfig();
			cfg.ensureMusicDir();
			cfg.save();
			return cfg;
		}
		try {
			MusicConfig loaded = GSON.fromJson(Files.readString(CONFIG_PATH), MusicConfig.class);
			if (loaded == null) {
				loaded = new MusicConfig();
			}
			loaded.clamp();
			loaded.ensureMusicDir();
			return loaded;
		} catch (Exception e) {
			org.slf4j.LoggerFactory.getLogger("ClarityMusic").warn("[ClarityMusic] Gagal membaca clarity-music.json ({}), fallback ke default", e.getMessage());
			MusicConfig fallback = new MusicConfig();
			fallback.ensureMusicDir();
			return fallback;
		}
	}

	public void save() {
		clamp();
		try {
			Files.createDirectories(CONFIG_PATH.getParent());
			Path tmp = CONFIG_PATH.resolveSibling(CONFIG_PATH.getFileName() + ".tmp");
			Files.writeString(tmp, GSON.toJson(this));
			try {
				Files.move(tmp, CONFIG_PATH, java.nio.file.StandardCopyOption.REPLACE_EXISTING, java.nio.file.StandardCopyOption.ATOMIC_MOVE);
			} catch (IOException atomicEx) {
				Files.move(tmp, CONFIG_PATH, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
			}
		} catch (IOException ignored) {
		}
	}

	public Path resolveMusicDirectory() {
		Path path = Path.of(musicFolder);
		if (path.isAbsolute()) {
			return path;
		}
		return FabricLoader.getInstance().getConfigDir().resolve(musicFolder);
	}

	private void ensureMusicDir() {
		try {
			Files.createDirectories(resolveMusicDirectory());
		} catch (IOException ignored) {
		}
	}

	private void clamp() {
		volume = Math.max(0.0f, Math.min(1.0f, volume));
		offsetX = Math.max(0, Math.min(200, offsetX));
		offsetY = Math.max(0, Math.min(200, offsetY));
		eqBassDb = Math.max(-12.0f, Math.min(12.0f, eqBassDb));
		eqMidDb = Math.max(-12.0f, Math.min(12.0f, eqMidDb));
		eqTrebleDb = Math.max(-12.0f, Math.min(12.0f, eqTrebleDb));
		preampDb = Math.max(-12.0f, Math.min(12.0f, preampDb));
		balance = Math.max(-1.0f, Math.min(1.0f, balance));
		virtualizer = Math.max(0.0f, Math.min(1.0f, virtualizer));
		reverb = Math.max(0.0f, Math.min(1.0f, reverb));
		if (corner == null) {
			corner = HudCorner.BOTTOM_RIGHT;
		}
		if (sourceMode == null) {
			sourceMode = SourceMode.HYBRID;
		}
		if (hudStyle == null) {
			hudStyle = HudStyle.VINYL_WAVE;
		}
		if (lyricShadow == null) {
			lyricShadow = ShadowMode.SOFT;
		}
		if (lyricFont == null || lyricFont.isBlank()) {
			lyricFont = "Default";
		}
		lyricOffsetMs = Math.max(-2000L, Math.min(2000L, lyricOffsetMs));
		lyricBgOpacity = Math.max(0.15f, Math.min(1.0f, lyricBgOpacity));
		if (lyricAnchor == null) {
			lyricAnchor = LyricAnchor.TOP_CENTER;
		}
		lyricOffsetY = Math.max(4, Math.min(160, lyricOffsetY));
		if (chatPlatform == null) {
			chatPlatform = ChatPlatform.TWITCH;
		}
		if (chatTarget == null) {
			chatTarget = "";
		}
		if (twitchChannel == null) {
			twitchChannel = "";
		}
		if (youtubeTarget == null) {
			youtubeTarget = "";
		}
		if (tiktokTarget == null || tiktokTarget.isBlank()) {
			tiktokTarget = "ws://localhost:21213/";
		}
		if (scClientId == null) {
			scClientId = "";
		}
		if (mediaPosition == null) {
			mediaPosition = MediaPosition.TOP_CENTER;
		}
		mediaScale = Math.max(0.6f, Math.min(1.6f, mediaScale));
		if (mediaBadgeStyle == null) {
			mediaBadgeStyle = BadgeStyle.CLEAN_TEXT;
		}
		if (mediaBadgePosition == null) {
			mediaBadgePosition = BadgePosition.TOP_RIGHT;
		}
		if (goalPosition == null) {
			goalPosition = GoalPosition.BOTTOM_LEFT;
		}
		if (alertPosition == null) {
			alertPosition = AlertPosition.RIGHT;
		}
		if (alertBannerText == null || alertBannerText.isBlank()) {
			alertBannerText = "NEW DONATION!";
		}
		ttsVolume = Math.max(0.0f, Math.min(1.0f, ttsVolume));
		if (ttsTemplate == null || ttsTemplate.isBlank()) {
			ttsTemplate = "SociaBuzz, {amount} dari {name}. Pesan: {message}.";
		}
		if (goalTitle == null || goalTitle.isBlank()) {
			goalTitle = "Upgrade Device";
		}
		goalCurrent = Math.max(0L, goalCurrent);
		goalTarget = Math.max(1000L, goalTarget);
		if (musicFolder == null || musicFolder.isBlank()) {
			musicFolder = "clarity-music";
		}
		if (favorites == null) {
			favorites = new java.util.ArrayList<>();
		}
		if (resolverApiUrl == null) {
			resolverApiUrl = "";
		}
		if (resolverApiKey == null) {
			resolverApiKey = "";
		}
		uiSfxVolume = Math.max(0.0f, Math.min(1.0f, uiSfxVolume));
		bubbleSpeed = Math.max(0.75f, Math.min(2.0f, bubbleSpeed));
		bubblePitchShift = Math.max(-6, Math.min(6, bubblePitchShift));
		gradientSpeed = Math.max(0.1f, Math.min(3.0f, gradientSpeed));
		if (gradientPreset == null || gradientPreset.isBlank()) gradientPreset = "Obsidian Glass";
		customGradMode = Math.max(0, Math.min(2, customGradMode));
		colorWheelTarget = Math.max(0, Math.min(COLOR_TARGET_NAMES.length - 1, colorWheelTarget));
		customOpacity = Math.max(0.05f, Math.min(1.0f, customOpacity));
		ensureColorTargets();
		customColorA = 0xFF000000 | (customColorA & 0x00FFFFFF);
		customColorB = 0xFF000000 | (customColorB & 0x00FFFFFF);
		customColorC = 0xFF000000 | (customColorC & 0x00FFFFFF);
		if (repeatMode == null) repeatMode = RepeatMode.OFF;
		if (eqPreset == null || eqPreset.isBlank()) eqPreset = "Flat";
		if (searchHistory == null) searchHistory = new java.util.ArrayList<>();
		if (playHistory == null) playHistory = new java.util.ArrayList<>();
		if (blockedTrackIds == null) blockedTrackIds = new java.util.ArrayList<>();
	}
}
