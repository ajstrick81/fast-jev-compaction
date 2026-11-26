"use strict";
/* Adam's Music Player — front end. Talks to the local FastAPI server, which uses SpotAPI. */

const $ = (sel) => document.querySelector(sel);
const view = $("#view");
const bar = $("#playerbar");

/* ---------------------------------------------------------------- helpers */

function h(tag, attrs = {}, ...children) {
  const el = document.createElement(tag);
  for (const [k, v] of Object.entries(attrs || {})) {
    if (v == null || v === false) continue;
    if (k === "class") el.className = v;
    else if (k.startsWith("on")) el.addEventListener(k.slice(2), v);
    else el.setAttribute(k, v === true ? "" : v);
  }
  for (const c of children.flat(Infinity)) {
    if (c == null || c === false) continue;
    el.append(c instanceof Node ? c : document.createTextNode(String(c)));
  }
  return el;
}

const ICONS = {
  play: "M8 5v14l11-7z",
  queue: "M4 6h12v2H4zm0 5h12v2H4zm0 5h8v2H4zm14-2v-3h2v3h3v2h-3v3h-2v-3h-3v-2z",
  preview: "M12 3a9 9 0 1 0 0 18 9 9 0 0 0 0-18zm-2 5.5 6 3.5-6 3.5z",
  open: "M14 4h6v6h-2V7.41l-7.29 7.3-1.42-1.42L16.59 6H14zM5 6h6v2H6v10h10v-5h2v6H4V6z",
};
const icon = (name) => {
  const svg = document.createElementNS("http://www.w3.org/2000/svg", "svg");
  svg.setAttribute("viewBox", "0 0 24 24");
  const p = document.createElementNS("http://www.w3.org/2000/svg", "path");
  p.setAttribute("d", ICONS[name]);
  svg.append(p);
  return svg;
};

const fmt = (ms) => {
  if (!ms && ms !== 0) return "";
  const s = Math.max(0, Math.floor(ms / 1000));
  const hours = Math.floor(s / 3600);
  const m = Math.floor((s % 3600) / 60);
  const sec = String(s % 60).padStart(2, "0");
  return hours ? `${hours}:${String(m).padStart(2, "0")}:${sec}` : `${m}:${sec}`;
};
const num = (n) => (n == null ? "" : Number(n).toLocaleString());
const art = (src, alt = "") => (src ? h("img", { src, alt, loading: "lazy" }) : h("div", { class: "ph" }));
const kindOf = (uri) => (uri || "").split(":")[1];
const idOf = (uri) => (uri || "").split(":")[2];
const route = (uri) => `#/${kindOf(uri)}/${encodeURIComponent(uri)}`;

let toastTimer;
function toast(msg, bad = false) {
  const t = $("#toast");
  t.textContent = msg;
  t.classList.toggle("bad", bad);
  t.classList.add("show");
  clearTimeout(toastTimer);
  toastTimer = setTimeout(() => t.classList.remove("show"), 3200);
}

async function api(path, opts = {}) {
  const res = await fetch(path, {
    ...opts,
    headers: { "Content-Type": "application/json", ...(opts.headers || {}) },
  });
  let data = null;
  try { data = await res.json(); } catch { /* empty body */ }
  if (!res.ok) throw new Error((data && data.detail) || `Request failed (${res.status})`);
  return data;
}

/** Accept https://open.spotify.com/{kind}/{id}, spotify:{kind}:{id}. */
function parseSpotifyLink(text) {
  const t = text.trim();
  let m = t.match(/^spotify:(track|album|artist|playlist):([A-Za-z0-9]{10,})$/);
  if (m) return `spotify:${m[1]}:${m[2]}`;
  m = t.match(/open\.spotify\.com\/(?:intl-[a-z-]+\/)?(track|album|artist|playlist)\/([A-Za-z0-9]{10,})/);
  return m ? `spotify:${m[1]}:${m[2]}` : null;
}

