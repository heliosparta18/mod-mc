package com.daffacandi.claritystream.client.music.audio;

import org.bytedeco.ffmpeg.avcodec.AVCodec;
import org.bytedeco.ffmpeg.avcodec.AVCodecContext;
import org.bytedeco.ffmpeg.avcodec.AVCodecParameters;
import org.bytedeco.ffmpeg.avcodec.AVPacket;
import org.bytedeco.ffmpeg.avformat.AVFormatContext;
import org.bytedeco.ffmpeg.avutil.AVChannelLayout;
import org.bytedeco.ffmpeg.avutil.AVDictionary;
import org.bytedeco.ffmpeg.avutil.AVFrame;
import org.bytedeco.ffmpeg.global.avcodec;
import org.bytedeco.ffmpeg.global.avformat;
import org.bytedeco.ffmpeg.global.avutil;
import org.bytedeco.ffmpeg.global.swresample;
import org.bytedeco.ffmpeg.swresample.SwrContext;
import org.bytedeco.javacpp.BytePointer;
import org.bytedeco.javacpp.Pointer;
import org.bytedeco.javacpp.PointerPointer;
import org.jetbrains.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.sound.sampled.AudioFormat;
import javax.sound.sampled.AudioSystem;
import javax.sound.sampled.FloatControl;
import javax.sound.sampled.SourceDataLine;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Native in-process FFmpeg 7.1 (JavaCPP) + low-latency SourceDataLine audio engine.
 * Works on all launchers (including TLauncher) with instant track switching and seek.
 */
public final class NativeFfmpegAudioService implements AutoCloseable {
	private static final Logger LOGGER = LoggerFactory.getLogger("ClarityFFmpeg");
	private static final AudioFormat OUT_FORMAT = new AudioFormat(44100.0f, 16, 2, true, false);
	private static final int LINE_BUFFER_BYTES = 131072; // ~743ms buffer at 44.1kHz stereo 16-bit for glitch-free playback
	private String cachedEqPreset = "";
	private float cachedBassGain = 1.0f, cachedMidGain = 1.0f, cachedTrebleGain = 1.0f;

	static {
		try {
			avutil.av_log_set_level(avutil.AV_LOG_ERROR);
			avformat.avformat_network_init();
		} catch (Throwable t) {
			LOGGER.error("[ClarityFFmpeg] Failed to initialize native FFmpeg", t);
		}
	}

	private final ExecutorService playExec = Executors.newSingleThreadExecutor(r -> {
		Thread t = new Thread(r, "Clarity-NativeFFmpeg-Audio");
		t.setDaemon(true);
		t.setPriority(Thread.MAX_PRIORITY - 1);
		return t;
	});

	private final AtomicLong generation = new AtomicLong(0L);
	private final AtomicBoolean paused = new AtomicBoolean(false);
	private final AtomicLong pendingSeekMs = new AtomicLong(-1L);
	private volatile float volume = 0.75f;
	private volatile float duckFactor = 1.0f;
	private volatile long currentPosMs = 0L;
	private volatile long totalDurationMs = 0L;
	private volatile boolean playing = false;
	private volatile boolean buffering = false;
	@Nullable
	private volatile SourceDataLine activeLine;

	public interface Callbacks {
		void onBuffering();
		void onPlaying(long durationMs);
		void onPaused();
		void onEnded();
		void onError(String reason);
		default void onWave(byte[] pcmBytes, int byteCount) {}
	}

	public long playAsync(String uriOrPath, @Nullable Map<String, String> httpHeaders, Callbacks callbacks) {
		long gen = generation.incrementAndGet();
		paused.set(false);
		pendingSeekMs.set(-1L);
		currentPosMs = 0L;
		totalDurationMs = 0L;
		buffering = true;
		playing = true;
		flushActiveLine();
		callbacks.onBuffering();

		playExec.execute(() -> decodeAndPlay(gen, uriOrPath, httpHeaders, callbacks));
		return gen;
	}

