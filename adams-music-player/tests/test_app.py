"""Offline tests: SpotAPI network calls are replaced with real SpotAPI model objects."""

from __future__ import annotations

import pytest
from fastapi.testclient import TestClient
from spotapi.models import Device, PlaybackTrack, PlayerState, SearchResults
from spotapi.models.catalogue.common import CoverArt, Sources
from spotapi.models.catalogue.track import (
    AlbumOfTrack,
    ArtistItem,
    ArtistProfile,
    Artists,
    ContentRating,
    Duration,
    Track,
)

from music_player import app as app_module
from music_player import serializers as s
from music_player.app import create_app

TRACK = Track(
    id="0DiWol3AO6WpXZgp0goxAV",
    name="One More Time",
    uri="spotify:track:0DiWol3AO6WpXZgp0goxAV",
    album_of_track=AlbumOfTrack(
        id="2noRn2Aes5aoNVsU6iWThc",
        name="Discovery",
        uri="spotify:album:2noRn2Aes5aoNVsU6iWThc",
        cover_art=CoverArt(
            sources=[
                Sources(url="https://img/64", width=64, height=64),
                Sources(url="https://img/300", width=300, height=300),
                Sources(url="https://img/640", width=640, height=640),
            ]
        ),
    ),
    artists=Artists(
        items=[
            ArtistItem(
                uri="spotify:artist:4tZwfgrHOc3mvqYlEYSvVi",
                profile=ArtistProfile(name="Daft Punk"),
            )
        ]
    ),
    content_rating=ContentRating(label="NONE"),
    duration=Duration(total_milliseconds=320357),
)


def test_track_serializer_reads_nested_fields():
    out = s.track(TRACK)
    assert out["name"] == "One More Time"
    assert out["artists"] == [{"name": "Daft Punk", "uri": "spotify:artist:4tZwfgrHOc3mvqYlEYSvVi"}]
    assert out["album"]["name"] == "Discovery"
    assert out["image"] == "https://img/300"
    assert out["duration_ms"] == 320357
    assert out["explicit"] is False
    assert out["url"] == "https://open.spotify.com/track/0DiWol3AO6WpXZgp0goxAV"


def test_serializers_tolerate_missing_data():
    out = s.track({"name": "x", "uri": "spotify:track:1"})
    assert out["image"] is None and out["artists"] == [] and out["album"] is None
    assert s.artist_details({"uri": "spotify:artist:1", "profile": {"name": "A"}})["top_tracks"] == []
    assert s.dig({"a": [1]}, "a", 5) is None


def test_device_volume_is_converted_to_percent():
    assert s.device(Device(id="d1", name="Desk", volume=65535))["volume"] == 100
    assert s.device(Device(id="d1", name="Desk"))["volume"] is None


@pytest.fixture
def client(monkeypatch):
    async def fake_search(query, **kwargs):
        assert query == "daft punk"
        return SearchResults(query=query, requested_types=("track",), tracks=(TRACK,))

    import spotapi

    monkeypatch.setattr(spotapi.Public, "search", staticmethod(fake_search))

    class FakeCatalogue:
        async def __aenter__(self):
            return self

        async def __aexit__(self, *exc):
            return False

        async def get_album(self, uri):
            return {
                "uri": uri,
                "name": "Discovery",
                "type": "ALBUM",
                "date": {"iso_string": "2001-03-12T00:00:00Z"},
                "cover_art": {"sources": [{"url": "https://img/300", "width": 300}]},
                "artists": {"items": [{"uri": "spotify:artist:a", "profile": {"name": "Daft Punk"}}]},
            }

        async def get_album_tracks(self, uri, limit=50):
            yield [TRACK]
            yield [TRACK]

    monkeypatch.setattr(app_module, "_catalogue", FakeCatalogue)
    with TestClient(create_app(cookie="")) as c:
        yield c


def test_index_and_static(client):
    r = client.get("/")
    assert r.status_code == 200 and "Adam's Music Player" in r.text
    assert client.get("/static/app.js").status_code == 200


def test_search(client):
    r = client.get("/api/search", params={"q": "daft punk"})
    assert r.status_code == 200
    body = r.json()
    assert body["tracks"][0]["name"] == "One More Time"
    assert body["albums"] == [] and body["artists"] == []


def test_album_collects_track_pages(client):
    r = client.get("/api/album", params={"uri": "spotify:album:2noRn2Aes5aoNVsU6iWThc"})
    assert r.status_code == 200
    body = r.json()
    assert body["name"] == "Discovery" and body["year"] == 2001
    assert len(body["tracks"]) == 2


def test_player_without_cookie_reports_preview_mode(client):
    assert client.get("/api/player").json() == {"configured": False, "ready": False, "error": None}
    r = client.post("/api/player/pause")
    assert r.status_code == 503 and "SPOTIFY_COOKIE" in r.json()["detail"]


class FakePlayer:
    def __init__(self):
        self.calls = []
        self.is_ready = True
        self.target_device_id = None
        self.devices = (Device(id="d1", name="Desk", volume=32768, is_active=True),)
        self.state = PlayerState(
            timestamp=0,
            active_device_id="d1",
            track=PlaybackTrack(uri=TRACK.uri, name="One More Time", artist="Daft Punk", duration_ms=320357),
            position=1000,
            duration_ms=320357,
            is_playing=False,
            is_paused=True,
            playback_speed=1.0,
            context_uri=None,
        )

    def __getattr__(self, name):
        async def record(*args, **kwargs):
            self.calls.append((name, args, kwargs))

        return record

    def select(self, device_id):
        self.target_device_id = device_id


def test_player_commands_reach_spotapi(client):
    hub = client.app.state.hub
    hub.cookie = "sp_dc=test"
    hub.player = FakePlayer()

    snap = client.get("/api/player").json()
    assert snap["ready"] and snap["track"]["name"] == "One More Time"
    assert snap["volume"] == 50 and snap["is_playing"] is False

    assert client.post("/api/player/play", json={"uri": "spotify:album:x", "track": TRACK.uri}).status_code == 200
    assert client.post("/api/player/volume", json={"percent": 150}).status_code == 200
    assert client.post("/api/player/repeat", json={"mode": "bogus"}).status_code == 400
    assert client.post("/api/player/seek", json={}).status_code == 400
    assert hub.player.calls == [
        ("play", ("spotify:album:x",), {"track": TRACK.uri}),
        ("volume", (100,), {}),
    ]
    hub.player = None  # don't let shutdown try to close the fake
