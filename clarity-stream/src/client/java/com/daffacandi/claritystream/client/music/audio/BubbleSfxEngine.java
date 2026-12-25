package com.daffacandi.claritystream.client.music.audio;

import com.daffacandi.claritystream.client.music.core.MusicConfig;

import javax.sound.sampled.AudioFormat;
import javax.sound.sampled.AudioSystem;
import javax.sound.sampled.SourceDataLine;
import java.util.EnumMap;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Zero-latency persistent polyphonic Bubble SFX mixer (<15ms response).
 * Keeps ONE SourceDataLine open with a tiny 2048-byte buffer instead of opening Clip per click.
 */
public final class BubbleSfxEngine {
	private static final float SAMPLE_RATE = 44100.0f;
	private static final AudioFormat FORMAT = new AudioFormat(SAMPLE_RATE, 16, 1, true, false);
	private static final int LINE_BUFFER_BYTES = 2048; // ~23ms max mono 16-bit buffer, snappy <15ms start
	private static final int MIX_CHUNK_SAMPLES = 256;  // ~5.8ms per mix tick
	private static final int MAX_VOICES = 8;
	private static final BubbleSfxEngine INSTANCE = new BubbleSfxEngine();

	public enum SoundType {
		CLICK,
		TAB,
		TOGGLE_ON,
		TOGGLE_OFF,
		HOVER,
		POPUP_OPEN,
		POPUP_CLOSE,
		SUCCESS,
		ERROR
	}

	private static final class ActiveVoice {
		final short[] pcm;
		final float gain;
		final float rate;
		float pos = 0.0f;

		ActiveVoice(short[] pcm, float gain, float rate) {
			this.pcm = pcm;
			this.gain = gain;
			this.rate = rate;
		}
	}

	private final Map<SoundType, short[]> cache = new EnumMap<>(SoundType.class);
	private final CopyOnWriteArrayList<ActiveVoice> voices = new CopyOnWriteArrayList<>();
	private volatile long lastPlayMs = 0L;
	private volatile long lastHoverMs = 0L;
	private volatile long lastSliderMs = 0L;
	private volatile boolean mixerStarted = false;

	private BubbleSfxEngine() {
		// Snappy fast Minnaert bubble curves (28–34ms)
		cache.put(SoundType.CLICK, synthSweep(480, 1420, 0.030, 0.48, 0.009));
		cache.put(SoundType.TAB, synthSweep(520, 1580, 0.034, 0.42, 0.010));
		cache.put(SoundType.TOGGLE_ON, synthDouble(440, 1100, 0.022, 0.018, 640, 1620, 0.026, 0.46));
		cache.put(SoundType.TOGGLE_OFF, synthSweep(780, 360, 0.028, 0.40, 0.009));
		cache.put(SoundType.HOVER, synthSweep(700, 1120, 0.015, 0.24, 0.005));
		cache.put(SoundType.POPUP_OPEN, synthSweep(380, 820, 0.028, 0.36, 0.009));
		cache.put(SoundType.POPUP_CLOSE, synthSweep(700, 340, 0.026, 0.34, 0.008));
		cache.put(SoundType.SUCCESS, synthDouble(560, 1180, 0.026, 0.016, 840, 1740, 0.032, 0.48));
		cache.put(SoundType.ERROR, synthSweep(260, 150, 0.045, 0.42, 0.015));
		ensureMixerStarted();
	}

	public static BubbleSfxEngine get() {
		return INSTANCE;
	}

	private synchronized void ensureMixerStarted() {
		if (mixerStarted) return;
		mixerStarted = true;
		Thread t = new Thread(this::mixerLoop, "Clarity-Bubble-Mixer");
		t.setDaemon(true);
		t.setPriority(Thread.MAX_PRIORITY - 1);
		t.start();
	}

	public void play(SoundType type) {
		MusicConfig cfg = MusicConfig.get();
		if (cfg == null || !cfg.uiBubbleSfx || cfg.uiSfxVolume <= 0.01f) return;
		if (type == SoundType.HOVER && !cfg.uiHoverSfx) return;

		long now = System.currentTimeMillis();
		if (type == SoundType.HOVER) {
			if (now - lastHoverMs < 55L) return;
			lastHoverMs = now;
		} else {
			if (now - lastPlayMs < 24L) return;
			lastPlayMs = now;
		}

		short[] pcm = cache.get(type);
		if (pcm == null) return;
		float vol = cfg.uiSfxVolume * (type == SoundType.HOVER ? 0.14f : 1.0f);
		float semitoneMul = (float) Math.pow(2.0, cfg.bubblePitchShift / 12.0);
		float jitter = 0.97f + ThreadLocalRandom.current().nextFloat() * 0.06f;
		float rate = Math.max(0.5f, Math.min(2.5f, cfg.bubbleSpeed * semitoneMul * jitter));
		pushVoice(pcm, vol, rate);
	}

