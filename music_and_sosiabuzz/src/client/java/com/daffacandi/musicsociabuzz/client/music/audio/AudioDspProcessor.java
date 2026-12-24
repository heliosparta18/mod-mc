package com.daffacandi.musicsociabuzz.client.music.audio;

import com.daffacandi.musicsociabuzz.client.music.core.MusicConfig;

/**
 * Zero-allocation real-time PCM 16-bit DSP processor:
 * - 3-Band EQ (Bass Low-Shelf 150Hz, Mid Peaking 1kHz, Treble High-Shelf 4.5kHz)
 * - Preamp Gain, Balance (L/R), Virtualizer (M/S stereo widening),
 *   Reverb/Echo (circular delay line), and Loudness/Vocal Booster.
 */
public final class AudioDspProcessor {
	private static final int REVERB_DELAY_SAMPLES = 4200; // ~95ms at 44.1kHz

	private final Biquad lowShelf = new Biquad();
	private final Biquad midPeak = new Biquad();
	private final Biquad highShelf = new Biquad();
	private final Biquad vocalPresence = new Biquad();

	private final float[] reverbL = new float[REVERB_DELAY_SAMPLES];
	private final float[] reverbR = new float[REVERB_DELAY_SAMPLES];
	private int reverbPos = 0;

	private int lastSampleRate = -1;
	private float lastBass = Float.NaN;
	private float lastMid = Float.NaN;
	private float lastTreble = Float.NaN;
	private boolean lastVocal = false;

	public void processPcm16(byte[] pcmBytes, int byteCount, int channels, int sampleRate) {
		MusicConfig cfg = MusicConfig.get();
		if (isBypassed(cfg) || byteCount < 2 || channels < 1) {
			return;
		}
		updateFiltersIfNeeded(cfg, Math.max(8000, sampleRate));

		float preamp = (float) Math.pow(10.0, cfg.preampDb / 20.0);
		float leftGain = cfg.balance > 0.0f ? (1.0f - cfg.balance) : 1.0f;
		float rightGain = cfg.balance < 0.0f ? (1.0f + cfg.balance) : 1.0f;
		float width = 1.0f + cfg.virtualizer * 0.95f;
		float wet = cfg.reverb * 0.42f;
		boolean eqActive = Math.abs(cfg.eqBassDb) > 0.05f || Math.abs(cfg.eqMidDb) > 0.05f
				|| Math.abs(cfg.eqTrebleDb) > 0.05f || cfg.vocalBoost;

		if (channels == 1) {
			for (int i = 0; i + 1 < byteCount; i += 2) {
				float s = readShort(pcmBytes, i) * preamp;
				if (eqActive) {
					s = lowShelf.processL(s);
					s = midPeak.processL(s);
					s = highShelf.processL(s);
					if (cfg.vocalBoost) {
						s = vocalPresence.processL(s);
					}
				}
				if (wet > 0.005f) {
					float delayed = reverbL[reverbPos];
					reverbL[reverbPos] = s + delayed * 0.45f;
					s += delayed * wet;
					reverbPos = (reverbPos + 1) % REVERB_DELAY_SAMPLES;
				}
				writeShort(pcmBytes, i, softClip(s));
			}
			return;
		}

		for (int i = 0; i + 3 < byteCount; i += 4) {
			float l = readShort(pcmBytes, i) * preamp;
			float r = readShort(pcmBytes, i + 2) * preamp;

			if (eqActive) {
				l = lowShelf.processL(l);
				r = lowShelf.processR(r);
				l = midPeak.processL(l);
				r = midPeak.processR(r);
				l = highShelf.processL(l);
				r = highShelf.processR(r);
				if (cfg.vocalBoost) {
					l = vocalPresence.processL(l);
					r = vocalPresence.processR(r);
				}
			}

			if (cfg.virtualizer > 0.01f) {
				float mid = 0.5f * (l + r);
				float side = 0.5f * (l - r) * width;
				l = mid + side;
				r = mid - side;
			}

			if (wet > 0.005f) {
				float dL = reverbL[reverbPos];
				float dR = reverbR[reverbPos];
				reverbL[reverbPos] = l + dR * 0.42f;
				reverbR[reverbPos] = r + dL * 0.42f;
				l += dL * wet;
				r += dR * wet;
				reverbPos = (reverbPos + 1) % REVERB_DELAY_SAMPLES;
			}

			l *= leftGain;
			r *= rightGain;

			writeShort(pcmBytes, i, softClip(l));
			writeShort(pcmBytes, i + 2, softClip(r));
		}
	}

	private static boolean isBypassed(MusicConfig cfg) {
		return Math.abs(cfg.eqBassDb) < 0.05f
				&& Math.abs(cfg.eqMidDb) < 0.05f
				&& Math.abs(cfg.eqTrebleDb) < 0.05f
				&& Math.abs(cfg.preampDb) < 0.05f
				&& Math.abs(cfg.balance) < 0.01f
				&& cfg.virtualizer < 0.01f
				&& cfg.reverb < 0.01f
				&& !cfg.vocalBoost;
	}

