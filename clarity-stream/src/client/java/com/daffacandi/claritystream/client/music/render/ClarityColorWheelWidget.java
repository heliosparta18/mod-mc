package com.daffacandi.claritystream.client.music.render;

import com.daffacandi.claritystream.ClarityStreamMod;
import com.daffacandi.claritystream.client.music.audio.BubbleSfxEngine;
import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.Identifier;
import org.jetbrains.annotations.Nullable;

import java.awt.Color;

/**
 * DaVinci-style Pro Color Grading Wheel widget.
 * Pre-bakes a single 256x256 anti-aliased NativeImage -> DynamicTexture (zero per-frame segment spam).
 * Supports 1 puck (Solid), 2 pucks (A, B), or 3 pucks (A, B, C) for live gradient design.
 */
public final class ClarityColorWheelWidget implements AutoCloseable {
	private static final Identifier WHEEL_TEX_ID = ClarityStreamMod.id("music/pro_color_wheel");
	private static final int TEX_SIZE = 256;
	private static final float OUTER_RING_INNER = 0.78f;

	@Nullable
	private NativeImage wheelImage;
	@Nullable
	private DynamicTexture wheelTexture;
	private boolean textureReady = false;

	private int activeStop = 0; // 0 = A, 1 = B, 2 = C
	private int draggingStop = -1;
	private boolean draggingValue = false;
	private long lastClickMs = 0L;
	private int lastClickStop = -1;
	private float lastTickHue = -1f;
	private float lastTickSat = -1f;
	private long lastTickMs = 0L;
	private double lastDragX = 0.0;
	private double lastDragY = 0.0;

	public boolean isDragging() {
		return draggingStop >= 0 || draggingValue;
	}

	public int activeStop() {
		return activeStop;
	}

	private void ensureTexture() {
		if (textureReady) return;
		Minecraft mc = Minecraft.getInstance();
		NativeImage img = new NativeImage(TEX_SIZE, TEX_SIZE, false);
		float half = (TEX_SIZE - 1) * 0.5f;
		float radius = half - 1.5f;
		float innerR = radius * OUTER_RING_INNER;

		for (int py = 0; py < TEX_SIZE; py++) {
			float dy = py - half;
			for (int px = 0; px < TEX_SIZE; px++) {
				float dx = px - half;
				float dist = (float) Math.hypot(dx, dy);
				float nr = dist / radius;
				int a = 0, r = 0, g = 0, b = 0;

				if (nr <= 1.0f + 0.015f) {
					float outerAA = 1.0f - smoothstep(0.985f, 1.015f, nr);
					if (dist >= innerR - 1.5f) {
						float ringAA = smoothstep(innerR - 1.5f, innerR + 0.8f, dist);
						float hue = (float) (((Math.toDegrees(Math.atan2(dy, dx)) + 360.0) % 360.0) / 360.0);
						int rgb = Color.HSBtoRGB(hue, 1.0f, 1.0f);
						int hr = (rgb >>> 16) & 0xFF;
						int hg = (rgb >>> 8) & 0xFF;
						int hb = rgb & 0xFF;

						// Faint 90-degree quadrant dividers on the outer ring
						boolean onAxis = Math.abs(dx) < 1.2f || Math.abs(dy) < 1.2f;
						if (onAxis) {
							hr = (hr + 255) / 2;
							hg = (hg + 255) / 2;
							hb = (hb + 255) / 2;
						}

						// Blend smoothly with inner dark disc near boundary
						float discAlpha = 0.80f;
						a = Math.round((discAlpha + (1.0f - discAlpha) * ringAA) * outerAA * 255.0f);
						r = Math.round(10 * (1.0f - ringAA) + hr * ringAA);
						g = Math.round(13 * (1.0f - ringAA) + hg * ringAA);
						b = Math.round(20 * (1.0f - ringAA) + hb * ringAA);
					} else {
						// Inner dark glass disc (#CC0A0D14) with subtle crosshair (#28FFFFFF)
						boolean crosshair = Math.abs(dx) < 1.0f || Math.abs(dy) < 1.0f;
						if (crosshair) {
							r = 56;
							g = 66;
							b = 82;
							a = 185;
						} else {
							r = 10;
							g = 13;
							b = 20;
							a = 204;
						}
					}
				}
				int abgr = ((a & 0xFF) << 24) | ((b & 0xFF) << 16) | ((g & 0xFF) << 8) | (r & 0xFF);
				img.setPixelABGR(px, py, abgr);
			}
		}

		wheelImage = img;
		wheelTexture = new DynamicTexture(() -> "clarity_pro_color_wheel", img);
		mc.getTextureManager().register(WHEEL_TEX_ID, wheelTexture);
		wheelTexture.upload();
		textureReady = true;
	}