	public void stop() {
		generation.incrementAndGet();
		playing = false;
		buffering = false;
		paused.set(false);
		flushActiveLine();
	}

	public void setPaused(boolean p) {
		paused.set(p);
		playing = !p;
		SourceDataLine l = activeLine;
		if (l != null && p) {
			try {
				l.flush();
			} catch (Throwable ignored) {
			}
		}
	}

	public void seekTo(long positionMs) {
		pendingSeekMs.set(Math.max(0L, positionMs));
	}

	public void setVolume(float vol) {
		this.volume = Math.max(0.0f, Math.min(1.0f, vol));
		SourceDataLine l = activeLine;
		if (l != null) {
			applyLineVolume(l, this.volume);
		}
	}

	public long currentTimeMs() {
		return currentPosMs;
	}

	public long durationMs() {
		return totalDurationMs;
	}

	public boolean isPlaying() {
		return playing && !paused.get();
	}

	public boolean isBuffering() {
		return buffering;
	}

	public long currentGeneration() {
		return generation.get();
	}

	private void flushActiveLine() {
		SourceDataLine l = activeLine;
		if (l != null) {
			try {
				l.stop();
				l.flush();
			} catch (Throwable ignored) {
			}
		}
	}

	private final java.util.concurrent.atomic.AtomicInteger seekEpoch = new java.util.concurrent.atomic.AtomicInteger(0);
	private long lastSeekAtMs = 0L;
	// Lightweight real-time 3-band EQ state (Bass / Mid-Vocal / Treble) per channel (L/R)
	private float eqLowL, eqLowR, eqHighL, eqHighR;