/* --------------------------------------------------------------- playback */

const remote = { snap: { configured: false, ready: false }, at: 0 };
const remoteReady = () => remote.snap.ready;

function preview(uri) {
  const frame = $("#previewFrame");
  frame.src = `https://open.spotify.com/embed/${kindOf(uri)}/${idOf(uri)}?utm_source=generator&theme=0`;
  $("#preview").hidden = false;
}
$("#previewClose").addEventListener("click", () => {
  $("#preview").hidden = true;
  $("#previewFrame").src = "about:blank";
});

async function command(action, body = {}) {
  try {
    const snap = await api(`/api/player/${action}`, { method: "POST", body: JSON.stringify(body) });
    applySnapshot(snap);
    return true;
  } catch (err) {
    toast(err.message, true);
    return false;
  }
}

/** Play on your Spotify device when connected, otherwise open the embedded preview. */
async function play(uri, contextUri) {
  if (!remoteReady()) return preview(contextUri || uri);
  const body = contextUri && contextUri !== uri ? { uri: contextUri, track: uri } : { uri };
  if (await command("play", body)) toast("Playing on Spotify");
}

async function enqueue(track) {
  if (!remoteReady()) return toast("Connect your Spotify account to use the queue", true);
  if (await command("queue", { uri: track.uri })) toast(`Added “${track.name}” to the queue`);
}

/* -------------------------------------------------------------- renderers */

function trackRow(t, i, { contextUri, showArt = true } = {}) {
  const current = remote.snap.track && remote.snap.track.uri === t.uri;
  const artists = (t.artists || []).map((a, idx) => [
    idx ? ", " : "",
    a.uri ? h("a", { href: route(a.uri), onclick: (e) => e.stopPropagation() }, a.name) : a.name,
  ]);
  const sub = [
    t.explicit ? h("span", { class: "explicit", title: "Explicit" }, "E") : null,
    artists,
    t.album && t.album.name ? [" · ", h("a", { href: route(t.album.uri) }, t.album.name)] : null,
  ];
  return h(
    "div",
    { class: `track${current ? " playing" : ""}`, ondblclick: () => play(t.uri, contextUri) },
    h("div", { class: "num" }, t.track_number || i + 1),
    showArt ? art(t.image) : h("div"),
    h("div", { class: "tinfo" }, h("div", { class: "tname" }, t.name), h("div", { class: "tsub" }, sub)),
    h("div", { class: "dur" }, fmt(t.duration_ms)),
    h(
      "div",
      { class: "row-actions" },
      h("button", { class: "icon-btn", title: "Play", "aria-label": `Play ${t.name}`, onclick: () => play(t.uri, contextUri) }, icon("play")),
      h("button", { class: "icon-btn", title: "Add to queue", "aria-label": `Queue ${t.name}`, onclick: () => enqueue(t) }, icon("queue")),
      h("a", { class: "icon-btn", title: "Open in Spotify", href: t.url, target: "_blank", rel: "noopener" }, icon("open")),
    ),
  );
}

const trackList = (tracks, opts) =>
  tracks.length ? h("div", { class: "tracks" }, tracks.map((t, i) => trackRow(t, i, opts))) : h("p", { class: "empty" }, "No tracks.");

function card(item) {
  const sub =
    item.type === "artist" ? "Artist"
    : item.type === "playlist" ? (item.owner ? `By ${item.owner}` : "Playlist")
    : [item.year, (item.artists || []).map((a) => a.name).join(", ") || item.album_type].filter(Boolean).join(" · ");
  return h(
    "a",
    { class: `card ${item.type}`, href: route(item.uri) },
    art(item.image, item.name),
    h("div", { class: "t" }, item.name),
    h("div", { class: "s" }, sub),
  );
}
const cardGrid = (items) => h("div", { class: "grid" }, items.map(card));

