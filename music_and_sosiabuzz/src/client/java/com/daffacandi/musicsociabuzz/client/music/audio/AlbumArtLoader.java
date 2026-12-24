package com.daffacandi.musicsociabuzz.client.music.audio;

import com.daffacandi.musicsociabuzz.MusicSociaBuzzMod;
import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.Identifier;
import org.jetbrains.annotations.Nullable;

import javax.imageio.ImageIO;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Loads sidecar PNG cover art (<track>.png or cover.png) off-thread,
 * or fetches official album art asynchronously via iTunes Search API when missing.
 */
public final class AlbumArtLoader implements AutoCloseable {
	private static final Identifier ART_ID = MusicSociaBuzzMod.id("music/active_album_art");
	private static final Gson GSON = new Gson();

	private final HttpClient http = HttpClient.newBuilder()
			.connectTimeout(Duration.ofSeconds(4))
			.build();
	private final ExecutorService remoteExecutor = Executors.newFixedThreadPool(2, r -> {
		Thread t = new Thread(r, "Clarity-Art-Fetcher");
		t.setDaemon(true);
		return t;
	});
	private final Map<Path, byte[]> remoteCache = new ConcurrentHashMap<>();
	private final Map<Path, Boolean> inFlight = new ConcurrentHashMap<>();
	private final Map<Path, Identifier> thumbReady = new ConcurrentHashMap<>();
	private final Map<Path, DynamicTexture> thumbTextures = new ConcurrentHashMap<>();
	private final Map<Path, Boolean> thumbInFlight = new ConcurrentHashMap<>();

	@Nullable
	private Path loadedSource;
	@Nullable
	private DynamicTexture activeTexture;
	private boolean hasRegistered = false;

	@Nullable
	public Identifier getOrRequestThumbnail(Path audioFile) {
		if (audioFile == null) {
			return null;
		}
		Identifier cached = thumbReady.get(audioFile);
		if (cached != null) {
			return cached;
		}
		if (thumbInFlight.putIfAbsent(audioFile, Boolean.TRUE) == null) {
			remoteExecutor.submit(() -> loadThumbnailAsync(audioFile));
		}
		return null;
	}

	private void loadThumbnailAsync(Path audioFile) {
		try {
			byte[] rawImg = null;
			Path sidecar = resolveCoverPath(audioFile);
			if (sidecar != null) {
				rawImg = Files.readAllBytes(sidecar);
			}
			if (rawImg == null) {
				rawImg = extractEmbeddedArtwork(audioFile);
			}
			if (rawImg == null) {
				rawImg = remoteCache.get(audioFile);
				if (rawImg == null) {
					fetchRemoteCover(audioFile);
					rawImg = remoteCache.get(audioFile);
				}
			}
			if (rawImg == null || rawImg.length == 0) {
				return;
			}
			BufferedImage src = ImageIO.read(new ByteArrayInputStream(rawImg));
			if (src == null) {
				return;
			}
			BufferedImage resized = new BufferedImage(64, 64, BufferedImage.TYPE_INT_ARGB);
			Graphics2D g2 = resized.createGraphics();
			g2.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
			g2.drawImage(src, 0, 0, 64, 64, null);
			g2.dispose();
			ByteArrayOutputStream pngOut = new ByteArrayOutputStream();
			ImageIO.write(resized, "png", pngOut);
			NativeImage nativeImg = NativeImage.read(new ByteArrayInputStream(pngOut.toByteArray()));
			String safeKey = Integer.toHexString(audioFile.toString().hashCode());
			Identifier texId = MusicSociaBuzzMod.id("music/local_thumb_" + safeKey);
			Minecraft.getInstance().execute(() -> {
				try {
					DynamicTexture dyn = new DynamicTexture(() -> "clarity_local_thumb_" + safeKey, nativeImg);
					Minecraft.getInstance().getTextureManager().register(texId, dyn);
					thumbTextures.put(audioFile, dyn);
					thumbReady.put(audioFile, texId);
				} catch (Throwable t) {
					nativeImg.close();
				}
			});
		} catch (Throwable ignored) {
		} finally {
			thumbInFlight.remove(audioFile);
		}
	}