	public void render(GuiGraphics g, Font font, int x, int y, int size,
					   int[] stopsArgb, int stopCount, int mx, int my, float alpha) {
		ensureTexture();
		int clampedStops = Math.max(1, Math.min(2, stopCount));
		if (activeStop >= clampedStops) activeStop = 0;

		float cx = x + size * 0.5f;
		float cy = y + size * 0.5f;
		float innerR = size * 0.5f * OUTER_RING_INNER - 4.0f;

		// Render pre-baked anti-aliased wheel texture
		int tint = (Math.max(0, Math.min(255, Math.round(alpha * 255))) << 24) | 0x00FFFFFF;
		g.blit(RenderPipelines.GUI_TEXTURED, WHEEL_TEX_ID, x, y, 0.0f, 0.0f, size, size, TEX_SIZE, TEX_SIZE, TEX_SIZE, TEX_SIZE, tint);

		// Draw subtle connecting line between A and B
		if (clampedStops == 2) {
			float[] p0 = argbToWheelXY(stopsArgb[0], cx, cy, innerR);
			float[] p1 = argbToWheelXY(stopsArgb[1], cx, cy, innerR);
			drawDottedLine(g, p0[0], p0[1], p1[0], p1[1], ClarityTheme.withAlpha(0x77FFFFFF, alpha));
		}

		// Render ROUND glass orb pucks (A, B only) using circular rounded rects
		String[] labels = { "A", "B" };
		for (int i = 0; i < clampedStops; i++) {
			float[] p = argbToWheelXY(stopsArgb[i], cx, cy, innerR);
			int px = Math.round(p[0]);
			int py = Math.round(p[1]);
			boolean isAct = i == activeStop;
			boolean hov = Math.hypot(mx - px, my - py) <= 8.0;
			int r = (isAct || hov) ? 5 : 4;
			int d = r * 2;
			if (isAct) {
				// Subtle outer glow ring on active orb
				com.daffacandi.claritystream.client.render.GlassRenderer.renderGlassPanelWithColor(
						g, px - r - 2, py - r - 2, d + 4, d + 4, r + 2.0f,
						ClarityTheme.withAlpha(0x66FFFFFF, alpha), 0.0f);
			}
			com.daffacandi.claritystream.client.render.GlassRenderer.renderGlassPanelWithColor(
					g, px - r - 1, py - r - 1, d + 2, d + 2, r + 1.0f,
					ClarityTheme.withAlpha(isAct ? 0xFFFFFFFF : 0xCCFFFFFF, alpha), 0.0f);
			com.daffacandi.claritystream.client.render.GlassRenderer.renderGlassPanelWithColor(
					g, px - r, py - r, d, d, (float) r,
					ClarityTheme.withAlpha(0xFF000000 | (stopsArgb[i] & 0x00FFFFFF), alpha), 0.0f);
			if (clampedStops > 1) {
				g.drawString(font, labels[i], px + r + 2, py - 4, ClarityTheme.withAlpha(isAct ? 0xFFFFFFFF : 0xFFCBD5E1, alpha), true);
			}
		}

		// Compact Luminance / Value slider directly under the wheel
		int barY = y + size + 5;
		int barH = 6;
		float[] activeHsv = argbToHsv(stopsArgb[activeStop]);
		int fullColor = Color.HSBtoRGB(activeHsv[0], activeHsv[1], 1.0f);
		for (int i = 0; i < 10; i++) {
			int x0 = x + (i * size) / 10;
			int x1 = x + ((i + 1) * size) / 10;
			float v = (float) i / 9.0f;
			int col = ClarityGradientTheme.lerpArgb(0xFF000000, 0xFF000000 | (fullColor & 0x00FFFFFF), v);
			g.fill(x0, barY, x1, barY + barH, ClarityTheme.withAlpha(col, alpha));
		}
		g.fill(x - 1, barY - 1, x + size + 1, barY, ClarityTheme.withAlpha(0x44FFFFFF, alpha));
		g.fill(x - 1, barY + barH, x + size + 1, barY + barH + 1, ClarityTheme.withAlpha(0x44FFFFFF, alpha));
		int knobX = x + Math.round(activeHsv[2] * (size - 2));
		g.fill(knobX - 1, barY - 1, knobX + 2, barY + barH + 1, ClarityTheme.withAlpha(0xFFFFFFFF, alpha));

		// Compact color chips for BOTH A & B under slider (click chip to select stop)
		String hexA = String.format("#%06X", stopsArgb[0] & 0x00FFFFFF);
		if (clampedStops == 1) {
			g.drawString(font, "A " + hexA, x + (size - font.width("A " + hexA)) / 2, barY + 9,
					ClarityTheme.withAlpha(0xFFE2E8F0, alpha), false);
		} else {
			String chipA = "A:" + hexA.substring(1, 5);
			String chipB = "B:" + String.format("%06X", stopsArgb[1] & 0x00FFFFFF).substring(0, 4);
			int halfW = (size - 2) / 2;
			int chipY = barY + 8;
			g.fill(x, chipY, x + halfW, chipY + 10, activeStop == 0 ? 0x44FFFFFF : 0x1AFFFFFF);
			g.fill(x + 2, chipY + 2, x + 6, chipY + 8, 0xFF000000 | (stopsArgb[0] & 0x00FFFFFF));
			g.drawString(font, chipA, x + 8, chipY + 1, activeStop == 0 ? 0xFFFFFFFF : 0xFF94A3B8, false);

			int bx = x + halfW + 2;
			g.fill(bx, chipY, bx + halfW, chipY + 10, activeStop == 1 ? 0x44FFFFFF : 0x1AFFFFFF);
			g.fill(bx + 2, chipY + 2, bx + 6, chipY + 8, 0xFF000000 | (stopsArgb[1] & 0x00FFFFFF));
			g.drawString(font, chipB, bx + 8, chipY + 1, activeStop == 1 ? 0xFFFFFFFF : 0xFF94A3B8, false);
		}

		// Tooltip during active drag
		if (draggingStop >= 0) {
			String hex = String.format("#%06X", stopsArgb[activeStop] & 0x00FFFFFF);
			int tw = font.width(hex) + 6;
			int tx = Math.max(4, mx - tw / 2);
			int ty = Math.max(4, my - 14);
			g.fill(tx, ty, tx + tw, ty + 11, 0xE60B0F17);
			g.drawString(font, hex, tx + 3, ty + 2, 0xFFFFFFFF, false);
		}
	}

