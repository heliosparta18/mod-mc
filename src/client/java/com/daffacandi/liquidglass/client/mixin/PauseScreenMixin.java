package com.daffacandi.liquidglass.client.mixin;

import com.daffacandi.liquidglass.client.config.GlassConfig;
import com.daffacandi.liquidglass.client.render.GlassRenderer;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.PauseScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(PauseScreen.class)
public abstract class PauseScreenMixin extends Screen {
	protected PauseScreenMixin(Component title) {
		super(title);
	}

	@Inject(method = "renderBackground", at = @At("HEAD"), cancellable = true)
	private void liquidglass$renderPauseGlass(GuiGraphics g, int mouseX, int mouseY, float partialTick, CallbackInfo ci) {
		GlassConfig cfg = GlassConfig.get();
		if (!cfg.enabled) {
			return;
		}
		GlassRenderer.applyBlur(g, cfg);
		int panelW = 232;
		int panelH = 164;
		int panelX = (this.width - panelW) / 2;
		int panelY = this.height / 4 + 6;
		GlassRenderer.renderGlassPanel(g, panelX, panelY, panelW, panelH, cfg, 1.0f);
		ci.cancel();
	}
}