function hero({ kind, title, image, round, meta, actions }) {
  return [
    h(
      "div",
      { class: `hero${round ? " round" : ""}` },
      art(image, title),
      h("div", {}, h("div", { class: "kind" }, kind), h("h1", {}, title), h("div", { class: "meta" }, meta)),
    ),
    h("div", { class: "actions" }, actions),
  ];
}

function playButtons(uri, url) {
  return [
    h("button", { class: "btn primary", onclick: () => play(uri) }, icon("play"), remoteReady() ? "Play" : "Preview"),
    h("a", { class: "btn", href: url, target: "_blank", rel: "noopener" }, icon("open"), "Open in Spotify"),
  ];
}

const loading = () => view.replaceChildren(h("div", { class: "spinner", "aria-label": "Loading" }));
const failed = (err) => view.replaceChildren(h("p", { class: "empty" }, `Couldn't load that: ${err.message}`));

/* ------------------------------------------------------------------ views */

function homeView() {
  view.replaceChildren(
    h("h1", {}, "Welcome, Adam 👋"),
    h("p", { class: "muted" }, "Search for anything on Spotify, or paste a Spotify link above."),
    h(
      "div",
      { class: "grid", style: "margin-top:22px" },
      ["Daft Punk", "Lo-fi beats", "Taylor Swift", "Jazz classics", "Kendrick Lamar", "Workout"].map((q) =>
        h("a", { class: "card", href: `#/search/${encodeURIComponent(q)}` },
          h("div", { class: "t" }, q), h("div", { class: "s" }, "Search")),
      ),
    ),
  );
}

async function searchView(q) {
  $("#searchInput").value = q;
  loading();
  try {
    const r = await api(`/api/search?q=${encodeURIComponent(q)}`);
    const parts = [h("h1", {}, `Results for “${q}”`)];
    if (r.tracks.length) parts.push(h("h2", {}, "Songs"), trackList(r.tracks.slice(0, 10)));
    if (r.artists.length) parts.push(h("h2", {}, "Artists"), cardGrid(r.artists.slice(0, 12)));
    if (r.albums.length) parts.push(h("h2", {}, "Albums"), cardGrid(r.albums.slice(0, 12)));
    if (r.playlists.length) parts.push(h("h2", {}, "Playlists"), cardGrid(r.playlists.slice(0, 12)));
    if (parts.length === 1) parts.push(h("p", { class: "empty" }, "Nothing found. Try another search."));
    view.replaceChildren(...parts);
  } catch (err) { failed(err); }
}

async function albumView(uri) {
  loading();
  try {
    const a = await api(`/api/album?uri=${encodeURIComponent(uri)}`);
    const by = (a.artists || []).map((x, i) => [i ? ", " : "", h("a", { href: route(x.uri) }, x.name)]);
    const total = a.tracks.reduce((s, t) => s + (t.duration_ms || 0), 0);
    view.replaceChildren(
      ...hero({
        kind: a.album_type || "Album", title: a.name, image: a.image,
        meta: [by, a.year ? ` · ${a.year}` : "", ` · ${a.tracks.length} songs, ${fmt(total)}`],
        actions: playButtons(a.uri, a.url),
      }),
      trackList(a.tracks, { contextUri: a.uri, showArt: false }),
      a.label ? h("p", { class: "muted", style: "font-size:12.5px;margin-top:18px" }, a.label) : null,
    );
  } catch (err) { failed(err); }
}

