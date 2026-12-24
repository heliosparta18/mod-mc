package com.daffacandi.musicsociabuzz.client.music.audio;

import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.Map;

/**
 * Contract for an online music source provider (YouTube, JioSaavn, SoundCloud, Audius, Bilibili).
 */
public interface MusicSourceProvider {
	String id();

	String badgeCode();

	int badgeColor();

	List<TrackCandidate> search(String query, int limit) throws Exception;

	ResolvedStream resolvePlayableStream(TrackCandidate track) throws Exception;

	record TrackCandidate(
			String id,
			String providerId,
			String badgeCode,
			int badgeColor,
			String title,
			String artist,
			String pageOrStreamUrl,
			@Nullable String artworkUrl,
			long durationMs
	) {
	}

	record ResolvedStream(
			String url,
			Map<String, String> httpHeaders,
			boolean needsReconnect
	) {
	}

	enum ProviderStatus {
		IDLE, LOADING, OK, ERROR
	}
}
