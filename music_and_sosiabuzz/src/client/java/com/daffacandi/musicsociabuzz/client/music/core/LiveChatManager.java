package com.daffacandi.musicsociabuzz.client.music.core;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import org.jetbrains.annotations.Nullable;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.net.Socket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.WebSocket;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Lightweight background live-chat client supporting:
 * - Twitch IRC (irc.chat.twitch.tv:6667, anonymous read-only, zero API key)
 * - YouTube Live Chat (live_chat popout continuation polling by video ID)
 */
public final class LiveChatManager implements AutoCloseable {
	private static final LiveChatManager INSTANCE = new LiveChatManager();
	private static final int MAX_MESSAGES = 24;
	private static final Gson GSON = new Gson();
	private static final Pattern YT_CONT = Pattern.compile("\"continuation\"\\s*:\\s*\"([^\"]+)\"");
	private static final Pattern YT_KEY = Pattern.compile("\"INNERTUBE_API_KEY\"\\s*:\\s*\"([^\"]+)\"");

	private final HttpClient http = HttpClient.newBuilder()
			.connectTimeout(Duration.ofSeconds(8))
			.followRedirects(HttpClient.Redirect.NORMAL)
			.build();
	private final AtomicReference<List<ChatEntry>> messagesRef = new AtomicReference<>(List.of());
	private final Deque<ChatEntry> ring = new ArrayDeque<>(MAX_MESSAGES);
	private final AtomicBoolean running = new AtomicBoolean(false);

	@Nullable
	private ExecutorService executor;
	@Nullable
	private volatile Socket twitchSocket;
	@Nullable
	private volatile WebSocket tikTokSocket;
	private volatile String statusText = "Disconnected";

	private LiveChatManager() {
	}

	public static LiveChatManager get() {
		return INSTANCE;
	}

	public record ChatEntry(String author, String message, int authorColor) {
	}

	public List<ChatEntry> messages() {
		return messagesRef.get();
	}

	public String status() {
		return statusText;
	}

	public boolean isConnected() {
		return running.get();
	}

	public void connect(MusicConfig.ChatPlatform platform, String target) {
		disconnect();
		String clean = target == null ? "" : target.trim();
		if (platform != MusicConfig.ChatPlatform.TIKTOK && clean.isEmpty()) {
			statusText = "Enter channel or video ID";
			return;
		}
		if (platform == MusicConfig.ChatPlatform.TIKTOK && clean.isEmpty()) {
			clean = "ws://localhost:21213/";
		}
		MusicConfig cfg = MusicConfig.get();
		cfg.chatPlatform = platform;
		cfg.setCurrentChatTarget(clean);
		cfg.chatEnabled = true;
		cfg.save();

		running.set(true);
		statusText = "Connecting...";
		final String finalTarget = clean;
		executor = Executors.newSingleThreadExecutor(r -> {
			Thread t = new Thread(r, "Clarity-LiveChat");
			t.setDaemon(true);
			return t;
		});
		if (platform == MusicConfig.ChatPlatform.TWITCH) {
			executor.submit(() -> runTwitchIrc(finalTarget.toLowerCase(Locale.ROOT).replace("#", "")));
		} else if (platform == MusicConfig.ChatPlatform.TIKTOK) {
			String wsUrl = finalTarget.startsWith("ws://") || finalTarget.startsWith("wss://")
					? finalTarget
					: "ws://localhost:21213/";
			executor.submit(() -> runTikTokWebSocket(wsUrl));
		} else {
			executor.submit(() -> runYouTubeLive(extractVideoId(finalTarget)));
		}
	}

	public void disconnect() {
		running.set(false);
		statusText = "Disconnected";
		Socket s = twitchSocket;
		if (s != null) {
			try {
				s.close();
			} catch (Throwable ignored) {
			}
			twitchSocket = null;
		}
		WebSocket ws = tikTokSocket;
		if (ws != null) {
			try {
				ws.sendClose(WebSocket.NORMAL_CLOSURE, "bye");
			} catch (Throwable ignored) {
			}
			tikTokSocket = null;
		}
		if (executor != null) {
			executor.shutdownNow();
			executor = null;
		}
	}

	private void pushMessage(String author, String msg, int color) {
		synchronized (ring) {
			if (ring.size() >= MAX_MESSAGES) {
				ring.removeFirst();
			}
			ring.addLast(new ChatEntry(author, msg, color));
			messagesRef.set(List.copyOf(ring));
		}
	}