	private void decodeAndPlay(long gen, String uri, @Nullable Map<String, String> headers, Callbacks cb) {
		if (gen != generation.get()) return;

		AVFormatContext fmtCtx = null;
		AVDictionary opts = null;
		AVCodecContext codecCtx = null;
		SwrContext swr = null;
		AVChannelLayout outLayout = null;
		AVPacket pkt = null;
		AVFrame frame = null;
		BytePointer outBuf = null;
		PointerPointer<Pointer> outPtr = null;
		SourceDataLine line = null;

		try {
			fmtCtx = avformat.avformat_alloc_context();
			boolean isHttp = uri.startsWith("http://") || uri.startsWith("https://");
			if (isHttp) {
				opts = new AVDictionary(null);
				avutil.av_dict_set(opts, "reconnect", "1", 0);
				avutil.av_dict_set(opts, "reconnect_streamed", "1", 0);
				avutil.av_dict_set(opts, "reconnect_delay_max", "3", 0);
				avutil.av_dict_set(opts, "rw_timeout", "7000000", 0);
				avutil.av_dict_set(opts, "buffer_size", "262144", 0);
				avutil.av_dict_set(opts, "analyzeduration", "500000", 0);
				avutil.av_dict_set(opts, "probesize", "500000", 0);
				avutil.av_dict_set(opts, "user_agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36", 0);
				if (headers != null && !headers.isEmpty()) {
					StringBuilder hb = new StringBuilder();
					for (var e : headers.entrySet()) {
						hb.append(e.getKey()).append(": ").append(e.getValue()).append("\r\n");
					}
					avutil.av_dict_set(opts, "headers", hb.toString(), 0);
				}
			}

			int openRet = avformat.avformat_open_input(fmtCtx, uri, null, opts);
			if (openRet < 0) {
				if (gen == generation.get()) {
					cb.onError("Stream tidak tersedia");
				}
				return;
			}
			if (gen != generation.get()) return;

			if (avformat.avformat_find_stream_info(fmtCtx, (PointerPointer<Pointer>) null) < 0) {
				if (gen == generation.get()) cb.onError("Stream info tidak terbaca");
				return;
			}

			int streamIdx = avformat.av_find_best_stream(fmtCtx, avutil.AVMEDIA_TYPE_AUDIO, -1, -1, (AVCodec) null, 0);
			if (streamIdx < 0) {
				if (gen == generation.get()) cb.onError("Track audio tidak ditemukan");
				return;
			}

			AVCodecParameters codecPar = fmtCtx.streams(streamIdx).codecpar();
			AVCodec codec = avcodec.avcodec_find_decoder(codecPar.codec_id());
			if (codec == null || codec.isNull()) {
				if (gen == generation.get()) cb.onError("Codec audio tidak didukung");
				return;
			}

			codecCtx = avcodec.avcodec_alloc_context3(codec);
			avcodec.avcodec_parameters_to_context(codecCtx, codecPar);
			if (avcodec.avcodec_open2(codecCtx, codec, (AVDictionary) null) < 0) {
				if (gen == generation.get()) cb.onError("Gagal membuka decoder audio");
				return;
			}

			long durUs = fmtCtx.duration();
			totalDurationMs = durUs > 0L ? (durUs / 1000L) : 0L;

			outLayout = new AVChannelLayout();
			avutil.av_channel_layout_default(outLayout, 2);
			AVChannelLayout inLayout = codecCtx.ch_layout();
			if (inLayout.nb_channels() <= 0) {
				avutil.av_channel_layout_default(inLayout, Math.max(1, codecPar.ch_layout().nb_channels()));
			}

			swr = new SwrContext();
			if (swresample.swr_alloc_set_opts2(
					swr,
					outLayout, avutil.AV_SAMPLE_FMT_S16, 44100,
					inLayout, codecCtx.sample_fmt(), Math.max(8000, codecCtx.sample_rate()),
					0, null) < 0 || swresample.swr_init(swr) < 0) {
				if (gen == generation.get()) cb.onError("Gagal inisialisasi resampler");
				return;
			}

			line = AudioSystem.getSourceDataLine(OUT_FORMAT);
			line.open(OUT_FORMAT, LINE_BUFFER_BYTES);
			applyLineVolume(line, volume);
			line.start();
			activeLine = line;

			pkt = avcodec.av_packet_alloc();
			frame = avutil.av_frame_alloc();
			int maxOutSamples = 16384;
			outBuf = new BytePointer(avutil.av_malloc(maxOutSamples * 4L));
			outPtr = new PointerPointer<>(1).put(0, outBuf);
			byte[] javaBuf = new byte[maxOutSamples * 4];

			boolean firstFrame = false;
			var tb = fmtCtx.streams(streamIdx).time_base();

			while (gen == generation.get()) {
				long seekTarget = pendingSeekMs.getAndSet(-1L);
				if (seekTarget >= 0L) {
					seekEpoch.incrementAndGet();
					lastSeekAtMs = System.currentTimeMillis();
					long ts = avutil.av_rescale_q(seekTarget * 1000L, avutil.av_get_time_base_q(), tb);
					int seekRet = avformat.av_seek_frame(fmtCtx, streamIdx, ts, avformat.AVSEEK_FLAG_BACKWARD);
					avcodec.avcodec_flush_buffers(codecCtx);
					swresample.swr_init(swr);
					line.flush();
					if (seekRet >= 0) {
						currentPosMs = seekTarget;
					} else {
						LOGGER.warn("[ClarityFFmpeg] Seek gagal (ret={}), mempertahankan posisi aman", seekRet);
						paused.set(true);
						cb.onPaused();
						continue;
					}
				}

				if (paused.get()) {
					Thread.sleep(25L);
					continue;
				}

				int readRet = avformat.av_read_frame(fmtCtx, pkt);
				if (readRet < 0) {
					// Do NOT trigger auto-next / onEnded immediately after a failed/unstable seek
					if (System.currentTimeMillis() - lastSeekAtMs < 1800L) {
						LOGGER.warn("[ClarityFFmpeg] EOF tepat setelah seek, pause aman alih-alih auto-skip");
						paused.set(true);
						cb.onPaused();
						continue;
					}
					break;
				}
				if (pkt.stream_index() != streamIdx) {
					avcodec.av_packet_unref(pkt);
					continue;
				}

				if (avcodec.avcodec_send_packet(codecCtx, pkt) >= 0) {
					while (gen == generation.get() && avcodec.avcodec_receive_frame(codecCtx, frame) >= 0) {
						int outSamples = swresample.swr_convert(swr, outPtr, maxOutSamples, frame.data(), frame.nb_samples());
						if (outSamples > 0) {
							int bytes = outSamples * 4;
							if (bytes > javaBuf.length) {
								javaBuf = new byte[bytes];
							}
							outBuf.get(javaBuf, 0, bytes);
							long pts = frame.best_effort_timestamp();
							if (pts != avutil.AV_NOPTS_VALUE) {
								currentPosMs = Math.max(0L, avutil.av_rescale_q(pts, tb, avutil.av_get_time_base_q()) / 1000L);
							} else {
								currentPosMs += (outSamples * 1000L) / 44100L;
							}
							if (!firstFrame) {
								firstFrame = true;
								buffering = false;
								cb.onPlaying(totalDurationMs);
							}
							applyDspAndDucking(javaBuf, bytes);
							cb.onWave(javaBuf, bytes);
							line.write(javaBuf, 0, bytes);
						}
					}
				}
				avcodec.av_packet_unref(pkt);
			}

			if (gen == generation.get()) {
				line.drain();
				playing = false;
				buffering = false;
				cb.onEnded();
			}
		} catch (Throwable t) {
			if (gen == generation.get()) {
				LOGGER.error("[ClarityFFmpeg] Playback error for {}: {}", uri, t.getMessage(), t);
				cb.onError(t.getMessage() != null ? t.getMessage() : t.getClass().getSimpleName());
			}
		} finally {
			activeLine = null;
			buffering = false;
			if (line != null) {
				try {
					line.stop();
					line.flush();
					line.close();
				} catch (Throwable ignored) {
				}
			}
			if (outBuf != null) avutil.av_free(outBuf);
			if (outPtr != null) outPtr.close();
			if (frame != null) avutil.av_frame_free(frame);
			if (pkt != null) avcodec.av_packet_free(pkt);
			if (outLayout != null) avutil.av_channel_layout_uninit(outLayout);
			if (swr != null) swresample.swr_free(swr);
			if (codecCtx != null) avcodec.avcodec_free_context(codecCtx);
			if (fmtCtx != null) avformat.avformat_close_input(fmtCtx);
			if (opts != null) avutil.av_dict_free(opts);
		}
	}