	public boolean mouseClicked(double mx, double my, int x, int y, int size, int[] stopsArgb, int stopCount) {
		int clampedStops = Math.max(1, Math.min(2, stopCount));
		int barY = y + size + 5;
		// Click on color chip A or B directly under slider
		if (clampedStops == 2 && my >= barY + 7 && my <= barY + 19 && mx >= x && mx <= x + size) {
			int halfW = (size - 2) / 2;
			activeStop = mx < x + halfW + 1 ? 0 : 1;
			BubbleSfxEngine.get().play(BubbleSfxEngine.SoundType.CLICK);
			return true;
		}
		if (mx >= x && mx <= x + size && my >= barY - 2 && my <= barY + 7) {
			draggingValue = true;
			applyValueAt(mx, x, size, stopsArgb);
			BubbleSfxEngine.get().play(BubbleSfxEngine.SoundType.CLICK);
			return true;
		}
		float cx = x + size * 0.5f;
		float cy = y + size * 0.5f;
		float outerR = size * 0.5f;
		float innerR = outerR * OUTER_RING_INNER - 4.0f;
		if (Math.hypot(mx - cx, my - cy) > outerR + 4.0f) {
			return false;
		}

		// Pick nearest puck
		int best = 0;
		double bestDist = Double.MAX_VALUE;
		for (int i = 0; i < clampedStops; i++) {
			float[] p = argbToWheelXY(stopsArgb[i], cx, cy, innerR);
			double d = Math.hypot(mx - p[0], my - p[1]);
			if (d < bestDist) {
				bestDist = d;
				best = i;
			}
		}
		long now = System.currentTimeMillis();
		if (best == lastClickStop && bestDist <= 10.0 && (now - lastClickMs) < 300L) {
			// Double-click reset saturation to neutral center
			float[] hsv = argbToHsv(stopsArgb[best]);
			stopsArgb[best] = (stopsArgb[best] & 0xFF000000) | (Color.HSBtoRGB(hsv[0], 0.0f, Math.max(0.8f, hsv[2])) & 0x00FFFFFF);
			lastClickMs = 0L;
			BubbleSfxEngine.get().play(BubbleSfxEngine.SoundType.TOGGLE_OFF);
			return true;
		}
		lastClickMs = now;
		lastClickStop = best;
		activeStop = best;
		draggingStop = best;
		lastDragX = mx;
		lastDragY = my;
		applyWheelAt(mx, my, cx, cy, innerR, stopsArgb, false);
		BubbleSfxEngine.get().play(BubbleSfxEngine.SoundType.CLICK);
		return true;
	}