	private void runTwitchIrc(String channel) {
		try (Socket socket = new Socket("irc.chat.twitch.tv", 6667)) {
			twitchSocket = socket;
			socket.setSoTimeout(30_000);
			BufferedWriter out = new BufferedWriter(new OutputStreamWriter(socket.getOutputStream(), StandardCharsets.UTF_8));
			BufferedReader in = new BufferedReader(new InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8));

			out.write("NICK justinfan" + (10000 + (int) (System.currentTimeMillis() % 89999)) + "\r\n");
			out.write("JOIN #" + channel + "\r\n");
			out.flush();
			statusText = "Twitch: #" + channel;
			pushMessage("System", "Connected to #" + channel, 0xFF9146FF);

			String line;
			while (running.get() && (line = in.readLine()) != null) {
				if (line.startsWith("PING ")) {
					out.write("PONG " + line.substring(5) + "\r\n");
					out.flush();
					continue;
				}
				int privIdx = line.indexOf(" PRIVMSG #");
				if (privIdx > 0) {
					int bang = line.indexOf('!');
					String user = (bang > 1) ? line.substring(1, bang) : "viewer";
					int msgStart = line.indexOf(" :", privIdx);
					if (msgStart > 0) {
						String text = line.substring(msgStart + 2);
						pushMessage(user, text, 0xFFA970FF);
					}
				}
			}
		} catch (Throwable t) {
			if (running.get()) {
				statusText = "Error: " + (t.getMessage() == null ? "Disconnected" : t.getMessage());
			}
		} finally {
			running.set(false);
			twitchSocket = null;
		}
	}

	private void runYouTubeLive(String videoId) {
		try {
			HttpRequest pageReq = HttpRequest.newBuilder(URI.create("https://www.youtube.com/live_chat?is_popout=1&v=" + videoId))
					.timeout(Duration.ofSeconds(12))
					.header("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64)")
					.GET()
					.build();
			HttpResponse<String> pageResp = http.send(pageReq, HttpResponse.BodyHandlers.ofString());
			String html = pageResp.body();

			Matcher keyM = YT_KEY.matcher(html);
			Matcher contM = YT_CONT.matcher(html);
			if (!keyM.find() || !contM.find()) {
				statusText = "Stream offline / chat unavailable";
				running.set(false);
				return;
			}
			String apiKey = keyM.group(1);
			String continuation = contM.group(1);
			statusText = "YouTube: " + videoId;
			pushMessage("System", "Connected to YouTube Live", 0xFFFF4444);

			while (running.get() && continuation != null) {
				String bodyJson = "{\"context\":{\"client\":{\"clientName\":\"WEB\",\"clientVersion\":\"2.20240101.00.00\"}},\"continuation\":\""
						+ continuation + "\"}";
				HttpRequest apiReq = HttpRequest.newBuilder(
								URI.create("https://www.youtube.com/youtubei/v1/live_chat/get_live_chat?key=" + apiKey))
						.timeout(Duration.ofSeconds(10))
						.header("Content-Type", "application/json")
						.POST(HttpRequest.BodyPublishers.ofString(bodyJson))
						.build();
				HttpResponse<String> apiResp = http.send(apiReq, HttpResponse.BodyHandlers.ofString());
				if (apiResp.statusCode() != 200) {
					Thread.sleep(2000L);
					continue;
				}
				JsonObject root = GSON.fromJson(apiResp.body(), JsonObject.class);
				continuation = parseYouTubeActions(root);
				Thread.sleep(1500L);
			}
		} catch (Throwable t) {
			if (running.get()) {
				statusText = "YT Error: " + (t.getMessage() == null ? "Stopped" : t.getMessage());
			}
		} finally {
			running.set(false);
		}
	}

	@Nullable
	private String parseYouTubeActions(@Nullable JsonObject root) {
		if (root == null || !root.has("continuationContents")) {
			return null;
		}
		JsonObject cc = root.getAsJsonObject("continuationContents");
		if (!cc.has("liveChatContinuation")) {
			return null;
		}
		JsonObject lcc = cc.getAsJsonObject("liveChatContinuation");
		if (lcc.has("actions") && lcc.get("actions").isJsonArray()) {
			for (JsonElement el : lcc.getAsJsonArray("actions")) {
				if (!el.isJsonObject()) continue;
				JsonObject act = el.getAsJsonObject();
				if (!act.has("addChatItemAction")) continue;
				JsonObject item = act.getAsJsonObject("addChatItemAction").getAsJsonObject("item");
				if (item == null || !item.has("liveChatTextMessageRenderer")) continue;
				JsonObject msgObj = item.getAsJsonObject("liveChatTextMessageRenderer");
				String author = msgObj.has("authorName")
						? msgObj.getAsJsonObject("authorName").get("simpleText").getAsString()
						: "Viewer";
				StringBuilder text = new StringBuilder();
				if (msgObj.has("message") && msgObj.getAsJsonObject("message").has("runs")) {
					JsonArray runs = msgObj.getAsJsonObject("message").getAsJsonArray("runs");
					for (JsonElement r : runs) {
						if (r.isJsonObject() && r.getAsJsonObject().has("text")) {
							text.append(r.getAsJsonObject().get("text").getAsString());
						}
					}
				}
				if (!text.isEmpty()) {
					pushMessage(author, text.toString(), 0xFFFF6B6B);
				}
			}
		}
		if (lcc.has("continuations") && lcc.get("continuations").isJsonArray()) {
			JsonArray conts = lcc.getAsJsonArray("continuations");
			if (!conts.isEmpty() && conts.get(0).isJsonObject()) {
				JsonObject c0 = conts.get(0).getAsJsonObject();
				if (c0.has("invalidationContinuationData")) {
					return c0.getAsJsonObject("invalidationContinuationData").get("continuation").getAsString();
				}
				if (c0.has("timedContinuationData")) {
					return c0.getAsJsonObject("timedContinuationData").get("continuation").getAsString();
				}
			}
		}
		return null;
	}

	private void runTikTokWebSocket(String wsUrl) {
		try {
			StringBuilder frameBuf = new StringBuilder();
			WebSocket ws = http.newWebSocketBuilder()
					.connectTimeout(Duration.ofSeconds(5))
					.buildAsync(URI.create(wsUrl), new WebSocket.Listener() {
						@Override
						public CompletionStage<?> onText(WebSocket webSocket, CharSequence data, boolean last) {
							frameBuf.append(data);
							if (last) {
								handleTikFinityJson(frameBuf.toString());
								frameBuf.setLength(0);
							}
							webSocket.request(1);
							return null;
						}

						@Override
						public void onError(WebSocket webSocket, Throwable error) {
							if (running.get()) {
								statusText = "TikFinity offline";
								running.set(false);
							}
						}

						@Override
						public CompletionStage<?> onClose(WebSocket webSocket, int statusCode, String reason) {
							if (running.get()) {
								statusText = "TikTok disconnected";
								running.set(false);
							}
							return null;
						}
					}).join();
			tikTokSocket = ws;
			statusText = "TikTok (TikFinity)";
			pushMessage("System", "Connected to TikFinity (" + wsUrl + ")", 0xFFFE2C55);
		} catch (Throwable t) {
			statusText = "Start TikFinity first";
			running.set(false);
		}
	}

	private void handleTikFinityJson(String json) {
		try {
			JsonObject root = GSON.fromJson(json, JsonObject.class);
			if (root == null || !root.has("event") || !root.has("data")) {
				return;
			}
			String ev = root.get("event").getAsString();
			JsonObject data = root.getAsJsonObject("data");
			String user = data.has("nickname") ? data.get("nickname").getAsString()
					: (data.has("uniqueId") ? data.get("uniqueId").getAsString() : "Viewer");
			if ("chat".equals(ev) && data.has("comment")) {
				pushMessage(user, data.get("comment").getAsString(), 0xFF25F4EE);
			} else if ("gift".equals(ev) && data.has("giftName")) {
				int count = data.has("repeatCount") ? data.get("repeatCount").getAsInt() : 1;
				pushMessage(user, "sent " + data.get("giftName").getAsString() + " x" + count, 0xFFFE2C55);
			}
		} catch (Throwable ignored) {
		}
	}

	private static String extractVideoId(String input) {
		int vIdx = input.indexOf("v=");
		if (vIdx >= 0) {
			String sub = input.substring(vIdx + 2);
			int amp = sub.indexOf('&');
			return amp > 0 ? sub.substring(0, amp) : sub;
		}
		int slash = input.lastIndexOf('/');
		return slash >= 0 ? input.substring(slash + 1) : input;
	}

	@Override
	public void close() {
		disconnect();
		synchronized (ring) {
			ring.clear();
		}
		messagesRef.set(List.of());
	}
}
