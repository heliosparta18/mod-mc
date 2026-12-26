package com.daffacandi.claritystream.client.music.render;

import com.daffacandi.claritystream.ClarityStreamMod;
import com.daffacandi.claritystream.client.config.GlassConfig;
import com.daffacandi.claritystream.client.render.GlassRenderer;
import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.textures.FilterMode;
import com.mojang.blaze3d.textures.GpuTextureView;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.blaze3d.vertex.VertexFormat;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.navigation.ScreenRectangle;
import net.minecraft.client.gui.render.TextureSetup;
import net.minecraft.client.gui.render.state.GuiElementRenderState;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.renderer.texture.AbstractTexture;
import net.minecraft.resources.Identifier;
import org.jetbrains.annotations.Nullable;
import org.joml.Matrix3x2f;

/**
 * Liquid Glass renderer bridge for the Integrated Music Player.
 * Reuses GlassRenderer's backdrop/SDF pipeline, adds Iris-safe fallback,
 * zero-GC adaptive palette calculation, and rounded album art rendering.
 */
public final class MusicGlassRenderer implements AutoCloseable {
	private static final RenderPipeline ROUNDED_ART_PIPELINE = RenderPipelines.register(
			RenderPipeline.builder(RenderPipelines.GUI_TEXTURED_SNIPPET)
					.withLocation(ClarityStreamMod.id("pipeline/music_rounded_art"))
					.withVertexShader(ClarityStreamMod.id("core/rounded_art"))
					.withFragmentShader(ClarityStreamMod.id("core/rounded_art"))
					.withVertexFormat(DefaultVertexFormat.POSITION_COLOR_TEX_LIGHTMAP, VertexFormat.Mode.QUADS)
					.build()
	);

	private static final boolean IRIS_LOADED = FabricLoader.getInstance().isModLoaded("iris");

	private final AdaptivePalette palette = new AdaptivePalette();


	private long shaderFallbackUntilMs = 0L;
	private boolean isFallbackActive() {
		return System.currentTimeMillis() < shaderFallbackUntilMs;
	}
	private int lastWindowW = -1;
	private int lastWindowH = -1;

	@Nullable
	private Identifier activeArtLocation;
	@Nullable
	private GpuTextureView cachedArtView;

	public void beginFrame(GuiGraphics g, GlassConfig cfg) {
		beginFrame(g, cfg, true);
	}

	public void beginFrame(GuiGraphics g, GlassConfig cfg, boolean applyScreenBlur) {
		Minecraft mc = Minecraft.getInstance();
		int w = mc.getWindow().getWidth();
		int h = mc.getWindow().getHeight();
		if (w != lastWindowW || h != lastWindowH) {
			lastWindowW = w;
			lastWindowH = h;
		}

		updateAdaptivePalette(cfg);

		if (!shouldUseBlur(cfg)) {
			return;
		}
		try {
			GlassRenderer.captureBackdrop();
			if (applyScreenBlur) {
				GlassRenderer.applyBlur(g, cfg);
			}
		} catch (Throwable t) {
			shaderFallbackUntilMs = System.currentTimeMillis() + 5000L;
		}
	}

	public void renderPanel(GuiGraphics g, int x, int y, int w, int h, float alpha, float radius, GlassConfig cfg) {
		if (alpha <= 0.005f || w <= 0 || h <= 0) {
			return;
		}
		if (isFallbackActive() || com.daffacandi.claritystream.client.music.core.MusicConfig.get().performanceMode || isIrisShaderPackActive()) {
			int bg = applyAlpha(palette.fallbackPanelArgb, alpha);
			int rim = applyAlpha(0x55FFFFFF, alpha);
			GlassRenderer.renderGlassPanelWithColor(g, x, y, w, h, radius, bg, 0.55f * alpha);
			g.fill(x + 2, y, x + w - 2, y + 1, rim);
			return;
		}
		GlassRenderer.renderGlassPanel(g, x, y, w, h, cfg, alpha, radius);
	}

	public void renderAlbumArt(GuiGraphics g, @Nullable Identifier artTex, int x, int y, int size, float radius, float alpha) {
		renderRoundedTexture(g, artTex, x, y, size, size, radius, alpha);
	}

