package com.daffacandi.claritystream.client.render;

import com.daffacandi.claritystream.ClarityStreamMod;
import com.daffacandi.claritystream.client.config.GlassConfig;
import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.systems.GpuDevice;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.textures.FilterMode;
import com.mojang.blaze3d.textures.GpuTexture;
import com.mojang.blaze3d.textures.GpuTextureView;
import com.mojang.blaze3d.textures.TextureFormat;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.blaze3d.vertex.VertexFormat;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.navigation.ScreenRectangle;
import net.minecraft.client.gui.render.TextureSetup;
import net.minecraft.client.gui.render.state.GuiElementRenderState;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.network.chat.Component;
import org.jetbrains.annotations.Nullable;
import org.joml.Matrix3x2f;

import java.util.function.Consumer;

public final class GlassRenderer {
	private static final int ARC_SEGMENTS = 8;
	private static final RenderPipeline LIQUID_GLASS_PIPELINE = RenderPipelines.register(
			RenderPipeline.builder(RenderPipelines.GUI_TEXTURED_SNIPPET)
					.withLocation(ClarityStreamMod.id("pipeline/liquid_glass"))
					.withVertexShader(ClarityStreamMod.id("core/liquid_glass"))
					.withFragmentShader(ClarityStreamMod.id("core/liquid_glass"))
					.withVertexFormat(DefaultVertexFormat.POSITION_COLOR_TEX_LIGHTMAP, VertexFormat.Mode.QUADS)
					.build()
	);
	private static GpuTexture backdropTexture;
	private static GpuTextureView backdropView;
	private static int backdropW;
	private static int backdropH;

	private GlassRenderer() {
	}

	public static void captureBackdrop() {
		Minecraft mc = Minecraft.getInstance();
		RenderTarget main = mc.getMainRenderTarget();
		GpuTexture src = main.getColorTexture();
		if (src == null || main.width <= 0 || main.height <= 0) {
			return;
		}
		GpuDevice device = RenderSystem.getDevice();
		if (backdropTexture == null || backdropW != main.width || backdropH != main.height) {
			if (backdropView != null) {
				backdropView.close();
			}
			if (backdropTexture != null) {
				backdropTexture.close();
			}
			backdropW = main.width;
			backdropH = main.height;
			backdropTexture = device.createTexture(
					"liquidglass_backdrop",
					GpuTexture.USAGE_COPY_DST | GpuTexture.USAGE_TEXTURE_BINDING,
					TextureFormat.RGBA8,
					backdropW, backdropH, 1, 1
			);
			backdropView = device.createTextureView(backdropTexture);
		}
		device.createCommandEncoder().copyTextureToTexture(src, backdropTexture, 0, 0, 0, 0, 0, backdropW, backdropH);
	}

	public static void closeBackdrop() {
		if (backdropView != null) {
			backdropView.close();
			backdropView = null;
		}
		if (backdropTexture != null) {
			backdropTexture.close();
			backdropTexture = null;
		}
		backdropW = -1;
		backdropH = -1;
	}

	public static void applyBlur(GuiGraphics g, GlassConfig cfg) {
		if (!cfg.enabled || cfg.blurRadius <= 0.01f) {
			return;
		}
		try {
			g.blurBeforeThisStratum();
		} catch (IllegalStateException ignored) {
		}
	}

	public static float sampleEnvironmentLuminance() {
		Minecraft mc = Minecraft.getInstance();
		if (mc.level == null) {
			return 0.25f;
		}
		long dayTime = mc.level.getDayTime() % 24000L;
		float sun = (dayTime < 12000L) ? 0.72f : 0.18f;
		if (mc.player != null && mc.level.getBiome(mc.player.blockPosition()).value().coldEnoughToSnow(mc.player.blockPosition(), mc.level.getSeaLevel())) {
			sun = Math.min(1.0f, sun + 0.20f);
		}
		return sun;
	}

	public static void renderGlassPanel(GuiGraphics g, int x, int y, int w, int h, GlassConfig cfg, float alphaMultiplier) {
		renderGlassPanel(g, x, y, w, h, cfg, alphaMultiplier, cfg.cornerRadius);
	}

