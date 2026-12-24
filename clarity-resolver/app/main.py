from __future__ import annotations

import logging
import time
from contextlib import asynccontextmanager
from typing import Any

from fastapi import Depends, FastAPI, Header, HTTPException, Query, Request
from fastapi.middleware.cors import CORSMiddleware

from .cache import RateLimiter, SingleFlight, TTLCache
from .config import get_settings
from .providers import MultiSourceEngine

settings = get_settings()
logging.basicConfig(
    level=getattr(logging, settings.log_level.upper(), logging.INFO),
    format="%(asctime)s [%(levelname)s] %(name)s: %(message)s",
)
LOGGER = logging.getLogger("clarity.api")

STARTED_AT = time.monotonic()
engine: MultiSourceEngine | None = None
resolve_cache: TTLCache[dict[str, Any]] = TTLCache(settings.max_cache_entries, settings.resolve_cache_ttl_sec)
search_cache: TTLCache[list[dict[str, Any]]] = TTLCache(settings.max_cache_entries, settings.search_cache_ttl_sec)
lyrics_cache: TTLCache[dict[str, Any]] = TTLCache(settings.max_cache_entries, settings.lyrics_cache_ttl_sec)
singleflight = SingleFlight()
rate_limiter = RateLimiter(settings.rate_limit_per_min)
total_resolves = 0
resolve_time_sum_ms = 0.0


@asynccontextmanager
async def lifespan(_: FastAPI):
    global engine
    engine = MultiSourceEngine(settings)
    LOGGER.info("Clarity Resolver API started (auth=%s, max_ytdlp=%d)", bool(settings.api_key_set), settings.max_concurrent_ytdlp)
    try:
        yield
    finally:
        if engine is not None:
            await engine.close()


app = FastAPI(title="Clarity Resolver API", version="1.0.0", lifespan=lifespan)

origins = [o.strip() for o in settings.cors_origins.split(",") if o.strip()] or ["*"]
app.add_middleware(
    CORSMiddleware,
    allow_origins=origins,
    allow_methods=["GET"],
    allow_headers=["*"],
)


async def verify_access(request: Request, x_api_key: str | None = Header(default=None)) -> None:
    keys = settings.api_key_set
    if keys and (not x_api_key or x_api_key.strip() not in keys):
        raise HTTPException(status_code=401, detail="Invalid or missing X-API-Key")
    ip = request.client.host if request.client else "unknown"
    if not rate_limiter.allow(ip):
        raise HTTPException(status_code=429, detail="Rate limit exceeded")


@app.get("/v1/health")
async def health() -> dict[str, Any]:
    return {
        "status": "ok",
        "version": "1.0.0",
        "uptime_sec": round(time.monotonic() - STARTED_AT, 1),
        "auth_enabled": bool(settings.api_key_set),
        "spotify_enabled": bool(settings.spotify_client_id and settings.spotify_client_secret),
        "jamendo_enabled": bool(settings.jamendo_client_id),
    }


@app.get("/v1/stats", dependencies=[Depends(verify_access)])
async def stats() -> dict[str, Any]:
    avg_ms = (resolve_time_sum_ms / total_resolves) if total_resolves > 0 else 0.0
    return {
        "uptime_sec": round(time.monotonic() - STARTED_AT, 1),
        "resolve_cache": {"size": len(resolve_cache), "hits": resolve_cache.hits, "misses": resolve_cache.misses},
        "search_cache": {"size": len(search_cache), "hits": search_cache.hits, "misses": search_cache.misses},
        "lyrics_cache": {"size": len(lyrics_cache), "hits": lyrics_cache.hits, "misses": lyrics_cache.misses},
        "total_resolves": total_resolves,
        "avg_resolve_ms": round(avg_ms, 1),
    }


@app.get("/v1/search", dependencies=[Depends(verify_access)])
async def search(
    q: str = Query(..., min_length=1, max_length=160),
    source: str = Query("all"),
    limit: int = Query(25, ge=1, le=50),
) -> dict[str, Any]:
    assert engine is not None
    cache_key = f"{source.lower()}|{limit}|{q.strip().lower()}"
    cached = search_cache.get(cache_key)
    if cached is not None:
        return {"cached": True, "count": len(cached), "results": cached}

    results = await singleflight.do(f"s:{cache_key}", lambda: engine.search(q, source, limit))
    if results:
        search_cache.set(cache_key, results)
    return {"cached": False, "count": len(results), "results": results}


@app.get("/v1/resolve", dependencies=[Depends(verify_access)])
async def resolve(
    id: str = Query(..., min_length=1, max_length=128),
    provider: str = Query("yt"),
    title: str = Query(""),
    artist: str = Query(""),
    duration_ms: int = Query(0, ge=0),
    url: str = Query(""),
) -> dict[str, Any]:
    global total_resolves, resolve_time_sum_ms
    assert engine is not None
    cache_key = f"{provider.lower()}:{id}"
    cached = resolve_cache.get(cache_key)
    if cached is not None:
        return {**cached, "cached": True}

    try:
        data = await singleflight.do(
            f"r:{cache_key}",
            lambda: engine.resolve(id, provider, title, artist, duration_ms, url),
        )
    except Exception as exc:
        LOGGER.warning("Resolve failed for %s: %s", cache_key, exc)
        raise HTTPException(status_code=502, detail=str(exc)) from exc

    resolve_cache.set(cache_key, data)
    total_resolves += 1
    resolve_time_sum_ms += float(data.get("elapsed_ms", 0.0))
    return {**data, "cached": False}


@app.get("/v1/lyrics", dependencies=[Depends(verify_access)])
async def lyrics(
    title: str = Query(..., min_length=1, max_length=200),
    artist: str = Query(""),
    duration: int = Query(0, ge=0),
) -> dict[str, Any]:
    assert engine is not None
    cache_key = f"{artist.lower().strip()}|{title.lower().strip()}|{duration}"
    cached = lyrics_cache.get(cache_key)
    if cached is not None:
        return {**cached, "cached": True}
    data = await singleflight.do(f"l:{cache_key}", lambda: engine.fetch_lyrics(title, artist, duration))
    if data.get("syncedLyrics") or data.get("plainLyrics"):
        lyrics_cache.set(cache_key, data)
    return {**data, "cached": False}
