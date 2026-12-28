package com.daffacandi.honor.client.mixin;

import com.daffacandi.honor.client.HonorClient;
import com.daffacandi.honor.client.VillagerSwingState;
import net.minecraft.client.renderer.entity.VillagerRenderer;
import net.minecraft.client.renderer.entity.state.VillagerRenderState;
import net.minecraft.world.entity.npc.villager.Villager;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(VillagerRenderer.class)
public class VillagerRendererMixin {
	@Inject(
			method = "extractRenderState(Lnet/minecraft/world/entity/npc/villager/Villager;Lnet/minecraft/client/renderer/entity/state/VillagerRenderState;F)V",
			at = @At("TAIL")
	)
	private void honor$extractSwing(Villager entity, VillagerRenderState state, float partialTick, CallbackInfo ci) {
		if (state instanceof VillagerSwingState duck) {
			float synced = HonorClient.getVillagerSwingProgress(entity.getId());
			float vanilla = entity.getAttackAnim(partialTick);
			duck.honor$setSwingProgress(Math.max(synced, vanilla));
		}
	}
}
