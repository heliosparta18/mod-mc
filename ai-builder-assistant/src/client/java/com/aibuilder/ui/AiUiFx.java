package com.aibuilder.ui;

import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.Identifier;

import java.util.HashMap;
import java.util.Map;

/**
 * Anti-aliased SDF rounded rectangles & borders via cached NativeImage 9-slice DynamicTextures,
 * plus soft procedural corner glow, hover sheen, and backdrop vignette.
 * Zero stacked fill() glows. Safe cleanup() for disconnect / F3+T reload.
 */
public final class AiUiFx {
	private static final Identifier CORNER_GLOW_ID = Identifier.fromNamespaceAndPath("ai-builder-assistant", "dynamic/corner_glow");
	private static final Identifier HOVER_SHEEN_ID = Identifier.fromNamespaceAndPath("ai-builder-assistant", "dynamic/hover_sheen");
	private static final Identifier VIGNETTE_ID = Identifier.fromNamespaceAndPath("ai-builder-assistant", "dynamic/vignette");

	private record RoundedTex(Identifier fillId, Identifier borderId, DynamicTexture fillTex, DynamicTexture borderTex, int texSize, int radius) {}

	private static DynamicTexture cornerTex;
	private static DynamicTexture sheenTex;
	private static DynamicTexture vigTex;
	private static boolean fxRegistered = false;
	private static final Map<Integer, RoundedTex> ROUNDED_CACHE = new HashMap<>();

	private AiUiFx() {}

	private static void ensureFx() {
		if (fxRegistered) return;
		Minecraft mc = Minecraft.getInstance();
		if (mc.getTextureManager() == null) return;
		fxRegistered = true;

		int s = 96;
		float half = (s - 1) * 0.5f;
		NativeImage glowImg = new NativeImage(s, s, true);
		NativeImage vigImg = new NativeImage(s, s, true);
		NativeImage sheenImg = new NativeImage(s, 32, true);

		for (int y = 0; y < s; y++) {
			for (int x = 0; x < s; x++) {
				float dx = (x - half) / half;
				float dy = (y - half) / half;
				float d = Math.min(1.0f, (float) Math.sqrt(dx * dx + dy * dy));
				float t = 1.0f - d;
				float fall = t * t * (3.0f - 2.0f * t);
				fall *= fall;
				glowImg.setPixel(x, y, (Math.round(fall * 255.0f) << 24) | 0xFFFFFF);

				float d2 = Math.min(1.42f, (float) Math.sqrt(dx * dx + dy * dy));
				float edge = Math.max(0.0f, Math.min(1.0f, (d2 - 0.42f) / 0.90f));
				float vSmooth = edge * edge * (3.0f - 2.0f * edge);
				vigImg.setPixel(x, y, (Math.round(vSmooth * 255.0f) << 24) | 0x000000);
			}
		}
		for (int y = 0; y < 32; y++) {
			float ny = 1.0f - Math.abs((y - 15.5f) / 15.5f);
			for (int x = 0; x < s; x++) {
				float nx = 1.0f - Math.abs((x - half) / half);
				int a = Math.round(nx * nx * ny * 255.0f);
				sheenImg.setPixel(x, y, (a << 24) | 0xFFFFFF);
			}
		}

		cornerTex = new DynamicTexture(() -> "aibuilder_corner_glow", glowImg);
		vigTex = new DynamicTexture(() -> "aibuilder_vignette", vigImg);
		sheenTex = new DynamicTexture(() -> "aibuilder_hover_sheen", sheenImg);
		mc.getTextureManager().register(CORNER_GLOW_ID, cornerTex);
		mc.getTextureManager().register(VIGNETTE_ID, vigTex);
		mc.getTextureManager().register(HOVER_SHEEN_ID, sheenTex);
	}

