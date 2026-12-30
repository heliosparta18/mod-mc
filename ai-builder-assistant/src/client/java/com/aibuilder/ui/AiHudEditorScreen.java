package com.aibuilder.ui;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;
import org.lwjgl.glfw.GLFW;

/**
 * Fullscreen transparent HUD layout editor with snap-to-grid overlay
 * and drag-and-drop positioning for the Mini HUD pill.
 */
public final class AiHudEditorScreen extends Screen {
	private final Screen parent;
	private boolean dragging = false;
	private int dragOffX, dragOffY;
	private long confirmResetUntil = 0L;

	public AiHudEditorScreen(Screen parent) {
		super(Component.literal("Atur Posisi HUD"));
		this.parent = parent;
	}

	@Override public boolean isPauseScreen() { return false; }

	@Override
	public void renderBackground(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
		// Transparent over live world
	}

	private int[] hudRect() {
		AiUiConfig cfg = AiUiConfig.get();
		int w = Math.round(158 * cfg.miniHudScale);
		int h = Math.round(56 * cfg.miniHudScale);
		int x = cfg.hudCustomX >= 0 ? cfg.hudCustomX : switch (cfg.miniHudCorner) {
			case "TOP_LEFT", "BOTTOM_LEFT" -> 10;
			default -> width - w - 10;
		};
		int y = cfg.hudCustomY >= 0 ? cfg.hudCustomY : switch (cfg.miniHudCorner) {
			case "BOTTOM_LEFT", "BOTTOM_RIGHT" -> height - h - 34;
			default -> 10;
		};
		return new int[]{Math.max(0, Math.min(width - w, x)), Math.max(0, Math.min(height - h, y)), w, h};
	}

	@Override
	public void render(GuiGraphics g, int mx, int my, float pt) {
		AiGridLayout.drawGridOverlay(g, width, height, 0x16FFFFFF);
		int[] r = hudRect();
		int accent = AiTheme.accent();
		AiUiFx.drawGlassPanel(g, r[0], r[1], r[2], r[3], 10, AiTheme.panelMain(), AiTheme.borderActive());
		AiFont.drawBold(g, font, "Mini HUD Preview", r[0] + 10, r[1] + 10, AiTheme.TEXT_PRIMARY);
		AiFont.draw(g, font, "Seret ke posisi pilihan", r[0] + 10, r[1] + 24, AiTheme.TEXT_SECONDARY);
		AiFont.draw(g, font, r[0] + ", " + r[1], r[0] + 10, r[1] + 38, accent);

		// Bottom toolbar
		int tw = 220, th = 28;
		int tx = (width - tw) / 2, ty = height - 42;
		AiUiFx.drawGlassPanel(g, tx, ty, tw, th, 10, AiTheme.panelMain(), AiTheme.BORDER_HAIRLINE);
		boolean armed = System.currentTimeMillis() < confirmResetUntil;
		AiUiFx.drawGlassPanel(g, tx + 6, ty + 5, 100, 18, 6, AiTheme.SURFACE_HOVER, armed ? AiTheme.STATUS_ERROR : AiTheme.BORDER_HAIRLINE);
		AiFont.drawCentered(g, font, armed ? "Yakin Reset?" : "Reset Layout", tx + 56, ty + 10, armed ? AiTheme.STATUS_ERROR : AiTheme.TEXT_SECONDARY);
		AiUiFx.drawGlassPanel(g, tx + 114, ty + 5, 100, 18, 6, AiTheme.withAlpha(accent, 0.22f), AiTheme.borderActive());
		AiFont.drawCenteredBold(g, font, "Selesai", tx + 164, ty + 10, AiTheme.TEXT_PRIMARY);
	}

	@Override
	public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
		double mx = event.x(), my = event.y();
		int tw = 220, tx = (width - tw) / 2, ty = height - 42;
		if (mx >= tx + 6 && mx <= tx + 106 && my >= ty + 5 && my <= ty + 23) {
			if (System.currentTimeMillis() < confirmResetUntil) {
				AiUiConfig.get().resetLayoutOnly();
				confirmResetUntil = 0L;
				AiUiAudio.playClick();
			} else {
				confirmResetUntil = System.currentTimeMillis() + 3000L;
			}
			return true;
		}
		if (mx >= tx + 114 && mx <= tx + 214 && my >= ty + 5 && my <= ty + 23) {
			AiUiConfig.get().save();
			minecraft.setScreen(parent);
			return true;
		}
		int[] r = hudRect();
		if (mx >= r[0] && mx <= r[0] + r[2] && my >= r[1] && my <= r[1] + r[3]) {
			dragging = true;
			dragOffX = (int) mx - r[0];
			dragOffY = (int) my - r[1];
			return true;
		}
		return super.mouseClicked(event, doubleClick);
	}

	@Override
	public boolean mouseDragged(MouseButtonEvent event, double dx, double dy) {
		if (dragging) {
			AiUiConfig cfg = AiUiConfig.get();
			int nx = AiGridLayout.snap((int) event.x() - dragOffX);
			int ny = AiGridLayout.snap((int) event.y() - dragOffY);
			cfg.hudCustomX = Math.max(0, Math.min(width - 40, nx));
			cfg.hudCustomY = Math.max(0, Math.min(height - 24, ny));
			return true;
		}
		return super.mouseDragged(event, dx, dy);
	}

	@Override
	public boolean mouseReleased(MouseButtonEvent event) {
		if (dragging) {
			dragging = false;
			AiUiConfig.get().save();
		}
		return super.mouseReleased(event);
	}

	@Override
	public boolean keyPressed(KeyEvent event) {
		if (event.key() == GLFW.GLFW_KEY_ESCAPE) {
			AiUiConfig.get().save();
			minecraft.setScreen(parent);
			return true;
		}
		return super.keyPressed(event);
	}
}
