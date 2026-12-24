package com.daffacandi.musicsociabuzz.client.music.core;

import net.minecraft.resources.Identifier;
import org.jetbrains.annotations.Nullable;

import java.util.List;

/**
 * Immutable snapshot of the current music playback state.
 * Published by the audio thread via AtomicReference and read lock-free on the render thread.
 */
public record TrackState(
		String trackId,
		String title,
		String artist,
		long positionMs,
		long durationMs,
		boolean playing,
		float volume,
		int trackIndex,
		int totalTracks,
		@Nullable Identifier albumArtTexture,
		List<TrackSummary> playlist,
		@Nullable String errorMessage
) {
	public static final TrackState EMPTY = new TrackState(
			"",
			"No Track Playing",
			"Put .ogg or .wav files in config/clarity-music",
			0L,
			0L,
			false,
			0.75f,
			-1,
			0,
			null,
			List.of(),
			null
	);

	public TrackState {
		title = (title == null || title.isBlank()) ? "Unknown Title" : title;
		artist = (artist == null || artist.isBlank()) ? "Unknown Artist" : artist;
		positionMs = Math.max(0L, positionMs);
		durationMs = Math.max(0L, durationMs);
		volume = Math.max(0.0f, Math.min(1.0f, volume));
		playlist = playlist == null ? List.of() : List.copyOf(playlist);
	}

	public float progress() {
		if (durationMs <= 0L) {
			return 0.0f;
		}
		return Math.max(0.0f, Math.min(1.0f, (float) positionMs / (float) durationMs));
	}

	public boolean hasTrack() {
		return trackId != null && !trackId.isEmpty();
	}

	public record TrackSummary(String trackId, String title, String artist, long durationMs) {
	}
}
