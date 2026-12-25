package com.daffacandi.claritystream.client.music.audio;

import com.daffacandi.claritystream.client.music.core.MusicConfig;

import javax.sound.sampled.AudioFormat;
import javax.sound.sampled.AudioSystem;
import javax.sound.sampled.Clip;
import javax.sound.sampled.FloatControl;
import java.util.EnumMap;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Zero-asset procedural water-bubble SFX synthesizer (44.1kHz 16-bit mono PCM).
 * Uses Minnaert-inspired exponential sine sweep with anti-fatigue pitch jitter
 * and cooldown gating so UI feedback always feels crisp without clipping or spam.
 */
public final class BubbleSfxEngine {
	private static final float SAMPLE_RATE = 44100.0f;
	private static final AudioFormat FORMAT = new AudioFormat(SAMPLE_RATE, 16, 1, true, false);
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

	private final Map<SoundType, byte[]> cache = new EnumMap<>(SoundType.class);
	private final ExecutorService exec = Executors.newSingleThreadExecutor(r -> {
		Thread t = new Thread(r, "Clarity-Bubble-SFX");
		t.setDaemon(true);
		t.setPriority(Thread.NORM_PRIORITY + 1);
		return t;
	});
	private volatile long lastPlayMs = 0L;
	private volatile long lastSliderMs = 0L;

	private BubbleSfxEngine() {
		cache.put(SoundType.CLICK, synthSweep(380, 920, 0.065, 0.42, 0.024));
		cache.put(SoundType.TAB, synthSweep(440, 1080, 0.070, 0.36, 0.026));
		cache.put(SoundType.TOGGLE_ON, synthDouble(360, 780, 0.050, 0.035, 520, 1180, 0.055, 0.40));
		cache.put(SoundType.TOGGLE_OFF, synthSweep(680, 320, 0.060, 0.34, 0.025));
		cache.put(SoundType.HOVER, synthSweep(550, 720, 0.022, 0.12, 0.008));
		cache.put(SoundType.POPUP_OPEN, synthSweep(320, 640, 0.055, 0.30, 0.022));
		cache.put(SoundType.POPUP_CLOSE, synthSweep(580, 300, 0.050, 0.28, 0.020));
		cache.put(SoundType.SUCCESS, synthDouble(520, 1040, 0.055, 0.030, 780, 1320, 0.065, 0.42));
		cache.put(SoundType.ERROR, synthSweep(220, 140, 0.080, 0.36, 0.032));
	}

	public static BubbleSfxEngine get() {
		return INSTANCE;
	}

	public void play(SoundType type) {
		MusicConfig cfg = MusicConfig.get();
		if (cfg == null || !cfg.uiBubbleSfx || cfg.uiSfxVolume <= 0.01f) return;
		if (type == SoundType.HOVER && !cfg.uiHoverSfx) return;
		long now = System.currentTimeMillis();
		long minGap = type == SoundType.HOVER ? 60L : 35L;
		if (now - lastPlayMs < minGap) return;
		lastPlayMs = now;
		byte[] pcm = cache.get(type);
		if (pcm == null) return;
		float vol = cfg.uiSfxVolume * (type == SoundType.HOVER ? 0.14f : 1.0f);
		float jitter = 0.96f + ThreadLocalRandom.current().nextFloat() * 0.08f;
		exec.execute(() -> playPcm(resamplePitch(pcm, jitter), vol));
	}

	public void playSliderTick(float normalized01) {
		MusicConfig cfg = MusicConfig.get();
		if (cfg == null || !cfg.uiBubbleSfx || cfg.uiSfxVolume <= 0.01f) return;
		long now = System.currentTimeMillis();
		if (now - lastSliderMs < 24L) return;
		lastSliderMs = now;
		float clamped = Math.max(0.0f, Math.min(1.0f, normalized01));
		float fStart = 300.0f + clamped * 620.0f;
		float vol = cfg.uiSfxVolume * 0.45f;
		exec.execute(() -> playPcm(synthSweep(fStart, fStart * 1.45, 0.018, 0.30, 0.007), vol));
	}

	private static void playPcm(byte[] pcm, float linearGain) {
		try {
			Clip clip = AudioSystem.getClip();
			clip.open(FORMAT, pcm, 0, pcm.length);
			if (clip.isControlSupported(FloatControl.Type.MASTER_GAIN)) {
				FloatControl ctrl = (FloatControl) clip.getControl(FloatControl.Type.MASTER_GAIN);
				float dB = linearGain <= 0.001f ? ctrl.getMinimum() : (float) (20.0 * Math.log10(linearGain));
				ctrl.setValue(Math.max(ctrl.getMinimum(), Math.min(ctrl.getMaximum(), dB)));
			}
			clip.addLineListener(ev -> {
				if (ev.getType() == javax.sound.sampled.LineEvent.Type.STOP) {
					clip.close();
				}
			});
			clip.start();
		} catch (Throwable ignored) {
		}
	}

	private static byte[] synthSweep(double fStart, double fEnd, double durSec, double gain, double decayTau) {
		int samples = Math.max(1, (int) Math.round(SAMPLE_RATE * durSec));
		byte[] out = new byte[samples * 2];
		double phase = 0.0;
		for (int i = 0; i < samples; i++) {
			double t = i / SAMPLE_RATE;
			double norm = t / durSec;
			double freq = fStart * Math.pow(fEnd / fStart, Math.pow(norm, 0.65));
			phase += (2.0 * Math.PI * freq) / SAMPLE_RATE;
			double attack = 1.0 - Math.exp(-t / 0.004);
			double decay = Math.exp(-t / Math.max(0.001, decayTau));
			double val = Math.sin(phase) * attack * decay * gain;
			short s = (short) Math.max(-32767, Math.min(32767, Math.round(val * 32767.0)));
			out[i * 2] = (byte) (s & 0xFF);
			out[i * 2 + 1] = (byte) ((s >>> 8) & 0xFF);
		}
		return out;
	}

	private static byte[] synthDouble(double f1s, double f1e, double d1, double gap,
									  double f2s, double f2e, double d2, double gain) {
		byte[] a = synthSweep(f1s, f1e, d1, gain, d1 * 0.42);
		int gapBytes = Math.max(0, (int) Math.round(SAMPLE_RATE * gap)) * 2;
		byte[] b = synthSweep(f2s, f2e, d2, gain * 0.92, d2 * 0.45);
		byte[] out = new byte[a.length + gapBytes + b.length];
		System.arraycopy(a, 0, out, 0, a.length);
		System.arraycopy(b, 0, out, a.length + gapBytes, b.length);
		return out;
	}

	private static byte[] resamplePitch(byte[] src, float pitch) {
		if (Math.abs(pitch - 1.0f) < 0.005f) return src;
		int srcSamples = src.length / 2;
		int dstSamples = Math.max(1, (int) (srcSamples / pitch));
		byte[] dst = new byte[dstSamples * 2];
		for (int i = 0; i < dstSamples; i++) {
			float pos = i * pitch;
			int idx = Math.min(srcSamples - 1, (int) pos);
			dst[i * 2] = src[idx * 2];
			dst[i * 2 + 1] = src[idx * 2 + 1];
		}
		return dst;
	}
}
