"""Adam's Music Player: a small web app built on SpotAPI (github.com/Aran404/SpotAPI).

Run with ``python -m music_player`` from the ``adams-music-player`` folder and
open http://127.0.0.1:8000.
"""

from __future__ import annotations

import logging
import os
from collections.abc import AsyncIterator
from contextlib import aclosing, asynccontextmanager
from pathlib import Path
from typing import Any

from fastapi import Body, FastAPI, HTTPException, Query
from fastapi.responses import FileResponse, JSONResponse
from fastapi.staticfiles import StaticFiles

from . import serializers as s
from .player_hub import PlayerHub, PlayerUnavailable

log = logging.getLogger("adams_music_player")

STATIC = Path(__file__).parent / "static"
MAX_PLAYLIST_TRACKS = 200
MAX_ALBUM_TRACKS = 200


def _catalogue() -> Any:
    from spotapi import Catalogue

    return Catalogue()


async def _collect(pages: AsyncIterator[Any], limit: int) -> list[Any]:
    """Read paged results until ``limit`` items, closing the stream early."""
    items: list[Any] = []
    async with aclosing(pages) as stream:
        async for page in stream:
            items.extend(page)
            if len(items) >= limit:
                break
    return items[:limit]


def create_app(cookie: str | None = None) -> FastAPI:
    hub = PlayerHub(cookie if cookie is not None else os.environ.get("SPOTIFY_COOKIE"))

    @asynccontextmanager
    async def lifespan(_: FastAPI) -> AsyncIterator[None]:
        await hub.start()
        try:
            yield
        finally:
            await hub.stop()

    app = FastAPI(title="Adam's Music Player", lifespan=lifespan)
    app.state.hub = hub

    @app.exception_handler(PlayerUnavailable)
    async def _player_unavailable(_: Any, exc: PlayerUnavailable) -> JSONResponse:
        return JSONResponse({"detail": str(exc)}, status_code=503)

    @app.exception_handler(ValueError)
    async def _bad_value(_: Any, exc: ValueError) -> JSONResponse:
        return JSONResponse({"detail": str(exc)}, status_code=400)

    async def _spotify(call: Any) -> Any:
        """Run a SpotAPI call and turn library failures into a clean 502."""
        from spotapi import SpotAPIError

        try:
            return await call
        except (ValueError, PlayerUnavailable):
            raise
        except SpotAPIError as exc:
            log.warning("SpotAPI error: %s", exc)
            raise HTTPException(502, f"Spotify request failed: {exc}") from exc

    # ------------------------------------------------------------ catalogue

    @app.get("/api/search")
    async def search(q: str = Query(..., min_length=1, max_length=200), limit: int = 12) -> Any:
        from spotapi import Public

        results = await _spotify(
            Public.search(
                q,
                types=("track", "album", "artist", "playlist"),
                limit=max(1, min(limit, 50)),
            )
        )
        return s.search_results(results)

    @app.get("/api/album")
    async def album(uri: str) -> Any:
        async def load() -> Any:
            async with _catalogue() as cat:
                details = await cat.get_album(uri)
                tracks = await _collect(cat.get_album_tracks(uri), MAX_ALBUM_TRACKS)
                return s.album_details(details, tracks)

        return await _spotify(load())

    @app.get("/api/artist")
    async def artist(uri: str) -> Any:
        async def load() -> Any:
            async with _catalogue() as cat:
                return s.artist_details(await cat.get_artist(uri))

        return await _spotify(load())

    @app.get("/api/playlist")
    async def playlist(uri: str) -> Any:
        async def load() -> Any:
            async with _catalogue() as cat:
                details = await cat.get_playlist(uri)
                tracks = await _collect(cat.get_playlist_tracks(uri), MAX_PLAYLIST_TRACKS)
                return s.playlist_details(details, tracks)

        return await _spotify(load())

    # --------------------------------------------------------------- player

    @app.get("/api/player")
    async def player_state() -> Any:
        return hub.snapshot()

    @app.post("/api/player/{action}")
    async def player_action(action: str, body: dict[str, Any] = Body(default={})) -> Any:
        try:
            await _spotify(hub.run(action, body))
        except KeyError as exc:
            raise HTTPException(400, f"Missing field: {exc.args[0]}") from exc
        return hub.snapshot()

    # ------------------------------------------------------------ front end

    @app.get("/", include_in_schema=False)
    async def index() -> FileResponse:
        return FileResponse(STATIC / "index.html")

    app.mount("/static", StaticFiles(directory=STATIC), name="static")
    return app
