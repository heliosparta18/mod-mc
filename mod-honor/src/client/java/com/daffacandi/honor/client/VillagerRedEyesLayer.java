package com.daffacandi.honor.client;

import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.model.npc.VillagerModel;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.entity.RenderLayerParent;
import net.minecraft.client.renderer.entity.layers.EyesLayer;
import net.minecraft.client.renderer.entity.state.VillagerRenderState;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.resources.Identifier;

/**
 * Emissive red eyes overlay with smooth fade-in (~250ms) and fade-out (~650ms)
 * back to normal vanilla villager eye color when no longer attacking.
 */
public class VillagerRedEyesLayer extends EyesLayer<VillagerRenderState, VillagerModel> {
	private static final RenderType RED_EYES = RenderTypes.entityTranslucentEmissive(
			Identifier.fromNamespaceAndPath("honor", "textures/entity/villager_red_eyes.png")
	);

	public VillagerRedEyesLayer(RenderLayerParent<VillagerRenderState, VillagerModel> parent) {
		super(parent);
	}

	@Override
	public void submit(PoseStack poseStack, SubmitNodeCollector collector, int light,
					   VillagerRenderState state, float yRot, float xRot) {
		if (state instanceof VillagerSwingState duck) {
			float alpha = duck.honor$getEyeAlpha();
			if (alpha > 0.008f) {
				int a = Math.max(0, Math.min(255, Math.round(alpha * 255.0f)));
				int color = (a << 24) | 0x00FFFFFF;
				collector.order(1).submitModel(
						this.getParentModel(), state, poseStack, RED_EYES,
						light, OverlayTexture.NO_OVERLAY, color, null, state.outlineColor, null
				);
			}
		}
	}

	@Override
	public RenderType renderType() {
		return RED_EYES;
	}
}
