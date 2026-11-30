# Mock qBittorrent server

A dependency-free Python mock of the qBittorrent Web API, used to populate the
app with a curated demo dataset for **screenshots** (and general UI dev) without
needing a real qBittorrent instance or having to stage real torrent states.

It serves only the endpoints the app hits while browsing + the torrent-details
screen (`auth/login`, `sync/maindata`, `transfer/info`, `transfer/speedLimitsMode`,
`app/version`, `torrents/{info,properties,files,trackers,pieceStates}`, `sync/torrentPeers`) and returns a fixed set of
20 torrents across varied states, a category tree (`distros/*`, `public-domain/*`,
`creative-commons`, `datasets`), tags and trackers. All demo content is legal
(Linux ISOs, Creative-Commons films, public-domain books) — no piracy-looking data.

The torrent actions used by the UI are **stateful** — `torrents/delete` drops the
torrent, and `torrents/{stop,pause}` / `torrents/{start,resume}` flip its state —
so swipe and bulk pause/resume/delete are reflected on the next `sync/maindata`
poll. Other POST actions still return a generic `Ok.`.

Online search is mocked too (`search/*`): two demo plugins, searches that report
`Running` for ~4 s while results trickle in, then `Stopped`, and a 409 on `start`
once 5 jobs are held (until they're deleted). Plugins can be enabled, disabled,
installed from any URL and uninstalled, all in memory.

## Wave-speed demo

Filter by the **wave-demo** category or tag to compare six downloads at the same
42% progress. Their speeds stay fixed so the animation is easy to compare:

| Torrent | Selected size | Download speed |
|---|---|---|
| No throughput | 1 GiB | 0 B/s (stationary wave) |
| Slow | 1 GiB | 64 KiB/s |
| Steady | 1 GiB | 1 MiB/s |
| Fast | 1 GiB | 10 MiB/s |
| Very fast | 1 GiB | 100 MiB/s |
| Fast link, large torrent | 20 GiB | 10 MiB/s |

The last download has the same throughput as **Fast**, but advances through its
selected size more slowly, so its wave should move more slowly too. These are
static fixtures, not real transfers; progress stays at 42% until an action changes it.

## Test aids (for notification testing, no code edits needed)

- **Completion / recheck alerts**: resume the same downloading torrent twice
  (pause it, then resume-resume) to force it to finish, firing the "download
  complete" notification; do it again on a forced-complete torrent to send it
  back to downloading so you can repeat the test. Toggled via the app's own
  pause/resume actions.
- **"Torrent added" alerts**: `curl -X POST localhost:8080/api/v2/torrents/add` (or add a
  torrent from the app) injects a new downloading torrent stamped with the current time.
- **RSS "new article" alerts**: tap **Refresh** on any feed in the app (Feeds
  tab's per-feed action, or the top bar in a feed's article list) - each
  refresh injects one new synthetic article into that feed, so the next RSS
  poll (Settings → RSS alert check interval) notices it and fires a
  notification. Repeatable indefinitely; each refresh adds one more article.

## Run

```bash
python3 tools/mock-server/mock_qbit.py          # binds 0.0.0.0:8080
MOCK_PORT=9090 python3 tools/mock-server/mock_qbit.py
```

Set `MOCK_API_KEY` to impersonate qBittorrent 5.2 with API-key authentication:
every request must then carry `Authorization: Bearer <key>`, the auth endpoints
return 403 the way the real server does, and the reported version becomes
v5.2.0 / WebAPI 2.14.1. Useful for exercising the app's API key field.

```bash
MOCK_API_KEY=qbt_testkey000000000000000000 python3 tools/mock-server/mock_qbit.py
```

Set `MOCK_EXTRA_TORRENTS` to append that many generated torrents (tagged `stress`),
for testing memory and scrolling with a large list:

```bash
MOCK_EXTRA_TORRENTS=5000 python3 tools/mock-server/mock_qbit.py
```

It prints this machine's LAN IP on startup.

## Connect the app

Add a server in Captain qBit:

- Connection type: **HTTP**
- Host: the printed **LAN IP** (phone must be on the same Wi-Fi)
- Port: **8080**
- Username / password: **anything** (not validated)

If you change the dataset while the app is connected, **force-stop the app** (or
remove & re-add the server) before reconnecting — qBittorrent sync is incremental,
so a plain refresh keeps stale categories/torrents from the previous dataset.

There are no real credentials here: login accepts any username/password and
returns a dummy session cookie.