	public void renderRoundedTexture(GuiGraphics g, @Nullable Identifier texId, int x, int y, int w, int h, float radius, float alpha) {
		if (w <= 0 || h <= 0 || alpha <= 0.005f) {
			return;
		}
		GpuTextureView view = resolveArtView(texId);
		if (view == null || isFallbackActive()) {
			int placeholderBg = applyAlpha(0x661E2430, alpha);
			GlassRenderer.renderGlassPanelWithColor(g, x, y, w, h, radius, placeholderBg, 0.35f * alpha);
			int noteCol = applyAlpha(0xAA94A3B8, alpha);
			int cx = x + w / 2;
			int cy = y + h / 2;
			if (w >= 14 && h >= 14) {
				g.fill(cx - 2, cy - 3, cx - 1, cy + 3, noteCol);
				g.fill(cx + 2, cy - 4, cx + 3, cy + 2, noteCol);
				g.fill(cx - 2, cy - 4, cx + 3, cy - 3, noteCol);
				g.fill(cx - 4, cy + 1, cx - 1, cy + 3, noteCol);
				g.fill(cx, cy, cx + 3, cy + 2, noteCol);
			}
			return;
		}

		// Normalized values fit safely inside signed 16-bit short UV2 (never overflow at any guiScale)
		float minDim = Math.max(1.0f, Math.min(w, h));
		int u2 = Math.max(0, Math.min(5000, Math.round(Math.min(0.5f, radius / minDim) * 10000.0f)));
		int v2 = Math.max(100, Math.min(10000, Math.round((w / Math.max(1.0f, (float) h)) * 1000.0f)));
		int tint = (Math.round(alpha * 255.0f) << 24) | 0xFFFFFF;

		final Matrix3x2f poseCopy = new Matrix3x2f(g.pose());
		ScreenRectangle scissor = g.scissorStack.peek();
		float bx0 = Math.min(Math.min(transformX(poseCopy, x, y), transformX(poseCopy, x + w, y)),
				Math.min(transformX(poseCopy, x, y + h), transformX(poseCopy, x + w, y + h)));
		float bx1 = Math.max(Math.max(transformX(poseCopy, x, y), transformX(poseCopy, x + w, y)),
				Math.max(transformX(poseCopy, x, y + h), transformX(poseCopy, x + w, y + h)));
		float by0 = Math.min(Math.min(transformY(poseCopy, x, y), transformY(poseCopy, x + w, y)),
				Math.min(transformY(poseCopy, x, y + h), transformY(poseCopy, x + w, y + h)));
		float by1 = Math.max(Math.max(transformY(poseCopy, x, y), transformY(poseCopy, x + w, y)),
				Math.max(transformY(poseCopy, x, y + h), transformY(poseCopy, x + w, y + h)));
		ScreenRectangle bounds = new ScreenRectangle(
				(int) Math.floor(bx0), (int) Math.floor(by0),
				Math.max(1, (int) Math.ceil(bx1 - bx0)), Math.max(1, (int) Math.ceil(by1 - by0)));
		TextureSetup tex = TextureSetup.singleTexture(
				view,
				RenderSystem.getSamplerCache().getClampToEdge(FilterMode.LINEAR)
		);

		final float fx = x;
		final float fy = y;
		final float fw = w;
		final float fh = h;
		g.guiRenderState.submitGuiElement(new GuiElementRenderState() {
			@Override
			public void buildVertices(VertexConsumer vc) {
				vc.addVertexWith2DPose(poseCopy, fx, fy).setColor(tint).setUv(0.0f, 0.0f).setUv2(u2, v2);
				vc.addVertexWith2DPose(poseCopy, fx, fy + fh).setColor(tint).setUv(0.0f, 1.0f).setUv2(u2, v2);
				vc.addVertexWith2DPose(poseCopy, fx + fw, fy + fh).setColor(tint).setUv(1.0f, 1.0f).setUv2(u2, v2);
				vc.addVertexWith2DPose(poseCopy, fx + fw, fy).setColor(tint).setUv(1.0f, 0.0f).setUv2(u2, v2);
			}

			@Override
			public RenderPipeline pipeline() {
				return ROUNDED_ART_PIPELINE;
			}

			@Override
			public TextureSetup textureSetup() {
				return tex;
			}

			@Override
			public @Nullable ScreenRectangle scissorArea() {
				return scissor;
			}

			@Override
			public ScreenRectangle bounds() {
				return bounds;
			}
		});
	}