	private void applyDspAndDucking(byte[] pcm, int byteCount) {
		var cfg = com.daffacandi.claritystream.client.music.core.MusicConfig.get();
		boolean duckTarget = false;
		if (cfg.autoDucking) {
			var sb = com.daffacandi.claritystream.client.music.core.SociaBuzzManager.get();
			duckTarget = sb.activeAlert() != null || sb.isMediaPlaying() || sb.isTtsSpeaking();
		}
		float targetDuck = duckTarget ? 0.20f : 1.0f;
		duckFactor += (targetDuck - duckFactor) * (duckTarget ? 0.22f : 0.06f);

		float preamp = (float) Math.pow(10.0, cfg.preampDb / 20.0) * duckFactor;
		float leftGain = (cfg.balance > 0.0f ? (1.0f - cfg.balance) : 1.0f) * preamp;
		float rightGain = (cfg.balance < 0.0f ? (1.0f + cfg.balance) : 1.0f) * preamp;

		// Real-time EQ preset + Vocal Boost linear gains (zero-GC cache, no restart required)
		String preset = cfg.eqPreset == null ? "Flat" : cfg.eqPreset;
		if (!preset.equals(cachedEqPreset)) {
			cachedEqPreset = preset;
			float[] eq = eqGainsForPreset(preset);
			cachedBassGain = eq[0];
			cachedMidGain = eq[1];
			cachedTrebleGain = eq[2];
		}
		float bassGain = cachedBassGain;
		float midGain = cachedMidGain;
		float trebleGain = cachedTrebleGain;
		if (cfg.vocalBoost) {
			midGain *= 1.48f;
			bassGain *= 0.84f;
		}
		boolean eqActive = Math.abs(bassGain - 1.0f) > 0.01f || Math.abs(midGain - 1.0f) > 0.01f || Math.abs(trebleGain - 1.0f) > 0.01f;
		if (!eqActive && Math.abs(leftGain - 1.0f) < 0.005f && Math.abs(rightGain - 1.0f) < 0.005f) {
			return;
		}
		// Simple 1-pole crossover (~250Hz low / ~3.5kHz high at 44.1kHz)
		final float lowAlpha = 0.035f;
		final float highAlpha = 0.36f;
		for (int i = 0; i + 3 < byteCount; i += 4) {
			short ls = (short) ((pcm[i + 1] << 8) | (pcm[i] & 0xFF));
			short rs = (short) ((pcm[i + 3] << 8) | (pcm[i + 2] & 0xFF));
			float lf = ls / 32768.0f;
			float rf = rs / 32768.0f;
			if (eqActive) {
				eqLowL += lowAlpha * (lf - eqLowL);
				eqLowR += lowAlpha * (rf - eqLowR);
				eqHighL += highAlpha * (lf - eqHighL);
				eqHighR += highAlpha * (rf - eqHighR);
				float hpL = lf - eqHighL;
				float hpR = rf - eqHighR;
				float midL = lf - eqLowL - hpL;
				float midR = rf - eqLowR - hpR;
				lf = eqLowL * bassGain + midL * midGain + hpL * trebleGain;
				rf = eqLowR * bassGain + midR * midGain + hpR * trebleGain;
			}
			lf *= leftGain;
			rf *= rightGain;
			// Soft-clipping tanh limiter prevents harsh distortion at high preamp/bass
			if (Math.abs(lf) > 0.85f) lf = (float) Math.tanh(lf);
			if (Math.abs(rf) > 0.85f) rf = (float) Math.tanh(rf);
			short outL = (short) Math.max(-32767, Math.min(32767, Math.round(lf * 32767.0f)));
			short outR = (short) Math.max(-32767, Math.min(32767, Math.round(rf * 32767.0f)));
			pcm[i] = (byte) (outL & 0xFF);
			pcm[i + 1] = (byte) ((outL >>> 8) & 0xFF);
			pcm[i + 2] = (byte) (outR & 0xFF);
			pcm[i + 3] = (byte) ((outR >>> 8) & 0xFF);
		}
	}

