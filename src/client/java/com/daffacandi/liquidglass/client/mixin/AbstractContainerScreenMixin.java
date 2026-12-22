package com.daffacandi.liquidglass.client.mixin;

import com.daffacandi.liquidglass.client.config.GlassConfig;
import com.daffacandi.liquidglass.client.render.GlassRenderer;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.gui.screens.inventory.CreativeModeInventoryScreen;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.Slot;
import org.jetbrains.annotations.Nullable;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(AbstractContainerScreen.class)
public abstract class AbstractContainerScreenMixin<T extends AbstractContainerMenu> extends Screen {
	@Shadow
	@Final
	protected T menu;
	@Shadow
	protected int imageWidth;
	@Shadow
	protected int imageHeight;
	@Shadow
	protected int leftPos;
	@Shadow
	protected int topPos;
	@Shadow
	protected int titleLabelX;
	@Shadow
	protected int titleLabelY;
	@Shadow
	protected int inventoryLabelX;
	@Shadow
	protected int inventoryLabelY;
	@Shadow
	@Final
	protected Component playerInventoryTitle;
	@Shadow
	@Nullable
	protected Slot hoveredSlot;

	protected AbstractContainerScreenMixin(Component title) {
		super(title);
	}

	@Shadow
	protected abstract void renderBg(GuiGraphics g, float partialTick, int mouseX, int mouseY);

	@Inject(method = "renderBackground", at = @At("HEAD"), cancellable = true)
	private void liquidglass$renderContainerGlassBackground(GuiGraphics g, int mouseX, int mouseY, float partialTick, CallbackInfo ci) {
		GlassConfig cfg = GlassConfig.get();
		if (!cfg.enabled) {
			return;
		}
		GlassRenderer.applyBlur(g, cfg);
		GlassRenderer.renderGlassPanel(g, this.leftPos, this.topPos, this.imageWidth, this.imageHeight, cfg, 1.0f);

		for (Slot slot : this.menu.slots) {
			if (!slot.isActive()) {
				continue;
			}
			GlassRenderer.renderSlotBox(g, this.leftPos + slot.x - 1, this.topPos + slot.y - 1, slot == this.hoveredSlot, cfg);
		}
		if ((Object) this instanceof InventoryScreen || (Object) this instanceof CreativeModeInventoryScreen) {
			this.renderBg(g, partialTick, mouseX, mouseY);
		}
		ci.cancel();
	}

	@Inject(method = "renderLabels", at = @At("HEAD"), cancellable = true)
	private void liquidglass$renderContrastLabels(GuiGraphics g, int mouseX, int mouseY, CallbackInfo ci) {
		if ((Object) this instanceof CreativeModeInventoryScreen) {
			return;
		}
		GlassConfig cfg = GlassConfig.get();
		if (!cfg.enabled) {
			return;
		}
		int margin = Math.max(8, Math.round(cfg.cornerRadius * 0.45f) + 4);
		int textColor = GlassRenderer.getContrastTextColor(cfg);
		g.drawString(this.font, this.title, Math.max(margin, this.titleLabelX), Math.max(8, this.titleLabelY + 2), textColor, cfg.darkness > -0.25f);
		g.drawString(this.font, this.playerInventoryTitle, Math.max(margin, this.inventoryLabelX), this.inventoryLabelY, textColor, cfg.darkness > -0.25f);
		ci.cancel();
	}
}