	public static void renderGlassPanel(GuiGraphics g, int x, int y, int w, int h, GlassConfig cfg, float alphaMultiplier, float radiusOverride) {
		if (!cfg.enabled || w <= 0 || h <= 0 || alphaMultiplier <= 0.005f) {
			return;
		}
		float alpha = Math.max(0.0f, Math.min(1.0f, alphaMultiplier));
		float r = Math.min(radiusOverride, Math.min(w, h) * 0.5f);
		float envLum = sampleEnvironmentLuminance();
		GlassConfig adapted = cfg;
		if (envLum > 0.65f && cfg.darkness < 0.25f) {
			adapted = cfg.copy();
			adapted.darkness = Math.min(0.45f, cfg.darkness + 0.22f);
			adapted.opacity = Math.min(0.88f, cfg.opacity + 0.12f);
		}

		int baseColor = computeTintColor(adapted, alpha);
		int shadowAlpha = Math.round(68.0f * alpha * (0.4f + 0.6f * adapted.opacity));
		int sheenAlpha = Math.round(28.0f * alpha * (1.0f - Math.max(0.0f, adapted.darkness) * 0.5f));
		float refrStrength = adapted.refraction;
		float rimStrength = adapted.borderHighlight * alpha;

		Matrix3x2f pose = new Matrix3x2f(g.pose());
		ScreenRectangle scissor = g.scissorStack.peek();
		ScreenRectangle bounds = computeBounds(pose, x - 3, y - 2, w + 6, h + 8);

		final float fx = x, fy = y, fw = w, fh = h, fr = r;
		if (backdropView != null && refrStrength > 0.02f) {
			if (shadowAlpha > 2) {
				submitQuads(g, pose, scissor, bounds, vc -> {
					emitRoundedRect(vc, pose, fx - 3, fy - 1, fw + 6, fh + 7, fr + 3, (shadowAlpha / 4) << 24);
					emitRoundedRect(vc, pose, fx - 1, fy, fw + 2, fh + 4, fr + 1, (shadowAlpha * 2 / 3) << 24);
				});
			}
			submitThickGlass(g, pose, scissor, bounds, fx, fy, fw, fh, fr, baseColor, refrStrength, rimStrength);
			return;
		}
		submitQuads(g, pose, scissor, bounds, vc -> {
			if (shadowAlpha > 2) {
				emitRoundedRect(vc, pose, fx - 3, fy - 1, fw + 6, fh + 7, fr + 3, (shadowAlpha / 4) << 24);
				emitRoundedRect(vc, pose, fx - 1, fy, fw + 2, fh + 4, fr + 1, (shadowAlpha * 2 / 3) << 24);
			}
			emitRoundedRect(vc, pose, fx, fy, fw, fh, fr, baseColor);
			if (sheenAlpha > 2) {
				emitTopSheen(vc, pose, fx, fy, fw, fh * 0.42f, fr, sheenAlpha);
			}
			if (rimStrength > 0.01f) {
				emitSpecularRim(vc, pose, fx, fy, fw, fh, fr, rimStrength, 0xFFFFFF, 0xFFFFFF);
			}
		});
	}

