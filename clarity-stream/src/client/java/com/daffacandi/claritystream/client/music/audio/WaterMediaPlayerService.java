package com.daffacandi.claritystream.client.music.audio;

import org.jetbrains.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.watermedia.api.player.MRL;
import org.watermedia.api.player.MediaPlayer;
import org.watermedia.api.player.PlayerAPI;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;

/**
 * Responsive non-blocking wrapper around WATERMeDIA 3.0.x (PlayerAPI + MRL + MediaPlayer).
 * Handles async MRL resolution, instant player swapping, and OpenAL audio output.
 */
public final class WaterMediaPlayerService implements AutoCloseable {
	private static final Logger LOGGER = LoggerFactory.getLogger("ClarityWaterMedia");

	private final ExecutorService controlExec = Executors.newSingleThreadExecutor(r -> {
		Thread t = new Thread(r, "Clarity-WM-Control");
		t.setDaemon(true);
		t.setPriority(Thread.MAX_PRIORITY - 1);
		return t;
	});
	private final ExecutorService releaseExec = Executors.newCachedThreadPool(r -> {
		Thread t = new Thread(r, "Clarity-WM-Release");
		t.setDaemon(true);
		return t;
	});

	private final AtomicLong generation = new AtomicLong(0L);
	private volatile @Nullable MediaPlayer activePlayer;
	private volatile float volume = 0.75f;

	public interface Callbacks {
		void onBuffering();
		void onPlaying(long durationMs);
		void onPaused();
		void onEnded();
		void onError(String reason);
	}

	public long playUriAsync(String uriOrPath, Callbacks callbacks) {
		long gen = generation.incrementAndGet();
		callbacks.onBuffering();
		swapOutOldPlayer();

		controlExec.execute(() -> {
			if (gen != generation.get()) return;
			try {
				MRL mrl = PlayerAPI.mrl(uriOrPath);
				mrl.subscribe(resolved -> controlExec.execute(() -> {
					if (gen != generation.get()) return;
					if (resolved.status() != MRL.Status.LOADED) {
						String err = resolved.exception() != null && resolved.exception().getMessage() != null
								? resolved.exception().getMessage()
								: "MRL status " + resolved.status();
						LOGGER.warn("[WaterMedia] MRL load failed for {}: {}", uriOrPath, err);
						callbacks.onError(err);
						return;
					}
					MediaPlayer player = PlayerAPI.player(
							resolved,
							PlayerAPI::headlessEngine,
							() -> PlayerAPI.alEngine(8)
					);
					if (player == null) {
						callbacks.onError("WATERMeDIA gagal membuat player");
						return;
					}
					if (gen != generation.get()) {
						releaseAsync(player);
						return;
					}
					player.volume(Math.round(volume * 100.0f));
					player.onStatus((p, oldStatus, newStatus) -> {
						if (gen != generation.get()) return;
						switch (newStatus) {
							case LOADING, BUFFERING -> callbacks.onBuffering();
							case PLAYING -> callbacks.onPlaying(Math.max(0L, player.duration()));
							case PAUSED -> callbacks.onPaused();
							case ENDED -> callbacks.onEnded();
							case ERROR -> {
								Throwable ex = player.exception();
								String msg = ex != null && ex.getMessage() != null ? ex.getMessage() : "Playback error";
								LOGGER.error("[WaterMedia] Playback error for {}: {}", uriOrPath, msg, ex);
								callbacks.onError(msg);
							}
							default -> {}
						}
					});
					activePlayer = player;
					player.start();
				}));
			} catch (Throwable t) {
				if (gen == generation.get()) {
					LOGGER.error("[WaterMedia] Failed to start {}", uriOrPath, t);
					callbacks.onError(t.getMessage() != null ? t.getMessage() : t.getClass().getSimpleName());
				}
			}
		});
		return gen;
	}

	public void stop() {
		generation.incrementAndGet();
		swapOutOldPlayer();
	}

	public void setPaused(boolean paused) {
		MediaPlayer p = activePlayer;
		if (p != null) {
			controlExec.execute(() -> p.pause(paused));
		}
	}

	public void togglePlayPause() {
		MediaPlayer p = activePlayer;
		if (p != null) {
			controlExec.execute(p::togglePlay);
		}
	}

	public void seekTo(long positionMs) {
		MediaPlayer p = activePlayer;
		if (p != null) {
			long clamped = Math.max(0L, positionMs);
			controlExec.execute(() -> p.seek(clamped));
		}
	}

	public void setVolume(float vol) {
		this.volume = Math.max(0.0f, Math.min(1.0f, vol));
		MediaPlayer p = activePlayer;
		if (p != null) {
			int pct = Math.round(this.volume * 100.0f);
			controlExec.execute(() -> p.volume(pct));
		}
	}

	public long currentTimeMs() {
		MediaPlayer p = activePlayer;
		return p != null ? Math.max(0L, p.time()) : 0L;
	}

	public long durationMs() {
		MediaPlayer p = activePlayer;
		return p != null ? Math.max(0L, p.duration()) : 0L;
	}

	public boolean isPlaying() {
		MediaPlayer p = activePlayer;
		return p != null && p.playing();
	}

	public boolean isBuffering() {
		MediaPlayer p = activePlayer;
		return p != null && (p.loading() || p.buffering());
	}

	public long currentGeneration() {
		return generation.get();
	}

	private void swapOutOldPlayer() {
		MediaPlayer old = activePlayer;
		activePlayer = null;
		if (old != null) {
			releaseAsync(old);
		}
	}

	private void releaseAsync(MediaPlayer player) {
		releaseExec.execute(() -> {
			try {
				player.stop();
			} catch (Throwable ignored) {
			}
			try {
				player.release();
			} catch (Throwable ignored) {
			}
		});
	}

	@Override
	public void close() {
		stop();
		controlExec.shutdownNow();
		releaseExec.shutdownNow();
	}
}