	public void renderProgressBar(GuiGraphics g, int x, int y, int w, int h, float progress, float alpha) {
		if (w <= 0 || h <= 0 || alpha <= 0.005f) {
			return;
		}
		float clamped = Math.max(0.0f, Math.min(1.0f, progress));
		float r = h * 0.5f;
		int trackColor = applyAlpha(palette.trackBgArgb, alpha);
		int fillColor = applyAlpha(palette.accentArgb, alpha);

		GlassRenderer.renderGlassPanelWithColor(g, x, y, w, h, r, trackColor, 0.0f);
		int fillW = Math.round(w * clamped);
		if (fillW > 0) {
			GlassRenderer.renderGlassPanelWithColor(g, x, y, Math.max(h, Math.min(w, fillW)), h, r, fillColor, 0.25f * alpha);
		}
	}

	public void renderVinylDisc(GuiGraphics g, @Nullable Identifier artTex, int x, int y, int size, float angleRad, float alpha) {
		if (size <= 0 || alpha <= 0.005f) {
			return;
		}
		float cx = x + size * 0.5f;
		float cy = y + size * 0.5f;
		float outerR = size * 0.5f;

		g.pose().pushMatrix();
		g.pose().translate(cx, cy);
		g.pose().rotate(angleRad);
		g.pose().translate(-cx, -cy);

		int vinylOuter = applyAlpha(0xD812161E, alpha);
		GlassRenderer.renderGlassPanelWithColor(g, x, y, size, size, outerR, vinylOuter, 0.65f * alpha);

		int grooveSize = Math.max(8, size - 6);
		int grooveOff = (size - grooveSize) / 2;
		int grooveCol = applyAlpha(0x44FFFFFF, alpha);
		GlassRenderer.renderGlassPanelWithColor(g, x + grooveOff, y + grooveOff, grooveSize, grooveSize,
				grooveSize * 0.5f, grooveCol, 0.25f * alpha);

		int artSize = Math.max(8, size - 10);
		int artOff = (size - artSize) / 2;
		if (artTex != null) {
			renderAlbumArt(g, artTex, x + artOff, y + artOff, artSize, artSize * 0.5f, alpha);
		} else {
			int labelCol = applyAlpha(palette.accentArgb, alpha * 0.85f);
			GlassRenderer.renderGlassPanelWithColor(g, x + artOff, y + artOff, artSize, artSize,
					artSize * 0.5f, labelCol, 0.35f * alpha);
			// Small rotation marker dot so vinyl spin is visibly clear even without cover art
			int dotCol = applyAlpha(0xEEFFFFFF, alpha);
			GlassRenderer.renderGlassPanelWithColor(g, x + artOff + artSize / 2 - 1, y + artOff + 2, 3, 3, 1.5f, dotCol, 0.0f);
		}

		int spindleSize = Math.max(4, size / 6);
		int spindleOff = (size - spindleSize) / 2;
		int spindleCol = applyAlpha(0xEE0C0F14, alpha);
		GlassRenderer.renderGlassPanelWithColor(g, x + spindleOff, y + spindleOff, spindleSize, spindleSize,
				spindleSize * 0.5f, spindleCol, 0.55f * alpha);

		g.pose().popMatrix();
	}

	public void renderWaveBars(GuiGraphics g, int x, int y, int w, int h, float[] levels, float alpha) {
		if (w <= 0 || h <= 0 || alpha <= 0.005f || levels.length == 0) {
			return;
		}
		int count = levels.length;
		int gap = 2;
		int barW = Math.max(2, (w - gap * (count - 1)) / count);
		int baseColor = applyAlpha(palette.accentArgb, alpha * 0.92f);
		int peakColor = applyAlpha(0xFFF8FAFC, alpha * 0.85f);

		for (int i = 0; i < count; i++) {
			float level = Math.max(0.08f, Math.min(1.0f, levels[i]));
			int barH = Math.max(2, Math.round(h * level));
			int bx = x + i * (barW + gap);
			int by = y + (h - barH);
			int col = level > 0.72f ? peakColor : baseColor;
			GlassRenderer.renderGlassPanelWithColor(g, bx, by, barW, barH, barW * 0.5f, col, 0.15f * alpha);
		}
	}

