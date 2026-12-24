package com.daffacandi.musicsociabuzz.client;

import com.daffacandi.musicsociabuzz.client.config.GlassConfig;
import com.daffacandi.musicsociabuzz.client.music.audio.HybridMusicProvider;
import com.daffacandi.musicsociabuzz.client.music.core.LiveChatManager;
import com.daffacandi.musicsociabuzz.client.music.core.MusicManager;
import com.daffacandi.musicsociabuzz.client.music.core.SociaBuzzManager;
import com.daffacandi.musicsociabuzz.client.music.input.MusicInputHandler;
import com.daffacandi.musicsociabuzz.client.music.render.LiveChatOverlay;
import com.daffacandi.musicsociabuzz.client.music.render.MusicHudOverlay;
import com.daffacandi.musicsociabuzz.client.music.render.SociaBuzzOverlay;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.rendering.v1.HudRenderCallback;

public class MusicSociaBuzzClient implements ClientModInitializer {
	@Override
	public void onInitializeClient() {
		GlassConfig.get();

		MusicManager.get().init(HybridMusicProvider::new);
		MusicInputHandler.register();
		HudRenderCallback.EVENT.register(MusicHudOverlay::render);
		HudRenderCallback.EVENT.register(LiveChatOverlay::render);
		HudRenderCallback.EVENT.register(SociaBuzzOverlay::render);
		ClientLifecycleEvents.CLIENT_STOPPING.register(client -> {
			SociaBuzzManager.get().close();
			LiveChatManager.get().close();
			MusicManager.get().close();
		});
	}
}
