package com.daffacandi.claritystream.client.render;

import com.daffacandi.claritystream.client.config.GlassConfig;

public final class GlassAnimator {
	private static long lastFrameNanos = System.nanoTime();
	private static float frameDelta = 0.016f;

	private GlassAnimator() {
	}

	public static void tickFrame() {
		long now = System.nanoTime();
		float dt = (now - lastFrameNanos) / 1_000_000_000.0f;
		// Guard against multiple overlays calling tickFrame() in the same render frame
		if (dt < 0.002f) {
			return;
		}
		lastFrameNanos = now;
		frameDelta = Math.max(0.002f, Math.min(0.05f, dt));
	}

	public static float dt() {
		return frameDelta;
	}

	public static float easeOutCubic(float t) {
		float c = Math.max(0.0f, Math.min(1.0f, t));
		float inv = 1.0f - c;
		return 1.0f - inv * inv * inv;
	}

	public static float easeIosSpring(float t) {
		float c = Math.max(0.0f, Math.min(1.0f, t));
		if (c >= 1.0f) {
			return 1.0f;
		}
		float p = 1.0f - c;
		return 1.0f - (float) (Math.pow(p, 3.0) * Math.cos(c * Math.PI * 0.45));
	}

	public static float step(float current, float target, float speed) {
		if (!GlassConfig.get().smoothTransition) {
			return target;
		}
		float factor = 1.0f - (float) Math.exp(-speed * frameDelta);
		float next = current + (target - current) * factor;
		return Math.abs(target - next) < 0.001f ? target : next;
	}

	public static final class SpringValue {
		public float value;
		public float velocity;

		public SpringValue(float initial) {
			this.value = initial;
		}

		public float update(float target, float stiffness, float damping) {
			if (!GlassConfig.get().smoothTransition) {
				this.value = target;
				this.velocity = 0.0f;
				return target;
			}
			float dt = frameDelta;
			float force = (target - value) * stiffness;
			velocity = (velocity + force * dt) * (float) Math.exp(-damping * dt);
			value += velocity * dt;
			if (Math.abs(target - value) < 0.001f && Math.abs(velocity) < 0.001f) {
				value = target;
				velocity = 0.0f;
			}
			return value;
		}
	}
}
