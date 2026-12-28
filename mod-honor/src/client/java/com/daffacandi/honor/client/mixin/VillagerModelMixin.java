package com.daffacandi.honor.client.mixin;

import com.daffacandi.honor.client.VillagerSwingState;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.model.npc.VillagerModel;
import net.minecraft.client.renderer.entity.state.VillagerRenderState;
import net.minecraft.util.Mth;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(VillagerModel.class)
public class VillagerModelMixin {
	@Shadow
	@Final
	private ModelPart arms;

	@Shadow
	@Final
	private ModelPart head;

	@Inject(method = "setupAnim(Lnet/minecraft/client/renderer/entity/state/VillagerRenderState;)V", at = @At("TAIL"))
	private void honor$animateAttackArms(VillagerRenderState state, CallbackInfo ci) {
		if (state instanceof VillagerSwingState duck) {
			float p = duck.honor$getSwingProgress();
			if (p > 0.001f) {
				float swing = Mth.sin(p * (float) Math.PI);
				// Push crossed arms forward & swing pitch up/down on attack, plus slight head nod
				this.arms.xRot -= swing * 1.15f;
				this.arms.z -= swing * 2.2f;
				this.head.xRot += swing * 0.22f;
			}
		}
	}
}
