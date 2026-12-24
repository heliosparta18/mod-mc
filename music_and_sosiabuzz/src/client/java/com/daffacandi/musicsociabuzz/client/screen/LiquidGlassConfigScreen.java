package com.daffacandi.musicsociabuzz.client.screen;

import com.daffacandi.musicsociabuzz.client.config.GlassConfig;
import com.daffacandi.musicsociabuzz.client.render.GlassAnimator;
import com.daffacandi.musicsociabuzz.client.render.GlassRenderer;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractButton;
import net.minecraft.client.gui.components.AbstractSliderButton;
import net.minecraft.client.gui.narration.NarrationElementOutput;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.InputWithModifiers;
import net.minecraft.network.chat.Component;
import org.jetbrains.annotations.Nullable;

import java.util.function.Consumer;
import java.util.function.Function;

public class LiquidGlassConfigScreen extends Screen {
	private static final int PANEL_W = 340;
	private static final int PANEL_H = 288;
	private static final long ANIM_DURATION_MS = 240L;

	@Nullable
	private final Screen parent;
	private final GlassConfig backup;
	private long openTimeMs;
	private boolean closing = false;
	private long closeStartMs;
	private float currentAlpha = 1.0f;

	private GlassToggleButton enabledBtn;
	private GlassToggleButton smoothBtn;
	private GlassSlider blurSlider;
	private GlassSlider darknessSlider;
	private GlassSlider opacitySlider;
	private GlassSlider radiusSlider;
	private GlassSlider borderSlider;
	private GlassSlider refractionSlider;

	public LiquidGlassConfigScreen(@Nullable Screen parent) {
		super(Component.literal("Liquid Glass Settings"));
		this.parent = parent;
		this.backup = GlassConfig.get().copy();
		this.openTimeMs = System.currentTimeMillis();
	}

	@Override
	protected void init() {
		clearWidgets();
		GlassConfig cfg = GlassConfig.get();

		int px = (this.width - PANEL_W) / 2;
		int py = Math.max(8, (this.height - PANEL_H) / 2);
		int innerX = px + 16;
		int innerW = PANEL_W - 32;
		int halfW = (innerW - 8) / 2;

		int y = py + 30;
		enabledBtn = addRenderableWidget(new GlassToggleButton(
				innerX, y, halfW, 20, "Enabled", cfg.enabled,
				val -> cfg.enabled = val
		));
		smoothBtn = addRenderableWidget(new GlassToggleButton(
				innerX + halfW + 8, y, halfW, 20, "Smooth Anim", cfg.smoothTransition,
				val -> cfg.smoothTransition = val
		));

		y += 26;
		blurSlider = addRenderableWidget(new GlassSlider(
				innerX, y, innerW, 20, cfg.blurRadius / 100.0,
				v -> Component.literal("Blur: " + Math.round(v * 100.0) + "%"),
				v -> { cfg.blurRadius = (float) (v * 100.0); cfg.syncActiveProfile(); }
		));

		y += 24;
		darknessSlider = addRenderableWidget(new GlassSlider(
				innerX, y, innerW, 20, (cfg.darkness + 1.0) * 0.5,
				v -> Component.literal("Terang / Gelap: " + Math.round((v * 2.0 - 1.0) * 100.0) + "%"),
				v -> { cfg.darkness = (float) (v * 2.0 - 1.0); cfg.syncActiveProfile(); }
		));

		y += 24;
		opacitySlider = addRenderableWidget(new GlassSlider(
				innerX, y, innerW, 20, cfg.opacity,
				v -> Component.literal("Opacity: " + Math.round(v * 100.0) + "%"),
				v -> { cfg.opacity = v.floatValue(); cfg.syncActiveProfile(); }
		));

		y += 24;
		radiusSlider = addRenderableWidget(new GlassSlider(
				innerX, y, innerW, 20, cfg.cornerRadius / 24.0,
				v -> Component.literal("Corner Radius: " + Math.round(v * 24.0) + " px"),
				v -> { cfg.cornerRadius = (float) (v * 24.0); cfg.syncActiveProfile(); }
		));

		y += 24;
		borderSlider = addRenderableWidget(new GlassSlider(
				innerX, y, innerW, 20, cfg.borderHighlight,
				v -> Component.literal("Border Glow: " + Math.round(v * 100.0) + "%"),
				v -> { cfg.borderHighlight = v.floatValue(); cfg.syncActiveProfile(); }
		));

		y += 24;
		refractionSlider = addRenderableWidget(new GlassSlider(
				innerX, y, innerW, 20, cfg.refraction,
				v -> Component.literal("Refraction: " + Math.round(v * 100.0) + "%"),
				v -> { cfg.refraction = v.floatValue(); cfg.syncActiveProfile(); }
		));

		y += 28;
		int presetW = (innerW - 12) / 4;
		addRenderableWidget(new GlassActionButton(innerX, y, presetW, 20, Component.literal("Clear"), () -> applyPreset("CLEAR")));
		addRenderableWidget(new GlassActionButton(innerX + presetW + 4, y, presetW, 20, Component.literal("Frosted"), () -> applyPreset("FROSTED")));
		addRenderableWidget(new GlassActionButton(innerX + (presetW + 4) * 2, y, presetW, 20, Component.literal("Dark Smoke"), () -> applyPreset("DARK_SMOKE")));
		addRenderableWidget(new GlassActionButton(innerX + (presetW + 4) * 3, y, presetW, 20, Component.literal("Liquid Glass"), () -> applyPreset("LIQUID_GLASS")));

		y += 26;
		addRenderableWidget(new GlassActionButton(innerX, y, halfW, 20, Component.literal("Reset Tema Ini"), () -> {
			cfg.resetActiveTheme();
			syncWidgetsFromConfig();
		}));
		addRenderableWidget(new GlassActionButton(innerX + halfW + 8, y, halfW, 20, Component.literal("Simpan & Tutup"), () -> {
			cfg.save();
			beginClose();
		}));
	}