	public boolean mouseDragged(double mx, double my, int x, int y, int size, int[] stopsArgb, boolean shiftDown) {
		if (draggingValue) {
			applyValueAt(mx, x, size, stopsArgb);
			return true;
		}
		if (draggingStop < 0) return false;
		float cx = x + size * 0.5f;
		float cy = y + size * 0.5f;
		float innerR = size * 0.5f * OUTER_RING_INNER - 4.0f;
		double tx = mx;
		double ty = my;
		if (shiftDown) {
			tx = lastDragX + (mx - lastDragX) * 0.25;
			ty = lastDragY + (my - lastDragY) * 0.25;
		}
		lastDragX = tx;
		lastDragY = ty;
		applyWheelAt(tx, ty, cx, cy, innerR, stopsArgb, true);
		return true;
	}

	public boolean mouseReleased() {
		boolean was = draggingStop >= 0 || draggingValue;
		draggingStop = -1;
		draggingValue = false;
		return was;
	}

	private void applyWheelAt(double mx, double my, float cx, float cy, float innerR, int[] stopsArgb, boolean tickSfx) {
		double dx = mx - cx;
		double dy = my - cy;
		float sat = Math.min(1.0f, (float) Math.hypot(dx, dy) / Math.max(1.0f, innerR));
		float hue = (float) (((Math.toDegrees(Math.atan2(dy, dx)) + 360.0) % 360.0) / 360.0);
		float[] oldHsv = argbToHsv(stopsArgb[activeStop]);
		float val = oldHsv[2] < 0.08f ? 1.0f : oldHsv[2];
		stopsArgb[activeStop] = 0xFF000000 | (Color.HSBtoRGB(hue, sat, val) & 0x00FFFFFF);

		if (tickSfx) {
			long now = System.currentTimeMillis();
			if (now - lastTickMs >= 30L && (Math.abs(hue - lastTickHue) >= 0.033f || Math.abs(sat - lastTickSat) >= 0.08f)) {
				lastTickMs = now;
				lastTickHue = hue;
				lastTickSat = sat;
				BubbleSfxEngine.get().play(BubbleSfxEngine.SoundType.HOVER);
			}
		}
	}

	private void applyValueAt(double mx, int x, int size, int[] stopsArgb) {
		float v = (float) Math.max(0.05, Math.min(1.0, (mx - x) / Math.max(1.0, size)));
		float[] hsv = argbToHsv(stopsArgb[activeStop]);
		stopsArgb[activeStop] = 0xFF000000 | (Color.HSBtoRGB(hsv[0], hsv[1], v) & 0x00FFFFFF);
	}

	private static float[] argbToHsv(int argb) {
		int r = (argb >>> 16) & 0xFF;
		int g = (argb >>> 8) & 0xFF;
		int b = argb & 0xFF;
		return Color.RGBtoHSB(r, g, b, null);
	}

	private static float[] argbToWheelXY(int argb, float cx, float cy, float innerR) {
		float[] hsv = argbToHsv(argb);
		double angle = hsv[0] * Math.PI * 2.0;
		float dist = hsv[1] * innerR;
		return new float[] { cx + (float) Math.cos(angle) * dist, cy + (float) Math.sin(angle) * dist };
	}

	private static void drawDottedLine(GuiGraphics g, float x0, float y0, float x1, float y1, int col) {
		int steps = Math.max(4, Math.min(24, (int) (Math.hypot(x1 - x0, y1 - y0) / 3.0)));
		for (int i = 0; i <= steps; i += 2) {
			float t = (float) i / (float) steps;
			int px = Math.round(x0 + (x1 - x0) * t);
			int py = Math.round(y0 + (y1 - y0) * t);
			g.fill(px, py, px + 1, py + 1, col);
		}
	}

	private static float smoothstep(float edge0, float edge1, float x) {
		float t = Math.max(0.0f, Math.min(1.0f, (x - edge0) / (edge1 - edge0)));
		return t * t * (3.0f - 2.0f * t);
	}

	@Override
	public void close() {
		if (wheelTexture != null) {
			wheelTexture.close();
			wheelTexture = null;
		}
		if (wheelImage != null) {
			wheelImage.close();
			wheelImage = null;
		}
		textureReady = false;
	}
}
