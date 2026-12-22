package com.daffacandi.liquidglass.client.mixin;

import com.daffacandi.liquidglass.client.config.GlassConfig;
import com.daffacandi.liquidglass.client.render.GlassRenderer;
import net.minecraft.client.gui.GuiGraphics;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

@Mixin(targets = {
		"net.minecraft.client.gui.components.ChatComponent$DrawingBackgroundGraphicsAccess",
		"net.minecraft.client.gui.components.ChatComponent$DrawingFocusedGraphicsAccess"
})
public class ChatComponentMixin {
	@Redirect(
			method = "fill(IIIII)V",
			at = @At(value = "INVOKE", target = "Lnet/minecraft/client/gui/GuiGraphics;fill(IIIII)V")
	)
	private void liquidglass$chatGlassFill(GuiGraphics g, int x0, int y0, int x1, int y1, int color) {
		GlassConfig cfg = GlassConfig.get();
		if (!cfg.enabled) {
			g.fill(x0, y0, x1, y1, color);
			return;
		}
		int alpha = (color >>> 24) & 0xFF;
		if (alpha <= 2) {
			return;
		}
		float mult = (alpha / 255.0f) * 0.85f;
		GlassRenderer.renderGlassPanelWithColor(g, x0, y0, x1 - x0, y1 - y0, 4.0f,
				GlassRenderer.computeTintColor(cfg, mult), cfg.borderHighlight * 0.25f * mult);
	}
}
