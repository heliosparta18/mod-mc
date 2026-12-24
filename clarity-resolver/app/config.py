from __future__ import annotations

from functools import lru_cache
from pydantic_settings import BaseSettings, SettingsConfigDict


class Settings(BaseSettings):
    model_config = SettingsConfigDict(env_file=".env", env_file_encoding="utf-8", extra="ignore")

    host: str = "0.0.0.0"
    port: int = 8080
    log_level: str = "info"
    env: str = "production"

    # Commercial license / API keys (comma-separated). Blank = open access.
    clarity_api_keys: str = ""
    rate_limit_per_min: int = 60
    cors_origins: str = "*"

    # Cache & concurrency
    resolve_cache_ttl_sec: int = 1800
    search_cache_ttl_sec: int = 600
    lyrics_cache_ttl_sec: int = 86400
    max_cache_entries: int = 2000
    max_concurrent_ytdlp: int = 2

    # yt-dlp tuning
    ytdlp_format: str = "bestaudio[ext=m4a]/bestaudio[acodec=opus]/bestaudio/best"
    ytdlp_socket_timeout: int = 8
    ytdlp_cookies_file: str = ""
    ytdlp_proxy: str = ""
    fast_bridge_providers: str = "js,sc"

    # Optional third-party API credentials
    spotify_client_id: str = ""
    spotify_client_secret: str = ""
    jamendo_client_id: str = ""

    @property
    def api_key_set(self) -> set[str]:
        return {k.strip() for k in self.clarity_api_keys.split(",") if k.strip()}

    @property
    def fast_bridge_list(self) -> list[str]:
        return [p.strip().lower() for p in self.fast_bridge_providers.split(",") if p.strip()]


@lru_cache
def get_settings() -> Settings:
    return Settings()