	private void applyPreset(String preset) {
		GlassConfig.get().applyPreset(preset);
		syncWidgetsFromConfig();
	}

	private void syncWidgetsFromConfig() {
		GlassConfig cfg = GlassConfig.get();
		enabledBtn.setValue(cfg.enabled);
		smoothBtn.setValue(cfg.smoothTransition);
		blurSlider.setNormalizedValue(cfg.blurRadius / 100.0);
		darknessSlider.setNormalizedValue((cfg.darkness + 1.0) * 0.5);
		opacitySlider.setNormalizedValue(cfg.opacity);
		radiusSlider.setNormalizedValue(cfg.cornerRadius / 24.0);
		borderSlider.setNormalizedValue(cfg.borderHighlight);
		refractionSlider.setNormalizedValue(cfg.refraction);
	}

	private void beginClose() {
		if (!GlassConfig.get().smoothTransition) {
			if (this.minecraft != null) {
				this.minecraft.setScreen(parent);
			}
			return;
		}
		if (!closing) {
			closing = true;
			closeStartMs = System.currentTimeMillis();
		}
	}

	@Override
	public void onClose() {
		GlassConfig.get().copyFrom(backup);
		beginClose();
	}

	@Override
	public void renderBackground(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
	}

	@Override
	public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
		GlassAnimator.tickFrame();
		GlassConfig cfg = GlassConfig.get();

		if (closing) {
			float t = (System.currentTimeMillis() - closeStartMs) / (float) ANIM_DURATION_MS;
			if (t >= 1.0f) {
				if (this.minecraft != null) {
					this.minecraft.setScreen(parent);
				}
				return;
			}
			currentAlpha = 1.0f - GlassAnimator.easeOutCubic(t);
		} else if (cfg.smoothTransition) {
			float t = (System.currentTimeMillis() - openTimeMs) / (float) ANIM_DURATION_MS;
			currentAlpha = GlassAnimator.easeIosSpring(t);
		} else {
			currentAlpha = 1.0f;
		}

		if (this.minecraft != null && this.minecraft.level == null && parent != null) {
			parent.render(g, -1, -1, partialTick);
		}

		GlassRenderer.applyBlur(g, cfg);

		int px = (this.width - PANEL_W) / 2;
		int py = Math.max(8, (this.height - PANEL_H) / 2);
		float scale = 0.94f + 0.06f * currentAlpha;

		g.pose().pushMatrix();
		g.pose().translate(this.width * 0.5f, this.height * 0.5f);
		g.pose().scale(scale, scale);
		g.pose().translate(-this.width * 0.5f, -this.height * 0.5f);

		if (!cfg.enabled) {
			GlassRenderer.renderGlassPanelWithColor(g, px, py, PANEL_W, PANEL_H, 12.0f, 0xAA181C24, 0.35f * currentAlpha);
		} else {
			GlassRenderer.renderGlassPanel(g, px, py, PANEL_W, PANEL_H, cfg, currentAlpha);
		}

