package com.daffacandi.claritystream.client.music.render;

import com.daffacandi.claritystream.client.config.GlassConfig;
import com.daffacandi.claritystream.client.music.core.LiveChatManager;
import com.daffacandi.claritystream.client.music.core.MusicConfig;
import com.daffacandi.claritystream.client.music.core.MusicManager;
import com.daffacandi.claritystream.client.render.GlassAnimator;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;

import java.util.List;

/**
 * Renders the Streamer Live Chat overlay on the left side of the screen.
 */
public final class LiveChatOverlay {
	private static final int PANEL_W = 190;
	private static final int MAX_VISIBLE = 6;
	private static float animatedAlpha = 0.0f;

	private LiveChatOverlay() {
	}

	public static void render(GuiGraphics g, DeltaTracker deltaTracker) {
		MusicConfig mCfg = MusicConfig.get();
		if (!mCfg.chatEnabled) {
			animatedAlpha = 0.0f;
			return;
		}
		String chatStatus = LiveChatManager.get().status();
		boolean disconnected = chatStatus == null || chatStatus.toLowerCase(java.util.Locale.ROOT).contains("disconnect");
		if (mCfg.autoHideDisconnectedChat && disconnected && LiveChatManager.get().messages().isEmpty()) {
			animatedAlpha = GlassAnimator.step(animatedAlpha, 0.0f, 12.0f);
			if (animatedAlpha <= 0.01f) return;
		}
		Minecraft mc = Minecraft.getInstance();
		float target = (mc.options.hideGui || (mCfg.hideInF3 && mc.getDebugOverlay().showDebugScreen()) || mc.screen != null)
				? 0.0f : 1.0f;
		animatedAlpha = GlassAnimator.step(animatedAlpha, target, 12.0f);
		if (animatedAlpha <= 0.01f) {
			return;
		}

		List<LiveChatManager.ChatEntry> msgs = LiveChatManager.get().messages();
		int count = Math.min(MAX_VISIBLE, msgs.size());
		int panelH = 22 + Math.max(1, count) * 12;
		int px = 10;
		int py = Math.max(36, (g.guiHeight() - panelH) / 2);

		GlassConfig glassCfg = GlassConfig.get();
		MusicGlassRenderer renderer = MusicManager.get().renderer();
		renderer.renderPanel(g, px, py, PANEL_W, panelH, animatedAlpha * 0.90f, 10.0f, glassCfg);

		Font font = mc.font;
		String header = "LIVE CHAT (" + LiveChatManager.get().status() + ")";
		if (font.width(header) > PANEL_W - 14) {
			header = font.plainSubstrByWidth(header, PANEL_W - 20) + "...";
		}
		g.drawString(font, header, px + 8, py + 6, withAlpha(renderer.palette().secondaryTextArgb, animatedAlpha), false);

		if (count == 0) {
			g.drawString(font, "Waiting for chat messages...", px + 8, py + 19,
					withAlpha(renderer.palette().primaryTextArgb, animatedAlpha * 0.7f), false);
			return;
		}

		int start = msgs.size() - count;
		for (int i = 0; i < count; i++) {
			LiveChatManager.ChatEntry e = msgs.get(start + i);
			int rowY = py + 19 + i * 12;
			String line = e.author() + ": " + e.message();
			if (font.width(line) > PANEL_W - 16) {
				line = font.plainSubstrByWidth(line, PANEL_W - 22) + "...";
			}
			g.drawString(font, line, px + 8, rowY, withAlpha(renderer.palette().primaryTextArgb, animatedAlpha), false);
		}
	}

	private static int withAlpha(int argb, float alpha) {
		int a = Math.max(0, Math.min(255, Math.round(((argb >>> 24) & 0xFF) * alpha)));
		return (a << 24) | (argb & 0x00FFFFFF);
	}
}
