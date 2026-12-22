package com.daffacandi.liquidglass.client.mixin;

import com.daffacandi.liquidglass.client.config.GlassConfig;
import com.daffacandi.liquidglass.client.render.GlassRenderer;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractButton;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.network.chat.Component;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(AbstractButton.class)
public abstract class AbstractButtonMixin extends AbstractWidget {
	protected AbstractButtonMixin(int x, int y, int w, int h, Component msg) {
		super(x, y, w, h, msg);
	}

	@Inject(method = "renderDefaultSprite", at = @At("HEAD"), cancellable = true)
	private void liquidglass$renderGlassSprite(GuiGraphics g, CallbackInfo ci) {
		GlassConfig cfg = GlassConfig.get();
		if (!cfg.enabled) {
			return;
		}
		GlassRenderer.renderGlassButtonBackground(g,
				this.getX(), this.getY(), this.getWidth(), this.getHeight(),
				this.isHoveredOrFocused(), this.active, cfg, 1.0f);
		ci.cancel();
	}
}