async function artistView(uri) {
  loading();
  try {
    const a = await api(`/api/artist?uri=${encodeURIComponent(uri)}`);
    const meta = [
      a.monthly_listeners != null ? `${num(a.monthly_listeners)} monthly listeners` : null,
      a.followers != null ? `${num(a.followers)} followers` : null,
    ].filter(Boolean).join(" · ");
    const parts = [
      ...hero({ kind: "Artist", title: a.name, image: a.image, round: true, meta, actions: playButtons(a.uri, a.url) }),
    ];
    if (a.top_tracks.length) parts.push(h("h2", {}, "Popular"), trackList(a.top_tracks, { contextUri: a.uri }));
    if (a.releases.length) parts.push(h("h2", {}, "Popular releases"), cardGrid(a.releases));
    if (a.biography) {
      const bio = new DOMParser().parseFromString(a.biography, "text/html").body.textContent || "";
      parts.push(h("h2", {}, "About"), h("p", { class: "bio" }, bio));
    }
    if (a.related.length) parts.push(h("h2", {}, "Fans also like"), cardGrid(a.related.slice(0, 12)));
    view.replaceChildren(...parts);
  } catch (err) { failed(err); }
}

async function playlistView(uri) {
  loading();
  try {
    const p = await api(`/api/playlist?uri=${encodeURIComponent(uri)}`);
    const desc = p.description
      ? new DOMParser().parseFromString(p.description, "text/html").body.textContent
      : "";
    const meta = [p.owner, p.followers != null ? `${num(p.followers)} saves` : null, `${num(p.total ?? p.tracks.length)} songs`]
      .filter(Boolean).join(" · ");
    view.replaceChildren(
      ...hero({ kind: "Playlist", title: p.name, image: p.image, meta: [desc ? h("div", {}, desc) : null, meta], actions: playButtons(p.uri, p.url) }),
      trackList(p.tracks, { contextUri: p.uri }),
      p.total > p.tracks.length ? h("p", { class: "muted" }, `Showing the first ${p.tracks.length} songs.`) : null,
    );
  } catch (err) { failed(err); }
}

function queueView() {
  const s = remote.snap;
  if (!s.ready) {
    view.replaceChildren(
      h("h1", {}, "Up next"),
      h("p", { class: "empty" }, "Connect your Spotify account to see and control what's playing. See the README for setup."),
    );
    return;
  }
  const next = (s.next_tracks || []).map((t) => ({
    ...t, artists: t.artist ? [{ name: t.artist }] : [], album: t.album ? { name: t.album } : null,
  }));
  view.replaceChildren(
    h("h1", {}, "Up next"),
    s.track ? [h("h2", {}, "Now playing"), trackList([{ ...s.track, artists: [{ name: s.track.artist }], album: null }])] : null,
    h("h2", {}, "Next in queue"),
    trackList(next),
  );
}

