package com.daffacandi.liquidglass.client.mixin;

import com.daffacandi.liquidglass.client.config.GlassConfig;
import com.daffacandi.liquidglass.client.render.GlassAnimator;
import com.daffacandi.liquidglass.client.render.GlassRenderer;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Gui;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.player.Player;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Gui.class)
public abstract class GuiMixin {
	@Shadow
	@Final
	private Minecraft minecraft;

	@Unique
	private float liquidglass$hotbarSlotX = -1.0f;

	@Inject(method = "renderItemHotbar", at = @At("HEAD"))
	private void liquidglass$renderHotbarGlass(GuiGraphics g, DeltaTracker tracker, CallbackInfo ci) {
		GlassConfig cfg = GlassConfig.get();
		if (!cfg.enabled || !(this.minecraft.getCameraEntity() instanceof Player player)) {
			return;
		}
		GlassAnimator.tickFrame();
		int cx = g.guiWidth() / 2;
		int x = cx - 91;
		int y = g.guiHeight() - 22;

		GlassRenderer.renderGlassPanel(g, x, y, 182, 22, cfg, 0.92f, 11.0f);

		if (!player.getOffhandItem().isEmpty()) {
			int offX = player.getMainArm().getOpposite() == net.minecraft.world.entity.HumanoidArm.LEFT
					? cx - 91 - 29
					: cx + 91 + 7;
			GlassRenderer.renderGlassPanel(g, offX, y, 22, 22, cfg, 0.92f, 11.0f);
		}

		float targetX = cx - 91 + player.getInventory().getSelectedSlot() * 20;
		if (this.liquidglass$hotbarSlotX < 0.0f) {
			this.liquidglass$hotbarSlotX = targetX;
		} else {
			this.liquidglass$hotbarSlotX = GlassAnimator.step(this.liquidglass$hotbarSlotX, targetX, 24.0f);
		}
		GlassRenderer.renderGlassPanelWithColor(g, Math.round(this.liquidglass$hotbarSlotX) + 1, y + 1, 20, 20, 9.0f,
				(Math.round(90.0f * (0.4f + cfg.opacity * 0.6f)) << 24) | 0xFFFFFF, Math.min(1.0f, cfg.borderHighlight + 0.35f));
	}

	@Redirect(
			method = "renderItemHotbar",
			at = @At(value = "INVOKE", target = "Lnet/minecraft/client/gui/GuiGraphics;blitSprite(Lcom/mojang/blaze3d/pipeline/RenderPipeline;Lnet/minecraft/resources/Identifier;IIII)V")
	)
	private void liquidglass$skipVanillaHotbarSprite(GuiGraphics g, com.mojang.blaze3d.pipeline.RenderPipeline pipeline,
													 Identifier sprite, int x, int y, int w, int h) {
		if (!GlassConfig.get().enabled) {
			g.blitSprite(pipeline, sprite, x, y, w, h);
		}
	}

	@Redirect(
			method = "displayScoreboardSidebar(Lnet/minecraft/client/gui/GuiGraphics;Lnet/minecraft/world/scores/Objective;)V",
			at = @At(value = "INVOKE", target = "Lnet/minecraft/client/gui/GuiGraphics;fill(IIIII)V")
	)
	private void liquidglass$scoreboardGlassBg(GuiGraphics g, int x0, int y0, int x1, int y1, int color) {
		GlassConfig cfg = GlassConfig.get();
		if (!cfg.enabled) {
			g.fill(x0, y0, x1, y1, color);
			return;
		}
		GlassRenderer.renderGlassPanelWithColor(g, x0, y0, x1 - x0, y1 - y0, 4.0f,
				GlassRenderer.computeTintColor(cfg, 0.50f), cfg.borderHighlight * 0.35f);
	}
}
