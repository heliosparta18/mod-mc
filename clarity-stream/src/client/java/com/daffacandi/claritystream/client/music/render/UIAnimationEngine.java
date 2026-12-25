package com.daffacandi.claritystream.client.music.render;

import net.minecraft.client.gui.GuiGraphics;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;

/**
 * Delta-time second-order spring-damper animation engine + cursor-origin liquid ripples.
 */
public final class UIAnimationEngine {
	private long lastNanos = System.nanoTime();
	private float dt = 0.016f;
	private final List<Ripple> ripples = new ArrayList<>();

	public void beginFrame() {
		long now = System.nanoTime();
		float raw = (now - lastNanos) / 1_000_000_000.0f;
		lastNanos = now;
		this.dt = Math.max(0.001f, Math.min(0.05f, raw));
		Iterator<Ripple> it = ripples.iterator();
		while (it.hasNext()) {
			Ripple r = it.next();
			r.ageSec += this.dt;
			if (r.ageSec >= r.durationSec) {
				it.remove();
			}
		}
	}

	public float dt() {
		return dt;
	}

	public void spawnRipple(double x, double y, float maxRadius, int rgb) {
		if (ripples.size() > 16) {
			ripples.remove(0);
		}
		ripples.add(new Ripple((float) x, (float) y, maxRadius, 0.32f, rgb & 0x00FFFFFF));
	}

	public void renderRipples(GuiGraphics g, float alphaMul) {
		for (Ripple r : ripples) {
			float t = Math.max(0.0f, Math.min(1.0f, r.ageSec / r.durationSec));
			float ease = 1.0f - (float) Math.pow(1.0f - t, 3.0);
			float rad = Math.max(1.0f, r.maxRadius * ease);
			int a = Math.round(92.0f * (1.0f - ease) * alphaMul);
			if (a <= 2) continue;
			int col = (a << 24) | r.rgb;
			int ix = Math.round(r.x - rad);
			int iy = Math.round(r.y - rad);
			int sz = Math.round(rad * 2.0f);
			GlassRendererCompat.fillCircle(g, ix, iy, sz, col);
		}
	}

	public static final class SpringFloat {
		private float value;
		private float velocity;
		private final float stiffness;
		private final float damping;

		public SpringFloat(float initial, float stiffness, float damping) {
			this.value = initial;
			this.stiffness = stiffness;
			this.damping = damping;
		}

		public float step(float target, float dt) {
			float accel = -stiffness * (value - target) - damping * velocity;
			velocity += accel * dt;
			value += velocity * dt;
			if (Math.abs(target - value) < 0.01f && Math.abs(velocity) < 0.01f) {
				value = target;
				velocity = 0.0f;
			}
			return value;
		}

		public void snap(float v) {
			this.value = v;
			this.velocity = 0.0f;
		}

		public float value() {
			return value;
		}
	}

	private static final class Ripple {
		final float x;
		final float y;
		final float maxRadius;
		final float durationSec;
		final int rgb;
		float ageSec = 0.0f;

		Ripple(float x, float y, float maxRadius, float durationSec, int rgb) {
			this.x = x;
			this.y = y;
			this.maxRadius = maxRadius;
			this.durationSec = durationSec;
			this.rgb = rgb;
		}
	}

	private static final class GlassRendererCompat {
		private GlassRendererCompat() {}

		static void fillCircle(GuiGraphics g, int x, int y, int size, int argb) {
			if (size <= 2) return;
			com.daffacandi.claritystream.client.render.GlassRenderer.renderGlassPanelWithColor(
					g, x, y, size, size, size * 0.5f, argb, 0.0f);
		}
	}
}
