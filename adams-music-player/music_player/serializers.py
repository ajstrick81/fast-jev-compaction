"""Turn SpotAPI's typed models into the small JSON shapes the web UI needs.

SpotAPI models are deeply nested dataclasses whose optional fields depend on
what Spotify returns. Everything here goes through ``spotapi.to_dict`` and then
reads paths defensively, so a missing field becomes ``None`` instead of an error.
"""

from __future__ import annotations

from collections.abc import Iterable, Mapping
from typing import Any

from spotapi import to_dict


def as_dict(model: Any) -> dict[str, Any]:
    """Convert a SpotAPI model (or an already-plain mapping) to a dict."""
    if model is None:
        return {}
    if isinstance(model, Mapping):
        return dict(model)
    return to_dict(model)


def dig(data: Any, *path: str | int) -> Any:
    """Follow keys/indexes through nested dicts and lists; return None on any gap."""
    for key in path:
        if data is None:
            return None
        if isinstance(key, int):
            if not isinstance(data, list) or not -len(data) <= key < len(data):
                return None
            data = data[key]
        else:
            if not isinstance(data, Mapping):
                return None
            data = data.get(key)
    return data


def pick_image(sources: Any, target: int = 300) -> str | None:
    """Choose the image whose width is closest to ``target`` pixels."""
    if not isinstance(sources, list):
        return None
    usable = [s for s in sources if isinstance(s, Mapping) and s.get("url")]
    if not usable:
        return None
    return min(usable, key=lambda s: abs((s.get("width") or target) - target))["url"]


def first_image(data: Any, *paths: tuple[str | int, ...]) -> str | None:
    """Return the first image found at any of the given ``sources`` paths."""
    for path in paths:
        url = pick_image(dig(data, *path))
        if url:
            return url
    return None


def spotify_id(uri: str | None) -> str | None:
    """``spotify:track:abc`` -> ``abc``."""
    return uri.rsplit(":", 1)[-1] if uri else None


def spotify_kind(uri: str | None) -> str | None:
    """``spotify:track:abc`` -> ``track``."""
    parts = (uri or "").split(":")
    return parts[1] if len(parts) == 3 else None


def open_url(uri: str | None) -> str | None:
    """Link to the resource on open.spotify.com."""
    kind, sid = spotify_kind(uri), spotify_id(uri)
    return f"https://open.spotify.com/{kind}/{sid}" if kind and sid else None


def artist_list(data: Any) -> list[dict[str, Any]]:
    """Read ``artists.items[].profile.name`` into ``[{name, uri}]``."""
    items = dig(data, "artists", "items") or []
    out = []
    for item in items:
        name = dig(item, "profile", "name")
        if name:
            out.append({"name": name, "uri": item.get("uri")})
    return out


def _duration(data: Any) -> int | None:
    return (
        dig(data, "duration", "total_milliseconds")
        or dig(data, "track_duration", "total_milliseconds")
        or None
    )


def _explicit(data: Any) -> bool:
    return str(dig(data, "content_rating", "label") or "").upper() == "EXPLICIT"


def _year(data: Any) -> int | None:
    year = dig(data, "date", "year")
    if year:
        return year
    iso = dig(data, "date", "iso_string")
    return int(iso[:4]) if isinstance(iso, str) and iso[:4].isdigit() else None


def track(model: Any, *, fallback_image: str | None = None) -> dict[str, Any]:
    """Serialize a Track, PlaylistTrack, AlbumTrack or ArtistTopTrack."""
    d = as_dict(model)
    album = d.get("album_of_track") or {}
    return {
        "type": "track",
        "uri": d.get("uri"),
        "name": d.get("name"),
        "artists": artist_list(d),
        "album": {"name": album.get("name"), "uri": album.get("uri")} if album else None,
        "image": first_image(d, ("album_of_track", "cover_art", "sources")) or fallback_image,
        "duration_ms": _duration(d),
        "explicit": _explicit(d),
        "playcount": d.get("playcount"),
        "track_number": d.get("track_number"),
        "url": open_url(d.get("uri")),
    }