async function router() {
  const [, kind, arg] = location.hash.match(/^#\/([^/]*)\/?(.*)$/) || [];
  const param = arg ? decodeURIComponent(arg) : "";
  document.querySelectorAll(".nav a").forEach((a) =>
    a.classList.toggle("active", a.dataset.nav === (kind === "queue" ? "queue" : "home")));
  window.scrollTo(0, 0);
  switch (kind) {
    case "search": return searchView(param);
    case "album": return albumView(param);
    case "artist": return artistView(param);
    case "playlist": return playlistView(param);
    case "track": return preview(param);
    case "queue": return queueView();
    default: return homeView();
  }
}

$("#searchForm").addEventListener("submit", (e) => {
  e.preventDefault();
  const q = $("#searchInput").value.trim();
  if (!q) return;
  const uri = parseSpotifyLink(q);
  if (uri && kindOf(uri) === "track") return play(uri);
  location.hash = uri ? route(uri) : `#/search/${encodeURIComponent(q)}`;
});
window.addEventListener("hashchange", router);

/* ------------------------------------------------------------- player bar */

const seek = $("#seek");
const volume = $("#volume");
let dragging = false;
let volumeTimer;

function setPct(input) {
  input.style.setProperty("--pct", `${(input.value / input.max) * 100}%`);
}

function applySnapshot(snap) {
  const prevTrack = remote.snap.track && remote.snap.track.uri;
  remote.snap = snap;
  remote.at = performance.now();

  const conn = $("#conn");
  conn.className = `conn ${snap.ready ? "ok" : snap.configured ? "wait" : "off"}`;
  conn.querySelector(".conn-text").textContent = snap.ready
    ? "Connected to your Spotify"
    : snap.error || (snap.configured
      ? "Waiting for Spotify — open the Spotify app on a device"
      : "Preview mode. Add SPOTIFY_COOKIE to control your Spotify.");

  bar.classList.toggle("remote-off", !snap.ready);
  bar.classList.toggle("playing", !!snap.is_playing);
  if (!snap.ready) return;

  const t = snap.track;
  $(".np-art").style.backgroundImage = t && t.image ? `url("${t.image}")` : "";
  $(".np-title").textContent = t ? t.name : "Nothing playing";
  $(".np-artist").textContent = t ? [t.artist, t.album].filter(Boolean).join(" · ") : "Start something on any device";
  if (t && t.uri !== prevTrack) document.title = `${t.name} · Adam's Music Player`;

  bar.querySelector('[data-cmd="shuffle"]').classList.toggle("on", !!snap.shuffle);
  const rep = bar.querySelector('[data-cmd="repeat"]');
  rep.classList.toggle("on", snap.repeat !== "off");
  rep.classList.toggle("track-mode", snap.repeat === "track");

  if (document.activeElement !== volume && snap.volume != null) { volume.value = snap.volume; setPct(volume); }

  const sel = $("#deviceSelect");
  if (document.activeElement !== sel) {
    const devices = snap.devices || [];
    sel.replaceChildren(
      ...(devices.length ? devices : [{ id: "", name: "No devices" }]).map((d) =>
        h("option", { value: d.id, selected: d.id === snap.target_device_id }, d.name + (d.is_active ? " ●" : ""))),
    );
  }
  tick();
  if (location.hash === "#/queue") queueView();
}

function tick() {
  const s = remote.snap;
  if (!s.ready) return;
  const dur = s.duration_ms || 0;
  const pos = Math.min(dur, (s.position_ms || 0) + (s.is_playing ? performance.now() - remote.at : 0));
  $("#tPos").textContent = fmt(pos);
  $("#tDur").textContent = fmt(dur);
  if (!dragging) { seek.value = dur ? Math.round((pos / dur) * 1000) : 0; setPct(seek); }
}

bar.querySelectorAll("[data-cmd]").forEach((btn) =>
  btn.addEventListener("click", () => {
    const cmd = btn.dataset.cmd;
    if (cmd === "shuffle") return command("shuffle", { enabled: !remote.snap.shuffle });
    if (cmd === "repeat") {
      const order = ["off", "context", "track"];
      return command("repeat", { mode: order[(order.indexOf(remote.snap.repeat) + 1) % 3] });
    }
    return command(cmd);
  }));

seek.addEventListener("input", () => { dragging = true; setPct(seek); });
seek.addEventListener("change", () => {
  dragging = false;
  const dur = remote.snap.duration_ms || 0;
  command("seek", { position_ms: Math.round((seek.value / 1000) * dur) });
});
volume.addEventListener("input", () => {
  setPct(volume);
  clearTimeout(volumeTimer);
  volumeTimer = setTimeout(() => command("volume", { percent: Number(volume.value) }), 200);
});
$("#deviceSelect").addEventListener("change", (e) => {
  if (e.target.value) command("transfer", { device_id: e.target.value });
});

document.addEventListener("keydown", (e) => {
  if (e.target.closest("input, select, textarea")) return;
  if (e.code === "Space" && remoteReady()) { e.preventDefault(); command("toggle"); }
  if (e.key === "/") { e.preventDefault(); $("#searchInput").focus(); }
});

async function poll() {
  try { applySnapshot(await api("/api/player")); } catch { /* server restarting */ }
  setTimeout(poll, remote.snap.ready ? 1500 : 5000);
}

setPct(seek);
setPct(volume);
setInterval(tick, 250);
poll();
router();
