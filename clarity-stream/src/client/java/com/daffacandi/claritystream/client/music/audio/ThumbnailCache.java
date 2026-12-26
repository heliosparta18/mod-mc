package com.daffacandi.claritystream.client.music.audio;

import com.daffacandi.claritystream.ClarityStreamMod;
import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.Identifier;
import org.jetbrains.annotations.Nullable;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Downloads and caches remote song thumbnails (e.g. YouTube i.ytimg.com JPEG)
 * as Minecraft DynamicTextures, disposing all native textures on close().
 */
public final class ThumbnailCache implements AutoCloseable {
	private final HttpClient http = HttpClient.newBuilder()
			.connectTimeout(Duration.ofSeconds(4))
			.build();
	private final ExecutorService executor = Executors.newFixedThreadPool(2, r -> {
		Thread t = new Thread(r, "Clarity-Thumb-Loader");
		t.setDaemon(true);
		return t;
	});

	private static final int MAX_LRU = 48;
	private final Map<String, Identifier> ready = Collections.synchronizedMap(new LinkedHashMap<>(MAX_LRU, 0.75f, true) {
		@Override
		protected boolean removeEldestEntry(Map.Entry<String, Identifier> eldest) {
			if (size() > MAX_LRU) {
				Identifier evictedId = eldest.getValue();
				DynamicTexture old = textures.remove(eldest.getKey());
				inFlight.remove(eldest.getKey());
				if (old != null || evictedId != null) {
					Minecraft.getInstance().execute(() -> {
						if (evictedId != null) {
							Minecraft.getInstance().getTextureManager().release(evictedId);
						}
						if (old != null) {
							old.close();
						}
					});
				}
				return true;
			}
			return false;
		}
	});
	private final Map<String, DynamicTexture> textures = new ConcurrentHashMap<>();
	private final Map<String, Boolean> inFlight = new ConcurrentHashMap<>();

	@Nullable
	public Identifier getOrRequest(String id, @Nullable String imageUrl) {
		if (id == null || id.isBlank() || imageUrl == null || imageUrl.isBlank()) {
			return null;
		}
		Identifier cached = ready.get(id);
		if (cached != null) {
			return cached;
		}
		if (inFlight.putIfAbsent(id, Boolean.TRUE) == null) {
			executor.submit(() -> fetchAndRegister(id, imageUrl));
		}
		return null;
	}

	private static final java.nio.file.Path DISK_DIR =
			net.fabricmc.loader.api.FabricLoader.getInstance().getConfigDir().resolve("clarity-music").resolve("thumbs");

	private void fetchAndRegister(String id, String imageUrl) {
		try {
			String safeId = id.toLowerCase().replaceAll("[^a-z0-9_\\-]", "_");
			java.nio.file.Path cachedFile = DISK_DIR.resolve(safeId + ".png");
			byte[] pngBytes = null;

			// 1. Instant disk cache HIT (< 10ms, zero network)
			if (java.nio.file.Files.isRegularFile(cachedFile)) {
				try {
					byte[] disk = java.nio.file.Files.readAllBytes(cachedFile);
					if (disk.length > 64) {
						pngBytes = disk;
					}
				} catch (Throwable ignored) {
				}
			}

			// 2. Network fetch + persist PNG to disk cache
			if (pngBytes == null) {
				HttpRequest req = HttpRequest.newBuilder(URI.create(imageUrl))
						.timeout(Duration.ofSeconds(6))
						.GET()
						.build();
				HttpResponse<byte[]> resp = http.send(req, HttpResponse.BodyHandlers.ofByteArray());
				if (resp.statusCode() != 200 || resp.body().length == 0) {
					return;
				}
				BufferedImage buffered = ImageIO.read(new ByteArrayInputStream(resp.body()));
				if (buffered == null) {
					return;
				}
				ByteArrayOutputStream pngOut = new ByteArrayOutputStream();
				ImageIO.write(buffered, "png", pngOut);
				pngBytes = pngOut.toByteArray();
				try {
					java.nio.file.Files.createDirectories(DISK_DIR);
					java.nio.file.Path tmp = cachedFile.resolveSibling(safeId + ".png.tmp");
					java.nio.file.Files.write(tmp, pngBytes);
					java.nio.file.Files.move(tmp, cachedFile,
							java.nio.file.StandardCopyOption.REPLACE_EXISTING);
				} catch (Throwable ignored) {
				}
			}

			NativeImage nativeImg = NativeImage.read(new ByteArrayInputStream(pngBytes));
			Identifier texId = ClarityStreamMod.id("music/thumb_" + safeId);
			Minecraft.getInstance().execute(() -> {
				try {
					DynamicTexture dyn = new DynamicTexture(() -> "clarity_thumb_" + safeId, nativeImg);
					Minecraft.getInstance().getTextureManager().register(texId, dyn);
					textures.put(id, dyn);
					ready.put(id, texId);
				} catch (Throwable t) {
					nativeImg.close();
				}
			});
		} catch (Throwable ignored) {
		} finally {
			inFlight.remove(id);
		}
	}

	@Override
	public void close() {
		ready.clear();
		inFlight.clear();
		executor.shutdownNow();
		Minecraft.getInstance().execute(() -> {
			for (DynamicTexture tex : textures.values()) {
				tex.close();
			}
			textures.clear();
		});
	}
}
