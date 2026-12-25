package com.aibuilder.hud;

import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.navigation.ScreenRectangle;
import net.minecraft.client.gui.render.TextureSetup;
import net.minecraft.client.gui.render.state.GuiElementRenderState;
import net.minecraft.client.renderer.RenderPipelines;
import org.jetbrains.annotations.Nullable;
import org.joml.Matrix3x2f;

import java.util.function.Consumer;

public final class GlassUiHelper {
	private static final int ARC_SEGMENTS = 14;

	private GlassUiHelper() {
	}

	public static float easeOutCubic(float t) {
		float c = Math.max(0.0f, Math.min(1.0f, t));
		float inv = 1.0f - c;
		return 1.0f - inv * inv * inv;
	}

	public static float lerpDt(float current, float target, float speed, float dt) {
		float factor = 1.0f - (float) Math.exp(-speed * dt);
		float next = current + (target - current) * factor;
		return Math.abs(target - next) < 0.05f ? target : next;
	}

	public static void drawGlassPanel(GuiGraphics g, int x, int y, int w, int h, float radius, float alphaMul,
									  int surfaceColor, float borderStrength, boolean withShadow) {
		if (w <= 0 || h <= 0 || alphaMul <= 0.01f) return;
		float r = Math.min(radius, Math.min(w, h) * 0.5f);
		boolean lowFx = GlassStyle.lowEffects() || !withShadow;
		int blur = GlassStyle.blurIntensity();
		Matrix3x2f pose = new Matrix3x2f(g.pose());
		ScreenRectangle scissor = g.scissorStack.peek();
		ScreenRectangle bounds = new ScreenRectangle(x - 3, y - 2, w + 6, h + 8);
		int shadowAlpha = !lowFx ? Math.round(58.0f * alphaMul) : 0;

		boolean colored = GlassStyle.isColored();
		submit(g, scissor, bounds, vc -> {
			if (shadowAlpha > 2) {
				emitRoundedRect(vc, pose, x - 2, y + 1, w + 4, h + 4, r + 2, (shadowAlpha / 2) << 24);
			}
			if (blur > 0 && !lowFx) {
				int frostAlpha = Math.max(3, Math.round(blur * 1.8f * alphaMul));
				emitRoundedRect(vc, pose, x, y, w, h, r, (frostAlpha << 24) | (colored ? 0x38BDF8 : 0xDDE8F8));
			}
			emitRoundedRect(vc, pose, x, y, w, h, r, scaleAlpha(surfaceColor, alphaMul));
			if (colored && !lowFx) {
				int washAlpha = Math.max(8, Math.round(28.0f * alphaMul));
				emitColoredWashRect(vc, pose, x, y, w, h, r,
						(washAlpha << 24) | 0x38BDF8,
						(washAlpha << 24) | 0xA78BFA);
			}
			if (borderStrength > 0.01f) {
				emitSpecularRim(vc, pose, x, y, w, h, r, lowFx ? borderStrength * 0.5f * alphaMul : borderStrength * alphaMul);
			}
		});
	}

	public static void drawRoundedBox(GuiGraphics g, int x, int y, int w, int h, float radius, int argb, float rimAlpha) {
		if (w <= 0 || h <= 0) return;
		float r = Math.min(radius, Math.min(w, h) * 0.5f);
		Matrix3x2f pose = new Matrix3x2f(g.pose());
		ScreenRectangle scissor = g.scissorStack.peek();
		ScreenRectangle bounds = new ScreenRectangle(x - 1, y - 1, w + 2, h + 2);
		submit(g, scissor, bounds, vc -> {
			emitRoundedRect(vc, pose, x, y, w, h, r, argb);
			if (rimAlpha > 0.01f) {
				emitSpecularRim(vc, pose, x, y, w, h, r, rimAlpha);
			}
		});
	}

	public static int scaleAlpha(int argb, float mul) {
		int a = Math.max(0, Math.min(255, Math.round(((argb >>> 24) & 0xFF) * mul)));
		return (a << 24) | (argb & 0x00FFFFFF);
	}

