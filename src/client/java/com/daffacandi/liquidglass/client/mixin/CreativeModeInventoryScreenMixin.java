package com.daffacandi.liquidglass.client.mixin;

import com.daffacandi.liquidglass.client.config.GlassConfig;
import com.daffacandi.liquidglass.client.render.GlassAnimator;
import com.daffacandi.liquidglass.client.render.GlassRenderer;
import com.daffacandi.liquidglass.client.screen.GlassButton;
import com.daffacandi.liquidglass.client.screen.LiquidGlassConfigScreen;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.inventory.CreativeModeInventoryScreen;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.CreativeModeTab;
import net.minecraft.world.item.CreativeModeTabs;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(CreativeModeInventoryScreen.class)
public abstract class CreativeModeInventoryScreenMixin extends AbstractContainerScreen<CreativeModeInventoryScreen.ItemPickerMenu> {
	@Shadow
	private static CreativeModeTab selectedTab;
	@Shadow
	private float scrollOffs;

	@Unique
	private float liquidglass$tabPillX = -1.0f;
	@Unique
	private float liquidglass$tabPillY = -1.0f;

	protected CreativeModeInventoryScreenMixin(CreativeModeInventoryScreen.ItemPickerMenu menu, Inventory inv, Component title) {
		super(menu, inv, title);
	}

	@Shadow
	protected abstract void renderTabButton(GuiGraphics g, int mouseX, int mouseY, CreativeModeTab tab);

	@Shadow
	protected abstract boolean canScroll();

	@Shadow
	protected abstract int getTabX(CreativeModeTab tab);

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
	private void liquidglass$renderCreativeGlassBg(GuiGraphics g, float partialTick, int mouseX, int mouseY, CallbackInfo ci) {
		GlassConfig cfg = GlassConfig.get();
		if (!cfg.enabled) {
			return;
		}
		GlassAnimator.tickFrame();

		for (CreativeModeTab tab : CreativeModeTabs.tabs()) {
			if (tab != selectedTab) {
				this.renderTabButton(g, mouseX, mouseY, tab);
			}
		}

		if (selectedTab != null && selectedTab.canScroll()) {
			int trackX = this.leftPos + 174;
			int trackY = this.topPos + 17;
			GlassRenderer.renderGlassPanelWithColor(g, trackX, trackY, 14, 112, 4.0f, 0x40000000, 0.2f);
			int thumbY = this.topPos + 18 + (int) (95.0f * this.scrollOffs);
			int thumbColor = this.canScroll() ? 0xAAFFFFFF : 0x44888888;
			GlassRenderer.renderGlassPanelWithColor(g, trackX + 1, thumbY, 12, 15, 3.0f, thumbColor, 0.35f);
		}

		if (selectedTab != null && selectedTab.getType() == CreativeModeTab.Type.INVENTORY
				&& this.minecraft != null && this.minecraft.player != null) {
			GlassRenderer.renderGlassPanelWithColor(g, this.leftPos + 72, this.topPos + 5, 34, 46, 5.0f, 0x44000000, 0.2f);
			InventoryScreen.renderEntityInInventoryFollowsMouse(
					g, this.leftPos + 73, this.topPos + 6, this.leftPos + 105, this.topPos + 49,
					20, 0.0625f, mouseX, mouseY, this.minecraft.player
			);
		}

		if (selectedTab != null) {
			this.renderTabButton(g, mouseX, mouseY, selectedTab);
		}
		ci.cancel();
	}

	@Inject(method = "renderTabButton", at = @At("HEAD"), cancellable = true)
	private void liquidglass$renderGlassTab(GuiGraphics g, int mouseX, int mouseY, CreativeModeTab tab, CallbackInfo ci) {
		GlassConfig cfg = GlassConfig.get();
		if (!cfg.enabled) {
			return;
		}
		boolean isSelected = tab == selectedTab;
		boolean isTop = tab.row() == CreativeModeTab.Row.TOP;
		int x = this.leftPos + this.getTabX(tab);
		int y = this.topPos + (isTop ? -28 : this.imageHeight - 4);
		int boxY = y + (isTop ? 2 : 1);
		int boxH = 26;

		if (isSelected) {
			if (this.liquidglass$tabPillX < 0.0f) {
				this.liquidglass$tabPillX = x + 1;
				this.liquidglass$tabPillY = boxY;
			} else {
				this.liquidglass$tabPillX = GlassAnimator.step(this.liquidglass$tabPillX, x + 1, 20.0f);
				this.liquidglass$tabPillY = GlassAnimator.step(this.liquidglass$tabPillY, boxY, 20.0f);
			}
			int activeTint = GlassRenderer.computeTintColor(cfg, 0.92f);
			GlassRenderer.renderGlassPanelWithColor(g, Math.round(this.liquidglass$tabPillX), Math.round(this.liquidglass$tabPillY),
					24, boxH, 6.0f, activeTint, Math.min(1.0f, cfg.borderHighlight + 0.30f));
		} else {
			int tabTint = GlassRenderer.computeTintColor(cfg, 0.44f);
			GlassRenderer.renderGlassPanelWithColor(g, x + 1, boxY, 24, boxH, 6.0f, tabTint, cfg.borderHighlight * 0.50f);
		}

		int iconY = y + (isTop ? 7 : 6);
		g.renderItem(tab.getIconItem(), x + 5, iconY);
		ci.cancel();
	}

	@Inject(method = "renderLabels", at = @At("HEAD"), cancellable = true)
	private void liquidglass$renderTabLabel(GuiGraphics g, int mouseX, int mouseY, CallbackInfo ci) {
		GlassConfig cfg = GlassConfig.get();
		if (!cfg.enabled) {
			return;
		}
		if (selectedTab != null && selectedTab.showTitle()) {
			int margin = Math.max(12, Math.round(cfg.cornerRadius * 0.5f) + 6);
			g.drawString(this.font, selectedTab.getDisplayName(), margin, 9, GlassRenderer.getContrastTextColor(cfg), cfg.darkness > -0.25f);
		}
		ci.cancel();
	}
}
