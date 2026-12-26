package com.daffacandi.claritystream.client.music.audio;

import com.daffacandi.claritystream.client.music.audio.MusicSourceProvider.ProviderStatus;
import com.daffacandi.claritystream.client.music.audio.MusicSourceProvider.ResolvedStream;
import com.daffacandi.claritystream.client.music.audio.MusicSourceProvider.TrackCandidate;
import com.daffacandi.claritystream.client.music.core.MusicConfig;
import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import net.fabricmc.loader.api.FabricLoader;
import org.jetbrains.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.crypto.Cipher;
import javax.crypto.spec.SecretKeySpec;
import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * Multi-Provider Orchestrator with progressive search, smart interleaving,
 * 2-thread background pre-resolve cache (15 min TTL), and explicit [ClarityMusic] logging.
 */
public final class OnlineSourceFetcher implements AutoCloseable {
	private static final Logger LOGGER = LoggerFactory.getLogger("ClarityMusic");
	private static final Gson GSON = new Gson();
	private static final String BROWSER_UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36";
	private static final Pattern SC_CLIENT_ID_PATTERN = Pattern.compile("client_id\\s*[:=]\\s*[\"']?([a-zA-Z0-9]{20,40})");
	private static final Pattern SC_SCRIPT_PATTERN = Pattern.compile("https://a-v2\\.sndcdn\\.com/assets/[^\"']+\\.js");
	private static final long STREAM_TTL_MS = 30L * 60L * 1000L;
	private static final long MAX_DISK_CACHE_BYTES = 150L * 1024L * 1024L;
	private static final Path DISK_CACHE_DIR = FabricLoader.getInstance().getConfigDir().resolve("clarity-stream").resolve("cache");
	private final ExecutorService cacheExec = Executors.newSingleThreadExecutor(r -> {
		Thread t = new Thread(r, "ClarityMusic-DiskCache");
		t.setDaemon(true);
		t.setPriority(Thread.MIN_PRIORITY);
		return t;
	});
	private final Set<String> downloadingCache = Collections.newSetFromMap(new ConcurrentHashMap<>());

	private final HttpClient http = HttpClient.newBuilder()
			.version(HttpClient.Version.HTTP_2)
			.connectTimeout(Duration.ofMillis(3500))
			.followRedirects(HttpClient.Redirect.NORMAL)
			.build();
	private final ExecutorService searchPool = Executors.newCachedThreadPool(r -> {
		Thread t = new Thread(r, "ClarityMusic-Search");
		t.setDaemon(true);
		return t;
	});
	private final ExecutorService preResolvePool = Executors.newSingleThreadExecutor(r -> {
		Thread t = new Thread(r, "ClarityMusic-PreResolve");
		t.setDaemon(true);
		t.setPriority(Thread.NORM_PRIORITY - 1);
		return t;
	});

	private final List<MusicSourceProvider> providers;
	private final Map<String, MusicSourceProvider> providerById = new LinkedHashMap<>();
	private final Map<String, ProviderInfo> providerInfos = new ConcurrentHashMap<>();
	private final Map<String, CachedStream> resolvedCache = new ConcurrentHashMap<>();
	private final Map<String, CompletableFuture<ResolvedStream>> inFlightResolves = new ConcurrentHashMap<>();
	private final Set<Process> activeYtDlp = Collections.newSetFromMap(new ConcurrentHashMap<>());
	private final AtomicLong activeSearchId = new AtomicLong(0L);
	private final AtomicLong preResolveSeq = new AtomicLong(0L);
	private final Object ytDlpLock = new Object();

	@Nullable
	private volatile String cachedScClientId;
	@Nullable
	private volatile String cachedBuvid3;
	@Nullable
	private volatile Path cachedYtDlpBin;
	@Nullable
	private volatile String cachedSpotifyToken;
	private volatile long spotifyTokenExpiresAtMs = 0L;

	public record ProviderInfo(ProviderStatus status, int count, @Nullable String error) {
		public static final ProviderInfo IDLE = new ProviderInfo(ProviderStatus.IDLE, 0, null);
	}

	private record CachedStream(ResolvedStream stream, long expiresAtMs) {
	}

	public OnlineSourceFetcher() {
		this.providers = List.of(
				new YouTubeMusicProvider(),
				new JioSaavnProvider(),
				new SoundCloudProvider(),
				new DeezerProvider(),
				new ItunesProvider(),
				new AudiusProvider(),
				new BilibiliProvider(),
				new JamendoProvider(),
				new SpotifyMetadataProvider()
		);
		for (MusicSourceProvider p : providers) {
			providerById.put(p.id(), p);
			providerInfos.put(p.id(), ProviderInfo.IDLE);
		}
		searchPool.execute(() -> {
			ensureSoundCloudClientId(false);
			ensureYtDlpBinary();
		});
		Runtime.getRuntime().addShutdownHook(new Thread(this::destroyActiveProcesses, "ClarityMusic-Shutdown"));
	}

	public List<MusicSourceProvider> providers() {
		return providers;
	}

	public ProviderStatus statusOf(String providerId) {
		return infoOf(providerId).status();
	}

	public ProviderInfo infoOf(String providerId) {
		return providerInfos.getOrDefault(providerId, ProviderInfo.IDLE);
	}

	public long nextSearchId() {
		preResolveSeq.incrementAndGet();
		return activeSearchId.incrementAndGet();
	}

	public long currentSearchId() {
		return activeSearchId.get();
	}

	public void searchProgressive(
			String query,
			long searchId,
			Consumer<List<TrackCandidate>> onPartialResult,
			Runnable onAllDone
	) {
		String q = query == null ? "" : query.trim();
		if (q.isEmpty()) {
			onAllDone.run();
			return;
		}
		final Map<String, List<TrackCandidate>> buckets = new ConcurrentHashMap<>();
		final AtomicInteger remaining = new AtomicInteger(providers.size());
		final Object mergeLock = new Object();

		for (MusicSourceProvider p : providers) {
			providerInfos.put(p.id(), new ProviderInfo(ProviderStatus.LOADING, 0, null));
			long timeoutMs = "yt".equals(p.id()) ? 5000L : 4200L;
			CompletableFuture.supplyAsync(() -> {
				long t0 = System.currentTimeMillis();
				try {
					List<TrackCandidate> res = p.search(q, 25);
					long ms = System.currentTimeMillis() - t0;
					LOGGER.info("[ClaritySearch][{}] status=200 count={} time={}ms", p.badgeCode(), res.size(), ms);
					providerInfos.put(p.id(), new ProviderInfo(ProviderStatus.OK, res.size(), null));
					return res;
				} catch (Exception e) {
					long ms = System.currentTimeMillis() - t0;
					String reason = e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName();
					LOGGER.error("[ClaritySearch][{}] status=ERR count=0 time={}ms reason={}", p.badgeCode(), ms, reason);
					providerInfos.put(p.id(), new ProviderInfo(ProviderStatus.ERROR, 0, reason));
					return List.<TrackCandidate>of();
				}
			}, searchPool).orTimeout(timeoutMs, TimeUnit.MILLISECONDS).whenComplete((res, err) -> {
				if (err != null) {
					LOGGER.error("[ClaritySearch][{}] status=TIMEOUT count=0 reason={}", p.badgeCode(), err.getMessage());
					providerInfos.put(p.id(), new ProviderInfo(ProviderStatus.ERROR, 0, "Timeout"));
				}
				if (searchId != activeSearchId.get()) {
					return;
				}
				if (res != null && !res.isEmpty()) {
					buckets.put(p.id(), res);
					List<TrackCandidate> merged;
					synchronized (mergeLock) {
						merged = interleaveBuckets(buckets, q, 80);
					}
					if (searchId == activeSearchId.get()) {
						onPartialResult.accept(merged);
					}
				}
				if (remaining.decrementAndGet() <= 0 && searchId == activeSearchId.get()) {
					onAllDone.run();
				}
			});
		}
	}