	private static RoundedTex getRoundedTex(int radius) {
		int r = Math.max(2, Math.min(16, radius));
		RoundedTex cached = ROUNDED_CACHE.get(r);
		if (cached != null) return cached;

		Minecraft mc = Minecraft.getInstance();
		int sz = r * 2 + 4; // 4px stretchable center band
		float half = (sz - 1) * 0.5f;
		float boxHalf = half - 0.5f;

		NativeImage fillImg = new NativeImage(sz, sz, true);
		NativeImage borderImg = new NativeImage(sz, sz, true);

		for (int y = 0; y < sz; y++) {
			for (int x = 0; x < sz; x++) {
				float qx = Math.abs(x - half) - (boxHalf - r);
				float qy = Math.abs(y - half) - (boxHalf - r);
				float ox = Math.max(qx, 0.0f);
				float oy = Math.max(qy, 0.0f);
				float sdf = (float) Math.sqrt(ox * ox + oy * oy) + Math.min(Math.max(qx, qy), 0.0f) - r;

				// Smooth 1px anti-aliased fill coverage
				float fillCov = Math.max(0.0f, Math.min(1.0f, 0.5f - sdf));
				int fa = Math.round(fillCov * 255.0f);
				fillImg.setPixel(x, y, (fa << 24) | 0xFFFFFF);

				// Smooth 1px anti-aliased stroke centered on boundary [-1.0, 0.0]
				float inner = Math.max(0.0f, Math.min(1.0f, 0.5f - (sdf + 1.0f)));
				float bCov = Math.max(0.0f, fillCov - inner);
				int ba = Math.round(Math.min(1.0f, bCov * 1.15f) * 255.0f);
				borderImg.setPixel(x, y, (ba << 24) | 0xFFFFFF);
			}
		}

		Identifier fillId = Identifier.fromNamespaceAndPath("ai-builder-assistant", "dynamic/rr_fill_" + r);
		Identifier borderId = Identifier.fromNamespaceAndPath("ai-builder-assistant", "dynamic/rr_border_" + r);
		DynamicTexture fillTex = new DynamicTexture(() -> "aibuilder_rr_fill_" + r, fillImg);
		DynamicTexture borderTex = new DynamicTexture(() -> "aibuilder_rr_border_" + r, borderImg);
		mc.getTextureManager().register(fillId, fillTex);
		mc.getTextureManager().register(borderId, borderTex);

		RoundedTex rt = new RoundedTex(fillId, borderId, fillTex, borderTex, sz, r);
		ROUNDED_CACHE.put(r, rt);
		return rt;
	}

	public static void cleanup() {
		fxRegistered = false;
		if (cornerTex != null) { try { cornerTex.close(); } catch (Exception ignored) {} cornerTex = null; }
		if (sheenTex != null) { try { sheenTex.close(); } catch (Exception ignored) {} sheenTex = null; }
		if (vigTex != null) { try { vigTex.close(); } catch (Exception ignored) {} vigTex = null; }
		for (RoundedTex rt : ROUNDED_CACHE.values()) {
			try { rt.fillTex.close(); } catch (Exception ignored) {}
			try { rt.borderTex.close(); } catch (Exception ignored) {}
		}
		ROUNDED_CACHE.clear();
	}

	public static void drawRoundedRect(GuiGraphics g, int x, int y, int w, int h, int radius, int fillArgb) {
		if (w <= 0 || h <= 0 || ((fillArgb >>> 24) & 0xFF) <= 1) return;
		int r = Math.min(radius, Math.min(w, h) / 2);
		if (r <= 1) {
			g.fill(x, y, x + w, y + h, fillArgb);
			return;
		}
		RoundedTex rt = getRoundedTex(r);
		blit9Slice(g, rt.fillId, rt.texSize, r, x, y, w, h, fillArgb);
	}

	public static void drawRoundedBorder(GuiGraphics g, int x, int y, int w, int h, int radius, int borderArgb) {
		if (w <= 0 || h <= 0 || ((borderArgb >>> 24) & 0xFF) <= 1) return;
		int r = Math.min(radius, Math.min(w, h) / 2);
		if (r <= 1) {
			g.fill(x, y, x + w, y + 1, borderArgb);
			g.fill(x, y + h - 1, x + w, y + h, borderArgb);
			g.fill(x, y, x + 1, y + h, borderArgb);
			g.fill(x + w - 1, y, x + w, y + h, borderArgb);
			return;
		}
		RoundedTex rt = getRoundedTex(r);
		blit9Slice(g, rt.borderId, rt.texSize, r, x, y, w, h, borderArgb);
	}

