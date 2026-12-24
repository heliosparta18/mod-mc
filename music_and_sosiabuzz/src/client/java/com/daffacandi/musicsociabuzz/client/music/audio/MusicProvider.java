package com.daffacandi.musicsociabuzz.client.music.audio;

import com.daffacandi.musicsociabuzz.client.music.core.TrackState;

import java.util.function.Consumer;

/**
 * Strategy contract for audio backends (e.g., local file streaming, OS media session).
 * All playback and I/O methods must be non-blocking when called from the client/render thread.
 */
public interface MusicProvider extends AutoCloseable {

	void start(Consumer<TrackState> stateListener);

	void togglePlayPause();

	void next();

	void previous();

	void seekTo(long positionMs);

	void selectTrack(int index);

	void setVolume(float volume);

	void reloadLibrary();

	@Override
	void close();
}
