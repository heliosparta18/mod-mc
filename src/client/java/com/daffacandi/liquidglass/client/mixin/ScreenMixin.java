package com.daffacandi.liquidglass.client.mixin;

import com.daffacandi.liquidglass.client.config.GlassConfig;
import com.daffacandi.liquidglass.client.render.GlassRenderer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.options.OptionsScreen;
import org.jetbrains.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Screen.class)
public abstract class ScreenMixin {
	@Shadow
	public int width;
	@Shadow
	public int height;
	@Shadow
	@Nullable
	protected Minecraft minecraft;

	@Shadow
	protected abstract void renderPanorama(GuiGraphics g, float partialTick);

	@Inject(method = "renderBackground", at = @At("HEAD"), cancellable = true)
	private void liquidglass$renderOptionsGlass(GuiGraphics g, int mouseX, int mouseY, float partialTick, CallbackInfo ci) {
		if (!((Object) this instanceof OptionsScreen)) {
			return;
		}
		GlassConfig cfg = GlassConfig.get();
		if (!cfg.enabled) {
			return;
		}
		if (this.minecraft != null && this.minecraft.level == null) {
			this.renderPanorama(g, partialTick);
		}
		GlassRenderer.applyBlur(g, cfg);
		GlassRenderer.renderGlassPanel(g, 16, 26, this.width - 32, this.height - 52, cfg, 1.0f);
		ci.cancel();
	}
}