	public void loadTrendingProgressive(long searchId, Consumer<List<TrackCandidate>> onPartialResult, Runnable onDone) {
		final Map<String, List<TrackCandidate>> buckets = new ConcurrentHashMap<>();
		final AtomicInteger remaining = new AtomicInteger(2);
		final Object mergeLock = new Object();

		for (String pid : new String[] { "au", "js" }) {
			MusicSourceProvider p = providerById.get(pid);
			if (p == null) continue;
			providerInfos.put(p.id(), new ProviderInfo(ProviderStatus.LOADING, 0, null));
			CompletableFuture.supplyAsync(() -> {
				long t0 = System.currentTimeMillis();
				try {
					List<TrackCandidate> res = "au".equals(pid) ? ((AudiusProvider) p).trending(15) : p.search("top hits", 15);
					LOGGER.info("[ClaritySearch][{}] trending count={} time={}ms", p.badgeCode(), res.size(), System.currentTimeMillis() - t0);
					providerInfos.put(p.id(), new ProviderInfo(ProviderStatus.OK, res.size(), null));
					return res;
				} catch (Exception e) {
					String reason = e.getMessage() != null ? e.getMessage() : "Error";
					LOGGER.error("[ClaritySearch][{}] trending failed: {}", p.badgeCode(), reason);
					providerInfos.put(p.id(), new ProviderInfo(ProviderStatus.ERROR, 0, reason));
					return List.<TrackCandidate>of();
				}
			}, searchPool).orTimeout(4200L, TimeUnit.MILLISECONDS).whenComplete((res, err) -> {
				if (searchId != activeSearchId.get()) return;
				if (res != null && !res.isEmpty()) {
					buckets.put(p.id(), res);
					List<TrackCandidate> merged;
					synchronized (mergeLock) {
						merged = interleaveBuckets(buckets, "", 30);
					}
					if (searchId == activeSearchId.get()) {
						onPartialResult.accept(merged);
					}
				}
				if (remaining.decrementAndGet() <= 0 && searchId == activeSearchId.get()) {
					onDone.run();
				}
			});
		}
	}

	public void preResolveTopYtOnly(List<TrackCandidate> list) {
		if (list == null || list.isEmpty()) return;
		if (!inFlightResolves.isEmpty() || !activeYtDlp.isEmpty()) return;
		final long seq = preResolveSeq.incrementAndGet();
		TrackCandidate firstYt = null;
		for (TrackCandidate c : list) {
			if ("yt".equals(c.providerId())) {
				firstYt = c;
				break;
			}
		}
		if (firstYt == null) return;
		final TrackCandidate target = firstYt;
		String key = target.badgeCode() + ":" + target.id();
		if (getCachedStream(key) != null) return;
		preResolvePool.execute(() -> {
			if (seq != preResolveSeq.get() || !activeYtDlp.isEmpty()) return;
			try {
				resolveStream(target);
			} catch (Exception e) {
				LOGGER.debug("[ClarityMusic][{}] Pre-resolve skipped for {}: {}", target.badgeCode(), target.id(), e.getMessage());
			}
		});
	}

	public void preResolveTop(List<TrackCandidate> list) {
		preResolveTopYtOnly(list);
	}

	@Nullable
	public ResolvedStream resolveStream(TrackCandidate track) throws Exception {
		String cacheKey = track.badgeCode() + ":" + track.id();
		ResolvedStream hit = getCachedStream(cacheKey);
		if (hit != null) {
			return hit;
		}
		// Deduplicate concurrent resolves for the exact same track (e.g., pre-resolve + user click)
		CompletableFuture<ResolvedStream> created = new CompletableFuture<>();
		CompletableFuture<ResolvedStream> existing = inFlightResolves.putIfAbsent(cacheKey, created);
		if (existing != null) {
			try {
				return existing.get(45, TimeUnit.SECONDS);
			} catch (Exception e) {
				String msg = e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName();
				throw new IllegalStateException("Resolve failed/timeout: " + msg, e);
			}
		}
		try {
			ResolvedStream remote = tryRemoteResolver(track);
			if (remote != null) {
				resolvedCache.put(cacheKey, new CachedStream(remote, System.currentTimeMillis() + STREAM_TTL_MS));
				created.complete(remote);
				return remote;
			}
			MusicSourceProvider p = providerById.get(track.providerId());
			if (p == null) {
				throw new IllegalStateException("Unknown provider: " + track.providerId());
			}
			long t0 = System.currentTimeMillis();
			ResolvedStream resolved = p.resolvePlayableStream(track);
			LOGGER.info("[ClarityMusic][{}] Resolved stream for {} in {} ms", p.badgeCode(), track.id(), System.currentTimeMillis() - t0);
			if (resolved != null && resolved.url() != null && !resolved.url().isBlank()) {
				resolvedCache.put(cacheKey, new CachedStream(resolved, System.currentTimeMillis() + STREAM_TTL_MS));
			}
			created.complete(resolved);
			return resolved;
		} catch (Exception e) {
			created.completeExceptionally(e);
			throw e;
		} finally {
			inFlightResolves.remove(cacheKey, created);
		}
	}

	public List<TrackCandidate> searchSingle(String providerId, String query) throws Exception {
		MusicSourceProvider p = providerById.get(providerId);
		return p != null ? p.search(query, 5) : List.of();
	}

	@Nullable
	private ResolvedStream getCachedStream(String key) {
		CachedStream entry = resolvedCache.get(key);
		if (entry != null && System.currentTimeMillis() < entry.expiresAtMs()) {
			return entry.stream();
		}
		return null;
	}