	private static float[] eqGainsForPreset(String preset) {
		if (preset == null) return new float[]{1.0f, 1.0f, 1.0f};
		return switch (preset.toLowerCase(java.util.Locale.ROOT)) {
			case "bass boost", "bass" -> new float[]{1.65f, 0.95f, 1.00f};
			case "edm" -> new float[]{1.55f, 0.82f, 1.45f};
			case "pop" -> new float[]{1.18f, 1.28f, 1.22f};
			case "rock" -> new float[]{1.35f, 0.88f, 1.38f};
			case "lo-fi", "lofi" -> new float[]{1.25f, 1.05f, 0.52f};
			case "vocal" -> new float[]{0.82f, 1.55f, 1.15f};
			default -> new float[]{1.0f, 1.0f, 1.0f};
		};
	}

	private static void applyLineVolume(SourceDataLine line, float linearVolume) {
		if (!line.isControlSupported(FloatControl.Type.MASTER_GAIN)) return;
		FloatControl gain = (FloatControl) line.getControl(FloatControl.Type.MASTER_GAIN);
		float dB = linearVolume <= 0.001f ? gain.getMinimum() : (float) (20.0 * Math.log10(linearVolume));
		gain.setValue(Math.max(gain.getMinimum(), Math.min(gain.getMaximum(), dB)));
	}

	@Override
	public void close() {
		stop();
		playExec.shutdownNow();
	}
}