	public static void drawGlassPanel(GuiGraphics g, int x, int y, int w, int h, int bg, int border) {
		drawGlassPanel(g, x, y, w, h, 8, bg, border);
	}

	public static void drawGlassPanel(GuiGraphics g, int x, int y, int w, int h, int radius, int bg, int border) {
		drawRoundedRect(g, x, y, w, h, radius, bg);
		drawRoundedBorder(g, x, y, w, h, radius, border);
	}

	private static void blit9Slice(GuiGraphics g, Identifier id, int sz, int r, int x, int y, int w, int h, int argb) {
		int c = Math.min(r, Math.min(w, h) / 2);
		int cw = Math.max(0, w - c * 2);
		int ch = Math.max(0, h - c * 2);
		int center = sz - r * 2;
		int srcRight = sz - r;

		// 4 corners
		g.blit(RenderPipelines.GUI_TEXTURED, id, x, y, 0, 0, c, c, r, r, sz, sz, argb);
		g.blit(RenderPipelines.GUI_TEXTURED, id, x + w - c, y, srcRight, 0, c, c, r, r, sz, sz, argb);
		g.blit(RenderPipelines.GUI_TEXTURED, id, x, y + h - c, 0, srcRight, c, c, r, r, sz, sz, argb);
		g.blit(RenderPipelines.GUI_TEXTURED, id, x + w - c, y + h - c, srcRight, srcRight, c, c, r, r, sz, sz, argb);
		// Edges
		if (cw > 0) {
			g.blit(RenderPipelines.GUI_TEXTURED, id, x + c, y, r, 0, cw, c, center, r, sz, sz, argb);
			g.blit(RenderPipelines.GUI_TEXTURED, id, x + c, y + h - c, r, srcRight, cw, c, center, r, sz, sz, argb);
		}
		if (ch > 0) {
			g.blit(RenderPipelines.GUI_TEXTURED, id, x, y + c, 0, r, c, ch, r, center, sz, sz, argb);
			g.blit(RenderPipelines.GUI_TEXTURED, id, x + w - c, y + c, srcRight, r, c, ch, r, center, sz, sz, argb);
		}
		// Center
		if (cw > 0 && ch > 0) {
			g.blit(RenderPipelines.GUI_TEXTURED, id, x + c, y + c, r, r, cw, ch, center, center, sz, sz, argb);
		}
	}

	public static void drawVignette(GuiGraphics g, float alpha) {
		if (!AiUiConfig.get().fxEnabled) return;
		int a = Math.max(0, Math.min(255, Math.round(alpha * 130.0f)));
		if (a <= 1) return;
		ensureFx();
		g.blit(RenderPipelines.GUI_TEXTURED, VIGNETTE_ID, 0, 0, 0.0f, 0.0f, g.guiWidth(), g.guiHeight(), g.guiWidth(), g.guiHeight(), (a << 24) | 0xFFFFFF);
	}

	public static void drawCornerGlow(GuiGraphics g, int cx, int cy, int r, int argb) {
		if (!AiUiConfig.get().fxEnabled) return;
		if (((argb >>> 24) & 0xFF) <= 1 || r <= 1) return;
		ensureFx();
		g.blit(RenderPipelines.GUI_TEXTURED, CORNER_GLOW_ID, cx - r, cy - r, 0.0f, 0.0f, r * 2, r * 2, r * 2, r * 2, argb);
	}

	public static void drawHoverSheen(GuiGraphics g, int x, int y, int w, int h, int argb) {
		if (((argb >>> 24) & 0xFF) <= 1 || w <= 2 || h <= 2) return;
		ensureFx();
		g.blit(RenderPipelines.GUI_TEXTURED, HOVER_SHEEN_ID, x, y, 0.0f, 0.0f, w, h, w, h, argb);
	}
}