	private static List<TrackCandidate> interleaveBuckets(Map<String, List<TrackCandidate>> buckets, String query, int limit) {
		String[] order = { "yt", "dz", "it", "js", "sc", "sp", "jm", "au", "bl" };
		Map<String, TrackCandidate> out = new LinkedHashMap<>();
		Set<String> seenMeta = new LinkedHashSet<>();
		int maxLen = 0;
		for (List<TrackCandidate> l : buckets.values()) {
			if (l.size() > maxLen) maxLen = l.size();
		}
		for (int i = 0; i < maxLen && out.size() < limit; i++) {
			for (String pid : order) {
				List<TrackCandidate> l = buckets.get(pid);
				if (l == null || i >= l.size() || out.size() >= limit) continue;
				TrackCandidate c = l.get(i);
				String key = c.badgeCode() + ":" + c.id();
				String meta = c.title().toLowerCase(Locale.ROOT).trim() + "|" + c.artist().toLowerCase(Locale.ROOT).trim();
				if (!out.containsKey(key) && seenMeta.add(meta)) {
					out.put(key, c);
				}
			}
		}
		List<TrackCandidate> ranked = new ArrayList<>(out.values());
		String qNorm = query == null ? "" : query.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9\\s]", " ").trim();
		if (!qNorm.isEmpty()) {
			String[] terms = qNorm.split("\\s+");
			ranked.sort((a, b) -> {
				int sa = relevanceScore(a, qNorm, terms);
				int sb = relevanceScore(b, qNorm, terms);
				return Integer.compare(sb, sa);
			});
		}
		return List.copyOf(ranked);
	}

	private static int relevanceScore(TrackCandidate c, String qNorm, String[] terms) {
		String hay = (c.title() + " " + c.artist()).toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9\\s]", " ");
		int score = 0;
		if (hay.contains(qNorm)) score += 30;
		int matched = 0;
		for (String t : terms) {
			if (t.length() >= 2 && hay.contains(t)) matched++;
		}
		score += matched * 12;
		// Prefer official music catalogs at equal relevance
		if ("yt".equals(c.providerId())) score += 8;
		else if ("dz".equals(c.providerId()) || "it".equals(c.providerId()) || "sp".equals(c.providerId())) score += 6;
		return score;
	}

	// ==================== 1. AudiusProvider ([AU]) ====================
	private final class AudiusProvider implements MusicSourceProvider {
		private final String[] hosts = {
				"https://discoveryprovider.audius.co/v1",
				"https://discoveryprovider2.audius.co/v1",
				"https://discoveryprovider3.audius.co/v1"
		};

		@Override public String id() { return "au"; }
		@Override public String badgeCode() { return "AU"; }
		@Override public int badgeColor() { return 0xFFA855F7; }

		List<TrackCandidate> trending(int limit) throws Exception {
			return fetch("/tracks/trending?limit=" + limit + "&app_name=ClarityMod");
		}

		@Override
		public List<TrackCandidate> search(String query, int limit) throws Exception {
			return fetch("/tracks/search?query=" + URLEncoder.encode(query, StandardCharsets.UTF_8) + "&limit=" + limit + "&app_name=ClarityMod");
		}

		private List<TrackCandidate> fetch(String path) throws Exception {
			Exception lastEx = null;
			for (String host : hosts) {
				try {
					String body = httpGet(host + path, null, 3000);
					JsonObject root = GSON.fromJson(body, JsonObject.class);
					if (root == null || !root.has("data") || !root.get("data").isJsonArray()) {
						continue;
					}
					List<TrackCandidate> out = new ArrayList<>();
					for (JsonElement el : root.getAsJsonArray("data")) {
						if (!el.isJsonObject()) continue;
						JsonObject o = el.getAsJsonObject();
						String id = optStr(o, "id", "");
						String title = optStr(o, "title", "");
						if (id.isEmpty() || title.isEmpty()) continue;
						String artist = (o.has("user") && o.get("user").isJsonObject())
								? optStr(o.getAsJsonObject("user"), "name", "Audius") : "Audius";
						String artUrl = null;
						if (o.has("artwork") && o.get("artwork").isJsonObject()) {
							JsonObject art = o.getAsJsonObject("artwork");
							artUrl = optStr(art, "480x480", optStr(art, "150x150", null));
						}
						long durMs = o.has("duration") && !o.get("duration").isJsonNull()
								? Math.round(o.get("duration").getAsDouble() * 1000.0) : 0L;
						out.add(new TrackCandidate(id, id(), badgeCode(), badgeColor(), title, artist,
								host + "/tracks/" + id + "/stream?app_name=ClarityMod", artUrl, durMs));
					}
					return out;
				} catch (Exception e) {
					lastEx = e;
				}
			}
			if (lastEx != null) throw lastEx;
			return List.of();
		}

		@Override
		public ResolvedStream resolvePlayableStream(TrackCandidate track) {
			return new ResolvedStream(track.pageOrStreamUrl(), Map.of("User-Agent", BROWSER_UA), true);
		}
	}

	// ==================== 2. JioSaavnProvider ([JS]) ====================
	private final class JioSaavnProvider implements MusicSourceProvider {
		@Override public String id() { return "js"; }
		@Override public String badgeCode() { return "JS"; }
		@Override public int badgeColor() { return 0xFF2BC5B4; }

		@Override
		public List<TrackCandidate> search(String query, int limit) throws Exception {
			String enc = URLEncoder.encode(query, StandardCharsets.UTF_8);
			String url = "https://www.jiosaavn.com/api.php?__call=search.getResults&_format=json&_marker=0&api_version=4&ctx=web6dot0&n="
					+ Math.max(10, Math.min(20, limit)) + "&q=" + enc;
			String body = httpGet(url, "https://www.jiosaavn.com/", 4000);
			JsonObject root = GSON.fromJson(body, JsonObject.class);
			if (root == null) throw new IllegalStateException("Invalid JSON");
			if (!root.has("results") || !root.get("results").isJsonArray()) {
				return List.of(); // HTTP 200 OK with 0 results is valid
			}
			List<TrackCandidate> out = new ArrayList<>();
			for (JsonElement el : root.getAsJsonArray("results")) {
				if (!el.isJsonObject()) continue;
				JsonObject o = el.getAsJsonObject();
				String id = optStr(o, "id", "");
				String title = decodeHtml(optStr(o, "title", optStr(o, "song", "")));
				if (id.isEmpty() || title.isEmpty()) continue;

				JsonObject more = (o.has("more_info") && o.get("more_info").isJsonObject())
						? o.getAsJsonObject("more_info") : o;
				String encUrl = optStr(more, "encrypted_media_url", optStr(o, "encrypted_media_url", ""));
				String streamUrl = decryptJioSaavnUrl(encUrl);
				if (streamUrl == null || streamUrl.isBlank()) continue;

				String artist = "JioSaavn";
				if (more.has("artistMap") && more.get("artistMap").isJsonObject()) {
					JsonObject am = more.getAsJsonObject("artistMap");
					if (am.has("primary_artists") && am.get("primary_artists").isJsonArray()
							&& !am.getAsJsonArray("primary_artists").isEmpty()) {
						artist = optStr(am.getAsJsonArray("primary_artists").get(0).getAsJsonObject(), "name", "JioSaavn");
					}
				} else if (o.has("subtitle")) {
					artist = optStr(o, "subtitle", "JioSaavn");
				}
				String thumb = optStr(o, "image", "").replace("150x150", "500x500");
				long durMs = 0L;
				String durStr = optStr(more, "duration", optStr(o, "duration", "0"));
				try {
					durMs = Math.round(Double.parseDouble(durStr) * 1000.0);
				} catch (NumberFormatException ignored) {
				}
				out.add(new TrackCandidate(id, id(), badgeCode(), badgeColor(), title, decodeHtml(artist), streamUrl, thumb, durMs));
			}
			return out;
		}

		@Nullable
		private static String decryptJioSaavnUrl(String encryptedBase64) {
			if (encryptedBase64 == null || encryptedBase64.isBlank()) return null;
			try {
				byte[] keyBytes = "38346591".getBytes(StandardCharsets.UTF_8);
				Cipher cipher = Cipher.getInstance("DES/ECB/PKCS5Padding");
				cipher.init(Cipher.DECRYPT_MODE, new SecretKeySpec(keyBytes, "DES"));
				byte[] dec = cipher.doFinal(Base64.getDecoder().decode(encryptedBase64.trim()));
				String raw = new String(dec, StandardCharsets.UTF_8);
				return raw.replace("_96.mp4", "_320.mp4");
			} catch (Exception e) {
				return null;
			}
		}

		@Override
		public ResolvedStream resolvePlayableStream(TrackCandidate track) {
			return new ResolvedStream(track.pageOrStreamUrl(), Map.of("User-Agent", BROWSER_UA), true);
		}
	}

	// ==================== 3. SoundCloudProvider ([SC]) ====================
	private final class SoundCloudProvider implements MusicSourceProvider {
		@Override public String id() { return "sc"; }
		@Override public String badgeCode() { return "SC"; }
		@Override public int badgeColor() { return 0xFFFF6B00; }

		@Override
		public List<TrackCandidate> search(String query, int limit) throws Exception {
			String cid = ensureSoundCloudClientId(false);
			if (cid == null) throw new IllegalStateException("SoundCloud client_id unavailable");
			String url = "https://api-v2.soundcloud.com/search/tracks?q="
					+ URLEncoder.encode(query, StandardCharsets.UTF_8)
					+ "&client_id=" + cid + "&limit=" + limit;
			HttpResponse<String> resp = httpSend(url, null, 3800);
			if (resp.statusCode() == 401 || resp.statusCode() == 403) {
				cid = ensureSoundCloudClientId(true);
				if (cid == null) throw new IllegalStateException("HTTP " + resp.statusCode());
				url = "https://api-v2.soundcloud.com/search/tracks?q="
						+ URLEncoder.encode(query, StandardCharsets.UTF_8)
						+ "&client_id=" + cid + "&limit=" + limit;
				resp = httpSend(url, null, 3800);
			}
			if (resp.statusCode() < 200 || resp.statusCode() >= 300) {
				throw new IllegalStateException("HTTP " + resp.statusCode());
			}
			JsonObject root = GSON.fromJson(resp.body(), JsonObject.class);
			if (root == null || !root.has("collection") || !root.get("collection").isJsonArray()) return List.of();
			List<TrackCandidate> out = new ArrayList<>();
			for (JsonElement el : root.getAsJsonArray("collection")) {
				if (!el.isJsonObject()) continue;
				JsonObject o = el.getAsJsonObject();
				String id = o.has("id") ? o.get("id").getAsString() : "";
				String title = optStr(o, "title", "");
				if (id.isEmpty() || title.isEmpty()) continue;
				// Skip SoundCloud Go+ 30-second preview-only tracks ("SNIP" policy)
				String policy = optStr(o, "policy", "");
				if ("SNIP".equalsIgnoreCase(policy) || "BLOCK".equalsIgnoreCase(policy)) continue;
				String artist = (o.has("user") && o.get("user").isJsonObject())
						? optStr(o.getAsJsonObject("user"), "username", "SoundCloud") : "SoundCloud";
				String thumb = optStr(o, "artwork_url", null);
				if (thumb != null) thumb = thumb.replace("-large.", "-t300x300.");
				long durMs = o.has("duration") && !o.get("duration").isJsonNull() ? o.get("duration").getAsLong() : 0L;
				String transcodeUrl = null;
				if (o.has("media") && o.get("media").isJsonObject()) {
					JsonObject media = o.getAsJsonObject("media");
					if (media.has("transcodings") && media.get("transcodings").isJsonArray()) {
						for (JsonElement tr : media.getAsJsonArray("transcodings")) {
							if (!tr.isJsonObject()) continue;
							JsonObject to = tr.getAsJsonObject();
							if (to.has("snipped") && !to.get("snipped").isJsonNull() && to.get("snipped").getAsBoolean()) {
								continue;
							}
							String fmt = (to.has("format") && to.get("format").isJsonObject())
									? optStr(to.getAsJsonObject("format"), "protocol", "") : "";
							String u = optStr(to, "url", "");
							if (u.isEmpty() || u.contains("/preview/")) continue;
							if (transcodeUrl == null || "progressive".equals(fmt)) {
								transcodeUrl = u + "?client_id=" + cid;
								if ("progressive".equals(fmt)) break;
							}
						}
					}
				}
				if (transcodeUrl != null) {
					out.add(new TrackCandidate(id, id(), badgeCode(), badgeColor(), title, artist, transcodeUrl, thumb, durMs));
				}
			}
			return out;
		}

		@Override
		public ResolvedStream resolvePlayableStream(TrackCandidate track) throws Exception {
			String body = httpGet(track.pageOrStreamUrl(), null, 3500);
			JsonObject obj = GSON.fromJson(body, JsonObject.class);
			if (obj == null || !obj.has("url")) throw new IllegalStateException("SoundCloud stream URL missing");
			return new ResolvedStream(obj.get("url").getAsString(), Map.of("User-Agent", BROWSER_UA), true);
		}
	}

	// ==================== 4. BilibiliProvider ([BL]) ====================
	private final class BilibiliProvider implements MusicSourceProvider {
		@Override public String id() { return "bl"; }
		@Override public String badgeCode() { return "BL"; }
		@Override public int badgeColor() { return 0xFF00AEEC; }

		@Override
		public List<TrackCandidate> search(String query, int limit) throws Exception {
			String buvid3 = ensureBilibiliBuvid3();
			String url = "https://api.bilibili.com/x/web-interface/search/type?search_type=video&keyword="
					+ URLEncoder.encode(query, StandardCharsets.UTF_8) + "&page=1";
			String body = httpGetWithCookie(url, "https://www.bilibili.com/", buvid3 != null ? "buvid3=" + buvid3 : null, 3800);
			JsonObject root = GSON.fromJson(body, JsonObject.class);
			if (root == null) throw new IllegalStateException("Bilibili invalid JSON");
			int code = root.has("code") ? root.get("code").getAsInt() : 0;
			if (code != 0) throw new IllegalStateException("Bilibili code " + code);
			if (!root.has("data") || !root.get("data").isJsonObject()) return List.of();
			JsonObject data = root.getAsJsonObject("data");
			if (!data.has("result") || !data.get("result").isJsonArray()) return List.of();
			List<TrackCandidate> out = new ArrayList<>();
			for (JsonElement el : data.getAsJsonArray("result")) {
				if (!el.isJsonObject() || out.size() >= limit) continue;
				JsonObject o = el.getAsJsonObject();
				String bvid = optStr(o, "bvid", "");
				String title = optStr(o, "title", "").replaceAll("<[^>]+>", "");
				String artist = optStr(o, "author", "Bilibili");
				String pic = optStr(o, "pic", "");
				if (pic.startsWith("//")) pic = "https:" + pic;
				long durMs = parseDurationMs(optStr(o, "duration", ""));
				if (!bvid.isEmpty() && !title.isEmpty()) {
					out.add(new TrackCandidate(bvid, id(), badgeCode(), badgeColor(), decodeHtml(title), artist, bvid, pic, durMs));
				}
			}
			return out;
		}

		@Override
		public ResolvedStream resolvePlayableStream(TrackCandidate track) throws Exception {
			String buvid3 = ensureBilibiliBuvid3();
			String cookie = buvid3 != null ? "buvid3=" + buvid3 : null;
			String bvid = track.pageOrStreamUrl();
			String infoJson = httpGetWithCookie("https://api.bilibili.com/x/web-interface/view?bvid=" + bvid, "https://www.bilibili.com/", cookie, 3500);
			JsonObject info = GSON.fromJson(infoJson, JsonObject.class);
			long cid = info.getAsJsonObject("data").get("cid").getAsLong();
			String playJson = httpGetWithCookie("https://api.bilibili.com/x/player/playurl?bvid=" + bvid + "&cid=" + cid + "&fnval=16", "https://www.bilibili.com/", cookie, 3500);
			JsonObject play = GSON.fromJson(playJson, JsonObject.class);
			String audioUrl = play.getAsJsonObject("data").getAsJsonObject("dash").getAsJsonArray("audio")
					.get(0).getAsJsonObject().get("baseUrl").getAsString();
			Map<String, String> hdrs = new LinkedHashMap<>();
			hdrs.put("User-Agent", BROWSER_UA);
			hdrs.put("Referer", "https://www.bilibili.com/");
			if (cookie != null) hdrs.put("Cookie", cookie);
			return new ResolvedStream(audioUrl, Map.copyOf(hdrs), true);
		}
	}

	// ==================== 5. YouTubeMusicProvider ([YT]) ====================
	private final class YouTubeMusicProvider implements MusicSourceProvider {
		@Override public String id() { return "yt"; }
		@Override public String badgeCode() { return "YT"; }
		@Override public int badgeColor() { return 0xFFFF4D4D; }

		@Override
		public List<TrackCandidate> search(String query, int limit) throws Exception {
			List<TrackCandidate> out = new ArrayList<>(limit);
			Set<String> seen = new LinkedHashSet<>();

			// 1. Official YouTube Music (WEB_REMIX) — official artist songs, albums & Topic tracks
			try {
				JsonObject ytmClient = new JsonObject();
				ytmClient.addProperty("clientName", "WEB_REMIX");
				ytmClient.addProperty("clientVersion", "1.20241120.01.00");
				ytmClient.addProperty("hl", "id");
				ytmClient.addProperty("gl", "ID");
				JsonObject ytmContext = new JsonObject();
				ytmContext.add("client", ytmClient);
				JsonObject ytmPayload = new JsonObject();
				ytmPayload.add("context", ytmContext);
				ytmPayload.addProperty("query", query);

				HttpRequest ytmReq = HttpRequest.newBuilder(URI.create("https://music.youtube.com/youtubei/v1/search?prettyPrint=false"))
						.timeout(Duration.ofSeconds(4))
						.header("Content-Type", "application/json; charset=UTF-8")
						.header("User-Agent", BROWSER_UA)
						.header("Origin", "https://music.youtube.com")
						.header("Referer", "https://music.youtube.com/")
						.POST(HttpRequest.BodyPublishers.ofString(GSON.toJson(ytmPayload), StandardCharsets.UTF_8))
						.build();
				HttpResponse<String> ytmResp = http.send(ytmReq, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
				if (ytmResp.statusCode() == 200) {
					JsonObject ytmRoot = GSON.fromJson(ytmResp.body(), JsonObject.class);
					collectYtmRenderers(ytmRoot, out, seen, limit);
				}
			} catch (Exception e) {
				LOGGER.debug("[ClaritySearch][YT] WEB_REMIX fallback: {}", e.getMessage());
			}

			// 2. Standard YouTube (WEB) for additional official MVs, live & cover versions
			if (out.size() < limit) {
				JsonObject client = new JsonObject();
				client.addProperty("clientName", "WEB");
				client.addProperty("clientVersion", "2.20241201.00.00");
				client.addProperty("hl", "id");
				client.addProperty("gl", "ID");
				JsonObject context = new JsonObject();
				context.add("client", client);
				JsonObject payload = new JsonObject();
				payload.add("context", context);
				payload.addProperty("query", query);

				HttpRequest req = HttpRequest.newBuilder(URI.create("https://www.youtube.com/youtubei/v1/search?prettyPrint=false"))
						.timeout(Duration.ofSeconds(4))
						.header("Content-Type", "application/json; charset=UTF-8")
						.header("User-Agent", BROWSER_UA)
						.POST(HttpRequest.BodyPublishers.ofString(GSON.toJson(payload), StandardCharsets.UTF_8))
						.build();
				HttpResponse<String> resp = http.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
				if (resp.statusCode() != 200 && out.isEmpty()) {
					throw new IllegalStateException("YouTube InnerTube HTTP " + resp.statusCode());
				}
				if (resp.statusCode() == 200) {
					JsonObject root = GSON.fromJson(resp.body(), JsonObject.class);
					collectYtRenderers(root, out, seen, limit);
				}
			}
			return out;
		}

		@Override
		public ResolvedStream resolvePlayableStream(TrackCandidate track) throws Exception {
			Path bin = ensureYtDlpBinary();
			if (bin == null) throw new IllegalStateException("yt-dlp tidak tersedia");
			// Keep at most 1 yt-dlp process alive so CPU never chokes on parallel Python workers
			synchronized (ytDlpLock) {
				destroyActiveProcesses();
			}
			Process proc = null;
			try {
				proc = new ProcessBuilder(
						bin.toAbsolutePath().toString(),
						"--no-playlist", "--no-warnings", "--no-check-certificates",
						"--no-cache-dir", "--extractor-retries", "1", "--socket-timeout", "8",
						"-f", "140/251/bestaudio/best",
						"-g", track.pageOrStreamUrl()
				).start();
				activeYtDlp.add(proc);
				String urlLine = null;
				try (BufferedReader br = new BufferedReader(new InputStreamReader(proc.getInputStream(), StandardCharsets.UTF_8))) {
					String line;
					while ((line = br.readLine()) != null) {
						String trimmed = line.trim();
						if (trimmed.startsWith("http://") || trimmed.startsWith("https://")) {
							urlLine = trimmed;
							break;
						}
					}
				}
				if (!proc.waitFor(30, TimeUnit.SECONDS)) {
					proc.destroyForcibly();
					throw new IllegalStateException("Timeout yt-dlp (>30s)");
				}
				if (urlLine == null) throw new IllegalStateException("yt-dlp tidak mengembalikan URL audio");
				return new ResolvedStream(urlLine, Map.of("User-Agent", BROWSER_UA), true);
			} finally {
				if (proc != null) {
					activeYtDlp.remove(proc);
					if (proc.isAlive()) proc.destroyForcibly();
				}
			}
		}

		private void collectYtmRenderers(JsonElement el, List<TrackCandidate> out, Set<String> seen, int limit) {
			if (el == null || out.size() >= limit) return;
			if (el.isJsonObject()) {
				JsonObject obj = el.getAsJsonObject();
				if (obj.has("musicResponsiveListItemRenderer") && obj.get("musicResponsiveListItemRenderer").isJsonObject()) {
					JsonObject item = obj.getAsJsonObject("musicResponsiveListItemRenderer");
					String videoId = null;
					if (item.has("playlistItemData") && item.get("playlistItemData").isJsonObject()) {
						videoId = optStr(item.getAsJsonObject("playlistItemData"), "videoId", null);
					}
					if (videoId == null && item.has("overlay") && item.get("overlay").isJsonObject()) {
						JsonElement nav = item.getAsJsonObject("overlay");
						videoId = findFirstString(nav, "videoId");
					}
					if (videoId != null && !videoId.isBlank() && item.has("flexColumns") && item.get("flexColumns").isJsonArray()) {
						JsonArray cols = item.getAsJsonArray("flexColumns");
						String title = cols.size() > 0 ? extractYtText(cols.get(0)) : "";
						String sub = cols.size() > 1 ? extractYtText(cols.get(1)) : "";
						String artist = "YouTube Music";
						long durMs = 0L;
						if (!sub.isEmpty()) {
							String[] parts = sub.split("•");
							for (String part : parts) {
								String p = part.trim();
								if (p.matches("\\d{1,2}:\\d{2}(:\\d{2})?")) {
									durMs = parseDurationMs(p);
								} else if (!p.equalsIgnoreCase("Song") && !p.equalsIgnoreCase("Video")
										&& !p.equalsIgnoreCase("Lagu") && !p.isEmpty() && artist.equals("YouTube Music")) {
									artist = p;
								}
							}
						}
						String artUrl = "https://i.ytimg.com/vi/" + videoId + "/hqdefault.jpg";
						if (!title.isEmpty() && seen.add(videoId)) {
							out.add(new TrackCandidate(videoId, id(), badgeCode(), badgeColor(), title, artist,
									"https://www.youtube.com/watch?v=" + videoId, artUrl, durMs));
						}
					}
				}
				for (var e : obj.entrySet()) {
					collectYtmRenderers(e.getValue(), out, seen, limit);
					if (out.size() >= limit) return;
				}
			} else if (el.isJsonArray()) {
				for (JsonElement child : el.getAsJsonArray()) {
					collectYtmRenderers(child, out, seen, limit);
					if (out.size() >= limit) return;
				}
			}
		}

		@Nullable
		private String findFirstString(JsonElement el, String key) {
			if (el == null) return null;
			if (el.isJsonObject()) {
				JsonObject o = el.getAsJsonObject();
				if (o.has(key) && o.get(key).isJsonPrimitive()) {
					return o.get(key).getAsString();
				}
				for (var e : o.entrySet()) {
					String f = findFirstString(e.getValue(), key);
					if (f != null) return f;
				}
			} else if (el.isJsonArray()) {
				for (JsonElement child : el.getAsJsonArray()) {
					String f = findFirstString(child, key);
					if (f != null) return f;
				}
			}
			return null;
		}

		private void collectYtRenderers(JsonElement el, List<TrackCandidate> out, Set<String> seen, int limit) {
			if (el == null || out.size() >= limit) return;
			if (el.isJsonObject()) {
				JsonObject obj = el.getAsJsonObject();
				if (obj.has("videoRenderer") && obj.get("videoRenderer").isJsonObject()) {
					JsonObject vr = obj.getAsJsonObject("videoRenderer");
					if (vr.has("videoId")) {
						String id = vr.get("videoId").getAsString();
						String title = extractYtText(vr.get("title"));
						String artist = extractYtText(vr.get("ownerText"));
						if (artist.isEmpty()) artist = extractYtText(vr.get("longBylineText"));
						if (artist.isEmpty()) artist = "YouTube";
						long durMs = parseDurationMs(extractYtText(vr.get("lengthText")));
						if (!title.isEmpty() && seen.add(id)) {
							out.add(new TrackCandidate(id, id(), badgeCode(), badgeColor(), title, artist,
									"https://www.youtube.com/watch?v=" + id,
									"https://i.ytimg.com/vi/" + id + "/mqdefault.jpg", durMs));
						}
					}
				}
				for (var e : obj.entrySet()) {
					collectYtRenderers(e.getValue(), out, seen, limit);
					if (out.size() >= limit) return;
				}
			} else if (el.isJsonArray()) {
				for (JsonElement child : el.getAsJsonArray()) {
					collectYtRenderers(child, out, seen, limit);
					if (out.size() >= limit) return;
				}
			}
		}
	}

	@Nullable
	private ResolvedStream tryRemoteResolver(TrackCandidate track) {
		String base = MusicConfig.get().resolverApiUrl;
		if (base == null || base.isBlank()) return null;
		String cleanBase = base.trim().replaceAll("/+$", "");
		try {
			String url = cleanBase + "/v1/resolve?id=" + URLEncoder.encode(track.id(), StandardCharsets.UTF_8)
					+ "&provider=" + URLEncoder.encode(track.providerId(), StandardCharsets.UTF_8)
					+ "&title=" + URLEncoder.encode(track.title(), StandardCharsets.UTF_8)
					+ "&artist=" + URLEncoder.encode(track.artist(), StandardCharsets.UTF_8)
					+ "&duration_ms=" + Math.max(0L, track.durationMs());
			HttpRequest.Builder rb = HttpRequest.newBuilder(URI.create(url))
					.timeout(Duration.ofSeconds(10))
					.header("User-Agent", BROWSER_UA)
					.GET();
			String apiKey = MusicConfig.get().resolverApiKey;
			if (apiKey != null && !apiKey.isBlank()) {
				rb.header("X-API-Key", apiKey.trim());
			}
			HttpResponse<String> resp = http.send(rb.build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
			if (resp.statusCode() != 200) {
				LOGGER.warn("[ClarityResolver] HTTP {} for {}:{}, fallback local", resp.statusCode(), track.providerId(), track.id());
				return null;
			}
			JsonObject obj = GSON.fromJson(resp.body(), JsonObject.class);
			if (obj == null || !obj.has("url") || obj.get("url").isJsonNull()) return null;
			String streamUrl = obj.get("url").getAsString();
			if (streamUrl.isBlank()) return null;
			Map<String, String> hdrs = new LinkedHashMap<>();
			if (obj.has("headers") && obj.get("headers").isJsonObject()) {
				for (var e : obj.getAsJsonObject("headers").entrySet()) {
					if (e.getValue().isJsonPrimitive()) hdrs.put(e.getKey(), e.getValue().getAsString());
				}
			}
			hdrs.putIfAbsent("User-Agent", BROWSER_UA);
			LOGGER.info("[ClarityResolver] Resolved {}:{} via remote API (cached={}, elapsed={}ms)",
					track.providerId(), track.id(),
					obj.has("cached") && obj.get("cached").getAsBoolean(),
					obj.has("elapsed_ms") ? obj.get("elapsed_ms").getAsString() : "?");
			return new ResolvedStream(streamUrl, Map.copyOf(hdrs), true);
		} catch (Exception e) {
			LOGGER.warn("[ClarityResolver] Remote API unreachable ({}), fallback local", e.getMessage());
			return null;
		}
	}

	@Nullable
	public Path getCachedAudioFile(String trackId) {
		try {
			String safe = trackId.replaceAll("[^a-zA-Z0-9_-]", "_");
			Path p = DISK_CACHE_DIR.resolve(safe + ".media");
			// Ignore/remove corrupted or 30s preview clips (< 700 KB)
			if (Files.isRegularFile(p)) {
				long sz = Files.size(p);
				if (sz > 700_000L) {
					return p;
				}
				Files.deleteIfExists(p);
			}
		} catch (Exception ignored) {
		}
		return null;
	}

	public void cacheAudioAsync(String trackId, String url, @Nullable Map<String, String> headers) {
		if (url == null || !(url.startsWith("http://") || url.startsWith("https://"))) return;
		if (url.contains(".m3u8")) return;
		String safe = trackId.replaceAll("[^a-zA-Z0-9_-]", "_");
		Path target = DISK_CACHE_DIR.resolve(safe + ".media");
		if (Files.isRegularFile(target) || !downloadingCache.add(safe)) return;

		cacheExec.execute(() -> {
			Path tmp = DISK_CACHE_DIR.resolve(safe + ".tmp");
			try {
				Files.createDirectories(DISK_CACHE_DIR);
				HttpRequest.Builder rb = HttpRequest.newBuilder(URI.create(url))
						.timeout(Duration.ofSeconds(30))
						.header("User-Agent", BROWSER_UA)
						.GET();
				if (headers != null) {
					for (var e : headers.entrySet()) {
						if (!"User-Agent".equalsIgnoreCase(e.getKey())) {
							rb.header(e.getKey(), e.getValue());
						}
					}
				}
				HttpResponse<InputStream> resp = http.send(rb.build(), HttpResponse.BodyHandlers.ofInputStream());
				if (resp.statusCode() == 200) {
					try (InputStream in = resp.body()) {
						Files.copy(in, tmp, StandardCopyOption.REPLACE_EXISTING);
					}
					if (Files.size(tmp) > 700_000L) {
						try {
							Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
						} catch (Exception e) {
							Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING);
						}
						LOGGER.info("[ClarityCache] Cached {} ({} KB)", safe, Files.size(target) / 1024L);
						evictOldCacheIfNeeded();
					} else {
						Files.deleteIfExists(tmp);
					}
				}
			} catch (Exception e) {
				try { Files.deleteIfExists(tmp); } catch (Exception delEx) { LOGGER.debug("[ClarityCache] Temp delete failed {}: {}", tmp, delEx.getMessage()); }
				LOGGER.debug("[ClarityCache] Skip cache {}: {}", safe, e.getMessage());
			} finally {
				downloadingCache.remove(safe);
			}
		});
	}

	private void evictOldCacheIfNeeded() {
		try (var stream = Files.list(DISK_CACHE_DIR)) {
			List<Path> files = new ArrayList<>();
			long total = 0L;
			for (Path p : stream.toList()) {
				if (p.toString().endsWith(".media") && Files.isRegularFile(p)) {
					files.add(p);
					total += Files.size(p);
				}
			}
			if (total <= MAX_DISK_CACHE_BYTES) return;
			files.sort((a, b) -> {
				try {
					return Files.getLastModifiedTime(a).compareTo(Files.getLastModifiedTime(b));
				} catch (Exception e) {
					return 0;
				}
			});
			for (Path p : files) {
				if (total <= MAX_DISK_CACHE_BYTES * 0.8) break;
				long sz = Files.size(p);
				Files.deleteIfExists(p);
				total -= sz;
			}
		} catch (Exception ignored) {
		}
	}

	@Nullable
	public ResolvedStream tryFastExactMatchForYt(TrackCandidate ytTrack) {
		if (ytTrack == null) return null;
		String rawTitle = ytTrack.title()
				.replaceAll("(?i)\\s*[\\(\\[](official|lyric|lyrics|audio|video|mv|hd|4k|visualizer|remaster|remix).*?[\\)\\]]", "")
				.trim();
		String cleanArtist = ytTrack.artist()
				.replaceAll("(?i)\\s*-\\s*topic$", "")
				.replaceAll("(?i)\\s*(vevo|official)$", "")
				.trim();
		// If title is formatted "Artist - Song", split cleanly
		if (rawTitle.contains(" - ")) {
			String[] parts = rawTitle.split(" - ", 2);
			if (parts[0].trim().length() >= 2 && parts[1].trim().length() >= 2) {
				cleanArtist = parts[0].trim();
				rawTitle = parts[1].trim();
			}
		}
		String titleNorm = rawTitle.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9\\s]", "").trim();
		String artistNorm = cleanArtist.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9\\s]", "").trim();
		if (titleNorm.length() < 2 || artistNorm.length() < 2) return null;
		String q = (cleanArtist + " " + rawTitle).trim();
		String[] artistTokens = artistNorm.split("\\s+");

		for (String fastPid : new String[] { "js", "sc" }) {
			MusicSourceProvider fb = providerById.get(fastPid);
			if (fb == null) continue;
			try {
				List<TrackCandidate> matches = fb.search(q, 6);
				for (TrackCandidate m : matches) {
					String mt = m.title().toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9\\s]", "").trim();
					String ma = m.artist().toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9\\s]", "").trim();
					boolean titleHit = mt.contains(titleNorm) || titleNorm.contains(mt);
					boolean artistHit = ma.contains(artistTokens[0]) || mt.contains(artistTokens[0]);
					// Avoid 30s snippets or wildly wrong duration when duration is known
					boolean durOk = ytTrack.durationMs() < 30_000L || m.durationMs() < 30_000L
							|| Math.abs(m.durationMs() - ytTrack.durationMs()) <= 20_000L;
					if (titleHit && artistHit && durOk) {
						ResolvedStream rs = resolveStream(m);
						if (rs != null && rs.url() != null && !rs.url().isBlank()) {
							LOGGER.info("[ClarityFast][YT->{}] Exact match '{}' by '{}' -> '{}' by '{}'",
									fastPid.toUpperCase(Locale.ROOT), ytTrack.title(), ytTrack.artist(), m.title(), m.artist());
							return rs;
						}
					}
				}
			} catch (Exception e) {
				LOGGER.debug("[ClarityFast][YT->{}] skipped: {}", fastPid.toUpperCase(Locale.ROOT), e.getMessage());
			}
		}
		return null;
	}

	private ResolvedStream resolveFullAudioBridge(TrackCandidate track, @Nullable String previewFallback) throws Exception {
		String q = (track.artist() + " " + track.title()).trim();
		String artistNorm = track.artist().toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9\\s]", "").trim();
		String titleNorm = track.title().toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9\\s]", "").trim();

		// 1. Try fast HTTP providers FIRST ONLY on strict exact title + artist match (avoids slow yt-dlp)
		for (String fastPid : new String[] { "js", "sc" }) {
			MusicSourceProvider fb = providerById.get(fastPid);
			if (fb == null) continue;
			try {
				List<TrackCandidate> matches = fb.search(q, 5);
				for (TrackCandidate m : matches) {
					String mt = m.title().toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9\\s]", "");
					String ma = m.artist().toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9\\s]", "");
					boolean titleHit = !titleNorm.isEmpty() && mt.contains(titleNorm);
					boolean artistHit = !artistNorm.isEmpty() && (ma.contains(artistNorm) || mt.contains(artistNorm));
					if (titleHit && artistHit) {
						ResolvedStream rs = resolveStream(m);
						if (rs != null && rs.url() != null && !rs.url().isBlank()) {
							LOGGER.info("[ClarityMusic][{}] Fast exact-match bridge via {} for {}", track.badgeCode(), fastPid.toUpperCase(Locale.ROOT), track.title());
							return rs;
						}
					}
				}
			} catch (Exception e) {
				LOGGER.debug("[ClarityMusic][{}] Fast bridge via {} skipped: {}", track.badgeCode(), fastPid, e.getMessage());
			}
		}

		// 2. Fallback to YouTube Music (exact match preferred, else top result)
		MusicSourceProvider yt = providerById.get("yt");
		if (yt != null) {
			try {
				List<TrackCandidate> matches = yt.search(q, 5);
				TrackCandidate best = null;
				for (TrackCandidate m : matches) {
					String hay = (m.title() + " " + m.artist()).toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9\\s]", "");
					if (!titleNorm.isEmpty() && hay.contains(titleNorm) && !artistNorm.isEmpty() && hay.contains(artistNorm)) {
						best = m;
						break;
					}
				}
				if (best == null && !matches.isEmpty()) {
					best = matches.get(0);
				}
				if (best != null) {
					ResolvedStream rs = resolveStream(best);
					if (rs != null && rs.url() != null && !rs.url().isBlank()) {
						return rs;
					}
				}
			} catch (Exception e) {
				LOGGER.debug("[ClarityMusic][{}] Bridge via YT skipped: {}", track.badgeCode(), e.getMessage());
			}
		}
		if (previewFallback != null && !previewFallback.isBlank()) {
			return new ResolvedStream(previewFallback, Map.of("User-Agent", BROWSER_UA), true);
		}
		throw new IllegalStateException("Tidak ada sumber audio penuh untuk " + track.title());
	}

	// ==================== 6. DeezerProvider ([DZ]) ====================
	private final class DeezerProvider implements MusicSourceProvider {
		@Override public String id() { return "dz"; }
		@Override public String badgeCode() { return "DZ"; }
		@Override public int badgeColor() { return 0xFFEF5466; }

		@Override
		public List<TrackCandidate> search(String query, int limit) throws Exception {
			String url = "https://api.deezer.com/search?q=" + URLEncoder.encode(query, StandardCharsets.UTF_8) + "&limit=" + limit;
			String body = httpGet(url, null, 3800);
			JsonObject root = GSON.fromJson(body, JsonObject.class);
			if (root == null || !root.has("data") || !root.get("data").isJsonArray()) return List.of();
			List<TrackCandidate> out = new ArrayList<>();
			for (JsonElement el : root.getAsJsonArray("data")) {
				if (!el.isJsonObject()) continue;
				JsonObject o = el.getAsJsonObject();
				String id = optStr(o, "id", "");
				String title = optStr(o, "title", "");
				if (id.isEmpty() || title.isEmpty()) continue;
				String artist = (o.has("artist") && o.get("artist").isJsonObject())
						? optStr(o.getAsJsonObject("artist"), "name", "Deezer") : "Deezer";
				String artUrl = null;
				if (o.has("album") && o.get("album").isJsonObject()) {
					JsonObject alb = o.getAsJsonObject("album");
					artUrl = optStr(alb, "cover_big", optStr(alb, "cover_medium", null));
				}
				long durMs = o.has("duration") && !o.get("duration").isJsonNull() ? o.get("duration").getAsLong() * 1000L : 0L;
				String preview = optStr(o, "preview", "");
				out.add(new TrackCandidate(id, id(), badgeCode(), badgeColor(), title, artist, preview, artUrl, durMs));
			}
			return out;
		}

		@Override
		public ResolvedStream resolvePlayableStream(TrackCandidate track) throws Exception {
			return resolveFullAudioBridge(track, track.pageOrStreamUrl());
		}
	}

	// ==================== 7. ItunesProvider ([IT]) ====================
	private final class ItunesProvider implements MusicSourceProvider {
		@Override public String id() { return "it"; }
		@Override public String badgeCode() { return "IT"; }
		@Override public int badgeColor() { return 0xFFFA2D48; }

		@Override
		public List<TrackCandidate> search(String query, int limit) throws Exception {
			String url = "https://itunes.apple.com/search?term=" + URLEncoder.encode(query, StandardCharsets.UTF_8)
					+ "&media=music&entity=song&limit=" + limit;
			String body = httpGet(url, null, 3800);
			JsonObject root = GSON.fromJson(body, JsonObject.class);
			if (root == null || !root.has("results") || !root.get("results").isJsonArray()) return List.of();
			List<TrackCandidate> out = new ArrayList<>();
			for (JsonElement el : root.getAsJsonArray("results")) {
				if (!el.isJsonObject()) continue;
				JsonObject o = el.getAsJsonObject();
				String id = optStr(o, "trackId", "");
				String title = optStr(o, "trackName", "");
				if (id.isEmpty() || title.isEmpty()) continue;
				String artist = optStr(o, "artistName", "iTunes");
				String artUrl = optStr(o, "artworkUrl100", null);
				if (artUrl != null) artUrl = artUrl.replace("100x100bb", "600x600bb");
				long durMs = o.has("trackTimeMillis") && !o.get("trackTimeMillis").isJsonNull()
						? o.get("trackTimeMillis").getAsLong() : 0L;
				String preview = optStr(o, "previewUrl", "");
				out.add(new TrackCandidate(id, id(), badgeCode(), badgeColor(), title, artist, preview, artUrl, durMs));
			}
			return out;
		}

		@Override
		public ResolvedStream resolvePlayableStream(TrackCandidate track) throws Exception {
			return resolveFullAudioBridge(track, track.pageOrStreamUrl());
		}
	}

	// ==================== 8. JamendoProvider ([JM]) ====================
	private final class JamendoProvider implements MusicSourceProvider {
		@Override public String id() { return "jm"; }
		@Override public String badgeCode() { return "JM"; }
		@Override public int badgeColor() { return 0xFF22C55E; }

		@Override
		public List<TrackCandidate> search(String query, int limit) throws Exception {
			String clientId = MusicConfig.get().jamendoClientId;
			if (clientId == null || clientId.isBlank()) {
				return List.of();
			}
			String url = "https://api.jamendo.com/v3.0/tracks/?client_id=" + URLEncoder.encode(clientId.trim(), StandardCharsets.UTF_8)
					+ "&format=json&limit=" + limit + "&search=" + URLEncoder.encode(query, StandardCharsets.UTF_8);
			String body = httpGet(url, null, 3800);
			JsonObject root = GSON.fromJson(body, JsonObject.class);
			if (root == null || !root.has("results") || !root.get("results").isJsonArray()) return List.of();
			List<TrackCandidate> out = new ArrayList<>();
			for (JsonElement el : root.getAsJsonArray("results")) {
				if (!el.isJsonObject()) continue;
				JsonObject o = el.getAsJsonObject();
				String id = optStr(o, "id", "");
				String title = optStr(o, "name", "");
				String audio = optStr(o, "audio", "");
				if (id.isEmpty() || title.isEmpty() || audio.isEmpty()) continue;
				String artist = optStr(o, "artist_name", "Jamendo");
				String artUrl = optStr(o, "album_image", optStr(o, "image", null));
				long durMs = o.has("duration") && !o.get("duration").isJsonNull() ? o.get("duration").getAsLong() * 1000L : 0L;
				out.add(new TrackCandidate(id, id(), badgeCode(), badgeColor(), title, artist, audio, artUrl, durMs));
			}
			return out;
		}

		@Override
		public ResolvedStream resolvePlayableStream(TrackCandidate track) {
			return new ResolvedStream(track.pageOrStreamUrl(), Map.of("User-Agent", BROWSER_UA), true);
		}
	}

	// ==================== 9. SpotifyMetadataProvider ([SP]) ====================
	private final class SpotifyMetadataProvider implements MusicSourceProvider {
		@Override public String id() { return "sp"; }
		@Override public String badgeCode() { return "SP"; }
		@Override public int badgeColor() { return 0xFF1DB954; }

		@Override
		public List<TrackCandidate> search(String query, int limit) throws Exception {
			String token = getSpotifyToken();
			if (token == null || token.isBlank()) {
				return List.of();
			}
			String url = "https://api.spotify.com/v1/search?type=track&limit=" + Math.min(25, limit)
					+ "&q=" + URLEncoder.encode(query, StandardCharsets.UTF_8);
			HttpRequest spReq = HttpRequest.newBuilder(URI.create(url))
					.timeout(Duration.ofMillis(3800))
					.header("Authorization", "Bearer " + token)
					.header("User-Agent", BROWSER_UA)
					.GET()
					.build();
			HttpResponse<String> spResp = http.send(spReq, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
			if (spResp.statusCode() != 200) throw new IllegalStateException("Spotify HTTP " + spResp.statusCode());
			String body = spResp.body();
			JsonObject root = GSON.fromJson(body, JsonObject.class);
			if (root == null || !root.has("tracks") || !root.get("tracks").isJsonObject()) return List.of();
			JsonObject tracks = root.getAsJsonObject("tracks");
			if (!tracks.has("items") || !tracks.get("items").isJsonArray()) return List.of();
			List<TrackCandidate> out = new ArrayList<>();
			for (JsonElement el : tracks.getAsJsonArray("items")) {
				if (!el.isJsonObject()) continue;
				JsonObject o = el.getAsJsonObject();
				String id = optStr(o, "id", "");
				String title = optStr(o, "name", "");
				if (id.isEmpty() || title.isEmpty()) continue;
				String artist = "Spotify";
				if (o.has("artists") && o.get("artists").isJsonArray() && o.getAsJsonArray("artists").size() > 0) {
					artist = optStr(o.getAsJsonArray("artists").get(0).getAsJsonObject(), "name", "Spotify");
				}
				String artUrl = null;
				if (o.has("album") && o.get("album").isJsonObject()) {
					JsonObject alb = o.getAsJsonObject("album");
					if (alb.has("images") && alb.get("images").isJsonArray() && alb.getAsJsonArray("images").size() > 0) {
						artUrl = optStr(alb.getAsJsonArray("images").get(0).getAsJsonObject(), "url", null);
					}
				}
				long durMs = o.has("duration_ms") && !o.get("duration_ms").isJsonNull() ? o.get("duration_ms").getAsLong() : 0L;
				String preview = optStr(o, "preview_url", "");
				out.add(new TrackCandidate(id, id(), badgeCode(), badgeColor(), title, artist, preview, artUrl, durMs));
			}
			return out;
		}

		@Override
		public ResolvedStream resolvePlayableStream(TrackCandidate track) throws Exception {
			return resolveFullAudioBridge(track, track.pageOrStreamUrl());
		}

		@Nullable
		private String getSpotifyToken() {
			String cid = MusicConfig.get().spotifyClientId;
			String secret = MusicConfig.get().spotifyClientSecret;
			if (cid == null || cid.isBlank() || secret == null || secret.isBlank()) return null;
			if (cachedSpotifyToken != null && System.currentTimeMillis() < spotifyTokenExpiresAtMs) {
				return cachedSpotifyToken;
			}
			try {
				String auth = Base64.getEncoder().encodeToString((cid.trim() + ":" + secret.trim()).getBytes(StandardCharsets.UTF_8));
				HttpRequest req = HttpRequest.newBuilder(URI.create("https://accounts.spotify.com/api/token"))
						.timeout(Duration.ofSeconds(4))
						.header("Authorization", "Basic " + auth)
						.header("Content-Type", "application/x-www-form-urlencoded")
						.POST(HttpRequest.BodyPublishers.ofString("grant_type=client_credentials"))
						.build();
				HttpResponse<String> resp = http.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
				if (resp.statusCode() == 200) {
					JsonObject jo = GSON.fromJson(resp.body(), JsonObject.class);
					if (jo != null && jo.has("access_token")) {
						cachedSpotifyToken = jo.get("access_token").getAsString();
						long expSec = jo.has("expires_in") ? jo.get("expires_in").getAsLong() : 3600L;
						spotifyTokenExpiresAtMs = System.currentTimeMillis() + Math.max(60L, expSec - 60L) * 1000L;
						return cachedSpotifyToken;
					}
				}
			} catch (Exception e) {
				LOGGER.debug("[ClaritySearch][SP] Token fetch failed: {}", e.getMessage());
			}
			return null;
		}
	}

	@Nullable
	private String ensureSoundCloudClientId(boolean forceRefresh) {
		if (!forceRefresh) {
			if (cachedScClientId != null && !cachedScClientId.isBlank()) return cachedScClientId;
			String cfgId = MusicConfig.get().scClientId;
			if (cfgId != null && !cfgId.isBlank()) {
				cachedScClientId = cfgId;
				return cfgId;
			}
		}
		try {
			String html = httpGet("https://soundcloud.com", null, 3800);
			Matcher sm = SC_SCRIPT_PATTERN.matcher(html);
			List<String> scripts = new ArrayList<>();
			while (sm.find()) scripts.add(sm.group());
			for (int i = scripts.size() - 1; i >= Math.max(0, scripts.size() - 5); i--) {
				String js = httpGet(scripts.get(i), null, 3800);
				Matcher cm = SC_CLIENT_ID_PATTERN.matcher(js);
				if (cm.find()) {
					cachedScClientId = cm.group(1);
					MusicConfig cfg = MusicConfig.get();
					cfg.scClientId = cachedScClientId;
					cfg.save();
					return cachedScClientId;
				}
			}
		} catch (Exception e) {
			LOGGER.error("[ClaritySearch][SC] Failed to discover client_id: {}", e.getMessage());
		}
		return null;
	}

	@Nullable
	private String ensureBilibiliBuvid3() {
		if (cachedBuvid3 != null) return cachedBuvid3;
		try {
			String spiJson = httpGet("https://api.bilibili.com/x/frontend/finger/spi", "https://www.bilibili.com/", 3500);
			JsonObject root = GSON.fromJson(spiJson, JsonObject.class);
			if (root != null && root.has("data") && root.get("data").isJsonObject()) {
				String b3 = optStr(root.getAsJsonObject("data"), "b_3", "");
				if (!b3.isEmpty()) {
					cachedBuvid3 = b3;
					return b3;
				}
			}
		} catch (Exception e) {
			LOGGER.error("[ClaritySearch][BL] Failed to fetch buvid3: {}", e.getMessage());
		}
		return null;
	}

	private HttpResponse<String> httpSend(String url, @Nullable String referer, int timeoutMs) throws Exception {
		HttpRequest.Builder b = HttpRequest.newBuilder(URI.create(url))
				.timeout(Duration.ofMillis(timeoutMs))
				.header("User-Agent", BROWSER_UA)
				.header("Accept", "application/json, */*")
				.GET();
		if (referer != null) b.header("Referer", referer);
		return http.send(b.build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
	}

	private String httpGetWithCookie(String url, @Nullable String referer, @Nullable String cookie, int timeoutMs) throws Exception {
		HttpRequest.Builder b = HttpRequest.newBuilder(URI.create(url))
				.timeout(Duration.ofMillis(timeoutMs))
				.header("User-Agent", BROWSER_UA)
				.header("Accept", "application/json, */*")
				.GET();
		if (referer != null) b.header("Referer", referer);
		if (cookie != null) b.header("Cookie", cookie);
		HttpResponse<String> r = http.send(b.build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
		if (r.statusCode() < 200 || r.statusCode() >= 300) {
			throw new IllegalStateException("HTTP " + r.statusCode());
		}
		return r.body();
	}

	@Nullable
	private Path ensureYtDlpBinary() {
		if (cachedYtDlpBin != null && Files.isRegularFile(cachedYtDlpBin)) return cachedYtDlpBin;
		synchronized (ytDlpLock) {
			if (cachedYtDlpBin != null && Files.isRegularFile(cachedYtDlpBin)) return cachedYtDlpBin;
			boolean isWin = System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win");
			Path binDir = FabricLoader.getInstance().getConfigDir().resolve("clarity-stream").resolve("bin");
			if (isWin) {
				Path dir = binDir.resolve("yt-dlp");
				Path exe = dir.resolve("yt-dlp.exe");
				if (Files.isRegularFile(exe)) {
					cachedYtDlpBin = exe;
					return exe;
				}
				try {
					Files.createDirectories(dir);
					Path zipTmp = binDir.resolve("yt-dlp_win.zip.tmp");
					HttpRequest req = HttpRequest.newBuilder(URI.create("https://github.com/yt-dlp/yt-dlp/releases/latest/download/yt-dlp_win.zip"))
							.timeout(Duration.ofSeconds(60)).GET().build();
					HttpResponse<InputStream> resp = http.send(req, HttpResponse.BodyHandlers.ofInputStream());
					if (resp.statusCode() == 200) {
						try (InputStream in = resp.body()) {
							Files.copy(in, zipTmp, StandardCopyOption.REPLACE_EXISTING);
						}
						try (ZipInputStream zis = new ZipInputStream(Files.newInputStream(zipTmp))) {
							ZipEntry e;
							while ((e = zis.getNextEntry()) != null) {
								Path out = dir.resolve(e.getName()).normalize();
								if (!out.startsWith(dir)) continue;
								if (e.isDirectory()) Files.createDirectories(out);
								else {
									Files.createDirectories(out.getParent());
									Files.copy(zis, out, StandardCopyOption.REPLACE_EXISTING);
								}
								zis.closeEntry();
							}
						}
						Files.deleteIfExists(zipTmp);
						if (Files.isRegularFile(exe)) {
							cachedYtDlpBin = exe;
							return exe;
						}
					}
				} catch (Exception e) {
					LOGGER.error("[ClarityMusic][YT] Failed to download/extract yt-dlp_win.zip: {}", e.getMessage());
				}
				return null;
			}
			Path bin = binDir.resolve("yt-dlp");
			if (Files.isRegularFile(bin)) {
				bin.toFile().setExecutable(true);
				cachedYtDlpBin = bin;
				return bin;
			}
			return null;
		}
	}

	private String httpGet(String url, @Nullable String referer, int timeoutMs) throws Exception {
		HttpRequest.Builder b = HttpRequest.newBuilder(URI.create(url))
				.timeout(Duration.ofMillis(timeoutMs))
				.header("User-Agent", BROWSER_UA)
				.header("Accept", "application/json, */*")
				.GET();
		if (referer != null) b.header("Referer", referer);
		HttpResponse<String> r = http.send(b.build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
		if (r.statusCode() < 200 || r.statusCode() >= 300) {
			throw new IllegalStateException("HTTP " + r.statusCode() + " from " + url);
		}
		return r.body();
	}

	private static String extractYtText(JsonElement el) {
		if (el == null || !el.isJsonObject()) return "";
		JsonObject o = el.getAsJsonObject();
		if (o.has("simpleText")) return o.get("simpleText").getAsString();
		if (o.has("runs") && o.get("runs").isJsonArray()) {
			StringBuilder sb = new StringBuilder();
			for (JsonElement r : o.getAsJsonArray("runs")) {
				if (r.isJsonObject() && r.getAsJsonObject().has("text")) {
					sb.append(r.getAsJsonObject().get("text").getAsString());
				}
			}
			return sb.toString();
		}
		return "";
	}

	@Nullable
	private static String lastUrlFromArray(@Nullable JsonElement el) {
		if (el == null || !el.isJsonArray()) return null;
		JsonArray arr = el.getAsJsonArray();
		if (arr.isEmpty()) return null;
		JsonElement last = arr.get(arr.size() - 1);
		if (!last.isJsonObject()) return null;
		JsonObject o = last.getAsJsonObject();
		if (o.has("url")) return o.get("url").getAsString();
		if (o.has("link")) return o.get("link").getAsString();
		return null;
	}

	private static String optStr(JsonObject o, String key, String def) {
		return (o.has(key) && !o.get(key).isJsonNull()) ? o.get(key).getAsString() : def;
	}

	private static String decodeHtml(String s) {
		return s.replace("&quot;", "\"").replace("&#39;", "'").replace("&amp;", "&");
	}

	private static long parseDurationMs(String text) {
		if (text == null || text.isBlank()) return 0L;
		try {
			long sec = 0L;
			for (String p : text.trim().split(":")) {
				sec = sec * 60L + Long.parseLong(p.trim());
			}
			return sec * 1000L;
		} catch (NumberFormatException e) {
			return 0L;
		}
	}

	private void destroyActiveProcesses() {
		for (Process p : activeYtDlp) {
			try {
				if (p.isAlive()) p.destroyForcibly();
			} catch (Throwable ignored) {
			}
		}
		activeYtDlp.clear();
	}

	@Override
	public void close() {
		activeSearchId.incrementAndGet();
		preResolveSeq.incrementAndGet();
		destroyActiveProcesses();
		resolvedCache.clear();
		preResolvePool.shutdownNow();
		searchPool.shutdownNow();
		cacheExec.shutdownNow();
	}
}
