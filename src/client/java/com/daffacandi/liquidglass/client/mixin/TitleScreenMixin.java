package com.daffacandi.liquidglass.client.mixin;

import com.daffacandi.liquidglass.client.config.GlassConfig;
import com.daffacandi.liquidglass.client.render.GlassAnimator;
import com.daffacandi.liquidglass.client.render.GlassRenderer;
import com.daffacandi.liquidglass.client.screen.GlassButton;
import com.daffacandi.liquidglass.client.screen.LiquidGlassConfigScreen;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.PlayerFaceRenderer;
import net.minecraft.client.gui.components.SplashRenderer;
import net.minecraft.client.gui.components.SpriteIconButton;
import net.minecraft.client.gui.components.events.GuiEventListener;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;
import net.minecraft.util.Util;
import net.minecraft.world.entity.player.PlayerSkin;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

@Mixin(TitleScreen.class)
public abstract class TitleScreenMixin extends Screen {
	@Shadow
	private SplashRenderer splash;

	@Unique
	private Supplier<PlayerSkin> liquidglass$skinSupplier;
	@Unique
	private String liquidglass$playerName = "Player";
	@Unique
	private int liquidglass$skinPillX;
	@Unique
	private int liquidglass$skinPillY;
	@Unique
	private int liquidglass$skinPillW;

	protected TitleScreenMixin(Component title) {
		super(title);
	}

	@Inject(method = "init", at = @At("TAIL"))
	private void liquidglass$rearrangeTitleButtons(CallbackInfo ci) {
		this.splash = null;

		this.addRenderableWidget(new GlassButton(
				this.width - 54, 8, 46, 20,
				Component.literal("Glass"),
				() -> {
					if (this.minecraft != null) {
						this.minecraft.setScreen(new LiquidGlassConfigScreen(this));
					}
				}
		));

		List<SpriteIconButton> iconButtons = new ArrayList<>();
		for (GuiEventListener child : this.children()) {
			if (child instanceof SpriteIconButton sib) {
				iconButtons.add(sib);
			}
		}

		if (this.minecraft != null) {
			this.liquidglass$playerName = this.minecraft.getUser().getName();
			this.liquidglass$skinSupplier = this.minecraft.getSkinManager().createLookup(this.minecraft.getGameProfile(), true);
		}

		int nameW = this.font.width(this.liquidglass$playerName);
		this.liquidglass$skinPillW = 24 + nameW + 10;
		int totalRowW = iconButtons.size() * 24 + this.liquidglass$skinPillW;
		int startX = (this.width - totalRowW) / 2;
		int rowY = this.height - 34;

		for (int i = 0; i < iconButtons.size(); i++) {
			iconButtons.get(i).setPosition(startX + i * 24, rowY);
		}
		this.liquidglass$skinPillX = startX + iconButtons.size() * 24;
		this.liquidglass$skinPillY = rowY;
	}

	@Inject(method = "render", at = @At("TAIL"))
	private void liquidglass$renderBottomSkinAndSplash(GuiGraphics g, int mouseX, int mouseY, float partialTick, CallbackInfo ci) {
		GlassConfig cfg = GlassConfig.get();

		if (cfg.enabled) {
			GlassRenderer.renderGlassPanelWithColor(g, this.liquidglass$skinPillX, this.liquidglass$skinPillY,
					this.liquidglass$skinPillW, 20, 8.0f, GlassRenderer.computeTintColor(cfg, 0.72f), cfg.borderHighlight);
		}
		if (this.liquidglass$skinSupplier != null) {
			PlayerFaceRenderer.draw(g, this.liquidglass$skinSupplier.get(),
					this.liquidglass$skinPillX + 4, this.liquidglass$skinPillY + 3, 14);
		}
		int nameColor = cfg.enabled ? GlassRenderer.getContrastTextColor(cfg) : 0xFFFFFFFF;
		g.drawString(this.font, this.liquidglass$playerName,
				this.liquidglass$skinPillX + 22, this.liquidglass$skinPillY + 6, nameColor, true);

		String customSplash = "Created by Daffa & Capwag";
		float pulse = 1.0f - Mth.abs(Mth.sin((float) (Util.getMillis() % 1000L) / 1000.0f * (float) (Math.PI * 2.0))) * 0.08f;
		float scale = (1.6f * 100.0f / (this.font.width(customSplash) + 32)) * pulse;
		float timeShift = (Util.getMillis() % 4500L) / 4500.0f;

		g.pose().pushMatrix();
		g.pose().translate(this.width / 2.0f + 123.0f, 69.0f);
		g.pose().rotate(-0.34906584f);
		g.pose().scale(scale, scale);

		int totalW = this.font.width(customSplash);
		int curX = -totalW / 2;
		float envLum = GlassRenderer.sampleEnvironmentLuminance();
		float sat = envLum > 0.6f ? 0.78f : 0.62f;
		float val = envLum > 0.6f ? 0.90f : 1.0f;

		for (int i = 0; i < customSplash.length(); i++) {
			String ch = String.valueOf(customSplash.charAt(i));
			float hue = (timeShift + (i / (float) customSplash.length()) * 0.65f) % 1.0f;
			int rgb = Mth.hsvToRgb(hue, sat, val);
			g.drawString(this.font, ch, curX, -8, 0xFF000000 | rgb, true);
			curX += this.font.width(ch);
		}
		g.pose().popMatrix();
	}

	@Override
	public void renderPanorama(GuiGraphics g, float partialTick) {
		super.renderPanorama(g, partialTick);
		GlassAnimator.tickFrame();
		GlassConfig cfg = GlassConfig.get();
		if (!cfg.enabled) {
			return;
		}
		GlassRenderer.applyBlur(g, cfg);
		int panelW = 228;
		int panelH = 148;
		int panelX = (this.width - panelW) / 2;
		int panelY = this.height / 4 + 38;
		GlassRenderer.renderGlassPanel(g, panelX, panelY, panelW, panelH, cfg, 1.0f);
	}
}
