# Adam's Music Player

A small web music player built on [SpotAPI](https://github.com/Aran404/SpotAPI).
Search Spotify's catalogue, browse artists, albums and playlists, and play music
either as in-page previews or on your own Spotify devices through Spotify Connect.

![Adam's Music Player](docs/screenshot.png)

## What it does

| Feature | Needs a Spotify login? |
|---|---|
| Search songs, artists, albums and playlists, or paste a Spotify link | No |
| Artist pages (popular songs, releases, bio, related artists), albums, playlists | No |
| Play in the page with Spotify's embedded player (previews; full songs if you're signed in to Spotify in that browser) | No |
| **Remote control:** play/pause, next/previous, seek, volume, shuffle, repeat, add to queue, switch devices, see what's up next | Yes (`SPOTIFY_COOKIE`) |

SpotAPI does not stream or download audio. In remote-control mode, the sound
comes from a Spotify app you already have open (desktop app, phone, web player,
or speaker). Adam's Music Player is the remote.

## Run it

Requires Python 3.11 or newer.

```bash
cd adams-music-player
python -m venv .venv
source .venv/bin/activate          # Windows: .venv\Scripts\activate
pip install -r requirements.txt
python -m music_player
```

Open <http://127.0.0.1:8000>. Press `/` to jump to search and `Space` to play/pause.

## Connect your Spotify account (optional)

1. Sign in at <https://open.spotify.com> in Chrome.
2. Open DevTools → **Application** → **Storage** → **Cookies** → `https://open.spotify.com`
   and copy the value of `sp_dc`.
3. Create a `.env` file in `adams-music-player/` (copy `.env.example`):

   ```
   SPOTIFY_COOKIE=sp_dc=PASTE_VALUE_HERE
   ```

4. Open Spotify on any device, then start (or restart) the player. The sidebar shows
   **Connected to your Spotify** once it's linked. Pick which device plays from the
   dropdown in the bottom bar.

The cookie gives full access to your Spotify account, so treat it like a password.
It stays on the server and is never sent to the web page. `.env` is git-ignored. The app
listens on `127.0.0.1` by default; don't expose it to a network you don't trust
(`--host 0.0.0.0` would let anyone on your network control your Spotify).

## How it's built

```
adams-music-player/
├── music_player/
│   ├── app.py          FastAPI routes: /api/search, /api/album, /api/artist, /api/playlist, /api/player
│   ├── player_hub.py   One long-lived SpotAPI Player (auto-reconnects), commands and state
│   ├── serializers.py  SpotAPI's typed models → small JSON shapes for the UI
│   └── static/         Single-page front end (plain HTML/CSS/JS, no build step)
└── tests/              Offline tests (SpotAPI calls are mocked)
```

- Catalogue pages use `spotapi.Public` / `spotapi.Catalogue` (no login needed).
- Remote control uses `spotapi.AsyncClient.from_cookies` + `spotapi.Player`, started with
  `player.start()` so it reconnects if the connection drops.

Run the tests:

```bash
pip install pytest httpx
python -m pytest
```

## Good to know

- SpotAPI uses Spotify's unofficial web-player endpoints. Things can break when
  Spotify changes them; upgrade with `pip install -U spotapi`. Using them may not
  be allowed by Spotify's terms, so read SpotAPI's
  [legal notice](https://github.com/Aran404/SpotAPI/blob/main/LEGAL_NOTICE.md).
- SpotAPI is GPL-3.0. Keep that in mind if you distribute this app.
- Not affiliated with or endorsed by Spotify.
