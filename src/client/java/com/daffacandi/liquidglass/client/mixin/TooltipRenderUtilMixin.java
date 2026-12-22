package com.daffacandi.liquidglass.client.mixin;

import com.daffacandi.liquidglass.client.config.GlassConfig;
import com.daffacandi.liquidglass.client.render.GlassRenderer;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.inventory.tooltip.TooltipRenderUtil;
import net.minecraft.resources.Identifier;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(TooltipRenderUtil.class)
public class TooltipRenderUtilMixin {
	@Inject(method = "renderTooltipBackground", at = @At("HEAD"), cancellable = true)
	private static void liquidglass$renderGlassTooltip(GuiGraphics g, int x, int y, int width, int height,
													   Identifier style, CallbackInfo ci) {
		GlassConfig cfg = GlassConfig.get();
		if (!cfg.enabled) {
			return;
		}
		int px = x - 3;
		int py = y - 3;
		int pw = width + 6;
		int ph = height + 6;
		GlassRenderer.renderGlassPanel(g, px, py, pw, ph, cfg, 0.96f);
		ci.cancel();
	}
}
