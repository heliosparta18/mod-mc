package com.daffacandi.claritystream.client;

import com.daffacandi.claritystream.client.config.GlassConfig;
import com.daffacandi.claritystream.client.music.audio.HybridMusicProvider;
import com.daffacandi.claritystream.client.music.core.LiveChatManager;
import com.daffacandi.claritystream.client.music.core.MusicManager;
import com.daffacandi.claritystream.client.music.core.SociaBuzzManager;
import com.daffacandi.claritystream.client.music.input.MusicInputHandler;
import com.daffacandi.claritystream.client.music.render.DynamicIslandOverlay;
import com.daffacandi.claritystream.client.music.render.LiveChatOverlay;
import com.daffacandi.claritystream.client.music.render.MusicHudOverlay;
import com.daffacandi.claritystream.client.music.render.SociaBuzzOverlay;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.rendering.v1.HudRenderCallback;

public class ClarityStreamClient implements ClientModInitializer {
	@Override
	public void onInitializeClient() {
		GlassConfig.get();

		MusicManager.get().init(HybridMusicProvider::new);
		MusicInputHandler.register();
		HudRenderCallback.EVENT.register(MusicHudOverlay::render);
		HudRenderCallback.EVENT.register(DynamicIslandOverlay::render);
		HudRenderCallback.EVENT.register(LiveChatOverlay::render);
		HudRenderCallback.EVENT.register(SociaBuzzOverlay::render);
		ClientLifecycleEvents.CLIENT_STOPPING.register(client -> {
			SociaBuzzManager.get().close();
			SociaBuzzOverlay.close();
			LiveChatManager.get().close();
			MusicManager.get().close();
			com.daffacandi.claritystream.client.music.render.PosterColorExtractor.shutdown();
			com.daffacandi.claritystream.client.render.GlassRenderer.closeBackdrop();
		});
	}
}