		int titleColor = cfg.enabled ? GlassRenderer.getContrastTextColor(cfg) : 0xFFFFFFFF;
		g.drawCenteredString(this.font, this.title, this.width / 2, py + 11, titleColor);

		super.render(g, mouseX, mouseY, partialTick);
		g.pose().popMatrix();
	}

	@Override
	public boolean isPauseScreen() {
		return false;
	}

	private final class GlassActionButton extends AbstractButton {
		private final Runnable onPress;

		GlassActionButton(int x, int y, int w, int h, Component message, Runnable onPress) {
			super(x, y, w, h, message);
			this.onPress = onPress;
		}

		@Override
		public void onPress(InputWithModifiers modifiers) {
			this.onPress.run();
		}

		@Override
		protected void renderContents(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
			GlassRenderer.renderGlassButton(g, LiquidGlassConfigScreen.this.font, getX(), getY(), getWidth(), getHeight(),
					getMessage(), isHoveredOrFocused(), this.active, GlassConfig.get(), currentAlpha);
		}

		@Override
		protected void updateWidgetNarration(NarrationElementOutput narration) {
			defaultButtonNarrationText(narration);
		}
	}

	private final class GlassToggleButton extends AbstractButton {
		private final String label;
		private final Consumer<Boolean> onToggle;
		private boolean value;

		GlassToggleButton(int x, int y, int w, int h, String label, boolean initial, Consumer<Boolean> onToggle) {
			super(x, y, w, h, Component.literal(label + ": " + (initial ? "ON" : "OFF")));
			this.label = label;
			this.value = initial;
			this.onToggle = onToggle;
		}

		void setValue(boolean v) {
			this.value = v;
			setMessage(Component.literal(label + ": " + (v ? "ON" : "OFF")));
		}

		@Override
		public void onPress(InputWithModifiers modifiers) {
			setValue(!this.value);
			this.onToggle.accept(this.value);
		}

		@Override
		protected void renderContents(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
			GlassRenderer.renderGlassButton(g, LiquidGlassConfigScreen.this.font, getX(), getY(), getWidth(), getHeight(),
					getMessage(), isHoveredOrFocused(), this.active, GlassConfig.get(), currentAlpha);
		}

		@Override
		protected void updateWidgetNarration(NarrationElementOutput narration) {
			defaultButtonNarrationText(narration);
		}
	}

	private final class GlassSlider extends AbstractSliderButton {
		private final Function<Double, Component> formatter;
		private final Consumer<Double> onChange;
		private float visualValue;

		GlassSlider(int x, int y, int w, int h, double initialValue,
					Function<Double, Component> formatter, Consumer<Double> onChange) {
			super(x, y, w, h, formatter.apply(initialValue), Math.max(0.0, Math.min(1.0, initialValue)));
			this.formatter = formatter;
			this.onChange = onChange;
			this.visualValue = (float) this.value;
		}

		void setNormalizedValue(double v) {
			this.value = Math.max(0.0, Math.min(1.0, v));
			updateMessage();
		}

		@Override
		protected void updateMessage() {
			setMessage(formatter.apply(this.value));
		}

		@Override
		protected void applyValue() {
			onChange.accept(this.value);
		}

		@Override
		public void renderWidget(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
			this.visualValue = GlassAnimator.step(this.visualValue, (float) this.value, 18.0f);
			GlassConfig cfg = GlassConfig.get();
			int trackColor = GlassRenderer.computeTintColor(cfg, currentAlpha * 0.7f);
			float r = Math.min(cfg.cornerRadius, getHeight() * 0.35f);
			GlassRenderer.renderGlassPanelWithColor(g, getX(), getY(), getWidth(), getHeight(), r,
					trackColor, (isHoveredOrFocused() ? 0.55f : cfg.borderHighlight) * currentAlpha);

			int fillW = Math.max(8, Math.round(this.visualValue * (getWidth() - 4)));
			int fillColor = (Math.round(90.0f * currentAlpha) << 24) | 0xFFFFFF;
			GlassRenderer.renderGlassPanelWithColor(g, getX() + 2, getY() + 2, fillW, getHeight() - 4,
					Math.max(2.0f, r - 2.0f), fillColor, 0.25f * currentAlpha);

			int textColor = GlassRenderer.getContrastTextColor(cfg);
			g.drawCenteredString(LiquidGlassConfigScreen.this.font, getMessage(),
					getX() + getWidth() / 2, getY() + (getHeight() - 8) / 2, textColor);
		}
	}
}
