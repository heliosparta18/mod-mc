package com.daffacandi.musicsociabuzz.client.music.core;

import com.daffacandi.musicsociabuzz.client.music.audio.MusicProvider;
import com.daffacandi.musicsociabuzz.client.music.render.MusicGlassRenderer;
import org.jetbrains.annotations.Nullable;

import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;

/**
 * Central coordinator for music state, provider lifecycle, and renderer cleanup.
 */
public final class MusicManager implements AutoCloseable {
	private static final MusicManager INSTANCE = new MusicManager();

	private final AtomicReference<TrackState> stateRef = new AtomicReference<>(TrackState.EMPTY);
	private final MusicGlassRenderer renderer = new MusicGlassRenderer();
	private final float[] waveLevels = new float[12];

	private volatile HudState hudState = HudState.DISABLED;
	@Nullable
	private Supplier<MusicProvider> providerFactory;
	@Nullable
	private MusicProvider activeProvider;

	private MusicManager() {
	}

	public static MusicManager get() {
		return INSTANCE;
	}

	public void init(Supplier<MusicProvider> factory) {
		this.providerFactory = factory;
		if (MusicConfig.get().enabled) {
			enable();
		} else {
			hudState = HudState.DISABLED;
		}
	}

	public void enable() {
		if (hudState != HudState.DISABLED) {
			return;
		}
		MusicConfig cfg = MusicConfig.get();
		cfg.enabled = true;
		cfg.save();

		if (activeProvider == null && providerFactory != null) {
			activeProvider = providerFactory.get();
			activeProvider.start(stateRef::set);
			activeProvider.setVolume(cfg.volume);
		}
		hudState = HudState.COMPACT_HUD;
	}

	public void disable() {
		hudState = HudState.DISABLED;
		MusicConfig cfg = MusicConfig.get();
		cfg.enabled = false;
		cfg.save();
		releaseResources();
	}

	public void toggleEnabled() {
		if (hudState == HudState.DISABLED) {
			enable();
		} else {
			disable();
		}
	}

	public void setHudState(HudState next) {
		if (next == HudState.DISABLED) {
			disable();
			return;
		}
		if (hudState == HudState.DISABLED) {
			enable();
		}
		hudState = next;
	}

	public HudState hudState() {
		return hudState;
	}

	public TrackState currentState() {
		return stateRef.get();
	}

	public float[] waveLevels() {
		return waveLevels;
	}

	public void updateWaveLevels(float[] source) {
		int len = Math.min(waveLevels.length, source.length);
		for (int i = 0; i < len; i++) {
			waveLevels[i] = source[i];
		}
	}

	public void clearWaveLevels() {
		for (int i = 0; i < waveLevels.length; i++) {
			waveLevels[i] = 0.0f;
		}
	}

	public MusicGlassRenderer renderer() {
		return renderer;
	}

	@Nullable
	public MusicProvider provider() {
		return activeProvider;
	}

	public void adjustVolume(float delta) {
		MusicConfig cfg = MusicConfig.get();
		cfg.volume = Math.max(0.0f, Math.min(1.0f, cfg.volume + delta));
		cfg.save();
		if (activeProvider != null) {
			activeProvider.setVolume(cfg.volume);
		}
	}

	public void setVolume(float volume) {
		MusicConfig cfg = MusicConfig.get();
		cfg.volume = Math.max(0.0f, Math.min(1.0f, volume));
		cfg.save();
		if (activeProvider != null) {
			activeProvider.setVolume(cfg.volume);
		}
	}

	private void releaseResources() {
		if (activeProvider != null) {
			activeProvider.close();
			activeProvider = null;
		}
		stateRef.set(TrackState.EMPTY);
		clearWaveLevels();
		renderer.close();
	}

	@Override
	public void close() {
		hudState = HudState.DISABLED;
		releaseResources();
		LyricsManager.get().close();
	}
}
