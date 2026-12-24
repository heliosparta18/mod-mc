from __future__ import annotations

import asyncio
import base64
import html
import logging
import os
import re
import time
from typing import Any
from urllib.parse import quote_plus

import httpx
import yt_dlp
from Crypto.Cipher import DES
from Crypto.Util.Padding import unpad

from .config import Settings

LOGGER = logging.getLogger("clarity.providers")
BROWSER_UA = (
    "Mozilla/5.0 (Windows NT 10.0; Win64; x64) "
    "AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
)
SC_SCRIPT_RE = re.compile(r"https://a-v2\.sndcdn\.com/assets/[^\"']+\.js")
SC_CLIENT_ID_RE = re.compile(r"client_id\s*[:=]\s*[\"']?([a-zA-Z0-9]{20,40})")
CLEAN_SUFFIX_RE = re.compile(
    r"(?i)\s*[\(\[](official|lyric|lyrics|audio|video|mv|hd|4k|visualizer|remaster|remix).*?[\)\]]"
)


def _norm(text: str) -> str:
    return re.sub(r"[^a-z0-9\s]", " ", (text or "").lower()).strip()


def _parse_dur_ms(text: str) -> int:
    if not text:
        return 0
    parts = [p for p in text.strip().split(":") if p.isdigit()]
    if len(parts) == 2:
        return (int(parts[0]) * 60 + int(parts[1])) * 1000
    if len(parts) == 3:
        return (int(parts[0]) * 3600 + int(parts[1]) * 60 + int(parts[2])) * 1000
    return 0


def _decrypt_jiosaavn(enc_b64: str) -> str | None:
    if not enc_b64:
        return None
    try:
        cipher = DES.new(b"38346591", DES.MODE_ECB)
        raw = unpad(cipher.decrypt(base64.b64decode(enc_b64.strip())), 8).decode("utf-8")
        return raw.replace("_96.mp4", "_320.mp4")
    except Exception:
        return None


def _relevance_score(track: dict[str, Any], q_norm: str, terms: list[str]) -> int:
    hay = _norm(f"{track.get('title', '')} {track.get('artist', '')}")
    score = 30 if q_norm and q_norm in hay else 0
    score += sum(12 for t in terms if len(t) >= 2 and t in hay)
    prov = track.get("provider", "")
    if prov == "ytm":
        score += 10
    elif prov == "yt":
        score += 8
    elif prov in ("sp", "dz", "it"):
        score += 6
    return score