def album(model: Any) -> dict[str, Any]:
    d = as_dict(model)
    return {
        "type": "album",
        "uri": d.get("uri"),
        "name": d.get("name"),
        "artists": artist_list(d),
        "image": first_image(d, ("cover_art", "sources")),
        "year": _year(d),
        "album_type": d.get("type"),
        "url": open_url(d.get("uri")),
    }


def artist(model: Any) -> dict[str, Any]:
    d = as_dict(model)
    return {
        "type": "artist",
        "uri": d.get("uri"),
        "name": dig(d, "profile", "name"),
        "image": first_image(d, ("visuals", "avatar_image", "sources")),
        "url": open_url(d.get("uri")),
    }


def playlist(model: Any) -> dict[str, Any]:
    d = as_dict(model)
    return {
        "type": "playlist",
        "uri": d.get("uri"),
        "name": d.get("name"),
        "description": d.get("description"),
        "owner": dig(d, "owner_v2", "data", "name"),
        "image": first_image(d, ("images", "items", 0, "sources")),
        "url": open_url(d.get("uri")),
    }


def search_results(results: Any) -> dict[str, list[dict[str, Any]]]:
    d = as_dict(results)
    return {
        "tracks": [track(t) for t in d.get("tracks") or ()],
        "albums": [album(a) for a in d.get("albums") or ()],
        "artists": [artist(a) for a in d.get("artists") or ()],
        "playlists": [playlist(p) for p in d.get("playlists") or ()],
    }


def album_details(model: Any, tracks: Iterable[Any]) -> dict[str, Any]:
    d = as_dict(model)
    cover = first_image(d, ("cover_art", "sources"))
    return {
        **album(d),
        "label": d.get("label"),
        "tracks": [track(t, fallback_image=cover) for t in tracks],
    }


def artist_details(model: Any) -> dict[str, Any]:
    d = as_dict(model)
    avatar = first_image(d, ("visuals", "avatar_image", "sources"))
    disco = d.get("discography") or {}
    top = [
        track(item.get("track"), fallback_image=avatar)
        for item in dig(disco, "top_tracks", "items") or []
        if item.get("track")
    ]
    releases = [
        {
            "type": "album",
            "uri": r.get("uri"),
            "name": r.get("name"),
            "artists": [],
            "image": first_image(r, ("cover_art", "sources")),
            "year": _year(r),
            "album_type": r.get("type"),
            "url": open_url(r.get("uri")),
        }
        for r in dig(disco, "popular_releases_albums", "items") or []
    ]
    related = [
        {
            "type": "artist",
            "uri": a.get("uri"),
            "name": dig(a, "profile", "name"),
            "image": first_image(a, ("visuals", "avatar_image", "sources")),
            "url": open_url(a.get("uri")),
        }
        for a in dig(d, "related_content", "related_artists", "items") or []
    ]
    return {
        **artist(d),
        "biography": dig(d, "profile", "biography", "text"),
        "monthly_listeners": dig(d, "stats", "monthly_listeners"),
        "followers": dig(d, "stats", "followers"),
        "top_tracks": top,
        "releases": releases,
        "related": related,
    }


def playlist_details(model: Any, tracks: Iterable[Any]) -> dict[str, Any]:
    d = as_dict(model)
    return {
        **playlist(d),
        "followers": d.get("followers"),
        "total": dig(d, "content", "total_count"),
        "tracks": [track(t) for t in tracks],
    }


def playback_track(model: Any) -> dict[str, Any] | None:
    if model is None:
        return None
    d = as_dict(model)
    return {
        "uri": d.get("uri"),
        "name": d.get("name"),
        "artist": d.get("artist"),
        "album": d.get("album"),
        "image": d.get("image_url"),
        "duration_ms": d.get("duration_ms"),
        "url": open_url(d.get("uri")),
    }


def device(model: Any) -> dict[str, Any]:
    d = as_dict(model)
    out = {
        key: d.get(key) for key in ("id", "name", "type", "is_active", "can_play", "is_controllable")
    }
    # Connect reports volume on a 0-65535 scale; the UI works in percent.
    raw = d.get("volume")
    out["volume"] = round(raw * 100 / 65535) if isinstance(raw, int) else None
    return out
