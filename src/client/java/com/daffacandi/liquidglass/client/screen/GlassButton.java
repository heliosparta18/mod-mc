package com.daffacandi.liquidglass.client.screen;

import com.daffacandi.liquidglass.client.config.GlassConfig;
import com.daffacandi.liquidglass.client.render.GlassRenderer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractButton;
import net.minecraft.client.gui.narration.NarrationElementOutput;
import net.minecraft.client.input.InputWithModifiers;
import net.minecraft.network.chat.Component;

public class GlassButton extends AbstractButton {
	private final Runnable onPress;

	public GlassButton(int x, int y, int w, int h, Component message, Runnable onPress) {
		super(x, y, w, h, message);
		this.onPress = onPress;
	}

	@Override
	public void onPress(InputWithModifiers modifiers) {
		this.onPress.run();
	}

	@Override
	protected void renderContents(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
		GlassConfig cfg = GlassConfig.get();
		if (cfg.enabled) {
			GlassRenderer.renderGlassButton(g, Minecraft.getInstance().font, getX(), getY(), getWidth(), getHeight(),
					getMessage(), isHoveredOrFocused(), this.active, cfg, 1.0f);
		} else {
			GlassRenderer.renderGlassPanelWithColor(g, getX(), getY(), getWidth(), getHeight(), 6.0f,
					isHoveredOrFocused() ? 0xAA2A303C : 0x88181C24, 0.35f);
			g.drawCenteredString(Minecraft.getInstance().font, getMessage(),
					getX() + getWidth() / 2, getY() + (getHeight() - 8) / 2, 0xFFFFFFFF);
		}
	}

	@Override
	protected void updateWidgetNarration(NarrationElementOutput narration) {
		defaultButtonNarrationText(narration);
	}
}
