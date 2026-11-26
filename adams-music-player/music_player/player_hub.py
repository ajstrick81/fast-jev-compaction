"""Keep one long-lived SpotAPI ``Player`` connected to your Spotify account.

SpotAPI's Player is a *remote control*: it drives a Spotify app that is already
open (desktop, phone, web player, speaker). It never streams audio itself.
The connection is optional; without ``SPOTIFY_COOKIE`` the music player still
browses the catalogue and plays previews through Spotify's embed widget.
"""

from __future__ import annotations

import asyncio
import logging
from contextlib import AsyncExitStack, suppress
from typing import Any

from . import serializers as s

log = logging.getLogger("adams_music_player.player")

PLAYER_NAME = "Adam's Music Player"


class PlayerUnavailable(RuntimeError):
    """Raised when a playback command arrives but no Spotify session is connected."""


class PlayerHub:
    def __init__(self, cookie: str | None) -> None:
        self.cookie = (cookie or "").strip() or None
        self.player: Any = None
        self.error: str | None = None
        self._stack = AsyncExitStack()
        self._task: asyncio.Task[None] | None = None

    @property
    def configured(self) -> bool:
        return self.cookie is not None

    @property
    def ready(self) -> bool:
        return bool(self.player is not None and self.player.is_ready)

    async def start(self) -> None:
        if not self.configured:
            return
        from spotapi import AsyncClient, Player

        try:
            client = await AsyncClient.from_cookies(self.cookie)
            await self._stack.enter_async_context(client)
        except Exception as exc:  # bad/expired cookie, network failure, ...
            self.error = f"Could not sign in to Spotify: {type(exc).__name__}: {exc}"
            log.warning(self.error)
            return

        self.player = Player(client, name=PLAYER_NAME)
        self._task = asyncio.create_task(self._run(), name="spotapi-player")

    async def _run(self) -> None:
        try:
            await self.player.start()  # reconnects with backoff until close()
        except asyncio.CancelledError:
            raise
        except Exception as exc:
            self.error = f"Spotify player stopped: {type(exc).__name__}: {exc}"
            log.warning(self.error)

    async def stop(self) -> None:
        if self.player is not None:
            with suppress(Exception):
                await self.player.close()
        if self._task is not None:
            self._task.cancel()
            with suppress(asyncio.CancelledError, Exception):
                await self._task
        await self._stack.aclose()

    # ------------------------------------------------------------------ state

    def snapshot(self) -> dict[str, Any]:
        base: dict[str, Any] = {
            "configured": self.configured,
            "ready": self.ready,
            "error": self.error,
        }
        if not self.ready:
            return base
        state = self.player.state
        devices = [s.device(d) for d in self.player.devices or ()]
        active_id = state.active_device_id if state else None
        target_id = self.player.target_device_id or active_id
        target = next((d for d in devices if d["id"] == target_id), None)
        base.update(
            {
                "devices": devices,
                "active_device_id": active_id,
                "target_device_id": target_id,
                "volume": target["volume"] if target else None,
                "track": s.playback_track(state.track) if state else None,
                "position_ms": state.position_ms if state else 0,
                "duration_ms": state.duration_ms if state else 0,
                "is_playing": bool(state and state.is_playing and not state.is_paused),
                "shuffle": bool(state and state.shuffle),
                "repeat": state.repeat_mode if state else "off",
                "context_uri": state.context_uri if state else None,
                "next_tracks": [s.playback_track(t) for t in (state.next_tracks if state else ())][
                    :20
                ],
            }
        )
        return base

    # --------------------------------------------------------------- commands

    def _require(self) -> Any:
        if not self.configured:
            raise PlayerUnavailable(
                "Remote playback is off. Set SPOTIFY_COOKIE and restart to control Spotify."
            )
        if not self.ready:
            raise PlayerUnavailable(
                self.error
                or "Waiting for Spotify. Open the Spotify app on any device with the same account."
            )
        return self.player

    async def run(self, action: str, body: dict[str, Any]) -> None:
        player = self._require()
        match action:
            case "play":
                uri = body.get("uri")
                if not uri:
                    raise ValueError("play needs a 'uri'")
                kwargs: dict[str, Any] = {}
                if body.get("track"):
                    kwargs["track"] = body["track"]
                elif body.get("offset") is not None:
                    kwargs["offset"] = int(body["offset"])
                await player.play(uri, **kwargs)
            case "pause":
                await player.pause()
            case "resume":
                await player.resume()
            case "toggle":
                await player.toggle()
            case "next":
                await player.next()
            case "previous":
                await player.previous()
            case "seek":
                await player.seek(max(0, int(body["position_ms"])))
            case "volume":
                await player.volume(min(100, max(0, int(body["percent"]))))
            case "shuffle":
                await player.shuffle(bool(body["enabled"]))
            case "repeat":
                mode = body.get("mode")
                if mode not in ("off", "context", "track"):
                    raise ValueError("repeat mode must be off, context or track")
                await player.repeat(mode)
            case "queue":
                await player.add_to_queue(body["uri"])
            case "select":
                player.select(body["device_id"])
            case "transfer":
                await player.transfer(body["device_id"], play=body.get("play"))
                player.select(body["device_id"])
            case _:
                raise ValueError(f"Unknown player action: {action}")
