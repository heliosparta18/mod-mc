package com.daffacandi.musicsociabuzz.client.music.audio;

import com.daffacandi.musicsociabuzz.client.music.core.MusicManager;
import com.daffacandi.musicsociabuzz.client.music.core.TrackState;
import com.google.gson.Gson;
import org.jetbrains.annotations.Nullable;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

/**
 * Windows System Media Transport Controls (SMTC) provider.
 * Bridges Spotify, YouTube Music, Apple Music, and browser media sessions
 * using a single persistent background PowerShell WinRT process.
 */
public final class WindowsMediaProvider implements MusicProvider {
	private static final Gson GSON = new Gson();
	private static final boolean IS_WINDOWS = System.getProperty("os.name", "")
			.toLowerCase(Locale.ROOT).contains("win");

	private static final String SMTC_SCRIPT = String.join("\n",
			"$ErrorActionPreference = 'SilentlyContinue'",
			"Add-Type -AssemblyName System.Runtime.WindowsRuntime",
			"$asTask = ([System.WindowsRuntimeSystemExtensions].GetMethods() | Where-Object { $_.Name -eq 'AsTask' -and $_.GetParameters().Count -eq 1 -and $_.GetParameters()[0].ParameterType.Name -eq 'IAsyncOperation`1' })[0]",
			"function Await($op, $type) { $m = $asTask.MakeGenericMethod($type); $t = $m.Invoke($null, @($op)); $t.Wait(); return $t.Result }",
			"$null = [Windows.Media.Control.GlobalSystemMediaTransportControlsSessionManager, Windows.Media.Control, ContentType=WindowsRuntime]",
			"$mgr = Await ([Windows.Media.Control.GlobalSystemMediaTransportControlsSessionManager]::RequestAsync()) ([Windows.Media.Control.GlobalSystemMediaTransportControlsSessionManager])",
			"while ($true) {",
			"  if ([Console]::In.Peek() -ge 0) {",
			"    $cmd = [Console]::In.ReadLine()",
			"    $s = $mgr.GetCurrentSession()",
			"    if ($s -ne $null) {",
			"      if ($cmd -eq 'toggle') { $null = $s.TryTogglePlayPauseAsync() }",
			"      elseif ($cmd -eq 'next') { $null = $s.TrySkipNextAsync() }",
			"      elseif ($cmd -eq 'prev') { $null = $s.TrySkipPreviousAsync() }",
			"      elseif ($cmd -eq 'exit') { break }",
			"    } elseif ($cmd -eq 'exit') { break }",
			"  }",
			"  $s = $mgr.GetCurrentSession()",
			"  if ($s -eq $null) {",
			"    Write-Output '{\"active\":false}'",
			"  } else {",
			"    $props = Await ($s.TryGetMediaPropertiesAsync()) ([Windows.Media.Control.GlobalSystemMediaTransportControlsSessionMediaProperties])",
			"    $pb = $s.GetPlaybackInfo()",
			"    $tl = $s.GetTimelineProperties()",
			"    $playing = ($pb -ne $null -and $pb.PlaybackStatus -eq 'Playing')",
			"    $pos = if ($tl -ne $null) { [long]$tl.Position.TotalMilliseconds } else { 0 }",
			"    $dur = if ($tl -ne $null) { [long]$tl.EndTime.TotalMilliseconds } else { 0 }",
			"    $obj = @{ active = $true; title = $props.Title; artist = $props.Artist; playing = $playing; posMs = $pos; durMs = $dur }",
			"    Write-Output ($obj | ConvertTo-Json -Compress)",
			"  }",
			"  [Console]::Out.Flush()",
			"  Start-Sleep -Milliseconds 500",
			"}"
	);

	private final ExecutorService executor = Executors.newSingleThreadExecutor(r -> {
		Thread t = new Thread(r, "Clarity-SMTC-Bridge");
		t.setDaemon(true);
		return t;
	});
	private final AtomicBoolean running = new AtomicBoolean(false);
	private final float[] syntheticWave = new float[12];