	private static void submit(GuiGraphics g, @Nullable ScreenRectangle scissor, ScreenRectangle bounds,
							   Consumer<VertexConsumer> builder) {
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

	private static void emitRoundedRect(VertexConsumer vc, Matrix3x2f pose, float x, float y, float w, float h, float r, int color) {
		if (((color >>> 24) & 0xFF) == 0) return;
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

	private static void emitColoredWashRect(VertexConsumer vc, Matrix3x2f pose, float x, float y, float w, float h, float r, int topLeftCol, int botRightCol) {
		float cx = x + w * 0.5f;
		float cy = y + h * 0.5f;
		int centerCol = lerpArgb(topLeftCol, botRightCol, 0.5f);

		float[] px = new float[ARC_SEGMENTS * 4 + 5];
		float[] py = new float[ARC_SEGMENTS * 4 + 5];
		int count = 0;
		count = appendArc(px, py, count, x + r, y + r, r, Math.PI, Math.PI * 1.5);
		count = appendArc(px, py, count, x + w - r, y + r, r, Math.PI * 1.5, Math.PI * 2.0);
		count = appendArc(px, py, count, x + w - r, y + h - r, r, 0.0, Math.PI * 0.5);
		count = appendArc(px, py, count, x + r, y + h - r, r, Math.PI * 0.5, Math.PI);

		for (int i = 0; i < count; i++) {
			int next = (i + 1) % count;
			float t1 = Math.max(0f, Math.min(1f, ((px[i] - x) / Math.max(1f, w) + (py[i] - y) / Math.max(1f, h)) * 0.5f));
			float t2 = Math.max(0f, Math.min(1f, ((px[next] - x) / Math.max(1f, w) + (py[next] - y) / Math.max(1f, h)) * 0.5f));
			int c1 = lerpArgb(topLeftCol, botRightCol, t1);
			int c2 = lerpArgb(topLeftCol, botRightCol, t2);
			vc.addVertexWith2DPose(pose, cx, cy).setColor(centerCol);
			vc.addVertexWith2DPose(pose, cx, cy).setColor(centerCol);
			vc.addVertexWith2DPose(pose, px[next], py[next]).setColor(c2);
			vc.addVertexWith2DPose(pose, px[i], py[i]).setColor(c1);
		}
	}

	private static int lerpArgb(int c1, int c2, float t) {
		int a = Math.round(((c1 >>> 24) & 0xFF) + (((c2 >>> 24) & 0xFF) - ((c1 >>> 24) & 0xFF)) * t);
		int r = Math.round(((c1 >>> 16) & 0xFF) + (((c2 >>> 16) & 0xFF) - ((c1 >>> 16) & 0xFF)) * t);
		int g = Math.round(((c1 >>> 8) & 0xFF) + (((c2 >>> 8) & 0xFF) - ((c1 >>> 8) & 0xFF)) * t);
		int b = Math.round((c1 & 0xFF) + ((c2 & 0xFF) - (c1 & 0xFF)) * t);
		return (a << 24) | (r << 16) | (g << 8) | b;
	}

	private static void emitSpecularRim(VertexConsumer vc, Matrix3x2f pose, float x, float y, float w, float h, float r, float strength) {
		int bright = Math.max(0, Math.min(255, Math.round(strength * 145.0f)));
		int dim = Math.max(0, Math.min(255, Math.round(strength * 35.0f)));
		if (bright == 0) return;
		int rimRgb = GlassStyle.rimColorRgb();

		float innerR = Math.max(0.0f, r - 0.85f);
		int total = (ARC_SEGMENTS + 1) * 4;
		float[] ox = new float[total], oy = new float[total];
		float[] ix = new float[total], iy = new float[total];
		int[] col = new int[total];
		int idx = 0;

		for (int i = 0; i <= ARC_SEGMENTS; i++) {
			double ang = Math.PI + (Math.PI * 0.5) * i / ARC_SEGMENTS;
			idx = putRim(ox, oy, ix, iy, col, idx, x + r, y + r, r, innerR, ang, (bright << 24) | rimRgb);
		}
		for (int i = 0; i <= ARC_SEGMENTS; i++) {
			double ang = Math.PI * 1.5 + (Math.PI * 0.5) * i / ARC_SEGMENTS;
			int a = Math.round(bright - (bright - dim) * (i / (float) ARC_SEGMENTS) * 0.65f);
			idx = putRim(ox, oy, ix, iy, col, idx, x + w - r, y + r, r, innerR, ang, (a << 24) | rimRgb);
		}
		for (int i = 0; i <= ARC_SEGMENTS; i++) {
			double ang = (Math.PI * 0.5) * i / ARC_SEGMENTS;
			idx = putRim(ox, oy, ix, iy, col, idx, x + w - r, y + h - r, r, innerR, ang, (dim << 24) | rimRgb);
		}
		for (int i = 0; i <= ARC_SEGMENTS; i++) {
			double ang = Math.PI * 0.5 + (Math.PI * 0.5) * i / ARC_SEGMENTS;
			int a = Math.round(dim + (bright - dim) * (i / (float) ARC_SEGMENTS) * 0.7f);
			idx = putRim(ox, oy, ix, iy, col, idx, x + r, y + h - r, r, innerR, ang, (a << 24) | rimRgb);
		}

		for (int i = 0; i < idx; i++) {
			int next = (i + 1) % idx;
			vc.addVertexWith2DPose(pose, ox[i], oy[i]).setColor(col[i]);
			vc.addVertexWith2DPose(pose, ix[i], iy[i]).setColor(col[i]);
			vc.addVertexWith2DPose(pose, ix[next], iy[next]).setColor(col[next]);
			vc.addVertexWith2DPose(pose, ox[next], oy[next]).setColor(col[next]);
		}
	}

	private static int putRim(float[] ox, float[] oy, float[] ix, float[] iy, int[] col, int idx,
							  float cx, float cy, float outerR, float innerR, double ang, int color) {
		float cos = (float) Math.cos(ang), sin = (float) Math.sin(ang);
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
