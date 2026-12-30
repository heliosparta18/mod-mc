package com.daffacandi.honor.client.mixin;

import com.daffacandi.honor.client.HonorClient;
import com.daffacandi.honor.client.VillagerRedEyesLayer;
import com.daffacandi.honor.client.VillagerSwingState;
import net.minecraft.client.model.npc.VillagerModel;
import net.minecraft.client.renderer.entity.AgeableMobRenderer;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.entity.VillagerRenderer;
import net.minecraft.client.renderer.entity.state.VillagerRenderState;
import net.minecraft.world.entity.npc.villager.Villager;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(VillagerRenderer.class)
public abstract class VillagerRendererMixin extends AgeableMobRenderer<Villager, VillagerRenderState, VillagerModel> {
	protected VillagerRendererMixin(EntityRendererProvider.Context ctx, VillagerModel adult, VillagerModel baby, float shadow) {
		super(ctx, adult, baby, shadow);
	}

	@Inject(method = "<init>", at = @At("TAIL"))
	private void honor$addRedEyesLayer(EntityRendererProvider.Context ctx, CallbackInfo ci) {
		this.addLayer(new VillagerRedEyesLayer(this));
	}

	@Inject(
			method = "extractRenderState(Lnet/minecraft/world/entity/npc/villager/Villager;Lnet/minecraft/client/renderer/entity/state/VillagerRenderState;F)V",
			at = @At("TAIL")
	)
	private void honor$extractSwing(Villager entity, VillagerRenderState state, float partialTick, CallbackInfo ci) {
		if (state instanceof VillagerSwingState duck) {
			float synced = HonorClient.getVillagerSwingProgress(entity.getId());
			float vanilla = entity.getAttackAnim(partialTick);
			duck.honor$setSwingProgress(Math.max(synced, vanilla));
			duck.honor$setEyeAlpha(HonorClient.getVillagerEyeAlpha(entity.getId()));
		}
	}
}