	private volatile Consumer<TrackState> listener = state -> {};
	private volatile boolean sessionActive = false;
	private volatile boolean sessionPlaying = false;
	@Nullable
	private Process process;
	@Nullable
	private BufferedWriter stdinWriter;

	@Override
	public void start(Consumer<TrackState> stateListener) {
		this.listener = stateListener;
		if (!IS_WINDOWS) {
			return;
		}
		if (running.compareAndSet(false, true)) {
			executor.submit(this::runBridgeLoop);
		}
	}

	public boolean isSessionActive() {
		return sessionActive;
	}

	public boolean isSessionPlaying() {
		return sessionPlaying;
	}

	@Override
	public void togglePlayPause() {
		sendCommand("toggle");
	}

	@Override
	public void next() {
		sendCommand("next");
	}

	@Override
	public void previous() {
		sendCommand("prev");
	}

	@Override
	public void seekTo(long positionMs) {
		// shortcut: SMTC WinRT seek omitted; playback controls use toggle/next/prev
	}

	@Override
	public void selectTrack(int index) {
	}

	@Override
	public void setVolume(float volume) {
	}

	@Override
	public void reloadLibrary() {
	}

	@Override
	public void close() {
		running.set(false);
		sessionActive = false;
		sessionPlaying = false;
		sendCommand("exit");
		if (process != null) {
			process.destroyForcibly();
			process = null;
		}
		stdinWriter = null;
		executor.shutdownNow();
	}

	private synchronized void sendCommand(String cmd) {
		if (stdinWriter == null) {
			return;
		}
		try {
			stdinWriter.write(cmd);
			stdinWriter.newLine();
			stdinWriter.flush();
		} catch (Throwable ignored) {
		}
	}

	private void runBridgeLoop() {
		try {
			ProcessBuilder pb = new ProcessBuilder(
					"powershell.exe", "-NoProfile", "-NonInteractive", "-ExecutionPolicy", "Bypass", "-Command", SMTC_SCRIPT
			);
			pb.redirectErrorStream(false);
			process = pb.start();
			stdinWriter = new BufferedWriter(new OutputStreamWriter(process.getOutputStream(), StandardCharsets.UTF_8));
			try (BufferedReader reader = new BufferedReader(
					new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8))) {
				String line;
				long phase = 0L;
				while (running.get() && (line = reader.readLine()) != null) {
					SmtcPayload payload = parseLine(line);
					if (payload == null || !payload.active) {
						sessionActive = false;
						sessionPlaying = false;
						listener.accept(TrackState.EMPTY);
						continue;
					}
					sessionActive = true;
					sessionPlaying = payload.playing;
					String title = (payload.title == null || payload.title.isBlank()) ? "Live Media" : payload.title;
					String artist = (payload.artist == null || payload.artist.isBlank()) ? "Windows Media" : payload.artist;
					String trackId = "smtc:" + title + "|" + artist;

					if (payload.playing) {
						phase++;
						for (int i = 0; i < syntheticWave.length; i++) {
							double v = 0.35 + 0.55 * Math.abs(Math.sin(phase * 0.65 + i * 0.55));
							syntheticWave[i] = (float) Math.min(1.0, v);
						}
						MusicManager.get().updateWaveLevels(syntheticWave);
					} else {
						MusicManager.get().clearWaveLevels();
					}

					listener.accept(new TrackState(
							trackId,
							title,
							artist,
							payload.posMs,
							payload.durMs,
							payload.playing,
							1.0f,
							0,
							1,
							null,
							List.of(new TrackState.TrackSummary(trackId, title, artist, payload.durMs)),
							null
					));
				}
			}
		} catch (Throwable ignored) {
		} finally {
			sessionActive = false;
			sessionPlaying = false;
		}
	}

	@Nullable
	private static SmtcPayload parseLine(String line) {
		if (line == null || !line.startsWith("{")) {
			return null;
		}
		try {
			return GSON.fromJson(line, SmtcPayload.class);
		} catch (Throwable ignored) {
			return null;
		}
	}

	private static final class SmtcPayload {
		boolean active;
		String title;
		String artist;
		boolean playing;
		long posMs;
		long durMs;
	}
}
