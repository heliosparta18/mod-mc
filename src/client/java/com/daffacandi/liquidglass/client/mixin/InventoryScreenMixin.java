package com.daffacandi.liquidglass.client.mixin;

import com.daffacandi.liquidglass.client.config.GlassConfig;
import com.daffacandi.liquidglass.client.screen.GlassButton;
import com.daffacandi.liquidglass.client.screen.LiquidGlassConfigScreen;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.inventory.AbstractRecipeBookScreen;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.InventoryMenu;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(InventoryScreen.class)
public abstract class InventoryScreenMixin extends AbstractRecipeBookScreen<InventoryMenu> {
	protected InventoryScreenMixin(InventoryMenu menu, Inventory inv, Component title) {
		super(menu, null, inv, title);
	}

	@Inject(method = "init", at = @At("TAIL"))
	private void liquidglass$addGlassButton(CallbackInfo ci) {
		this.addRenderableWidget(new GlassButton(
				this.width - 54, 8, 46, 20,
				Component.literal("Glass"),
				() -> {
					if (this.minecraft != null) {
						this.minecraft.setScreen(new LiquidGlassConfigScreen(this));
					}
				}
		));
	}

	@Inject(method = "renderBg", at = @At("HEAD"), cancellable = true)
	private void liquidglass$renderGlassInventoryBg(GuiGraphics g, float partialTick, int mouseX, int mouseY, CallbackInfo ci) {
		GlassConfig cfg = GlassConfig.get();
		if (!cfg.enabled) {
			return;
		}
		// Layer 1 flat preview frame (no nested glass rim inside main inventory panel)
		int px = this.leftPos + 25;
		int py = this.topPos + 7;
		g.fill(px + 1, py + 1, px + 50, py + 78, 0x1C000000);
		g.fill(px, py, px + 51, py + 1, 0x22FFFFFF);
		g.fill(px, py + 78, px + 51, py + 79, 0x22FFFFFF);
		g.fill(px, py + 1, px + 1, py + 78, 0x22FFFFFF);
		g.fill(px + 50, py + 1, px + 51, py + 78, 0x22FFFFFF);
		if (this.minecraft != null && this.minecraft.player != null) {
			InventoryScreen.renderEntityInInventoryFollowsMouse(
					g, this.leftPos + 26, this.topPos + 8, this.leftPos + 75, this.topPos + 78,
					30, 0.0625f, mouseX, mouseY, this.minecraft.player
			);
		}
		ci.cancel();
	}
}
