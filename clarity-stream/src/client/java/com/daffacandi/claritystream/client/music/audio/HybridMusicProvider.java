package com.daffacandi.claritystream.client.music.audio;

import com.daffacandi.claritystream.client.music.core.MusicConfig;
import com.daffacandi.claritystream.client.music.core.TrackState;

import java.util.List;
import java.util.function.Consumer;

/**
 * Hybrid MusicProvider combining LocalMusicProvider (.ogg/.wav),
 * OnlineMusicProvider (YouTube search & streaming via yt-dlp),
 * and WindowsMediaProvider (SMTC).
 */
public final class HybridMusicProvider implements MusicProvider {
	private final LocalMusicProvider local = new LocalMusicProvider();
	private final OnlineMusicProvider online = new OnlineMusicProvider();
	private final WindowsMediaProvider smtc = new WindowsMediaProvider();

	private volatile TrackState localState = TrackState.EMPTY;
	private volatile TrackState onlineState = TrackState.EMPTY;
	private volatile TrackState smtcState = TrackState.EMPTY;
	private volatile boolean onlineActive = false;
	private volatile Consumer<TrackState> listener = state -> {};

	@Override
	public void start(Consumer<TrackState> stateListener) {
		this.listener = stateListener;
		local.start(s -> {
			this.localState = s;
			if (!onlineActive) {
				publishActive();
			}
		});
		online.start(s -> {
			this.onlineState = s;
			if (onlineActive) {
				publishActive();
			}
		});
		smtc.start(s -> {
			this.smtcState = s;
			if (!onlineActive) {
				publishActive();
			}
		});
	}

	public void searchOnline(String query, Consumer<List<OnlineMusicProvider.SearchResult>> onPartialResults, Runnable onAllDone) {
		online.search(query, onPartialResults, onAllDone);
	}

	public MusicSourceProvider.ProviderStatus onlineProviderStatus(String id) {
		return online.providerStatus(id);
	}

	public OnlineSourceFetcher.ProviderInfo onlineProviderInfo(String id) {
		return online.providerInfo(id);
	}

	public List<OnlineMusicProvider.SearchResult> onlineResults() {
		return online.currentResults();
	}

	public List<TrackState.TrackSummary> localPlaylist() {
		return localState.playlist();
	}

	public int localTrackIndex() {
		return localState.trackIndex();
	}

	@org.jetbrains.annotations.Nullable
	public net.minecraft.resources.Identifier onlineThumbnail(String videoId) {
		return online.thumbnailFor(videoId);
	}

	@org.jetbrains.annotations.Nullable
	public net.minecraft.resources.Identifier localThumbnail(String trackId) {
		return local.thumbnailFor(trackId);
	}

	public void playOnlineResult(int index) {
		// Pause local if it was playing so audio streams never overlap
		if (localState.playing()) {
			local.togglePlayPause();
		}
		onlineActive = true;
		online.playIndex(index);
	}

	public void switchToLocalTrack(int index) {
		if (onlineActive) {
			online.stopPlayback();
			onlineActive = false;
		}
		local.selectTrack(index);
	}

	public boolean isOnlineActive() {
		return onlineActive;
	}

	public boolean isBuffering() {
		return onlineActive && online.isBuffering();
	}

	public List<OnlineMusicProvider.SearchResult> onlineQueue() {
		return online.queueItems();
	}

	public void addOnlineToQueue(OnlineMusicProvider.SearchResult item) {
		online.addToQueue(item);
	}

	public void removeFromQueue(int index) {
		online.removeFromQueue(index);
	}

	public void moveQueueItem(int index, int delta) {
		online.moveQueueItem(index, delta);
	}

	public boolean isOnlineCached(String id) {
		return online.isCached(id);
	}

	public void playUrlDirect(String url) {
		onlineActive = true;
		local.pausePlayback();
		online.playUrlDirect(url);
	}

	public void clearQueue() {
		online.clearQueue();
	}

	public void playQueueIndex(int index) {
		onlineActive = true;
		local.pausePlayback();
		online.playQueueIndex(index);
	}

	public void playFavorite(MusicConfig.SavedTrack fav) {
		onlineActive = true;
		local.pausePlayback();
		online.playFavorite(fav);
	}

	private void publishActive() {
		if (onlineActive) {
			listener.accept(onlineState);
			return;
		}
		listener.accept(useSmtc() ? smtcState : localState);
	}

	private boolean useSmtc() {
		MusicConfig.SourceMode mode = MusicConfig.get().sourceMode;
		if (mode == MusicConfig.SourceMode.WINDOWS_MEDIA) {
			return true;
		}
		if (mode == MusicConfig.SourceMode.LOCAL) {
			return false;
		}
		return !localState.playing() && smtc.isSessionActive() && (smtc.isSessionPlaying() || !localState.hasTrack());
	}

	private MusicProvider activeBackend() {
		if (onlineActive) {
			return online;
		}
		return useSmtc() ? smtc : local;
	}

	@Override
	public void togglePlayPause() {
		activeBackend().togglePlayPause();
	}

	@Override
	public void next() {
		activeBackend().next();
	}

	@Override
	public void previous() {
		activeBackend().previous();
	}

	@Override
	public void seekTo(long positionMs) {
		activeBackend().seekTo(positionMs);
	}

	@Override
	public void selectTrack(int index) {
		if (onlineActive) {
			online.selectTrack(index);
		} else {
			switchToLocalTrack(index);
		}
	}

	@Override
	public void setVolume(float volume) {
		local.setVolume(volume);
		online.setVolume(volume);
	}

	@Override
	public void reloadLibrary() {
		local.reloadLibrary();
	}

	@Override
	public void close() {
		local.close();
		online.close();
		smtc.close();
	}
}