	@Nullable
	private static byte[] extractEmbeddedArtwork(Path audioFile) {
		try {
			byte[] head;
			try (InputStream in = Files.newInputStream(audioFile)) {
				head = in.readNBytes(524288);
			}
			if (head.length < 32) {
				return null;
			}
			for (int i = 0; i < head.length - 16; i++) {
				if ((head[i] & 0xFF) == 0xFF && (head[i + 1] & 0xFF) == 0xD8 && (head[i + 2] & 0xFF) == 0xFF) {
					for (int j = i + 4; j < head.length - 1; j++) {
						if ((head[j] & 0xFF) == 0xFF && (head[j + 1] & 0xFF) == 0xD9) {
							int len = (j + 2) - i;
							if (len > 256) {
								byte[] out = new byte[len];
								System.arraycopy(head, i, out, 0, len);
								return out;
							}
						}
					}
				} else if ((head[i] & 0xFF) == 0x89 && head[i + 1] == 0x50 && head[i + 2] == 0x4E && head[i + 3] == 0x47
						&& head[i + 4] == 0x0D && head[i + 5] == 0x0A && head[i + 6] == 0x1A && head[i + 7] == 0x0A) {
					for (int j = i + 8; j < head.length - 8; j++) {
						if (head[j] == 0x49 && head[j + 1] == 0x45 && head[j + 2] == 0x4E && head[j + 3] == 0x44) {
							int len = (j + 8) - i;
							if (len > 256) {
								byte[] out = new byte[len];
								System.arraycopy(head, i, out, 0, len);
								return out;
							}
						}
					}
				}
			}
		} catch (Throwable ignored) {
		}
		return null;
	}

	@Nullable
	public Identifier loadForTrack(Path audioFile) {
		Path candidate = resolveCoverPath(audioFile);
		if (candidate != null) {
			if (candidate.equals(loadedSource) && hasRegistered) {
				return ART_ID;
			}
			try {
				byte[] pngBytes = Files.readAllBytes(candidate);
				uploadPng(candidate, pngBytes);
				return ART_ID;
			} catch (Throwable ignored) {
				return null;
			}
		}

		// No sidecar PNG: check cached remote art or fetch asynchronously from iTunes Search API
		byte[] cachedRemote = remoteCache.get(audioFile);
		if (cachedRemote != null) {
			if (cachedRemote.length == 0) {
				clearOnRenderThread();
				return null;
			}
			if (!audioFile.equals(loadedSource) || !hasRegistered) {
				try {
					uploadPng(audioFile, cachedRemote);
				} catch (Throwable ignored) {
					return null;
				}
			}
			return ART_ID;
		}

		clearOnRenderThread();
		if (inFlight.putIfAbsent(audioFile, Boolean.TRUE) == null) {
			remoteExecutor.submit(() -> fetchRemoteCover(audioFile));
		}
		return null;
	}

