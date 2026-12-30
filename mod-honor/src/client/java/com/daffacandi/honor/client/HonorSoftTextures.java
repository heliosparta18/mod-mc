package com.daffacandi.honor.client;

import com.daffacandi.honor.HonorMod;
import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.Identifier;

/**
 * Cached procedural smooth alpha textures generated once via NativeImage + DynamicTexture.
 * Eliminates blocky stacked fill() rectangles for vignettes, outer banner blooms, and crest halos.
 */
public final class HonorSoftTextures {
	private static final int TEX_SIZE = 128;
	private static final Identifier RADIAL_GLOW_ID = Identifier.fromNamespaceAndPath(HonorMod.MOD_ID, "dynamic/soft_radial_glow");
	private static final Identifier VIGNETTE_ID = Identifier.fromNamespaceAndPath(HonorMod.MOD_ID, "dynamic/soft_vignette");
	private static final Identifier LETTERBOX_TOP_ID = Identifier.fromNamespaceAndPath(HonorMod.MOD_ID, "dynamic/soft_letterbox_top");
	private static final Identifier LETTERBOX_BOT_ID = Identifier.fromNamespaceAndPath(HonorMod.MOD_ID, "dynamic/soft_letterbox_bot");
	private static DynamicTexture glowTex;
	private static DynamicTexture vigTex;
	private static DynamicTexture topLbTex;
	private static DynamicTexture botLbTex;
	private static boolean registered = false;

	private HonorSoftTextures() {}

	/** Safely releases cached DynamicTextures (e.g. on F3+T reload or disconnect). */
	public static void reset() {
		registered = false;
		closeQuietly(glowTex); glowTex = null;
		closeQuietly(vigTex); vigTex = null;
		closeQuietly(topLbTex); topLbTex = null;
		closeQuietly(botLbTex); botLbTex = null;
	}

	private static void closeQuietly(DynamicTexture tex) {
		if (tex != null) {
			try { tex.close(); } catch (Exception ignored) {}
		}
	}

	private static void ensureRegistered() {
		if (registered) return;
		Minecraft mc = Minecraft.getInstance();
		if (mc.getTextureManager() == null) return;
		registered = true;

		// Smooth circular radial glow (white RGB, smoothstep falloff to alpha 0 at edge)
		NativeImage glowImg = new NativeImage(TEX_SIZE, TEX_SIZE, true);
		float half = (TEX_SIZE - 1) * 0.5f;
		for (int y = 0; y < TEX_SIZE; y++) {
			for (int x = 0; x < TEX_SIZE; x++) {
				float dx = (x - half) / half;
				float dy = (y - half) / half;
				float dist = Math.min(1.0f, (float) Math.sqrt(dx * dx + dy * dy));
				float t = 1.0f - dist;
				float falloff = t * t * (3.0f - 2.0f * t); // smoothstep
				falloff = falloff * falloff; // softer outer tail
				int a = Math.max(0, Math.min(255, Math.round(falloff * 255.0f)));
				glowImg.setPixel(x, y, (a << 24) | 0xFFFFFF);
			}
		}
		glowTex = new DynamicTexture(() -> "honor_soft_radial_glow", glowImg);
		mc.getTextureManager().register(RADIAL_GLOW_ID, glowTex);

		// Smooth radial screen-edge vignette (alpha 0 center, smoothly rising toward edges/corners)
		NativeImage vigImg = new NativeImage(TEX_SIZE, TEX_SIZE, true);
		for (int y = 0; y < TEX_SIZE; y++) {
			for (int x = 0; x < TEX_SIZE; x++) {
				float dx = (x - half) / half;
				float dy = (y - half) / half;
				float dist = Math.min(1.42f, (float) Math.sqrt(dx * dx + dy * dy));
				float edge = Math.max(0.0f, Math.min(1.0f, (dist - 0.35f) / 0.90f));
				float smooth = edge * edge * (3.0f - 2.0f * edge);
				int a = Math.max(0, Math.min(255, Math.round(smooth * 255.0f)));
				vigImg.setPixel(x, y, (a << 24) | 0xFFFFFF);
			}
		}
		vigTex = new DynamicTexture(() -> "honor_soft_vignette", vigImg);
		mc.getTextureManager().register(VIGNETTE_ID, vigTex);

		// Smooth linear letterbox gradients (top & bottom, zero stepped fill rectangles)
		int lbH = 64;
		NativeImage topImg = new NativeImage(8, lbH, true);
		NativeImage botImg = new NativeImage(8, lbH, true);
		for (int y = 0; y < lbH; y++) {
			float t = 1.0f - (y / (float) (lbH - 1));
			int aTop = Math.max(0, Math.min(255, Math.round(t * t * 255.0f)));
			int aBot = Math.max(0, Math.min(255, Math.round((1.0f - t) * (1.0f - t) * 255.0f)));
			for (int x = 0; x < 8; x++) {
				topImg.setPixel(x, y, (aTop << 24) | 0x050508);
				botImg.setPixel(x, y, (aBot << 24) | 0x050508);
			}
		}
		topLbTex = new DynamicTexture(() -> "honor_soft_letterbox_top", topImg);
		botLbTex = new DynamicTexture(() -> "honor_soft_letterbox_bot", botImg);
		mc.getTextureManager().register(LETTERBOX_TOP_ID, topLbTex);
		mc.getTextureManager().register(LETTERBOX_BOT_ID, botLbTex);
	}

