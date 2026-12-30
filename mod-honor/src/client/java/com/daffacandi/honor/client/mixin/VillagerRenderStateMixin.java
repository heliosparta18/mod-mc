package com.daffacandi.honor.client.mixin;

import com.daffacandi.honor.client.VillagerSwingState;
import net.minecraft.client.renderer.entity.state.VillagerRenderState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;

@Mixin(VillagerRenderState.class)
public class VillagerRenderStateMixin implements VillagerSwingState {
	@Unique
	private float honor$swingProgress = 0.0f;
	@Unique
	private float honor$eyeAlpha = 0.0f;

	@Override
	public float honor$getSwingProgress() {
		return this.honor$swingProgress;
	}

	@Override
	public void honor$setSwingProgress(float progress) {
		this.honor$swingProgress = progress;
	}

	@Override
	public float honor$getEyeAlpha() {
		return this.honor$eyeAlpha;
	}

	@Override
	public void honor$setEyeAlpha(float alpha) {
		this.honor$eyeAlpha = alpha;
	}
}