	private static void submitThickGlass(GuiGraphics g, Matrix3x2f pose, @Nullable ScreenRectangle scissor,
										 ScreenRectangle bounds, float x, float y, float w, float h, float r,
										 int tintColor, float refraction, float rim) {
		int guiScale = Math.max(1, Minecraft.getInstance().getWindow().getGuiScale());
		int u2 = Math.max(100, Math.min(4800, Math.round(r * guiScale * 100.0f)));
		int v2 = (Math.max(0, Math.min(255, Math.round(refraction * 255.0f))) << 8)
				| Math.max(0, Math.min(255, Math.round(rim * 255.0f)));
		TextureSetup tex = TextureSetup.singleTexture(
				backdropView,
				RenderSystem.getSamplerCache().getClampToEdge(FilterMode.LINEAR)
		);
		g.guiRenderState.submitGuiElement(new GuiElementRenderState() {
			@Override
			public void buildVertices(VertexConsumer vc) {
				vc.addVertexWith2DPose(pose, x, y).setColor(tintColor).setUv(0.0f, 0.0f).setUv2(u2, v2);
				vc.addVertexWith2DPose(pose, x, y + h).setColor(tintColor).setUv(0.0f, 1.0f).setUv2(u2, v2);
				vc.addVertexWith2DPose(pose, x + w, y + h).setColor(tintColor).setUv(1.0f, 1.0f).setUv2(u2, v2);
				vc.addVertexWith2DPose(pose, x + w, y).setColor(tintColor).setUv(1.0f, 0.0f).setUv2(u2, v2);
			}

			@Override
			public RenderPipeline pipeline() {
				return LIQUID_GLASS_PIPELINE;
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

	public static void renderSlotBox(GuiGraphics g, int x, int y, boolean hovered, GlassConfig cfg) {
		float scale = hovered && cfg.smoothTransition ? 1.04f : 1.0f;
		int slotBg = (Math.round(72.0f * (0.4f + cfg.opacity * 0.6f)) << 24) | 0x0A0C10;
		float rim = hovered ? Math.min(1.0f, cfg.borderHighlight + 0.35f) : cfg.borderHighlight * 0.28f;

		g.pose().pushMatrix();
		if (scale != 1.0f) {
			float cx = x + 9.0f;
			float cy = y + 9.0f;
			g.pose().translate(cx, cy);
			g.pose().scale(scale, scale);
			g.pose().translate(-cx, -cy);
		}
		renderGlassPanelWithColor(g, x, y, 18, 18, 3.0f, slotBg, rim);
		Matrix3x2f pose = new Matrix3x2f(g.pose());
		ScreenRectangle scissor = g.scissorStack.peek();
		ScreenRectangle bounds = computeBounds(pose, x, y, 18, 18);
		submitQuads(g, pose, scissor, bounds, vc -> {
			emitQuad(vc, pose, x + 1, y + 1, 16, 1.0f, 0x55000000);
			emitQuad(vc, pose, x + 1, y + 1, 1.0f, 16, 0x44000000);
			emitQuad(vc, pose, x + 1, y + 16, 16, 1.0f, 0x22FFFFFF);
		});
		g.pose().popMatrix();
	}

	public static void renderGlassButtonBackground(
			GuiGraphics g, int x, int y, int w, int h,
			boolean hovered, boolean active, GlassConfig cfg, float alphaMultiplier
	) {
		float disabledDim = active ? 1.0f : 0.45f;
		float hoverBoost = hovered && active ? 0.16f : 0.0f;
		float r = Math.min(cfg.cornerRadius, Math.min(w, h) * 0.35f);

		g.pose().pushMatrix();
		if (hovered && active && cfg.smoothTransition) {
			float cx = x + w * 0.5f;
			float cy = y + h * 0.5f;
			g.pose().translate(cx, cy);
			g.pose().scale(1.015f, 1.015f);
			g.pose().translate(-cx, -cy);
		}

		int base = computeTintColor(cfg, alphaMultiplier * disabledDim);
		if (hovered && active) {
			int a = Math.min(255, ((base >>> 24) & 0xFF) + Math.round(hoverBoost * 255.0f));
			int red = Math.min(255, ((base >>> 16) & 0xFF) + 22);
			int gr = Math.min(255, ((base >>> 8) & 0xFF) + 22);
			int bl = Math.min(255, (base & 0xFF) + 24);
			renderGlassPanelWithColor(g, x, y, w, h, r, (a << 24) | (red << 16) | (gr << 8) | bl,
					Math.min(1.0f, cfg.borderHighlight + 0.25f) * alphaMultiplier);
		} else {
			renderGlassPanelWithColor(g, x, y, w, h, r, base, cfg.borderHighlight * alphaMultiplier * disabledDim);
		}
		g.pose().popMatrix();
	}

	public static void renderGlassButton(
			GuiGraphics g, Font font, int x, int y, int w, int h,
			Component label, boolean hovered, boolean active, GlassConfig cfg, float alphaMultiplier
	) {
		renderGlassButtonBackground(g, x, y, w, h, hovered, active, cfg, alphaMultiplier);

		int textColor = active ? getContrastTextColor(cfg) : 0xFFA0A0A0;
		int maxTextW = Math.max(4, w - 8);
		String raw = label.getString();
		String shown = font.width(raw) > maxTextW ? font.plainSubstrByWidth(raw, maxTextW - font.width("...")) + "..." : raw;
		int textX = x + (w - font.width(shown)) / 2;
		int textY = y + (h - 8) / 2;
		g.drawString(font, shown, textX, textY, textColor, cfg.darkness > -0.25f);
	}

	public static void renderGlassPanelWithColor(GuiGraphics g, int x, int y, int w, int h, float radius, int argb, float rimStrength) {
		if (w <= 0 || h <= 0) {
			return;
		}
		float r = Math.min(radius, Math.min(w, h) * 0.5f);
		Matrix3x2f pose = new Matrix3x2f(g.pose());
		ScreenRectangle scissor = g.scissorStack.peek();
		ScreenRectangle bounds = computeBounds(pose, x - 1, y - 1, w + 2, h + 2);
		submitQuads(g, pose, scissor, bounds, vc -> {
			emitRoundedRect(vc, pose, x, y, w, h, r, argb);
			if (rimStrength > 0.01f) {
				emitSpecularRim(vc, pose, x, y, w, h, r, rimStrength, 0xFFFFFF, 0xFFFFFF);
			}
		});
	}

	public static int getContrastTextColor(GlassConfig cfg) {
		int rgb = cfg.parseTintRgb();
		float r = ((rgb >> 16) & 0xFF) / 255.0f;
		float g = ((rgb >> 8) & 0xFF) / 255.0f;
		float b = (rgb & 0xFF) / 255.0f;
		if (cfg.darkness < 0.0f) {
			float f = -cfg.darkness;
			r = r + (1.0f - r) * f;
			g = g + (1.0f - g) * f;
			b = b + (1.0f - b) * f;
		} else {
			float f = 1.0f - cfg.darkness;
			r *= f;
			g *= f;
			b *= f;
		}
		float lum = 0.2126f * r + 0.7152f * g + 0.0722f * b;
		if (cfg.opacity > 0.45f && lum > 0.62f) {
			return 0xFF14161A;
		}
		return 0xFFFFFFFF;
	}

	public static int computeTintColor(GlassConfig cfg, float alphaMultiplier) {
		int rgb = cfg.parseTintRgb();
		float r = ((rgb >> 16) & 0xFF) / 255.0f;
		float g = ((rgb >> 8) & 0xFF) / 255.0f;
		float b = (rgb & 0xFF) / 255.0f;

		if (cfg.darkness < 0.0f) {
			float frost = -cfg.darkness;
			r = r + (1.0f - r) * frost;
			g = g + (1.0f - g) * frost;
			b = b + (1.0f - b) * frost;
		} else if (cfg.darkness > 0.0f) {
			float smoke = 1.0f - cfg.darkness;
			r *= smoke;
			g *= smoke;
			b *= smoke;
		}

		int a = Math.max(0, Math.min(255, Math.round(cfg.opacity * alphaMultiplier * 255.0f)));
		int ri = Math.max(0, Math.min(255, Math.round(r * 255.0f)));
		int gi = Math.max(0, Math.min(255, Math.round(g * 255.0f)));
		int bi = Math.max(0, Math.min(255, Math.round(b * 255.0f)));
		return (a << 24) | (ri << 16) | (gi << 8) | bi;
	}

	private static void submitQuads(GuiGraphics g, Matrix3x2f pose, @Nullable ScreenRectangle scissor,
									ScreenRectangle bounds, Consumer<VertexConsumer> builder) {
		g.guiRenderState.submitGuiElement(new GuiElementRenderState() {
			@Override
			public void buildVertices(VertexConsumer vc) {
				builder.accept(vc);
			}

			@Override
			public RenderPipeline pipeline() {
				return RenderPipelines.GUI;
			}

			@Override
			public TextureSetup textureSetup() {
				return TextureSetup.noTexture();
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

	private static ScreenRectangle computeBounds(Matrix3x2f pose, int x, int y, int w, int h) {
		ScreenRectangle rect = new ScreenRectangle(x, y, Math.max(1, w), Math.max(1, h));
		return rect;
	}

	private static void emitQuad(VertexConsumer vc, Matrix3x2f pose, float x, float y, float w, float h, int color) {
		vc.addVertexWith2DPose(pose, x, y).setColor(color);
		vc.addVertexWith2DPose(pose, x, y + h).setColor(color);
		vc.addVertexWith2DPose(pose, x + w, y + h).setColor(color);
		vc.addVertexWith2DPose(pose, x + w, y).setColor(color);
	}

	private static void emitRoundedRect(VertexConsumer vc, Matrix3x2f pose, float x, float y, float w, float h, float r, int color) {
		int a = (color >>> 24) & 0xFF;
		if (a == 0) {
			return;
		}
		float cx = x + w * 0.5f;
		float cy = y + h * 0.5f;

		float[] px = new float[ARC_SEGMENTS * 4 + 5];
		float[] py = new float[ARC_SEGMENTS * 4 + 5];
		int count = 0;
		count = appendArc(px, py, count, x + r, y + r, r, Math.PI, Math.PI * 1.5);
		count = appendArc(px, py, count, x + w - r, y + r, r, Math.PI * 1.5, Math.PI * 2.0);
		count = appendArc(px, py, count, x + w - r, y + h - r, r, 0.0, Math.PI * 0.5);
		count = appendArc(px, py, count, x + r, y + h - r, r, Math.PI * 0.5, Math.PI);

		for (int i = 0; i < count; i++) {
			int next = (i + 1) % count;
			vc.addVertexWith2DPose(pose, cx, cy).setColor(color);
			vc.addVertexWith2DPose(pose, cx, cy).setColor(color);
			vc.addVertexWith2DPose(pose, px[next], py[next]).setColor(color);
			vc.addVertexWith2DPose(pose, px[i], py[i]).setColor(color);
		}
	}

	private static void emitTopSheen(VertexConsumer vc, Matrix3x2f pose, float x, float y, float w, float h, float r, int topAlpha) {
		if (topAlpha <= 1 || h <= 2.0f) {
			return;
		}
		float rr = Math.min(r, Math.min(w, h) * 0.5f);
		int topCol = (topAlpha << 24) | 0xFFFFFF;
		int botCol = 0x00FFFFFF;
		vc.addVertexWith2DPose(pose, x + rr, y).setColor(topCol);
		vc.addVertexWith2DPose(pose, x, y + h).setColor(botCol);
		vc.addVertexWith2DPose(pose, x + w, y + h).setColor(botCol);
		vc.addVertexWith2DPose(pose, x + w - rr, y).setColor(topCol);
	}

	private static void emitSpecularRim(VertexConsumer vc, Matrix3x2f pose, float x, float y, float w, float h, float r,
										float strength, int tlRgb, int brRgb) {
		int bright = Math.max(0, Math.min(255, Math.round(strength * 225.0f)));
		int dim = Math.max(0, Math.min(255, Math.round(strength * 60.0f)));
		if (bright == 0) {
			return;
		}

		float innerR = Math.max(0.0f, r - 1.0f);
		int total = (ARC_SEGMENTS + 1) * 4;
		float[] ox = new float[total];
		float[] oy = new float[total];
		float[] ix = new float[total];
		float[] iy = new float[total];
		int[] col = new int[total];
		int idx = 0;

		for (int i = 0; i <= ARC_SEGMENTS; i++) {
			double ang = Math.PI + (Math.PI * 0.5) * i / ARC_SEGMENTS;
			idx = putRimPoint(ox, oy, ix, iy, col, idx, x + r, y + r, r, innerR, ang, (bright << 24) | tlRgb);
		}
		for (int i = 0; i <= ARC_SEGMENTS; i++) {
			double ang = Math.PI * 1.5 + (Math.PI * 0.5) * i / ARC_SEGMENTS;
			int a = Math.round(bright - (bright - dim) * (i / (float) ARC_SEGMENTS) * 0.65f);
			idx = putRimPoint(ox, oy, ix, iy, col, idx, x + w - r, y + r, r, innerR, ang, (a << 24) | tlRgb);
		}
		for (int i = 0; i <= ARC_SEGMENTS; i++) {
			double ang = (Math.PI * 0.5) * i / ARC_SEGMENTS;
			idx = putRimPoint(ox, oy, ix, iy, col, idx, x + w - r, y + h - r, r, innerR, ang, (dim << 24) | brRgb);
		}
		for (int i = 0; i <= ARC_SEGMENTS; i++) {
			double ang = Math.PI * 0.5 + (Math.PI * 0.5) * i / ARC_SEGMENTS;
			int a = Math.round(dim + (bright - dim) * (i / (float) ARC_SEGMENTS) * 0.7f);
			idx = putRimPoint(ox, oy, ix, iy, col, idx, x + r, y + h - r, r, innerR, ang, (a << 24) | tlRgb);
		}

		for (int i = 0; i < idx; i++) {
			int next = (i + 1) % idx;
			vc.addVertexWith2DPose(pose, ox[i], oy[i]).setColor(col[i]);
			vc.addVertexWith2DPose(pose, ix[i], iy[i]).setColor(col[i]);
			vc.addVertexWith2DPose(pose, ix[next], iy[next]).setColor(col[next]);
			vc.addVertexWith2DPose(pose, ox[next], oy[next]).setColor(col[next]);
		}
	}

	private static int putRimPoint(float[] ox, float[] oy, float[] ix, float[] iy, int[] col, int idx,
								   float cx, float cy, float outerR, float innerR, double ang, int color) {
		float cos = (float) Math.cos(ang);
		float sin = (float) Math.sin(ang);
		ox[idx] = cx + cos * outerR;
		oy[idx] = cy + sin * outerR;
		ix[idx] = cx + cos * innerR;
		iy[idx] = cy + sin * innerR;
		col[idx] = color;
		return idx + 1;
	}

	private static int appendArc(float[] px, float[] py, int idx, float cx, float cy, float r, double start, double end) {
		if (r <= 0.01f) {
			px[idx] = cx;
			py[idx] = cy;
			return idx + 1;
		}
		for (int i = 0; i <= ARC_SEGMENTS; i++) {
			double ang = start + (end - start) * i / ARC_SEGMENTS;
			px[idx] = cx + (float) Math.cos(ang) * r;
			py[idx] = cy + (float) Math.sin(ang) * r;
			idx++;
		}
		return idx;
	}
}