class MultiSourceEngine:
    """Unified search + warm in-process yt_dlp resolver matching YT Music, YT, and Spotify catalogs."""

    def __init__(self, settings: Settings) -> None:
        self.settings = settings
        self.http = httpx.AsyncClient(
            timeout=httpx.Timeout(6.0, connect=3.5),
            follow_redirects=True,
            headers={"User-Agent": BROWSER_UA},
        )
        self._ytdlp_sem = asyncio.Semaphore(max(1, settings.max_concurrent_ytdlp))
        self._sc_client_id: str | None = None
        self._spotify_token: str | None = None
        self._spotify_exp: float = 0.0

    async def close(self) -> None:
        await self.http.aclose()

    # -------------------- UNIFIED SEARCH --------------------

    async def search(self, query: str, source: str = "all", limit: int = 25) -> list[dict[str, Any]]:
        q = query.strip()
        if not q:
            return []
        src = source.lower().strip()
        tasks: list[asyncio.Future[list[dict[str, Any]]] | Any] = []

        if src in ("all", "ytm"):
            tasks.append(self._search_ytm(q, limit))
        if src in ("all", "yt"):
            tasks.append(self._search_yt(q, limit))
        if src in ("all", "dz"):
            tasks.append(self._search_deezer(q, limit))
        if src in ("all", "it"):
            tasks.append(self._search_itunes(q, limit))
        if src in ("all", "js"):
            tasks.append(self._search_jiosaavn(q, min(20, limit)))
        if src in ("all", "sc"):
            tasks.append(self._search_soundcloud(q, limit))
        if src in ("all", "sp") and self.settings.spotify_client_id and self.settings.spotify_client_secret:
            tasks.append(self._search_spotify(q, limit))
        if src in ("all", "jm") and self.settings.jamendo_client_id:
            tasks.append(self._search_jamendo(q, limit))

        results = await asyncio.gather(*tasks, return_exceptions=True)
        merged: list[dict[str, Any]] = []
        seen_id: set[str] = set()
        seen_meta: set[str] = set()

        for res in results:
            if isinstance(res, Exception) or not isinstance(res, list):
                if isinstance(res, Exception):
                    LOGGER.debug("Search source failed: %s", res)
                continue
            for item in res:
                uid = f"{item['provider']}:{item['id']}"
                meta = f"{_norm(item['title'])}|{_norm(item['artist'])}"
                if uid not in seen_id and (src != "all" or meta not in seen_meta):
                    seen_id.add(uid)
                    seen_meta.add(meta)
                    merged.append(item)

        q_norm = _norm(q)
        terms = [t for t in q_norm.split() if len(t) >= 2]
        merged.sort(key=lambda t: _relevance_score(t, q_norm, terms), reverse=True)
        return merged[: max(1, min(100, limit))]

    # -------------------- RESOLVE --------------------

    async def resolve(
        self,
        track_id: str,
        provider: str,
        title: str = "",
        artist: str = "",
        duration_ms: int = 0,
        stream_hint: str = "",
    ) -> dict[str, Any]:
        prov = provider.lower().strip()
        t0 = time.perf_counter()

        # 1. Fast direct providers (zero yt-dlp)
        if prov in ("js", "jm") and stream_hint:
            return self._wrap_resolved(stream_hint, prov, {"User-Agent": BROWSER_UA}, t0, bitrate=320 if prov == "js" else 192)
        if prov == "sc" and stream_hint:
            sc_url = await self._resolve_sc_transcode(stream_hint)
            return self._wrap_resolved(sc_url, "sc", {"User-Agent": BROWSER_UA}, t0, bitrate=128)

        # 2. Metadata catalogs (Spotify/Deezer/iTunes) or YT Music fast bridge via exact JS/SC match
        if prov in ("yt", "ytm", "dz", "it", "sp") and title and artist:
            fast = await self._try_fast_exact_bridge(title, artist, duration_ms)
            if fast is not None:
                fast["elapsed_ms"] = round((time.perf_counter() - t0) * 1000, 1)
                return fast

        # 3. Direct warm in-process yt_dlp resolve for YouTube / YouTube Music
        if prov in ("yt", "ytm"):
            url = stream_hint or f"https://www.youtube.com/watch?v={track_id}"
            data = await self._resolve_ytdlp(url)
            data["provider"] = prov
            data["elapsed_ms"] = round((time.perf_counter() - t0) * 1000, 1)
            return data

        # 4. Metadata catalog fallback -> search YT Music & resolve via warm yt_dlp
        if prov in ("dz", "it", "sp"):
            q = f"{artist} {title}".strip()
            ytm_hits = await self._search_ytm(q, 3)
            if ytm_hits:
                data = await self._resolve_ytdlp(ytm_hits[0]["url"])
                data["provider"] = "ytm"
                data["bridged_from"] = prov
                data["elapsed_ms"] = round((time.perf_counter() - t0) * 1000, 1)
                return data
            if stream_hint:
                return self._wrap_resolved(stream_hint, prov, {"User-Agent": BROWSER_UA}, t0, bitrate=128, is_preview=True)

        raise ValueError(f"Tidak dapat me-resolve track {prov}:{track_id}")

    async def _try_fast_exact_bridge(self, title: str, artist: str, dur_ms: int) -> dict[str, Any] | None:
        clean_title = CLEAN_SUFFIX_RE.sub("", title).strip()
        clean_artist = re.sub(r"(?i)\s*-\s*topic$", "", artist).strip()
        if " - " in clean_title:
            left, right = clean_title.split(" - ", 1)
            if len(left.strip()) >= 2 and len(right.strip()) >= 2:
                clean_artist, clean_title = left.strip(), right.strip()
        t_norm = _norm(clean_title)
        a_norm = _norm(clean_artist)
        if len(t_norm) < 2 or len(a_norm) < 2:
            return None
        first_artist_tok = a_norm.split()[0]
        q = f"{clean_artist} {clean_title}"

        for fast_prov in self.settings.fast_bridge_list:
            try:
                candidates = (
                    await self._search_jiosaavn(q, 6)
                    if fast_prov == "js"
                    else await self._search_soundcloud(q, 6)
                    if fast_prov == "sc"
                    else []
                )
                for c in candidates:
                    mt = _norm(c["title"])
                    ma = _norm(c["artist"])
                    title_ok = t_norm in mt or mt in t_norm
                    artist_ok = first_artist_tok in ma or first_artist_tok in mt
                    dur_ok = dur_ms < 30_000 or c["duration_ms"] < 30_000 or abs(c["duration_ms"] - dur_ms) <= 20_000
                    if title_ok and artist_ok and dur_ok:
                        if fast_prov == "js":
                            return {
                                "url": c["url"],
                                "headers": {"User-Agent": BROWSER_UA},
                                "provider": "js",
                                "bitrate": 320,
                                "is_preview": False,
                                "matched_title": c["title"],
                                "matched_artist": c["artist"],
                            }
                        if fast_prov == "sc":
                            sc_url = await self._resolve_sc_transcode(c["url"])
                            return {
                                "url": sc_url,
                                "headers": {"User-Agent": BROWSER_UA},
                                "provider": "sc",
                                "bitrate": 128,
                                "is_preview": False,
                                "matched_title": c["title"],
                                "matched_artist": c["artist"],
                            }
            except Exception as exc:
                LOGGER.debug("Fast bridge %s skipped: %s", fast_prov, exc)
        return None

    async def _resolve_ytdlp(self, video_url: str) -> dict[str, Any]:
        def _extract() -> dict[str, Any]:
            opts: dict[str, Any] = {
                "format": self.settings.ytdlp_format,
                "quiet": True,
                "no_warnings": True,
                "noplaylist": True,
                "nocheckcertificate": True,
                "socket_timeout": self.settings.ytdlp_socket_timeout,
                "extract_flat": False,
                "cachedir": False,
            }
            if self.settings.ytdlp_cookies_file and os.path.isfile(self.settings.ytdlp_cookies_file):
                opts["cookiefile"] = self.settings.ytdlp_cookies_file
            if self.settings.ytdlp_proxy:
                opts["proxy"] = self.settings.ytdlp_proxy

            with yt_dlp.YoutubeDL(opts) as ydl:
                info = ydl.extract_info(video_url, download=False)
                if not info or not info.get("url"):
                    raise RuntimeError("yt-dlp tidak mengembalikan URL audio")
                hdrs = {
                    k: str(v)
                    for k, v in (info.get("http_headers") or {}).items()
                    if k in ("User-Agent", "Referer", "Origin") and v
                }
                hdrs.setdefault("User-Agent", BROWSER_UA)
                return {
                    "url": info["url"],
                    "headers": hdrs,
                    "bitrate": round(info.get("abr") or 128),
                    "ext": info.get("ext") or "m4a",
                    "duration_ms": int((info.get("duration") or 0) * 1000),
                    "is_preview": False,
                }

        async with self._ytdlp_sem:
            return await asyncio.to_thread(_extract)

    @staticmethod
    def _wrap_resolved(
        url: str, provider: str, headers: dict[str, str], t0: float, bitrate: int = 128, is_preview: bool = False
    ) -> dict[str, Any]:
        return {
            "url": url,
            "headers": headers,
            "provider": provider,
            "bitrate": bitrate,
            "is_preview": is_preview,
            "elapsed_ms": round((time.perf_counter() - t0) * 1000, 1),
        }

    # -------------------- SEARCH PROVIDERS --------------------

    async def _search_ytm(self, query: str, limit: int) -> list[dict[str, Any]]:
        payload = {
            "context": {"client": {"clientName": "WEB_REMIX", "clientVersion": "1.20241120.01.00", "hl": "id", "gl": "ID"}},
            "query": query,
        }
        resp = await self.http.post(
            "https://music.youtube.com/youtubei/v1/search?prettyPrint=false",
            json=payload,
            headers={"Origin": "https://music.youtube.com", "Referer": "https://music.youtube.com/"},
        )
        resp.raise_for_status()
        out: list[dict[str, Any]] = []
        seen: set[str] = set()
        self._walk_ytm(resp.json(), out, seen, limit)
        return out

    def _walk_ytm(self, node: Any, out: list[dict[str, Any]], seen: set[str], limit: int) -> None:
        if len(out) >= limit:
            return
        if isinstance(node, dict):
            item = node.get("musicResponsiveListItemRenderer")
            if isinstance(item, dict):
                vid = (item.get("playlistItemData") or {}).get("videoId")
                cols = item.get("flexColumns") or []
                if vid and cols and vid not in seen:
                    title = self._yt_text(cols[0])
                    sub = self._yt_text(cols[1]) if len(cols) > 1 else ""
                    artist = "YouTube Music"
                    dur_ms = 0
                    for part in sub.split("•"):
                        p = part.strip()
                        if re.fullmatch(r"\d{1,2}:\d{2}(:\d{2})?", p):
                            dur_ms = _parse_dur_ms(p)
                        elif p and p.lower() not in ("song", "video", "lagu") and artist == "YouTube Music":
                            artist = p
                    if title:
                        seen.add(vid)
                        out.append({
                            "id": vid,
                            "provider": "ytm",
                            "title": title,
                            "artist": artist,
                            "duration_ms": dur_ms,
                            "url": f"https://www.youtube.com/watch?v={vid}",
                            "artwork_url": f"https://i.ytimg.com/vi/{vid}/hqdefault.jpg",
                        })
            for v in node.values():
                self._walk_ytm(v, out, seen, limit)
                if len(out) >= limit:
                    return
        elif isinstance(node, list):
            for el in node:
                self._walk_ytm(el, out, seen, limit)
                if len(out) >= limit:
                    return

    async def _search_yt(self, query: str, limit: int) -> list[dict[str, Any]]:
        payload = {
            "context": {"client": {"clientName": "WEB", "clientVersion": "2.20241201.00.00", "hl": "id", "gl": "ID"}},
            "query": query,
        }
        resp = await self.http.post("https://www.youtube.com/youtubei/v1/search?prettyPrint=false", json=payload)
        resp.raise_for_status()
        out: list[dict[str, Any]] = []
        seen: set[str] = set()
        self._walk_yt(resp.json(), out, seen, limit)
        return out

    def _walk_yt(self, node: Any, out: list[dict[str, Any]], seen: set[str], limit: int) -> None:
        if len(out) >= limit:
            return
        if isinstance(node, dict):
            vr = node.get("videoRenderer")
            if isinstance(vr, dict) and vr.get("videoId"):
                vid = vr["videoId"]
                title = self._yt_text(vr.get("title"))
                artist = self._yt_text(vr.get("ownerText")) or self._yt_text(vr.get("longBylineText")) or "YouTube"
                dur_ms = _parse_dur_ms(self._yt_text(vr.get("lengthText")))
                if title and vid not in seen:
                    seen.add(vid)
                    out.append({
                        "id": vid,
                        "provider": "yt",
                        "title": title,
                        "artist": artist,
                        "duration_ms": dur_ms,
                        "url": f"https://www.youtube.com/watch?v={vid}",
                        "artwork_url": f"https://i.ytimg.com/vi/{vid}/mqdefault.jpg",
                    })
            for v in node.values():
                self._walk_yt(v, out, seen, limit)
                if len(out) >= limit:
                    return
        elif isinstance(node, list):
            for el in node:
                self._walk_yt(el, out, seen, limit)
                if len(out) >= limit:
                    return

    @staticmethod
    def _yt_text(node: Any) -> str:
        if not isinstance(node, dict):
            return ""
        if "simpleText" in node:
            return str(node["simpleText"])
        if "runs" in node and isinstance(node["runs"], list):
            return "".join(str(r.get("text", "")) for r in node["runs"] if isinstance(r, dict))
        if "musicResponsiveListItemFlexColumnRenderer" in node:
            return MultiSourceEngine._yt_text(node["musicResponsiveListItemFlexColumnRenderer"].get("text"))
        return ""

    async def _search_jiosaavn(self, query: str, limit: int) -> list[dict[str, Any]]:
        url = (
            "https://www.jiosaavn.com/api.php?__call=search.getResults"
            f"&_format=json&_marker=0&api_version=4&ctx=web6dot0&n={limit}&q={quote_plus(query)}"
        )
        resp = await self.http.get(url)
        resp.raise_for_status()
        data = resp.json()
        out: list[dict[str, Any]] = []
        for o in data.get("results") or []:
            more = o.get("more_info") or {}
            dec = _decrypt_jiosaavn(more.get("encrypted_media_url", ""))
            if not dec:
                continue
            artists = (more.get("artistMap") or {}).get("primary_artists") or []
            artist = artists[0].get("name", "JioSaavn") if artists else o.get("subtitle", "JioSaavn")
            out.append({
                "id": str(o.get("id", "")),
                "provider": "js",
                "title": html.unescape(str(o.get("title", ""))),
                "artist": html.unescape(str(artist)),
                "duration_ms": int(float(more.get("duration") or 0) * 1000),
                "url": dec,
                "artwork_url": str(o.get("image", "")).replace("150x150", "500x500"),
            })
        return out

    async def _ensure_sc_client_id(self, force: bool = False) -> str | None:
        if self._sc_client_id and not force:
            return self._sc_client_id
        resp = await self.http.get("https://soundcloud.com")
        scripts = SC_SCRIPT_RE.findall(resp.text)
        for s_url in reversed(scripts[-6:]):
            js = await self.http.get(s_url)
            m = SC_CLIENT_ID_RE.search(js.text)
            if m:
                self._sc_client_id = m.group(1)
                return self._sc_client_id
        return None

    async def _search_soundcloud(self, query: str, limit: int) -> list[dict[str, Any]]:
        cid = await self._ensure_sc_client_id()
        if not cid:
            return []
        url = f"https://api-v2.soundcloud.com/search/tracks?q={quote_plus(query)}&client_id={cid}&limit={limit}"
        resp = await self.http.get(url)
        if resp.status_code in (401, 403):
            cid = await self._ensure_sc_client_id(force=True)
            if not cid:
                return []
            resp = await self.http.get(
                f"https://api-v2.soundcloud.com/search/tracks?q={quote_plus(query)}&client_id={cid}&limit={limit}"
            )
        resp.raise_for_status()
        out: list[dict[str, Any]] = []
        for o in resp.json().get("collection") or []:
            if str(o.get("policy", "")).upper() in ("SNIP", "BLOCK"):
                continue
            transcode_url = None
            for tr in (o.get("media") or {}).get("transcodings") or []:
                if tr.get("snipped"):
                    continue
                u = tr.get("url", "")
                if not u or "/preview/" in u:
                    continue
                proto = (tr.get("format") or {}).get("protocol", "")
                if transcode_url is None or proto == "progressive":
                    transcode_url = f"{u}?client_id={cid}"
                    if proto == "progressive":
                        break
            if not transcode_url:
                continue
            thumb = (o.get("artwork_url") or "").replace("-large.", "-t300x300.")
            out.append({
                "id": str(o.get("id", "")),
                "provider": "sc",
                "title": str(o.get("title", "")),
                "artist": str((o.get("user") or {}).get("username", "SoundCloud")),
                "duration_ms": int(o.get("duration") or 0),
                "url": transcode_url,
                "artwork_url": thumb,
            })
        return out

    async def _resolve_sc_transcode(self, transcode_url: str) -> str:
        resp = await self.http.get(transcode_url)
        resp.raise_for_status()
        url = resp.json().get("url")
        if not url:
            raise RuntimeError("SoundCloud stream URL kosong")
        return url

    async def _search_deezer(self, query: str, limit: int) -> list[dict[str, Any]]:
        resp = await self.http.get(f"https://api.deezer.com/search?q={quote_plus(query)}&limit={limit}")
        resp.raise_for_status()
        return [
            {
                "id": str(o["id"]),
                "provider": "dz",
                "title": str(o.get("title", "")),
                "artist": str((o.get("artist") or {}).get("name", "Deezer")),
                "duration_ms": int((o.get("duration") or 0) * 1000),
                "url": str(o.get("preview", "")),
                "artwork_url": (o.get("album") or {}).get("cover_big", ""),
            }
            for o in (resp.json().get("data") or [])
            if o.get("id") and o.get("title")
        ]

    async def _search_itunes(self, query: str, limit: int) -> list[dict[str, Any]]:
        resp = await self.http.get(
            f"https://itunes.apple.com/search?term={quote_plus(query)}&media=music&entity=song&limit={limit}"
        )
        resp.raise_for_status()
        return [
            {
                "id": str(o["trackId"]),
                "provider": "it",
                "title": str(o.get("trackName", "")),
                "artist": str(o.get("artistName", "iTunes")),
                "duration_ms": int(o.get("trackTimeMillis") or 0),
                "url": str(o.get("previewUrl", "")),
                "artwork_url": str(o.get("artworkUrl100", "")).replace("100x100bb", "600x600bb"),
            }
            for o in (resp.json().get("results") or [])
            if o.get("trackId") and o.get("trackName")
        ]

    async def _search_spotify(self, query: str, limit: int) -> list[dict[str, Any]]:
        if not self._spotify_token or time.monotonic() >= self._spotify_exp:
            auth = base64.b64encode(
                f"{self.settings.spotify_client_id}:{self.settings.spotify_client_secret}".encode()
            ).decode()
            tok_resp = await self.http.post(
                "https://accounts.spotify.com/api/token",
                headers={"Authorization": f"Basic {auth}"},
                data={"grant_type": "client_credentials"},
            )
            tok_resp.raise_for_status()
            td = tok_resp.json()
            self._spotify_token = td["access_token"]
            self._spotify_exp = time.monotonic() + max(60, int(td.get("expires_in", 3600)) - 60)

        resp = await self.http.get(
            f"https://api.spotify.com/v1/search?type=track&limit={min(25, limit)}&q={quote_plus(query)}",
            headers={"Authorization": f"Bearer {self._spotify_token}"},
        )
        resp.raise_for_status()
        items = ((resp.json().get("tracks") or {}).get("items")) or []
        return [
            {
                "id": str(o["id"]),
                "provider": "sp",
                "title": str(o.get("name", "")),
                "artist": str((o.get("artists") or [{}])[0].get("name", "Spotify")),
                "duration_ms": int(o.get("duration_ms") or 0),
                "url": str(o.get("preview_url") or ""),
                "artwork_url": str(((o.get("album") or {}).get("images") or [{}])[0].get("url", "")),
            }
            for o in items
            if o.get("id") and o.get("name")
        ]

    async def _search_jamendo(self, query: str, limit: int) -> list[dict[str, Any]]:
        url = (
            f"https://api.jamendo.com/v3.0/tracks/?client_id={quote_plus(self.settings.jamendo_client_id)}"
            f"&format=json&limit={limit}&search={quote_plus(query)}"
        )
        resp = await self.http.get(url)
        resp.raise_for_status()
        return [
            {
                "id": str(o["id"]),
                "provider": "jm",
                "title": str(o.get("name", "")),
                "artist": str(o.get("artist_name", "Jamendo")),
                "duration_ms": int((o.get("duration") or 0) * 1000),
                "url": str(o.get("audio", "")),
                "artwork_url": str(o.get("album_image") or o.get("image") or ""),
            }
            for o in (resp.json().get("results") or [])
            if o.get("id") and o.get("audio")
        ]

    async def fetch_lyrics(self, title: str, artist: str, duration_sec: int = 0) -> dict[str, Any]:
        clean_t = CLEAN_SUFFIX_RE.sub("", title).strip()
        clean_a = re.sub(r"(?i)\s*(feat\.|ft\.|,|&| x ).*$", "", artist).strip()
        url = f"https://lrclib.net/api/get?track_name={quote_plus(clean_t)}&artist_name={quote_plus(clean_a)}"
        if duration_sec > 1:
            url += f"&duration={duration_sec}"
        resp = await self.http.get(url, headers={"User-Agent": "Clarity-Resolver/1.0"})
        if resp.status_code == 200:
            d = resp.json()
            if d.get("syncedLyrics") or d.get("plainLyrics"):
                return {"syncedLyrics": d.get("syncedLyrics") or "", "plainLyrics": d.get("plainLyrics") or ""}
        sr = await self.http.get(
            f"https://lrclib.net/api/search?q={quote_plus(f'{clean_a} {clean_t}')}",
            headers={"User-Agent": "Clarity-Resolver/1.0"},
        )
        if sr.status_code == 200:
            arr = sr.json() or []
            best = next((x for x in arr if x.get("syncedLyrics")), arr[0] if arr else None)
            if best:
                return {"syncedLyrics": best.get("syncedLyrics") or "", "plainLyrics": best.get("plainLyrics") or ""}
        return {"syncedLyrics": "", "plainLyrics": ""}