	private void updateFiltersIfNeeded(MusicConfig cfg, int sr) {
		float bassGain = cfg.eqBassDb + (cfg.vocalBoost ? 2.5f : 0.0f);
		if (sr == lastSampleRate && bassGain == lastBass && cfg.eqMidDb == lastMid
				&& cfg.eqTrebleDb == lastTreble && cfg.vocalBoost == lastVocal) {
			return;
		}
		lastSampleRate = sr;
		lastBass = bassGain;
		lastMid = cfg.eqMidDb;
		lastTreble = cfg.eqTrebleDb;
		lastVocal = cfg.vocalBoost;

		lowShelf.setLowShelf(sr, 150.0f, bassGain);
		midPeak.setPeaking(sr, 1000.0f, 1.0f, cfg.eqMidDb);
		highShelf.setHighShelf(sr, 4500.0f, cfg.eqTrebleDb);
		vocalPresence.setPeaking(sr, 2400.0f, 1.2f, cfg.vocalBoost ? 4.0f : 0.0f);
	}

	private static float readShort(byte[] b, int idx) {
		int lo = b[idx] & 0xFF;
		int hi = b[idx + 1];
		return (short) ((hi << 8) | lo) / 32768.0f;
	}

	private static void writeShort(byte[] b, int idx, float val) {
		short s = (short) Math.max(-32767, Math.min(32767, Math.round(val * 32767.0f)));
		b[idx] = (byte) (s & 0xFF);
		b[idx + 1] = (byte) ((s >> 8) & 0xFF);
	}

	private static float softClip(float x) {
		if (x > 1.0f || x < -1.0f) {
			return (float) Math.tanh(x);
		}
		return x;
	}

	private static final class Biquad {
		private float b0 = 1, b1 = 0, b2 = 0, a1 = 0, a2 = 0;
		private float z1L = 0, z2L = 0, z1R = 0, z2R = 0;

		float processL(float in) {
			float out = in * b0 + z1L;
			z1L = in * b1 + z2L - a1 * out;
			z2L = in * b2 - a2 * out;
			return out;
		}

		float processR(float in) {
			float out = in * b0 + z1R;
			z1R = in * b1 + z2R - a1 * out;
			z2R = in * b2 - a2 * out;
			return out;
		}

		void setLowShelf(int sr, float freq, float gainDb) {
			double a = Math.pow(10.0, gainDb / 40.0);
			double w0 = 2.0 * Math.PI * freq / sr;
			double cos = Math.cos(w0);
			double sin = Math.sin(w0);
			double alpha = sin / Math.sqrt(2.0);
			double twoSqrtAAlpha = 2.0 * Math.sqrt(a) * alpha;

			double a0 = (a + 1) + (a - 1) * cos + twoSqrtAAlpha;
			this.b0 = (float) ((a * ((a + 1) - (a - 1) * cos + twoSqrtAAlpha)) / a0);
			this.b1 = (float) ((2 * a * ((a - 1) - (a + 1) * cos)) / a0);
			this.b2 = (float) ((a * ((a + 1) - (a - 1) * cos - twoSqrtAAlpha)) / a0);
			this.a1 = (float) ((-2 * ((a - 1) + (a + 1) * cos)) / a0);
			this.a2 = (float) (((a + 1) + (a - 1) * cos - twoSqrtAAlpha) / a0);
		}

		void setHighShelf(int sr, float freq, float gainDb) {
			double a = Math.pow(10.0, gainDb / 40.0);
			double w0 = 2.0 * Math.PI * freq / sr;
			double cos = Math.cos(w0);
			double sin = Math.sin(w0);
			double alpha = sin / Math.sqrt(2.0);
			double twoSqrtAAlpha = 2.0 * Math.sqrt(a) * alpha;

			double a0 = (a + 1) - (a - 1) * cos + twoSqrtAAlpha;
			this.b0 = (float) ((a * ((a + 1) + (a - 1) * cos + twoSqrtAAlpha)) / a0);
			this.b1 = (float) ((-2 * a * ((a - 1) + (a + 1) * cos)) / a0);
			this.b2 = (float) ((a * ((a + 1) + (a - 1) * cos - twoSqrtAAlpha)) / a0);
			this.a1 = (float) ((2 * ((a - 1) - (a + 1) * cos)) / a0);
			this.a2 = (float) (((a + 1) - (a - 1) * cos - twoSqrtAAlpha) / a0);
		}

		void setPeaking(int sr, float freq, float q, float gainDb) {
			double a = Math.pow(10.0, gainDb / 40.0);
			double w0 = 2.0 * Math.PI * freq / sr;
			double cos = Math.cos(w0);
			double alpha = Math.sin(w0) / (2.0 * q);

			double a0 = 1.0 + alpha / a;
			this.b0 = (float) ((1.0 + alpha * a) / a0);
			this.b1 = (float) ((-2.0 * cos) / a0);
			this.b2 = (float) ((1.0 - alpha * a) / a0);
			this.a1 = (float) ((-2.0 * cos) / a0);
			this.a2 = (float) ((1.0 - alpha / a) / a0);
		}
	}
}