	public void playSliderTick(float normalized01) {
		MusicConfig cfg = MusicConfig.get();
		if (cfg == null || !cfg.uiBubbleSfx || cfg.uiSfxVolume <= 0.01f) return;
		long now = System.currentTimeMillis();
		if (now - lastSliderMs < 20L) return;
		lastSliderMs = now;
		float pct = Math.max(0.0f, Math.min(1.0f, normalized01));
		float fStart = 400.0f + pct * 900.0f;
		short[] pcm = synthSweep(fStart, fStart * 1.48, 0.014, 0.36, 0.005);
		pushVoice(pcm, cfg.uiSfxVolume * 0.42f, 1.0f);
	}

	private void pushVoice(short[] pcm, float gain, float rate) {
		if (voices.size() >= MAX_VOICES) {
			voices.remove(0);
		}
		voices.add(new ActiveVoice(pcm, gain, rate));
	}

	private void mixerLoop() {
		SourceDataLine line = null;
		byte[] outBytes = new byte[MIX_CHUNK_SAMPLES * 2];
		try {
			line = AudioSystem.getSourceDataLine(FORMAT);
			line.open(FORMAT, LINE_BUFFER_BYTES);
			line.start();

			while (true) {
				if (voices.isEmpty()) {
					java.util.Arrays.fill(outBytes, (byte) 0);
					line.write(outBytes, 0, outBytes.length);
					continue;
				}
				for (int i = 0; i < MIX_CHUNK_SAMPLES; i++) {
					float mix = 0.0f;
					for (ActiveVoice v : voices) {
						int idx = (int) v.pos;
						if (idx >= v.pcm.length - 1) {
							voices.remove(v);
							continue;
						}
						float frac = v.pos - idx;
						float s = v.pcm[idx] * (1.0f - frac) + v.pcm[idx + 1] * frac;
						mix += s * v.gain;
						v.pos += v.rate;
					}
					short clamped = (short) Math.max(-32767, Math.min(32767, Math.round(mix)));
					outBytes[i * 2] = (byte) (clamped & 0xFF);
					outBytes[i * 2 + 1] = (byte) ((clamped >>> 8) & 0xFF);
				}
				line.write(outBytes, 0, outBytes.length);
			}
		} catch (Throwable ignored) {
		} finally {
			if (line != null) {
				try {
					line.stop();
					line.flush();
					line.close();
				} catch (Throwable ignored) {
				}
			}
		}
	}

	private static short[] synthSweep(double fStart, double fEnd, double durSec, double gain, double decayTau) {
		int samples = Math.max(2, (int) Math.round(SAMPLE_RATE * durSec));
		short[] out = new short[samples];
		double phase = 0.0;
		for (int i = 0; i < samples; i++) {
			double t = i / SAMPLE_RATE;
			double norm = t / durSec;
			double freq = fStart * Math.pow(fEnd / fStart, Math.pow(norm, 0.65));
			phase += (2.0 * Math.PI * freq) / SAMPLE_RATE;
			double attack = 1.0 - Math.exp(-t / 0.0015);
			double decay = Math.exp(-t / Math.max(0.001, decayTau));
			double val = Math.sin(phase) * attack * decay * gain;
			out[i] = (short) Math.max(-32767, Math.min(32767, Math.round(val * 32767.0)));
		}
		return out;
	}

	private static short[] synthDouble(double f1s, double f1e, double d1, double gap,
									   double f2s, double f2e, double d2, double gain) {
		short[] a = synthSweep(f1s, f1e, d1, gain, d1 * 0.40);
		int gapSamples = Math.max(0, (int) Math.round(SAMPLE_RATE * gap));
		short[] b = synthSweep(f2s, f2e, d2, gain * 0.92, d2 * 0.42);
		short[] out = new short[a.length + gapSamples + b.length];
		System.arraycopy(a, 0, out, 0, a.length);
		System.arraycopy(b, 0, out, a.length + gapSamples, b.length);
		return out;
	}
}
