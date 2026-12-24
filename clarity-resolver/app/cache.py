from __future__ import annotations

import asyncio
import time
from collections import OrderedDict, deque
from typing import Any, Awaitable, Callable, Generic, TypeVar

T = TypeVar("T")


class TTLCache(Generic[T]):
    """Simple bounded LRU + TTL in-memory cache."""

    def __init__(self, max_entries: int = 2000, default_ttl_sec: int = 1800) -> None:
        self._max = max(32, max_entries)
        self._ttl = max(10, default_ttl_sec)
        self._store: OrderedDict[str, tuple[float, T]] = OrderedDict()
        self.hits = 0
        self.misses = 0

    def get(self, key: str) -> T | None:
        now = time.monotonic()
        item = self._store.get(key)
        if item is None:
            self.misses += 1
            return None
        expires_at, value = item
        if now >= expires_at:
            self._store.pop(key, None)
            self.misses += 1
            return None
        self._store.move_to_end(key)
        self.hits += 1
        return value

    def set(self, key: str, value: T, ttl_sec: int | None = None) -> None:
        expires_at = time.monotonic() + (ttl_sec if ttl_sec is not None else self._ttl)
        self._store[key] = (expires_at, value)
        self._store.move_to_end(key)
        while len(self._store) > self._max:
            self._store.popitem(last=False)

    def __len__(self) -> int:
        return len(self._store)


class SingleFlight:
    """Deduplicates concurrent async work for the exact same key."""

    def __init__(self) -> None:
        self._inflight: dict[str, asyncio.Future[Any]] = {}

    async def do(self, key: str, factory: Callable[[], Awaitable[T]]) -> T:
        existing = self._inflight.get(key)
        if existing is not None:
            return await existing
        loop = asyncio.get_running_loop()
        fut: asyncio.Future[Any] = loop.create_future()
        self._inflight[key] = fut
        try:
            result = await factory()
            fut.set_result(result)
            return result
        except BaseException as exc:
            fut.set_exception(exc)
            raise
        finally:
            self._inflight.pop(key, None)


class RateLimiter:
    """Sliding-window per-IP rate limiter."""

    def __init__(self, max_per_minute: int = 60) -> None:
        self._limit = max(1, max_per_minute)
        self._buckets: dict[str, deque[float]] = {}

    def allow(self, client_ip: str) -> bool:
        now = time.monotonic()
        cutoff = now - 60.0
        q = self._buckets.get(client_ip)
        if q is None:
            q = deque()
            self._buckets[client_ip] = q
        while q and q[0] < cutoff:
            q.popleft()
        if len(q) >= self._limit:
            return False
        q.append(now)
        return True