	/** Draws smooth cinematic top & bottom letterbox shadow bars using cached NativeImage gradients. */
	public static void drawLetterbox(GuiGraphics g, int heightPx, float alpha) {
		int a = Math.max(0, Math.min(255, Math.round(alpha * 155.0f)));
		if (a <= 1 || heightPx <= 0) return;
		ensureRegistered();
		int w = g.guiWidth();
		int h = g.guiHeight();
		int tint = (a << 24) | 0xFFFFFF;
		g.blit(RenderPipelines.GUI_TEXTURED, LETTERBOX_TOP_ID, 0, 0, 0.0f, 0.0f, w, heightPx, w, heightPx, tint);
		g.blit(RenderPipelines.GUI_TEXTURED, LETTERBOX_BOT_ID, 0, h - heightPx, 0.0f, 0.0f, w, heightPx, w, heightPx, tint);
	}

	/** Draws a smooth circular/elliptical radial glow centered exactly at (cx, cy). */
	public static void drawRadialGlow(GuiGraphics g, float cx, float cy, float radiusX, float radiusY, int argb) {
		int a = (argb >>> 24) & 0xFF;
		if (a <= 1 || radiusX <= 1.0f || radiusY <= 1.0f) return;
		ensureRegistered();
		int x = Math.round(cx - radiusX);
		int y = Math.round(cy - radiusY);
		int w = Math.max(2, Math.round(radiusX * 2.0f));
		int h = Math.max(2, Math.round(radiusY * 2.0f));
		g.blit(RenderPipelines.GUI_TEXTURED, RADIAL_GLOW_ID, x, y,
				0.0f, 0.0f, w, h, w, h, argb);
	}

	/** Draws a silky-smooth fullscreen edge vignette with zero stepped rectangles. */
	public static void drawVignette(GuiGraphics g, int rgb, float intensity) {
		if (intensity <= 0.01f) return;
		ensureRegistered();
		int a = Math.max(0, Math.min(255, Math.round(Math.min(1.0f, intensity) * 150.0f)));
		if (a <= 1) return;
		int w = g.guiWidth();
		int h = g.guiHeight();
		g.blit(RenderPipelines.GUI_TEXTURED, VIGNETTE_ID, 0, 0,
				0.0f, 0.0f, w, h, w, h, (a << 24) | (rgb & 0xFFFFFF));
	}
}
