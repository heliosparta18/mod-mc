package com.daffacandi.honor.client;

import com.daffacandi.honor.ModSounds;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.sounds.AbstractTickableSoundInstance;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.sounds.SoundSource;

/**
 * Looping tense ambience/backsound played during active village defense events.
 * Prevents duplicate stacking, fades in/out cleanly, and stops on victory/timeout/disconnect.
 */
public final class EventBacksoundHandler {
	private static LoopInstance current;

	private EventBacksoundHandler() {}

	public static void start() {
		stopImmediate();
		Minecraft mc = Minecraft.getInstance();
		if (mc.getSoundManager() == null || !HonorClient.hasSoundAsset("event_ambience.ogg")) return;
		try {
			LoopInstance next = new LoopInstance();
			current = next;
			mc.getSoundManager().play(next);
		} catch (Exception ignored) {
		}
	}

	public static void fadeOutAndStop() {
		if (current != null) {
			current.fadingOut = true;
		}
	}

	public static void stopImmediate() {
		if (current != null) {
			LoopInstance old = current;
			current = null;
			old.forceStop();
			try {
				Minecraft mc = Minecraft.getInstance();
				if (mc.getSoundManager() != null) {
					mc.getSoundManager().stop(old);
				}
			} catch (Exception ignored) {
			}
		}
	}

	private static final class LoopInstance extends AbstractTickableSoundInstance {
		private static final float TARGET_VOL = 0.48f;
		boolean fadingOut = false;

		LoopInstance() {
			super(ModSounds.EVENT_AMBIENCE, SoundSource.AMBIENT, SoundInstance.createUnseededRandom());
			this.looping = true;
			this.delay = 0;
			this.volume = 0.02f;
			this.pitch = 1.0f;
			this.relative = true;
			this.attenuation = Attenuation.NONE;
		}

		void forceStop() {
			this.fadingOut = true;
			this.volume = 0.0f;
			this.stop();
		}

		@Override
		public void tick() {
			if (this.fadingOut) {
				this.volume -= 0.03f;
				if (this.volume <= 0.01f) {
					this.volume = 0.0f;
					this.stop();
					if (current == this) current = null;
				}
			} else if (this.volume < TARGET_VOL) {
				this.volume = Math.min(TARGET_VOL, this.volume + 0.025f);
			}
		}
	}
}
