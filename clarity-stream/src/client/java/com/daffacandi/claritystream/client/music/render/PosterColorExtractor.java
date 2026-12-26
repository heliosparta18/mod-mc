package com.daffacandi.claritystream.client.music.render;

import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.AbstractTexture;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.Identifier;
import org.jetbrains.annotations.Nullable;

import java.awt.Color;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Asynchronously extracts a vibrant dominant solid color from the active track cover.
 * Falls back to solid white (0xFFFFFF) when missing or still decoding.
 */
public final class PosterColorExtractor {
	public static final int FALLBACK_WHITE = 0xFFFFFF;
	private static final Map<Identifier, Integer> CACHE = new ConcurrentHashMap<>();
	private static final Set<Identifier> IN_FLIGHT = ConcurrentHashMap.newKeySet();
	private static final ExecutorService EXEC = Executors.newSingleThreadExecutor(r -> {
		Thread t = new Thread(r, "clarity-poster-color");
		t.setDaemon(true);
		return t;
	});

	private PosterColorExtractor() {}

	public static int getDominantRgb(@Nullable Identifier texId) {
		if (texId == null) {
			return FALLBACK_WHITE;
		}
		Integer cached = CACHE.get(texId);
		if (cached != null) {
			return cached;
		}
		if (!IN_FLIGHT.add(texId)) {
			return FALLBACK_WHITE;
		}

		// Snapshot NativeImage pixels on render thread (fast sub-sampled read), score off-thread
		try {
			AbstractTexture tex = Minecraft.getInstance().getTextureManager().getTexture(texId);
			if (tex instanceof DynamicTexture dyn && dyn.getPixels() != null) {
				var img = dyn.getPixels();
				int w = img.getWidth();
				int h = img.getHeight();
				int stepX = Math.max(1, w / 16);
				int stepY = Math.max(1, h / 16);
				int[] samples = new int[16 * 16];
				int count = 0;
				for (int y = 0; y < h && count < samples.length; y += stepY) {
					for (int x = 0; x < w && count < samples.length; x += stepX) {
						samples[count++] = img.getPixel(x, y);
					}
				}
				final int sampleCount = count;
				EXEC.execute(() -> {
					try {
						CACHE.put(texId, pickVibrantRgb(samples, sampleCount));
					} finally {
						IN_FLIGHT.remove(texId);
					}
				});
				return FALLBACK_WHITE;
			}
		} catch (Throwable ignored) {
		}
		IN_FLIGHT.remove(texId);
		return FALLBACK_WHITE;
	}

	public static void shutdown() {
		CACHE.clear();
		IN_FLIGHT.clear();
		EXEC.shutdownNow();
	}

	private static int pickVibrantRgb(int[] abgrSamples, int count) {
		float bestScore = -1.0f;
		int bestRgb = FALLBACK_WHITE;
		float[] hsb = new float[3];
		for (int i = 0; i < count; i++) {
			int px = abgrSamples[i];
			int a = (px >>> 24) & 0xFF;
			if (a < 180) continue;
			// NativeImage.getPixel(x, y) in MC 1.21.11 returns 0xAARRGGBB (ARGB)
			int r = (px >>> 16) & 0xFF;
			int g = (px >>> 8) & 0xFF;
			int b = px & 0xFF;
			Color.RGBtoHSB(r, g, b, hsb);
			float sat = hsb[1];
			float bri = hsb[2];
			if (bri < 0.20f || bri > 0.96f || sat < 0.22f) continue;
			float score = sat * 0.72f + (1.0f - Math.abs(bri - 0.65f)) * 0.28f;
			if (score > bestScore) {
				bestScore = score;
				bestRgb = (r << 16) | (g << 8) | b;
			}
		}
		if (bestScore < 0.0f) {
			return FALLBACK_WHITE;
		}
		// Keep dominant color lively and readable against dark glass
		Color.RGBtoHSB((bestRgb >>> 16) & 0xFF, (bestRgb >>> 8) & 0xFF, bestRgb & 0xFF, hsb);
		return Color.HSBtoRGB(hsb[0], Math.max(0.45f, Math.min(0.88f, hsb[1])), Math.max(0.68f, Math.min(0.95f, hsb[2]))) & 0x00FFFFFF;
	}
}
