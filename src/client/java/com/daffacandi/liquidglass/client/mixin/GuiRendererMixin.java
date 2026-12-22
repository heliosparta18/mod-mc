package com.daffacandi.liquidglass.client.mixin;

import com.daffacandi.liquidglass.client.render.GlassRenderer;
import com.mojang.blaze3d.buffers.GpuBufferSlice;
import net.minecraft.client.gui.render.GuiRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(GuiRenderer.class)
public class GuiRendererMixin {
	@Unique
	private boolean liquidglass$capturedThisPass = false;

	@Inject(method = "draw", at = @At("HEAD"))
	private void liquidglass$resetCapture(GpuBufferSlice fog, CallbackInfo ci) {
		this.liquidglass$capturedThisPass = false;
	}

	@Inject(method = "draw", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/GameRenderer;processBlurEffect()V", shift = At.Shift.AFTER))
	private void liquidglass$captureAfterBlur(GpuBufferSlice fog, CallbackInfo ci) {
		GlassRenderer.captureBackdrop();
		this.liquidglass$capturedThisPass = true;
	}

	@Inject(method = "executeDrawRange", at = @At("HEAD"))
	private void liquidglass$captureBeforeFirstDraw(CallbackInfo ci) {
		if (!this.liquidglass$capturedThisPass) {
			GlassRenderer.captureBackdrop();
			this.liquidglass$capturedThisPass = true;
		}
	}
}
