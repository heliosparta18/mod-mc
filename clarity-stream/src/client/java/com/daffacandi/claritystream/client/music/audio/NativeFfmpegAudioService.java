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
	private static final int LINE_BUFFER_BYTES = 176400; // 1.0s hardware buffer at 44.1kHz stereo 16-bit for glitch-free playback
	private static final int PCM_QUEUE_CAPACITY = 48;
	private static final int PREBUFFER_CHUNKS = 8;
	private static final int REBUFFER_CHUNKS = 4;
	private float cachedBassDb = Float.NaN, cachedMidDb = Float.NaN, cachedTrebleDb = Float.NaN;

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
	private volatile long playbackBaseMs = 0L;
	private volatile long framesAtBase = 0L;
	private final AtomicLong queuedPcmBytes = new AtomicLong(0L);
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
		SourceDataLine l = activeLine;
		if (l == null) {
			return currentPosMs;
		}
		try {
			long deltaFrames = Math.max(0L, l.getLongFramePosition() - framesAtBase);
			long hwMs = playbackBaseMs + (deltaFrames * 1000L) / 44100L;
			if (totalDurationMs > 0L) {
				return Math.min(totalDurationMs, Math.max(0L, hwMs));
			}
			return Math.max(0L, hwMs);
		} catch (Throwable ignored) {
			return currentPosMs;
		}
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
	// Dedicated RBJ 2nd-order Biquad Filter state (Low-Shelf 120Hz, Peak 1.6kHz, High-Shelf 6kHz) + ReplayGain follower
	private static final class Biquad {
		float b0 = 1f, b1 = 0f, b2 = 0f, a1 = 0f, a2 = 0f;
		float z1L, z2L, z1R, z2R;

		void reset() { z1L = z2L = z1R = z2R = 0f; }

		void setLowShelf(float freq, float sr, float dbGain) {
			float A = (float) Math.pow(10.0, dbGain / 40.0);
			float w0 = (float) (2.0 * Math.PI * freq / sr);
			float cos = (float) Math.cos(w0);
			float sin = (float) Math.sin(w0);
			float alpha = sin * 0.7071f;
			float twoSqrtAAlpha = 2.0f * (float) Math.sqrt(A) * alpha;
			float a0 = (A + 1) + (A - 1) * cos + twoSqrtAAlpha;
			b0 = (A * ((A + 1) - (A - 1) * cos + twoSqrtAAlpha)) / a0;
			b1 = (2 * A * ((A - 1) - (A + 1) * cos)) / a0;
			b2 = (A * ((A + 1) - (A - 1) * cos - twoSqrtAAlpha)) / a0;
			a1 = (-2 * ((A - 1) + (A + 1) * cos)) / a0;
			a2 = ((A + 1) + (A - 1) * cos - twoSqrtAAlpha) / a0;
		}

		void setPeaking(float freq, float sr, float q, float dbGain) {
			float A = (float) Math.pow(10.0, dbGain / 40.0);
			float w0 = (float) (2.0 * Math.PI * freq / sr);
			float cos = (float) Math.cos(w0);
			float sin = (float) Math.sin(w0);
			float alpha = sin / (2.0f * q);
			float a0 = 1.0f + alpha / A;
			b0 = (1.0f + alpha * A) / a0;
			b1 = (-2.0f * cos) / a0;
			b2 = (1.0f - alpha * A) / a0;
			a1 = (-2.0f * cos) / a0;
			a2 = (1.0f - alpha / A) / a0;
		}

		void setHighShelf(float freq, float sr, float dbGain) {
			float A = (float) Math.pow(10.0, dbGain / 40.0);
			float w0 = (float) (2.0 * Math.PI * freq / sr);
			float cos = (float) Math.cos(w0);
			float sin = (float) Math.sin(w0);
			float alpha = sin * 0.7071f;
			float twoSqrtAAlpha = 2.0f * (float) Math.sqrt(A) * alpha;
			float a0 = (A + 1) - (A - 1) * cos + twoSqrtAAlpha;
			b0 = (A * ((A + 1) + (A - 1) * cos + twoSqrtAAlpha)) / a0;
			b1 = (-2 * A * ((A - 1) + (A + 1) * cos)) / a0;
			b2 = (A * ((A + 1) + (A - 1) * cos - twoSqrtAAlpha)) / a0;
			a1 = (2 * ((A - 1) - (A + 1) * cos)) / a0;
			a2 = ((A + 1) - (A - 1) * cos - twoSqrtAAlpha) / a0;
		}

		float processL(float x) {
			float y = b0 * x + z1L;
			z1L = b1 * x - a1 * y + z2L;
			z2L = b2 * x - a2 * y;
			return y;
		}

		float processR(float x) {
			float y = b0 * x + z1R;
			z1R = b1 * x - a1 * y + z2R;
			z2R = b2 * x - a2 * y;
			return y;
		}
	}

	private final Biquad bqLow = new Biquad();
	private final Biquad bqMid = new Biquad();
	private final Biquad bqHigh = new Biquad();
	private boolean cachedVocalBoost = false;
	private float replayGain = 1.0f;
	private float eqLowL, eqLowR, eqHighL, eqHighR;
	// Lightweight circular delay line for real-time stereo Reverb / Echo (zero per-frame allocation)
	private static final int REVERB_BUF_LEN = 16384; // ~371ms @ 44.1kHz
	private final float[] revBufL = new float[REVERB_BUF_LEN];
	private final float[] revBufR = new float[REVERB_BUF_LEN];
	private int revIdx = 0;
	private float revLpL = 0.0f, revLpR = 0.0f;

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
				avutil.av_dict_set(opts, "buffer_size", "524288", 0);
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
			playbackBaseMs = 0L;
			framesAtBase = line.getLongFramePosition();
			activeLine = line;

			pkt = avcodec.av_packet_alloc();
			frame = avutil.av_frame_alloc();
			int maxOutSamples = 16384;
			outBuf = new BytePointer(avutil.av_malloc(maxOutSamples * 4L));
			outPtr = new PointerPointer<>(1).put(0, outBuf);
			byte[] javaBuf = new byte[maxOutSamples * 4];

			// Producer-consumer PCM ring queue with pre-buffer + underrun re-buffer headroom
			final java.util.concurrent.ArrayBlockingQueue<byte[]> pcmQueue = new java.util.concurrent.ArrayBlockingQueue<>(PCM_QUEUE_CAPACITY);
			final AtomicBoolean consumerRun = new AtomicBoolean(true);
			final AtomicBoolean prebuffering = new AtomicBoolean(true);
			final AtomicBoolean decodeDone = new AtomicBoolean(false);
			final SourceDataLine outLine = line;
			final Thread outThread = new Thread(() -> {
				while (consumerRun.get() && gen == generation.get()) {
					try {
						if (paused.get()) {
							Thread.sleep(15L);
							continue;
						}
						if (prebuffering.get()) {
							if (pcmQueue.size() >= PREBUFFER_CHUNKS || decodeDone.get()) {
								prebuffering.set(false);
							} else {
								Thread.sleep(8L);
								continue;
							}
						}
						byte[] chunk = pcmQueue.poll(40, java.util.concurrent.TimeUnit.MILLISECONDS);
						if (chunk != null) {
							queuedPcmBytes.addAndGet(-chunk.length);
							outLine.write(chunk, 0, chunk.length);
						} else if (!decodeDone.get() && outLine.available() >= LINE_BUFFER_BYTES - 8192) {
							// Prevent rapid 1-frame micro-stutter on brief network/CPU dip
							prebuffering.set(true);
							int target = Math.min(REBUFFER_CHUNKS, PREBUFFER_CHUNKS);
							while (consumerRun.get() && gen == generation.get() && !paused.get() && !decodeDone.get() && pcmQueue.size() < target) {
								Thread.sleep(8L);
							}
							prebuffering.set(false);
						}
					} catch (InterruptedException ie) {
						break;
					} catch (Throwable ignored) {
						break;
					}
				}
			}, "Clarity-Audio-Out");
			outThread.setDaemon(true);
			outThread.setPriority(Thread.MAX_PRIORITY);
			outThread.start();

			boolean firstFrame = false;
			var tb = fmtCtx.streams(streamIdx).time_base();

			while (gen == generation.get()) {
				long seekTarget = pendingSeekMs.getAndSet(-1L);
				if (seekTarget >= 0L) {
					seekEpoch.incrementAndGet();
					lastSeekAtMs = System.currentTimeMillis();
					long ts = avutil.av_rescale_q(seekTarget * 1000L, avutil.av_get_time_base_q(), tb);
					int seekRet = avformat.av_seek_frame(fmtCtx, streamIdx, ts, avformat.AVSEEK_FLAG_BACKWARD);
					if (seekRet < 0) {
						seekRet = avformat.av_seek_frame(fmtCtx, streamIdx, ts, avformat.AVSEEK_FLAG_ANY);
					}
					avcodec.avcodec_flush_buffers(codecCtx);
					swresample.swr_init(swr);
					pcmQueue.clear();
					queuedPcmBytes.set(0L);
					prebuffering.set(true);
					line.flush();
					if (seekRet >= 0) {
						playbackBaseMs = seekTarget;
						framesAtBase = line.getLongFramePosition();
					}
					bqLow.reset(); bqMid.reset(); bqHigh.reset();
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
								replayGain = 1.0f;
								bqLow.reset(); bqMid.reset(); bqHigh.reset();
								cb.onPlaying(totalDurationMs);
							}
							applyDspAndDucking(javaBuf, bytes);
							cb.onWave(javaBuf, bytes);
							byte[] copy = java.util.Arrays.copyOf(javaBuf, bytes);
							while (gen == generation.get() && !paused.get()
									&& !pcmQueue.offer(copy, 25, java.util.concurrent.TimeUnit.MILLISECONDS)) {
								// wait briefly for consumer headroom
							}
							if (gen == generation.get() && !paused.get()) {
								queuedPcmBytes.addAndGet(copy.length);
							}
						}
					}
				}
				avcodec.av_packet_unref(pkt);
			}

			decodeDone.set(true);
			prebuffering.set(false);
			long drainWaitStart = System.currentTimeMillis();
			while (gen == generation.get() && !pcmQueue.isEmpty() && System.currentTimeMillis() - drainWaitStart < 1500L) {
				Thread.sleep(15L);
			}
			consumerRun.set(false);
			outThread.interrupt();
			try { outThread.join(120); } catch (InterruptedException ignored) {}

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
			queuedPcmBytes.set(0L);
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

		// RBJ 2nd-order Biquad EQ + Vocal Boost (combines preset + custom Bass/Mid/Treble sliders live!)
		String preset = cfg.eqPreset == null ? "Flat" : cfg.eqPreset;
		boolean vocal = cfg.vocalBoost;
		float[] eq = eqGainsForPreset(preset);
		float bassDb = (float) (20.0 * Math.log10(Math.max(0.25f, eq[0]))) + cfg.eqBassDb;
		float midDb = (float) (20.0 * Math.log10(Math.max(0.25f, eq[1]))) + cfg.eqMidDb;
		float trebleDb = (float) (20.0 * Math.log10(Math.max(0.25f, eq[2]))) + cfg.eqTrebleDb;
		if (vocal) {
			midDb += 3.5f;
			bassDb -= 1.8f;
		}
		bassDb = Math.max(-18.0f, Math.min(18.0f, bassDb));
		midDb = Math.max(-18.0f, Math.min(18.0f, midDb));
		trebleDb = Math.max(-18.0f, Math.min(18.0f, trebleDb));
		if (Float.isNaN(cachedBassDb) || Math.abs(bassDb - cachedBassDb) > 0.05f
				|| Math.abs(midDb - cachedMidDb) > 0.05f || Math.abs(trebleDb - cachedTrebleDb) > 0.05f) {
			cachedBassDb = bassDb;
			cachedMidDb = midDb;
			cachedTrebleDb = trebleDb;
			bqLow.setLowShelf(120.0f, 44100.0f, bassDb);
			bqMid.setPeaking(1600.0f, 44100.0f, 1.1f, midDb);
			bqHigh.setHighShelf(6000.0f, 44100.0f, trebleDb);
		}
		boolean eqActive = Math.abs(bassDb) > 0.1f || Math.abs(midDb) > 0.1f || Math.abs(trebleDb) > 0.1f;

		// Gentle ReplayGain auto-leveling (RMS follower targeting ~0.22 RMS, clamped 0.65x..1.45x)
		double sqSum = 0.0;
		int sCount = 0;
		for (int i = 0; i + 3 < byteCount; i += 16) {
			short ls = (short) ((pcm[i + 1] << 8) | (pcm[i] & 0xFF));
			float s = ls / 32768.0f;
			sqSum += s * s;
			sCount++;
		}
		if (sCount > 0) {
			float rms = (float) Math.sqrt(sqSum / sCount);
			if (rms > 0.02f) {
				float desired = Math.max(0.65f, Math.min(1.45f, 0.22f / rms));
				replayGain += (desired - replayGain) * 0.04f;
			}
		}

		float totalL = leftGain * replayGain;
		float totalR = rightGain * replayGain;
		float virtAmt = Math.max(0.0f, Math.min(1.0f, cfg.virtualizer));
		float revAmt = Math.max(0.0f, Math.min(1.0f, cfg.reverb));
		boolean virtActive = virtAmt > 0.01f;
		boolean revActive = revAmt > 0.01f;
		float sideScale = 1.0f + virtAmt * 1.40f;
		float revMix = revAmt * 0.42f;

		for (int i = 0; i + 3 < byteCount; i += 4) {
			short ls = (short) ((pcm[i + 1] << 8) | (pcm[i] & 0xFF));
			short rs = (short) ((pcm[i + 3] << 8) | (pcm[i + 2] & 0xFF));
			float lf = ls / 32768.0f;
			float rf = rs / 32768.0f;
			if (eqActive) {
				lf = bqHigh.processL(bqMid.processL(bqLow.processL(lf)));
				rf = bqHigh.processR(bqMid.processR(bqLow.processR(rf)));
			}
			// Real Mid/Side Stereo Virtualizer 3D
			if (virtActive) {
				float mid = (lf + rf) * 0.5f;
				float side = (lf - rf) * 0.5f * sideScale;
				lf = mid + side;
				rf = mid - side;
			}
			// Real Multi-Tap Damped Stereo Reverb / Echo
			if (revActive) {
				int t1 = (revIdx - 2073 + REVERB_BUF_LEN) % REVERB_BUF_LEN;  // ~47ms
				int t2 = (revIdx - 4817 + REVERB_BUF_LEN) % REVERB_BUF_LEN;  // ~109ms
				int t3 = (revIdx - 7639 + REVERB_BUF_LEN) % REVERB_BUF_LEN;  // ~173ms
				float wetL = (revBufL[t1] * 0.50f + revBufR[t2] * 0.32f + revBufL[t3] * 0.22f);
				float wetR = (revBufR[t1] * 0.50f + revBufL[t2] * 0.32f + revBufR[t3] * 0.22f);
				revLpL += (wetL - revLpL) * 0.35f;
				revLpR += (wetR - revLpR) * 0.35f;
				revBufL[revIdx] = lf + revLpL * 0.38f;
				revBufR[revIdx] = rf + revLpR * 0.38f;
				revIdx = (revIdx + 1) % REVERB_BUF_LEN;
				lf += revLpL * revMix;
				rf += revLpR * revMix;
			}
			lf *= totalL;
			rf *= totalR;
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