	private void fetchRemoteCover(Path audioFile) {
		try {
			String stem = stripExtension(audioFile.getFileName().toString());
			String query = stem.replaceAll("\\[[^\\]]*]", "")
					.replaceAll("\\((Official|Lyrics|Lyric|Audio|Video)[^)]*\\)", "")
					.replace("wwd.mp3juice.blog -", "")
					.trim();
			if (query.isEmpty()) {
				remoteCache.put(audioFile, new byte[0]);
				return;
			}

			String apiUrl = "https://itunes.apple.com/search?term="
					+ URLEncoder.encode(query, StandardCharsets.UTF_8)
					+ "&media=music&limit=1";
			HttpRequest req = HttpRequest.newBuilder(URI.create(apiUrl))
					.timeout(Duration.ofSeconds(5))
					.GET()
					.build();
			HttpResponse<String> resp = http.send(req, HttpResponse.BodyHandlers.ofString());
			if (resp.statusCode() != 200) {
				remoteCache.put(audioFile, new byte[0]);
				return;
			}

			JsonObject root = GSON.fromJson(resp.body(), JsonObject.class);
			if (root == null || !root.has("results")) {
				remoteCache.put(audioFile, new byte[0]);
				return;
			}
			JsonArray arr = root.getAsJsonArray("results");
			if (arr.isEmpty()) {
				remoteCache.put(audioFile, new byte[0]);
				return;
			}
			JsonObject first = arr.get(0).getAsJsonObject();
			if (!first.has("artworkUrl100")) {
				remoteCache.put(audioFile, new byte[0]);
				return;
			}
			String artUrl = first.get("artworkUrl100").getAsString().replace("100x100bb", "256x256bb");
			HttpResponse<byte[]> imgResp = http.send(
					HttpRequest.newBuilder(URI.create(artUrl)).timeout(Duration.ofSeconds(5)).GET().build(),
					HttpResponse.BodyHandlers.ofByteArray()
			);
			if (imgResp.statusCode() != 200 || imgResp.body().length == 0) {
				remoteCache.put(audioFile, new byte[0]);
				return;
			}
			BufferedImage buffered = ImageIO.read(new ByteArrayInputStream(imgResp.body()));
			if (buffered == null) {
				remoteCache.put(audioFile, new byte[0]);
				return;
			}
			ByteArrayOutputStream pngOut = new ByteArrayOutputStream();
			ImageIO.write(buffered, "png", pngOut);
			remoteCache.put(audioFile, pngOut.toByteArray());
		} catch (Throwable ignored) {
			remoteCache.put(audioFile, new byte[0]);
		} finally {
			inFlight.remove(audioFile);
		}
	}

	private void uploadPng(Path sourceKey, byte[] pngBytes) throws Exception {
		NativeImage image = NativeImage.read(new ByteArrayInputStream(pngBytes));
		CompletableFuture<Void> upload = new CompletableFuture<>();
		Minecraft.getInstance().execute(() -> {
			try {
				if (activeTexture != null) {
					activeTexture.close();
				}
				activeTexture = new DynamicTexture(() -> "clarity_album_art", image);
				Minecraft.getInstance().getTextureManager().register(ART_ID, activeTexture);
				hasRegistered = true;
				loadedSource = sourceKey;
				upload.complete(null);
			} catch (Throwable t) {
				image.close();
				upload.completeExceptionally(t);
			}
		});
		upload.join();
	}

	private void clearOnRenderThread() {
		if (!hasRegistered && activeTexture == null) {
			loadedSource = null;
			return;
		}
		loadedSource = null;
		hasRegistered = false;
		Minecraft.getInstance().execute(() -> {
			if (activeTexture != null) {
				activeTexture.close();
				activeTexture = null;
			}
		});
	}

	private static String stripExtension(String name) {
		int dot = name.lastIndexOf('.');
		return dot > 0 ? name.substring(0, dot) : name;
	}

	@Nullable
	private static Path resolveCoverPath(Path audioFile) {
		String base = stripExtension(audioFile.getFileName().toString());
		Path trackCover = audioFile.resolveSibling(base + ".png");
		if (Files.isRegularFile(trackCover)) {
			return trackCover;
		}
		Path folderCover = audioFile.resolveSibling("cover.png");
		if (Files.isRegularFile(folderCover)) {
			return folderCover;
		}
		return null;
	}

	@Override
	public void close() {
		remoteCache.clear();
		inFlight.clear();
		thumbReady.clear();
		thumbInFlight.clear();
		remoteExecutor.shutdownNow();
		clearOnRenderThread();
		Minecraft.getInstance().execute(() -> {
			for (DynamicTexture tex : thumbTextures.values()) {
				tex.close();
			}
			thumbTextures.clear();
		});
	}
}