	public AdaptivePalette palette() {
		return palette;
	}

	public void onResourceReload() {
		shaderFallbackUntilMs = 0L;
		cachedArtView = null;
		activeArtLocation = null;
	}

	@Override
	public void close() {
		cachedArtView = null;
		activeArtLocation = null;
		lastWindowW = -1;
		lastWindowH = -1;
	}

	private void updateAdaptivePalette(GlassConfig cfg) {
		float envLum = GlassRenderer.sampleEnvironmentLuminance();
		boolean brightEnv = envLum > 0.62f;

		int contrastText = GlassRenderer.getContrastTextColor(cfg);
		if (brightEnv && cfg.darkness < 0.20f) {
			palette.primaryTextArgb = 0xFFF8FAFC;
			palette.secondaryTextArgb = 0xFFD0D7E2;
			palette.fallbackPanelArgb = 0xB8141820;
			palette.trackBgArgb = 0x55FFFFFF;
			palette.accentArgb = 0xFF7DD3FC;
		} else {
			palette.primaryTextArgb = contrastText;
			palette.secondaryTextArgb = (contrastText == 0xFF14161A) ? 0xFF475569 : 0xFFC7D0DC;
			palette.fallbackPanelArgb = 0x9E10141C;
			palette.trackBgArgb = (contrastText == 0xFF14161A) ? 0x330F172A : 0x44FFFFFF;
			palette.accentArgb = 0xFF60A5FA;
		}
	}

	private boolean shouldUseBlur(GlassConfig cfg) {
		return cfg.enabled && cfg.blurRadius > 0.01f
				&& !com.daffacandi.claritystream.client.music.core.MusicConfig.get().performanceMode
				&& !isFallbackActive() && !isIrisShaderPackActive();
	}

	private static boolean isIrisShaderPackActive() {
		if (!IRIS_LOADED) {
			return false;
		}
		// shortcut: avoid hard Iris compile dependency; reflection check only when Iris is present
		try {
			Class<?> apiClass = Class.forName("net.irisshaders.iris.api.v0.IrisApi");
			Object instance = apiClass.getMethod("getInstance").invoke(null);
			return (boolean) apiClass.getMethod("isShaderPackInUse").invoke(instance);
		} catch (Throwable ignored) {
			return false;
		}
	}

	@Nullable
	private GpuTextureView resolveArtView(@Nullable Identifier artTex) {
		if (artTex == null) {
			activeArtLocation = null;
			cachedArtView = null;
			return null;
		}
		if (!artTex.equals(activeArtLocation) || cachedArtView == null) {
			activeArtLocation = artTex;
			AbstractTexture tex = Minecraft.getInstance().getTextureManager().getTexture(artTex);
			cachedArtView = tex.getTextureView();
		}
		return cachedArtView;
	}

	private static float transformX(Matrix3x2f m, float x, float y) {
		return m.m00 * x + m.m10 * y + m.m20;
	}

	private static float transformY(Matrix3x2f m, float x, float y) {
		return m.m01 * x + m.m11 * y + m.m21;
	}

	private static int applyAlpha(int argb, float alpha) {
		int baseA = (argb >>> 24) & 0xFF;
		int scaledA = Math.max(0, Math.min(255, Math.round(baseA * alpha)));
		return (scaledA << 24) | (argb & 0x00FFFFFF);
	}

	public static final class AdaptivePalette {
		public int primaryTextArgb = 0xFFF8FAFC;
		public int secondaryTextArgb = 0xFFD0D7E2;
		public int fallbackPanelArgb = 0x9E10141C;
		public int trackBgArgb = 0x44FFFFFF;
		public int accentArgb = 0xFF60A5FA;
	}
}
