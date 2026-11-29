#!/usr/bin/env python3
"""
Mock qBittorrent Web API server for taking Captain qBit screenshots.

Serves just the endpoints the Android app hits during browsing + the torrent
details screen, returning a curated (and fully legal) demo dataset designed to
make the drawer counts, category tree, tags, trackers and the Statistics
dialog all look good.

Run:   python3 mock_qbit.py            # binds 0.0.0.0:8080
       MOCK_PORT=9090 python3 mock_qbit.py

Then in the app add a server:  connection HTTP, host = <this machine's LAN IP>,
port = 8080, username/password = anything (not checked).
"""
import hashlib
import json
import math
import os
import socket
import threading
import time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import urlparse, parse_qs

PORT = int(os.environ.get("MOCK_PORT", "8080"))

# Set MOCK_API_KEY to make the mock behave like qBittorrent >= 5.2 with an API key:
# every request must carry "Authorization: Bearer <key>", and the auth endpoints
# reject keys outright the way the real server does. Unset, credentials are ignored
# as before and any client can connect.
API_KEY = os.environ.get("MOCK_API_KEY") or None

# Set MOCK_VERBOSE to log every request and how it authenticated. Off by default so
# screenshot runs stay quiet. Only whether the key matched is logged, never the key.
VERBOSE = bool(os.environ.get("MOCK_VERBOSE"))

# Set MOCK_DELTA to answer /sync/maindata like a real server: a full snapshot for rid=0 (or an
# rid it no longer remembers), then only what changed since the client's rid. A slice of the
# torrents also changes every poll so the client's patch-merge path does real work. Off by
# default: every poll is then a full snapshot.
DELTA = bool(os.environ.get("MOCK_DELTA"))

BASE_TS = 1719800000  # fixed "now-ish" epoch so timestamps are stable
INF_ETA = 8640000     # qBittorrent's "infinite" ETA sentinel

# ---- categories (tree via "/") -------------------------------------------
CATEGORIES = {
    "distros": "/downloads/distros",
    "distros/ubuntu": "/downloads/distros/ubuntu",
    "distros/debian": "/downloads/distros/debian",
    "distros/arch": "/downloads/distros/arch",
    "distros/fedora": "/downloads/distros/fedora",
    "creative-commons": "/downloads/creative-commons",
    "public-domain": "/downloads/public-domain",
    "public-domain/books": "/downloads/public-domain/books",
    "public-domain/audiobooks": "/downloads/public-domain/audiobooks",
    "datasets": "/downloads/datasets",
    "wave-demo": "/downloads/wave-demo",
}
TAGS = ["iso", "hd", "favorite", "new", "verified", "wave-demo", "stress"]

GiB = 1024 ** 3
MiB = 1024 ** 2

REQUIRED_TORRENT_KEYS = {
    "added_on", "amount_left", "auto_tmm", "availability", "category",
    "completed", "completion_on", "content_path", "dl_limit", "dlspeed",
    "downloaded", "downloaded_session", "eta", "f_l_piece_prio", "force_start",
    "hash", "last_activity", "magnet_uri", "max_ratio", "max_seeding_time",
    "name", "num_complete", "num_incomplete", "num_leechs", "num_seeds",
    "priority", "progress", "ratio", "ratio_limit", "save_path",
    "seeding_time_limit", "seen_complete", "seq_dl", "size", "state",
    "super_seeding", "tags", "time_active", "seeding_time", "total_size",
    "tracker", "up_limit", "uploaded", "uploaded_session", "upspeed",
}


def h(name):
    # 40-hex mock torrent id (BT v1 infohash shape). SHA-256 truncated — this is
    # just a deterministic identifier, not a security/crypto use, but avoid SHA-1.
    return hashlib.sha256(name.encode()).hexdigest()[:40]


def torrent(name, category, tags, state, size, progress, ratio=0.0,
            dlspeed=0, upspeed=0, num_seeds=0, num_leechs=0,
            tracker="", added_days=10, eta=INF_ETA):
    completed = size if progress >= 1.0 else int(size * progress)
    amount_left = size - completed
    uploaded = int(size * ratio)
    save_path = CATEGORIES.get(category, "/downloads")
    seeding = progress >= 1.0
    return {
        "added_on": BASE_TS - added_days * 86400,
        "amount_left": amount_left,
        "auto_tmm": False,
        "availability": 1.0 if seeding else round(0.7 + progress * 0.3, 3),
        "category": category,
        "completed": completed,
        "completion_on": (BASE_TS - (added_days - 1) * 86400) if seeding else -1,
        "content_path": f"{save_path}/{name}",
        "dl_limit": 0,
        "dlspeed": dlspeed,
        "downloaded": float(completed),
        "downloaded_session": float(min(completed, 256 * MiB)),
        "eta": eta,
        "f_l_piece_prio": False,
        "force_start": False,
        "hash": h(name),
        "last_activity": BASE_TS - 300,
        "magnet_uri": "magnet:?xt=urn:btih:" + h(name),
        "max_ratio": -1.0,
        "max_seeding_time": -1,
        "name": name,
        "num_complete": num_seeds + 20,
        "num_incomplete": num_leechs + 5,
        "num_leechs": num_leechs,
        "num_seeds": num_seeds,
        "priority": 0,
        "progress": float(progress),
        "ratio": float(ratio),
        "ratio_limit": -1.0,
        "save_path": save_path,
        "seeding_time_limit": -1,
        "seen_complete": BASE_TS - 600,
        "seq_dl": False,
        "size": size,
        "state": state,
        "super_seeding": False,
        "tags": ",".join(tags),
        "time_active": added_days * 86400,
        "seeding_time": (added_days - 1) * 86400 if seeding else 0,
        "total_size": size,
        "tracker": tracker,
        "up_limit": 0,
        "uploaded": uploaded,
        "uploaded_session": min(uploaded, 128 * MiB),
        "upspeed": upspeed,
    }


TR_UBUNTU = "https://torrent.ubuntu.com:6969/announce"
TR_DEBIAN = "https://bttracker.debian.org:6969/announce"
TR_ARCH = "https://tracker.archlinux.org:443/announce"
TR_FEDORA = "https://torrent.fedoraproject.org:443/announce"
TR_ARCHIVE = "https://bt1.archive.org:6969/announce"
TR_GUTEN = "https://tracker.gutenberg.org:443/announce"

_TORRENTS = [
    torrent("Ubuntu 24.04.1 Desktop (amd64)", "distros/ubuntu", ["iso", "verified"],
            "uploading", 6115295232, 1.0, ratio=3.42, upspeed=1240*1024,
            num_seeds=48, tracker=TR_UBUNTU, added_days=21),
    torrent("Debian 12.7.0 amd64 netinst", "distros/debian", ["iso"],
            "stalledUP", 660602880, 1.0, ratio=1.83, tracker=TR_DEBIAN, added_days=30),
    torrent("Arch Linux 2024.07.01 x86_64", "distros/arch", ["iso", "new"],
            "uploading", 987758592, 1.0, ratio=2.10, upspeed=640*1024,
            num_seeds=33, tracker=TR_ARCH, added_days=6),
    torrent("Fedora Workstation 40 (x86_64)", "distros/fedora", ["iso"],
            "downloading", 2211840000, 0.42, dlspeed=4820*1024,
            num_seeds=61, num_leechs=14, tracker=TR_FEDORA, added_days=1, eta=540),
    torrent("Big Buck Bunny (1080p, CC-BY)", "creative-commons", ["hd", "favorite"],
            "uploading", 355649536, 1.0, ratio=5.12, upspeed=320*1024,
            num_seeds=27, tracker=TR_ARCHIVE, added_days=40),
    torrent("Sintel (4K, CC-BY)", "creative-commons", ["hd"],
            "stalledUP", 4928307200, 1.0, ratio=0.94, tracker=TR_ARCHIVE, added_days=18),
    torrent("Tears of Steel (1080p, CC-BY)", "creative-commons", ["hd"],
            "downloading", 738197504, 0.73, dlspeed=2160*1024,
            num_seeds=19, num_leechs=8, tracker=TR_ARCHIVE, added_days=2, eta=180),
    torrent("Cosmos Laundromat (1080p, CC-BY)", "creative-commons", [],
            "stoppedDL", 1181116006, 0.15, tracker=TR_ARCHIVE, added_days=3),
    torrent("Blender Open Movies Pack", "creative-commons", ["favorite"],
            "metaDL", 21474836480, 0.0, tracker=TR_ARCHIVE, added_days=0, eta=INF_ETA),
    torrent("Pride and Prejudice (LibriVox)", "public-domain/audiobooks", [],
            "stalledUP", 682332160, 1.0, ratio=0.61, tracker=TR_ARCHIVE, added_days=55),
    torrent("Sherlock Holmes Collection (LibriVox)", "public-domain/audiobooks", ["favorite"],
            "uploading", 1476395008, 1.0, ratio=1.44, upspeed=210*1024,
            num_seeds=12, tracker=TR_ARCHIVE, added_days=33),
    torrent("Project Gutenberg Top 100 (epub)", "public-domain/books", ["verified"],
            "uploading", 524288000, 1.0, ratio=8.90, upspeed=96*1024,
            num_seeds=9, tracker=TR_GUTEN, added_days=70),
    torrent("NASA Apollo Imagery Archive", "datasets", [],
            "error", 9126805504, 0.88, tracker=TR_ARCHIVE, added_days=5),
    torrent("Wikipedia English Dump (2024)", "datasets", ["new"],
            "queuedDL", 24696061952, 0.0, tracker=TR_ARCHIVE, added_days=0),
]

# Equal progress makes wave velocity easy to compare without bar length affecting perception.
for _name, _size, _speed in [
    ("Wave demo 1 - No throughput", GiB, 0),
    ("Wave demo 2 - Slow", GiB, 64 * 1024),
    ("Wave demo 3 - Steady", GiB, MiB),
    ("Wave demo 4 - Fast", GiB, 10 * MiB),
    ("Wave demo 5 - Very fast", GiB, 100 * MiB),
    ("Wave demo 6 - Fast link, large torrent", 20 * GiB, 10 * MiB),
]:
    _TORRENTS.append(
        torrent(_name, "wave-demo", ["wave-demo"], "downloading", _size, 0.42,
                dlspeed=_speed, num_seeds=24, tracker=TR_ARCHIVE, added_days=0,
                eta=int((_size - int(_size * 0.42)) / _speed) if _speed else INF_ETA)
    )

# Set MOCK_EXTRA_TORRENTS=N to append N generated torrents, for memory/stress testing
# with a large list. They cycle through the existing categories and a mix of states.
_EXTRA = int(os.environ.get("MOCK_EXTRA_TORRENTS", "0"))
_EXTRA_CATS = [""] + list(CATEGORIES)
for _i in range(_EXTRA):
    _done = _i % 3 != 0
    _TORRENTS.append(
        torrent(f"Stress test torrent {_i + 1:05d}", _EXTRA_CATS[_i % len(_EXTRA_CATS)],
                ["stress"], "uploading" if _done else "downloading",
                (1 + _i % 50) * 100 * MiB, 1.0 if _done else (_i % 97) / 100,
                ratio=(_i % 30) / 10, dlspeed=0 if _done else 256 * 1024,
                upspeed=(_i % 5) * 32 * 1024, num_seeds=_i % 40, tracker=TR_ARCHIVE,
                added_days=_i % 365)
    )

for _t in _TORRENTS:
    missing = REQUIRED_TORRENT_KEYS - set(_t.keys())
    assert not missing, f"{_t['name']} missing keys: {missing}"

TORRENTS = {t["hash"]: t for t in _TORRENTS}

# Test aid: how many times each still-downloading torrent has been resumed. Resuming one twice
# forces it to complete (see do_POST), so completion notifications can be exercised on demand.
_resume_counts = {}
# Progress to restore when a forced-complete torrent is reset back to downloading.
_orig_progress = {}


def _complete_torrent(t):
    """Force a torrent to a finished/seeding state with a fresh completion timestamp."""
    _orig_progress[t["hash"]] = t["progress"]
    t["progress"] = 1.0
    t["completed"] = t["size"]
    t["completion_on"] = int(time.time())
    t["state"] = "uploading"
    t["dlspeed"] = 0
    t["eta"] = 0


def _add_torrent():
    """Test aid for "torrent added" alerts: torrents/add injects a new downloading torrent
    stamped with the real current time (added_on), so the app's added-notifier sees it."""
    name = f"Added Test Torrent {int(time.time())}"
    t = torrent(name, "datasets", [], "downloading", 700 * MiB, 0.1, added_days=0)
    t["hash"] = h(name)
    t["added_on"] = int(time.time())
    TORRENTS[t["hash"]] = t


def _reset_torrent(t):
    """Send a (forced-complete) torrent back to a mid-download state so it can be re-tested."""
    progress = _orig_progress.pop(t["hash"], 0.42)
    t["progress"] = progress
    t["completed"] = int(t["size"] * progress)
    t["completion_on"] = -1
    t["state"] = "downloading"
    t["dlspeed"] = 4 * MiB
    t["eta"] = 3600

# current global speeds = sum of active torrents
_DL = sum(t["dlspeed"] for t in _TORRENTS)
_UP = sum(t["upspeed"] for t in _TORRENTS)

SERVER_STATE = {
    "alltime_dl": 4823449600000,      # ~4.4 TiB
    "alltime_ul": 11274289152000,     # ~10.2 TiB
    "average_time_queue": 0,
    "connection_status": "connected",
    "dht_nodes": 387,
    "dl_info_data": 3298534883,
    "dl_info_speed": _DL,
    "dl_rate_limit": 0,
    "free_space_on_disk": 549755813888,  # 512 GiB
    "global_ratio": "2.34",
    "queued_io_jobs": 0,
    "queueing": True,
    "read_cache_hits": "94.7",
    "read_cache_overload": "0",
    "refresh_interval": 1500,
    "total_buffers_size": 8388608,
    "total_peer_connections": 143,
    "total_queued_size": 0,
    "total_wasted_session": 12582912,
    "up_info_data": 7516192768,
    "up_info_speed": _UP,
    "up_rate_limit": 0,
    "use_alt_speed_limits": False,
    "write_cache_overload": "0",
}

MAINDATA = {
    "rid": 1,
    "full_update": True,
    "torrents": TORRENTS,
    "categories": {name: {"name": name, "savePath": path} for name, path in CATEGORIES.items()},
    "tags": TAGS,
    "server_state": SERVER_STATE,
}

_poll = 0


def _advance_torrents():
    """Nudge a rotating ~2% slice of the torrents, like live transfer stats."""
    values = list(TORRENTS.values())
    if not values:
        return
    step = max(1, len(values) // 50)
    for t in values[(_poll * step) % len(values):][:step]:
        t["upspeed"] = (t["upspeed"] + 16 * 1024) % (512 * 1024)
        t["num_seeds"] = (t["num_seeds"] + 1) % 40
        if t["state"] == "downloading" and t["amount_left"] > 0:
            chunk = min(t["amount_left"], 8 * MiB)
            t["amount_left"] -= chunk
            t["completed"] += chunk
            t["downloaded"] = float(t["completed"])
            t["progress"] = round(t["completed"] / t["size"], 4) if t["size"] else 1.0


_SYNC_LOCK = threading.Lock()
_SNAPSHOTS = {}  # rid -> snapshot, only the last few are kept (DELTA mode)


def _snapshot(resp):
    return {
        "torrents": {h: dict(t) for h, t in resp["torrents"].items()},
        "categories": {k: dict(v) for k, v in resp["categories"].items()},
        "tags": list(resp["tags"]),
        "server_state": dict(resp["server_state"]),
    }


def _diff(old, new):
    out = {}
    for key, removed_key in (("torrents", "torrents_removed"),
                             ("categories", "categories_removed")):
        changed = {}
        for k, v in new[key].items():
            prev = old[key].get(k)
            if prev is None:
                changed[k] = v
            else:
                fields = {f: x for f, x in v.items() if prev.get(f) != x}
                if fields:
                    changed[k] = fields
        if changed:
            out[key] = changed
        removed = [k for k in old[key] if k not in new[key]]
        if removed:
            out[removed_key] = removed
    added_tags = [t for t in new["tags"] if t not in old["tags"]]
    if added_tags:
        out["tags"] = added_tags
    removed_tags = [t for t in old["tags"] if t not in new["tags"]]
    if removed_tags:
        out["tags_removed"] = removed_tags
    ss = {k: v for k, v in new["server_state"].items() if old["server_state"].get(k) != v}
    if ss:
        out["server_state"] = ss
    return out


def maindata_response(client_rid=0):
    """Fresh snapshot each poll: an incrementing rid + gently oscillating global
    speeds, like a real server. Without this the payload is byte-identical every
    poll and the app's StateFlow de-dupes it, so a pull-to-refresh never resets
    its spinner (the state never changes)."""
    global _poll
    _poll += 1
    ss = dict(SERVER_STATE)
    ss["dl_info_speed"] = max(0, int(_DL + math.sin(_poll / 2.0) * 300 * 1024))
    ss["up_info_speed"] = max(0, int(_UP + math.cos(_poll / 2.0) * 150 * 1024))
    # The real server reports the alt-speed state here too, which is how the app notices the
    # schedule switching limits over without being told.
    ss["use_alt_speed_limits"] = SPEED_LIMITS["alt_mode"]
    resp = dict(MAINDATA)
    resp["rid"] = _poll
    resp["server_state"] = ss
    if not DELTA:
        return resp
    _advance_torrents()
    snap = _snapshot(resp)
    _SNAPSHOTS[_poll] = snap
    for old_rid in [r for r in _SNAPSHOTS if r < _poll - 10]:
        del _SNAPSHOTS[old_rid]
    base = _SNAPSHOTS.get(client_rid) if client_rid else None
    if base is None:
        return resp
    return {"rid": _poll, **_diff(base, snap)}


TRANSFER_INFO = {
    "dl_info_speed": _DL, "dl_info_data": SERVER_STATE["dl_info_data"],
    "up_info_speed": _UP, "up_info_data": SERVER_STATE["up_info_data"],
    "dl_rate_limit": 0, "up_rate_limit": 0, "dht_nodes": 387,
    "connection_status": "connected",
}

# Global speed limits live on the transfer endpoints rather than in app preferences, so they
# need their own state for reads and writes to round-trip. 0 = unlimited.
SPEED_LIMITS = {"dl": 0, "up": 0, "alt_mode": False}

# ---- app preferences (alt speed limits, queueing, RSS refresh interval) --
PREFERENCES = {
    "alt_dl_limit": -1,
    "alt_up_limit": -1,
    "queueing_enabled": False,
    "rss_refresh_interval": 30,
    # Alternate-speed schedule. setPreferences writes straight back into this dict, so the
    # app's reads and writes round-trip the way they do against a real server.
    "scheduler_enabled": False,
    "schedule_from_hour": 8,
    "schedule_from_min": 0,
    "schedule_to_hour": 20,
    "schedule_to_min": 0,
    "scheduler_days": 0,
}

# ---- torrent details data (files/properties/trackers) --------------------
_MULTI_FILE = "Blender Open Movies Pack"


def files_for(hash_):
    t = TORRENTS.get(hash_)
    if t and t["name"] == _MULTI_FILE:
        names = [
            "Blender Open Movies/Big Buck Bunny/big_buck_bunny_1080p.mp4",
            "Blender Open Movies/Sintel/sintel_4k.mp4",
            "Blender Open Movies/Tears of Steel/tears_of_steel_1080p.mkv",
            "Blender Open Movies/Cosmos Laundromat/cosmos_laundromat.mp4",
            "Blender Open Movies/README.txt",
            "Blender Open Movies/LICENSE.txt",
        ]
        sizes = [355649536, 4928307200, 738197504, 1181116006, 4096, 2048]
        # Spread the files over the torrent's pieces by byte share, so the piece map's details
        # dialog names the right files; the two tiny text files end up sharing the last piece.
        pieces_num = properties_for(hash_)["pieces_num"]
        total = sum(sizes)
        out = []
        offset = 0
        for i, (n, s) in enumerate(zip(names, sizes)):
            start = offset * pieces_num // total
            end = (offset + s - 1) * pieces_num // total
            out.append({"index": i, "name": n, "size": s, "progress": 0.0,
                        "priority": 1, "piece_range": [start, end],
                        "availability": 0.0, "is_seed": False})
            offset += s
        return out
    ext = ".iso" if (t and "iso" in t["tags"]) else ".mp4"
    name = (t["name"] if t else "file") + ext
    size = t["size"] if t else 1024
    prog = t["progress"] if t else 1.0
    last_piece = properties_for(hash_)["pieces_num"] - 1
    return [{"index": 0, "name": name, "size": size, "progress": prog,
             "priority": 1, "piece_range": [0, last_piece],
             "availability": 1.0, "is_seed": prog >= 1.0}]


def properties_for(hash_):
    t = TORRENTS.get(hash_) or {}
    size = t.get("size", 0)
    return {
        "save_path": t.get("save_path", "/downloads"),
        "creation_date": BASE_TS - 90 * 86400, "piece_size": 4 * MiB,
        "comment": "Demo torrent for Captain qBit screenshots",
        "total_wasted": 1048576, "total_uploaded": t.get("uploaded", 0),
        "total_uploaded_session": 33554432,
        "total_downloaded": int(t.get("downloaded", 0)),
        "total_downloaded_session": 16777216,
        "up_limit": -1, "dl_limit": -1,
        "time_elapsed": t.get("time_active", 0), "seeding_time": t.get("seeding_time", 0),
        "nb_connections": 12, "nb_connections_limit": 100,
        "share_ratio": t.get("ratio", 0.0),
        "addition_date": t.get("added_on", BASE_TS),
        "completion_date": t.get("completion_on", -1),
        "created_by": "qBittorrent v4.6.0", "dl_speed_avg": 2202009,
        "dl_speed": t.get("dlspeed", 0), "eta": t.get("eta", INF_ETA),
        "last_seen": BASE_TS - 120, "peers": t.get("num_leechs", 0),
        "peers_total": t.get("num_incomplete", 0),
        "pieces_have": int(max(1, size // (4 * MiB)) * t.get("progress", 1.0)),
        "pieces_num": max(1, size // (4 * MiB)), "reannounce": 1500,
        "seeds": t.get("num_seeds", 0), "seeds_total": t.get("num_complete", 0),
        "total_size": size, "up_speed_avg": 524288, "up_speed": t.get("upspeed", 0),
    }


def pieces_for(hash_):
    """torrents/pieceStates: 0 missing, 1 downloading, 2 done, one entry per piece."""
    props = properties_for(hash_)
    total, have = props["pieces_num"], props["pieces_have"]
    states = [2 if i < have else 0 for i in range(total)]
    if have < total:
        # A few scattered completed pieces past the frontier, and an active window of downloads.
        for i in range(have, total, 7):
            states[i] = 2
        for i in range(have, min(total, have + 6)):
            states[i] = 1
    return states


def trackers_for(hash_):
    t = TORRENTS.get(hash_) or {}
    rows = [
        {"url": "** [DHT] **", "status": 2, "tier": -1, "num_peers": 42,
         "num_seeds": 30, "num_leeches": 12, "num_downloaded": 0, "msg": ""},
        {"url": "** [PeX] **", "status": 2, "tier": -1, "num_peers": 8,
         "num_seeds": 5, "num_leeches": 3, "num_downloaded": 0, "msg": ""},
        {"url": "** [LSD] **", "status": 2, "tier": -1, "num_peers": 0,
         "num_seeds": 0, "num_leeches": 0, "num_downloaded": 0, "msg": ""},
    ]
    if t.get("tracker"):
        rows.append({"url": t["tracker"], "status": 2, "tier": 0,
                     "num_peers": t.get("num_leechs", 0) + t.get("num_seeds", 0),
                     "num_seeds": t.get("num_seeds", 0),
                     "num_leeches": t.get("num_leechs", 0),
                     "num_downloaded": t.get("num_complete", 0), "msg": "working"})
    if t.get("tracker") == TR_ARCHIVE:
        # Extra trackers in other states, so the Trackers tab shows every card variant.
        rows += [
            {"url": "udp://tracker.opentrackr.org:1337/announce", "status": 4, "tier": 1,
             "num_peers": -1, "num_seeds": -1, "num_leeches": -1, "num_downloaded": -1,
             "msg": "Torrent not registered with this tracker"},
            {"url": "https://tracker.example.net/announce", "status": 3, "tier": 2,
             "num_peers": -1, "num_seeds": -1, "num_leeches": -1, "num_downloaded": -1,
             "msg": ""},
            {"url": "udp://open.stealth.si:80/announce", "status": 1, "tier": 3,
             "num_peers": -1, "num_seeds": -1, "num_leeches": -1, "num_downloaded": -1,
             "msg": ""},
        ]
    return rows


# ---- torrent list (torrents/info) + peers (sync/torrentPeers) -------------
def torrents_info(qs):
    """The GET /torrents/info list endpoint (used by the background StatusWorker).

    Reads the same mutable TORRENTS the sync endpoint does. Serving the original _TORRENTS
    list instead would keep returning torrents that `torrents/delete` has removed, so a
    notification test after a delete would see stale data and look like an app bug.

    Honors the optional `hashes` filter; otherwise returns every torrent."""
    hashes = (qs.get("hashes") or [""])[0]
    if hashes:
        wanted = set(hashes.split("|"))
        return [t for t in TORRENTS.values() if t["hash"] in wanted]
    return list(TORRENTS.values())


# TEST-NET documentation IPs (RFC 5737) — never real peers.
_PEERS = {
    "203.0.113.10:51413": {
        "client": "qBittorrent 4.6.0", "connection": "μTP", "country": "Germany",
        "country_code": "de", "dl_speed": 0, "downloaded": 734003200, "files": "",
        "flags": "U E", "flags_desc": "U: peer is unchoked\nE: uses μTP",
        "ip": "203.0.113.10", "port": 51413, "progress": 1.0, "relevance": 0.0,
        "up_speed": 245760, "uploaded": 104857600,
    },
    "198.51.100.23:6881": {
        "client": "Transmission 4.0.5", "connection": "BT", "country": "United States",
        "country_code": "us", "dl_speed": 0, "downloaded": 466616320, "files": "",
        "flags": "D", "flags_desc": "D: currently downloading",
        "ip": "198.51.100.23", "port": 6881, "progress": 0.62, "relevance": 0.38,
        "up_speed": 131072, "uploaded": 52428800,
    },
    "192.0.2.44:49152": {
        "client": "Deluge 2.1.1", "connection": "μTP", "country": "Japan",
        "country_code": "jp", "dl_speed": 0, "downloaded": 88080384, "files": "",
        "flags": "K", "flags_desc": "K: peer unchoked, but not interested",
        "ip": "192.0.2.44", "port": 49152, "progress": 0.14, "relevance": 0.11,
        "up_speed": 40960, "uploaded": 8388608,
    },
}

_peer_poll = 0


def peers_for(hash_):
    """A full-update peers snapshot each poll with a fresh rid (mirrors maindata),
    so the sync loop always merges to the same set."""
    global _peer_poll
    _peer_poll += 1
    return {"full_update": True, "rid": _peer_poll, "show_flags": True, "peers": _PEERS}


# (id, type, seconds-ago, message). type: 1=NORMAL, 2=INFO, 4=WARNING, 8=CRITICAL.
_LOG = [
    (0, 2, 7200, "qBittorrent v4.6.0 started"),
    (1, 2, 7198, "Using config directory: /config/qBittorrent"),
    (2, 1, 7195, "Options were saved successfully"),
    (3, 2, 7190, "Web UI: Now listening on IP: 0.0.0.0, port: 8080"),
    (4, 2, 7180, "Detected external IP: 203.0.113.42"),
    (5, 1, 7175, "Restored 14 torrents from the previous session"),
    (6, 2, 3600, "Successfully listening on IP: 0.0.0.0, port: TCP/UDP 6881"),
    (7, 1, 1800, "'Debian 12.7.0 amd64 netinst' added to download list"),
    (8, 4, 1500, "Tracker 'udp://tracker.example.org:80' is down"),
    (9, 2, 1200, "Category 'creative-commons' added"),
    (10, 4, 900, "Truncated data for torrent 'Fedora Workstation 40': re-checking"),
    (11, 8, 600, "I/O error for 'Cosmos Laundromat': not enough free space on /downloads"),
    (12, 2, 300, "'Big Buck Bunny (1080p, CC-BY)' finished downloading"),
    (13, 1, 90, "External IP address updated"),
]


def logs_response(qs):
    """GET /api/v2/log/main — honours the level toggles and last_known_id like real qBittorrent."""
    now = int(time.time())

    def flag(name):
        return (qs.get(name) or ["true"])[0].lower() != "false"

    allowed = set()
    if flag("normal"):
        allowed.add(1)
    if flag("info"):
        allowed.add(2)
    if flag("warning"):
        allowed.add(4)
    if flag("critical"):
        allowed.add(8)
    last = int((qs.get("last_known_id") or ["-1"])[0])
    return [
        {"id": i, "message": msg, "timestamp": now - ago, "type": t}
        for (i, t, ago, msg) in _LOG
        if t in allowed and i > last
    ]


# ---- RSS (folders/feeds tree + auto-download rules) -----------------------
# Mutable in-memory state so add/remove/rule edits from the app persist for the
# rest of this mock server's process lifetime, mirroring the stateful torrent
# actions above.
RSS_ITEMS = {
    "Linux Distros": {
        "Ubuntu Releases": {
            "uid": "b7a1e9d2-1111-4c2a-9d3e-000000000001",
            "url": "https://example.org/feeds/ubuntu-releases.xml",
            "title": "Ubuntu Releases",
            "lastBuildDate": "Tue, 01 Sep 2026 09:00:00 +0000",
            "isLoading": False,
            "hasError": False,
            "articles": [
                {
                    "id": "ubuntu-25.04",
                    "date": "Tue, 01 Sep 2026 09:00:00 +0000",
                    "title": "Ubuntu 25.04 released",
                    "link": "https://example.org/releases/ubuntu-25.04",
                    "description": "Latest interim release.",
                    "torrentURL": "https://example.org/torrents/ubuntu-25.04.torrent",
                    "isRead": False,
                },
                {
                    "id": "ubuntu-24.04.3",
                    "date": "Fri, 21 Aug 2026 09:00:00 +0000",
                    "title": "Ubuntu 24.04.3 LTS released",
                    "link": "https://example.org/releases/ubuntu-24.04.3",
                    "description": "Third point release for the LTS series.",
                    "torrentURL": "https://example.org/torrents/ubuntu-24.04.3.torrent",
                    "isRead": False,
                },
                {
                    "id": "ubuntu-24.04.2",
                    "date": "Tue, 04 Aug 2026 09:00:00 +0000",
                    "title": "Ubuntu 24.04.2 LTS released",
                    "link": "https://example.org/releases/ubuntu-24.04.2",
                    "description": "Refreshed kernel and hardware enablement.",
                    "torrentURL": "https://example.org/torrents/ubuntu-24.04.2.torrent",
                    "isRead": False,
                },
                {
                    "id": "ubuntu-24.04.1",
                    "date": "Mon, 27 Jul 2026 09:00:00 +0000",
                    "title": "Ubuntu 24.04.1 LTS released",
                    "link": "https://example.org/releases/ubuntu-24.04.1",
                    "description": "Point release with cumulative fixes.",
                    "torrentURL": "https://example.org/torrents/ubuntu-24.04.1.torrent",
                    "isRead": True,
                },
                {
                    "id": "ubuntu-24.10",
                    "date": "Fri, 10 Jul 2026 09:00:00 +0000",
                    "title": "Ubuntu 24.10 released",
                    "link": "https://example.org/releases/ubuntu-24.10",
                    "description": "Latest interim release.",
                    "torrentURL": "https://example.org/torrents/ubuntu-24.10.torrent",
                    "isRead": True,
                },
                {
                    "id": "ubuntu-24.04",
                    "date": "Fri, 19 Jun 2026 09:00:00 +0000",
                    "title": "Ubuntu 24.04 LTS released",
                    "link": "https://example.org/releases/ubuntu-24.04",
                    "description": "Five years of standard support.",
                    "torrentURL": "https://example.org/torrents/ubuntu-24.04.torrent",
                    "isRead": True,
                },
                {
                    "id": "ubuntu-23.10.1",
                    "date": "Tue, 02 Jun 2026 09:00:00 +0000",
                    "title": "Ubuntu 23.10.1 released",
                    "link": "https://example.org/releases/ubuntu-23.10.1",
                    "description": "Respin with an installer fix.",
                    "torrentURL": "https://example.org/torrents/ubuntu-23.10.1.torrent",
                    "isRead": True,
                },
            ],
        },
        "Debian Releases": {
            "uid": "b7a1e9d2-1111-4c2a-9d3e-000000000003",
            "url": "https://example.org/feeds/debian-releases.xml",
            "title": "Debian Releases",
            "lastBuildDate": "Sun, 30 Aug 2026 11:00:00 +0000",
            "isLoading": False,
            "hasError": False,
            "articles": [
                {
                    "id": "debian-12.9",
                    "date": "Sun, 30 Aug 2026 11:00:00 +0000",
                    "title": "Debian 12.9 netinst images",
                    "link": "https://example.org/releases/debian-12.9",
                    "description": "Ninth point release of bookworm.",
                    "torrentURL": "https://example.org/torrents/debian-12.9.torrent",
                    "isRead": False,
                },
                {
                    "id": "debian-12.8",
                    "date": "Sun, 09 Aug 2026 11:00:00 +0000",
                    "title": "Debian 12.8 netinst images",
                    "link": "https://example.org/releases/debian-12.8",
                    "description": "Security and stability updates.",
                    "torrentURL": "https://example.org/torrents/debian-12.8.torrent",
                    "isRead": False,
                },
                {
                    "id": "debian-12.7",
                    "date": "Sun, 19 Jul 2026 11:00:00 +0000",
                    "title": "Debian 12.7 netinst images",
                    "link": "https://example.org/releases/debian-12.7",
                    "description": "Includes updated installer components.",
                    "torrentURL": "https://example.org/torrents/debian-12.7.torrent",
                    "isRead": True,
                },
                {
                    "id": "debian-12.6",
                    "date": "Sun, 28 Jun 2026 11:00:00 +0000",
                    "title": "Debian 12.6 netinst images",
                    "link": "https://example.org/releases/debian-12.6",
                    "description": "Rolls up the previous security updates.",
                    "torrentURL": "https://example.org/torrents/debian-12.6.torrent",
                    "isRead": True,
                },
                {
                    "id": "debian-live-12",
                    "date": "Sun, 07 Jun 2026 11:00:00 +0000",
                    "title": "Debian 12 live images refreshed",
                    "link": "https://example.org/releases/debian-live-12",
                    "description": "GNOME, KDE and Xfce live builds.",
                    "torrentURL": "https://example.org/torrents/debian-live-12.torrent",
                    "isRead": True,
                },
            ],
        },
    },
    "Public Domain Books": {
        "uid": "b7a1e9d2-1111-4c2a-9d3e-000000000002",
        "url": "https://example.org/feeds/public-domain-books.xml",
        "title": "Public Domain Books",
        "lastBuildDate": "Thu, 03 Sep 2026 18:00:00 +0000",
        "isLoading": False,
        "hasError": False,
        "articles": [
                {
                    "id": "pg-84",
                    "date": "Thu, 03 Sep 2026 18:00:00 +0000",
                    "title": "Frankenstein (EPUB collection)",
                    "link": "https://example.org/books/pg-84",
                    "description": "Public-domain EPUB/MOBI/PDF bundle.",
                    "torrentURL": "https://example.org/torrents/pg-84.torrent",
                    "isRead": False,
                },
                {
                    "id": "pg-1342",
                    "date": "Mon, 24 Aug 2026 18:00:00 +0000",
                    "title": "Pride and Prejudice (EPUB collection)",
                    "link": "https://example.org/books/pg-1342",
                    "description": "Public-domain EPUB/MOBI/PDF bundle.",
                    "torrentURL": "https://example.org/torrents/pg-1342.torrent",
                    "isRead": False,
                },
                {
                    "id": "pg-2701",
                    "date": "Tue, 11 Aug 2026 18:00:00 +0000",
                    "title": "Moby-Dick (EPUB collection)",
                    "link": "https://example.org/books/pg-2701",
                    "description": "Public-domain EPUB/MOBI/PDF bundle.",
                    "torrentURL": "https://example.org/torrents/pg-2701.torrent",
                    "isRead": True,
                },
                {
                    "id": "pg-11",
                    "date": "Sun, 26 Jul 2026 18:00:00 +0000",
                    "title": "Alice's Adventures in Wonderland (EPUB collection)",
                    "link": "https://example.org/books/pg-11",
                    "description": "Public-domain EPUB/MOBI/PDF bundle.",
                    "torrentURL": "https://example.org/torrents/pg-11.torrent",
                    "isRead": True,
                },
                {
                    "id": "pg-1661",
                    "date": "Wed, 08 Jul 2026 18:00:00 +0000",
                    "title": "The Adventures of Sherlock Holmes (EPUB)",
                    "link": "https://example.org/books/pg-1661",
                    "description": "Public-domain EPUB/MOBI/PDF bundle.",
                    "torrentURL": "https://example.org/torrents/pg-1661.torrent",
                    "isRead": True,
                },
                {
                    "id": "pg-98",
                    "date": "Mon, 15 Jun 2026 18:00:00 +0000",
                    "title": "A Tale of Two Cities (EPUB collection)",
                    "link": "https://example.org/books/pg-98",
                    "description": "Public-domain EPUB/MOBI/PDF bundle.",
                    "torrentURL": "https://example.org/torrents/pg-98.torrent",
                    "isRead": True,
                },
        ],
    },
    "Creative Commons Video": {
        "uid": "b7a1e9d2-1111-4c2a-9d3e-000000000004",
        "url": "https://example.org/feeds/creative-commons-video.xml",
        "title": "Creative Commons Video",
        "lastBuildDate": "Fri, 28 Aug 2026 14:00:00 +0000",
        "isLoading": False,
        "hasError": False,
        "articles": [
                {
                    "id": "cc-sintel",
                    "date": "Fri, 28 Aug 2026 14:00:00 +0000",
                    "title": "Sintel (4K remaster)",
                    "link": "https://example.org/video/cc-sintel",
                    "description": "Blender open movie, CC-BY.",
                    "torrentURL": "https://example.org/torrents/cc-sintel.torrent",
                    "isRead": False,
                },
                {
                    "id": "cc-tos",
                    "date": "Thu, 06 Aug 2026 14:00:00 +0000",
                    "title": "Tears of Steel (1080p)",
                    "link": "https://example.org/video/cc-tos",
                    "description": "Blender open movie, CC-BY.",
                    "torrentURL": "https://example.org/torrents/cc-tos.torrent",
                    "isRead": True,
                },
                {
                    "id": "cc-cosmos",
                    "date": "Fri, 17 Jul 2026 14:00:00 +0000",
                    "title": "Cosmos Laundromat (1080p)",
                    "link": "https://example.org/video/cc-cosmos",
                    "description": "Blender open movie, CC-BY.",
                    "torrentURL": "https://example.org/torrents/cc-cosmos.torrent",
                    "isRead": True,
                },
                {
                    "id": "cc-bbb",
                    "date": "Thu, 25 Jun 2026 14:00:00 +0000",
                    "title": "Big Buck Bunny (1080p)",
                    "link": "https://example.org/video/cc-bbb",
                    "description": "Blender open movie, CC-BY.",
                    "torrentURL": "https://example.org/torrents/cc-bbb.torrent",
                    "isRead": True,
                },
        ],
    },
}

RSS_RULES = {
    "Ubuntu LTS only": {
        "enabled": True,
        "mustContain": "LTS",
        "mustNotContain": "",
        "useRegex": False,
        "episodeFilter": "",
        "smartFilter": False,
        "ignoreDays": 0,
        "addPaused": None,
        "assignedCategory": "distros/ubuntu",
        "savePath": "",
        "torrentContentLayout": "Original",
        "affectedFeeds": ["https://example.org/feeds/ubuntu-releases.xml"],
    },
    "Debian netinst": {
        "enabled": True,
        "mustContain": "netinst",
        "mustNotContain": "live",
        "useRegex": False,
        "episodeFilter": "",
        "smartFilter": False,
        "ignoreDays": 0,
        "addPaused": None,
        "assignedCategory": "distros/debian",
        "savePath": "",
        "torrentContentLayout": "Original",
        "affectedFeeds": ["https://example.org/feeds/debian-releases.xml"],
    },
    "Open movies in 1080p": {
        "enabled": False,
        "mustContain": "1080p",
        "mustNotContain": "",
        "useRegex": False,
        "episodeFilter": "",
        "smartFilter": False,
        "ignoreDays": 0,
        "addPaused": None,
        "assignedCategory": "creative-commons",
        "savePath": "",
        "torrentContentLayout": "Original",
        "affectedFeeds": ["https://example.org/feeds/creative-commons-video.xml"],
    },
}


def _rss_split(item_path):
    return [p for p in item_path.split("\\") if p]


def _rss_parent_and_key(item_path):
    """Walk RSS_ITEMS down to item_path's parent dict, creating folders as needed."""
    parts = _rss_split(item_path)
    node = RSS_ITEMS
    for part in parts[:-1]:
        node = node.setdefault(part, {})
    return node, parts[-1] if parts else None


def _rss_find(item_path):
    node, key = _rss_parent_and_key(item_path)
    return node.get(key) if key else None


def rss_add_folder(path):
    node, key = _rss_parent_and_key(path)
    if key:
        node.setdefault(key, {})


def rss_add_feed(url, path):
    # Real qBittorrent's own "path" semantics for addFeed are ambiguously documented (parent
    # folder vs. full path incl. the feed's own key); this mock takes `path` as the parent
    # folder and derives a stable key from the URL, which is enough to exercise the app's UI.
    key = url.rstrip("/").rsplit("/", 1)[-1] or url
    parent = RSS_ITEMS
    if path:
        for part in _rss_split(path):
            parent = parent.setdefault(part, {})
    parent[key] = {
        "uid": hashlib.sha256(url.encode()).hexdigest(),
        "url": url,
        "title": key,
        "lastBuildDate": None,
        "isLoading": False,
        "hasError": False,
        "articles": [],
    }


def rss_remove_item(item_path):
    node, key = _rss_parent_and_key(item_path)
    if key:
        node.pop(key, None)


def rss_move_item(item_path, dest_path):
    node, key = _rss_parent_and_key(item_path)
    item = node.pop(key, None) if key else None
    if item is None:
        return
    dest_node, dest_key = _rss_parent_and_key(dest_path)
    if dest_key:
        dest_node[dest_key] = item


def rss_mark_as_read(item_path, article_id):
    item = _rss_find(item_path)
    if not item or "articles" not in item:
        return
    for article in item["articles"]:
        if article_id is None or article["id"] == article_id:
            article["isRead"] = True


_rss_refresh_counts = {}


def rss_refresh_item(item_path):
    item = _rss_find(item_path)
    if not item:
        return
    if "lastBuildDate" in item:
        item["lastBuildDate"] = time.strftime("%a, %d %b %Y %H:%M:%S +0000", time.gmtime())
    # Test aid: each manual refresh of a feed injects one new synthetic article, so RSS
    # "new article" notifications can be exercised on demand from the app's own Refresh
    # action - mirrors resuming a torrent twice to force completion, above - with no code
    # edits or server restart needed.
    if "articles" in item:
        _rss_refresh_counts[item_path] = _rss_refresh_counts.get(item_path, 0) + 1
        n = _rss_refresh_counts[item_path]
        item["articles"].insert(
            0,
            {
                "id": f"test-refresh-{item_path}-{n}",
                "date": time.strftime("%a, %d %b %Y %H:%M:%S +0000", time.gmtime()),
                "title": f"TEST - refreshed article #{n}",
                "link": "https://example.org/test-article",
                "description": "Injected by a manual feed refresh, for testing RSS notifications.",
                "torrentURL": "https://example.org/torrents/test-refresh.torrent",
                "isRead": False,
            },
        )


def _rss_all_feeds(node=None):
    node = RSS_ITEMS if node is None else node
    feeds = []
    for value in node.values():
        if "url" in value:
            feeds.append(value)
        else:
            feeds.extend(_rss_all_feeds(value))
    return feeds


def rss_matching_articles(rule_name):
    rule = RSS_RULES.get(rule_name)
    if not rule:
        return {}
    needle = (rule.get("mustContain") or "").lower()
    result = {}
    for feed in _rss_all_feeds():
        if feed["url"] not in rule.get("affectedFeeds", []):
            continue
        titles = [
            a["title"]
            for a in feed["articles"]
            if not needle or needle in a["title"].lower()
        ]
        if titles:
            result[feed["url"]] = titles
    return result


# --- Search plugins (/api/v2/search/*) ---------------------------------------------------------
SEARCH_PLUGINS = {
    "demo": {
        "name": "demo", "fullName": "Demo Tracker", "version": "1.2", "url": "https://demo.example",
        "enabled": True,
        "supportedCategories": [
            {"id": "all", "name": "All categories"},
            {"id": "movies", "name": "Movies"},
            {"id": "software", "name": "Software"},
        ],
    },
    "linuxiso": {
        "name": "linuxiso", "fullName": "Linux ISOs", "version": "0.9", "url": "https://isos.example",
        "enabled": True,
        "supportedCategories": [
            {"id": "all", "name": "All categories"},
            {"id": "software", "name": "Software"},
        ],
    },
}
# job id -> {"pattern", "plugins", "started", "stopped"}. A job reports "Running" for its first few
# seconds so the app's polling UI is visible, then "Stopped".
SEARCH_JOBS = {}
SEARCH_RUN_SECONDS = 4
SEARCH_MAX_JOBS = 5


def _search_hits(job):
    pattern = job["pattern"]
    names = [
        n for n in SEARCH_PLUGINS
        if SEARCH_PLUGINS[n]["enabled"] and ("all" in job["plugins"] or "enabled" in job["plugins"] or n in job["plugins"])
    ]
    elapsed = time.time() - job["started"]
    count = 60 if job["stopped"] or elapsed >= SEARCH_RUN_SECONDS else int(60 * elapsed / SEARCH_RUN_SECONDS)
    hits = []
    for i in range(count):
        plugin = SEARCH_PLUGINS[names[i % len(names)]] if names else None
        if plugin is None:
            break
        hits.append({
            "fileName": f"{pattern} sample release {i + 1}",
            "fileUrl": f"magnet:?xt=urn:btih:{hashlib.sha1(f'{pattern}{i}'.encode()).hexdigest()}",
            "fileSize": (i + 1) * 73_400_320,
            "nbSeeders": (i * 37) % 500 if i % 9 else -1,
            "nbLeechers": (i * 11) % 90,
            "siteUrl": plugin["url"],
            "descrLink": f"{plugin['url']}/t/{i}",
            "engineName": plugin["fullName"],
        })
    return hits


def _search_running(job):
    return not job["stopped"] and time.time() - job["started"] < SEARCH_RUN_SECONDS


class Handler(BaseHTTPRequestHandler):
    def log_message(self, fmt, *args):
        pass  # quiet

    def _send(self, body, ctype="application/json", code=200, cookie=False):
        if not isinstance(body, (bytes, bytearray)):
            body = body.encode()
        self.send_response(code)
        self.send_header("Content-Type", ctype)
        self.send_header("Content-Length", str(len(body)))
        if cookie:
            self.send_header("Set-Cookie", "SID=mockmockmock; path=/; HttpOnly")
        self.end_headers()
        self.wfile.write(body)

    def _qs(self):
        return parse_qs(urlparse(self.path).query)

    def _trace(self, method, path):
        if not VERBOSE:
            return
        auth = self.headers.get("Authorization")
        how = (
            "no-auth-header"
            if not auth
            else "bearer-match"
            if auth == f"Bearer {API_KEY}"
            else f"bearer-mismatch({auth.split(' ')[0]})"
        )
        import sys

        print(f"[mock] {method} {path} -> {how}", file=sys.stderr, flush=True)

    def _api_key_ok(self, path):
        """False (and a 403 already sent) when API-key mode rejects this request."""
        if not API_KEY:
            return True
        if path in ("/api/v2/auth/login", "/api/v2/auth/logout"):
            # Real qBittorrent refuses to let a key touch the auth endpoints at all.
            self._send("Forbidden", "text/plain", code=403)
            return False
        if self.headers.get("Authorization") != f"Bearer {API_KEY}":
            self._send("Forbidden", "text/plain", code=403)
            return False
        return True

    def do_POST(self):
        path = urlparse(self.path).path
        self._trace("POST", path)
        if not self._api_key_ok(path):
            return
        if path == "/api/v2/auth/login":
            self._send("Ok.", "text/plain", cookie=True)
            return

        # Stateful torrent actions so the UI (swipe pause/resume/delete, bulk
        # actions) reflects the change on the next maindata poll. Body is
        # x-www-form-urlencoded; hashes are "|"-joined.
        length = int(self.headers.get("Content-Length") or 0)
        form = parse_qs(self.rfile.read(length).decode() if length else "")
        hashes = [h for h in (form.get("hashes", [""])[0]).split("|") if h]

        if path == "/api/v2/torrents/add":
            _add_torrent()
        elif path == "/api/v2/torrents/delete":
            for h in hashes:
                TORRENTS.pop(h, None)
                _resume_counts.pop(h, None)
        elif path in ("/api/v2/torrents/stop", "/api/v2/torrents/pause"):
            for h in hashes:
                t = TORRENTS.get(h)
                if t:
                    t["state"] = "stoppedUP" if t["progress"] >= 1.0 else "stoppedDL"
                    t["dlspeed"] = 0
                    t["upspeed"] = 0
        elif path in ("/api/v2/torrents/start", "/api/v2/torrents/resume"):
            for h in hashes:
                t = TORRENTS.get(h)
                if not t:
                    continue
                # Test aid: resuming the same torrent twice toggles its completion — a downloading
                # torrent finishes (firing the complete notification) and a forced-complete one goes
                # back to downloading, so you can re-test on demand (pause+resume it twice each way).
                _resume_counts[h] = _resume_counts.get(h, 0) + 1
                if _resume_counts[h] >= 2:
                    _resume_counts.pop(h, None)
                    if t["progress"] >= 1.0:
                        _reset_torrent(t)
                    else:
                        _complete_torrent(t)
                else:
                    t["state"] = "uploading" if t["progress"] >= 1.0 else "downloading"
        elif path == "/api/v2/rss/addFolder":
            rss_add_folder(form.get("path", [""])[0])
        elif path == "/api/v2/rss/addFeed":
            rss_add_feed(form.get("url", [""])[0], form.get("path", [""])[0])
        elif path == "/api/v2/rss/removeItem":
            rss_remove_item(form.get("path", [""])[0])
        elif path == "/api/v2/rss/moveItem":
            rss_move_item(form.get("itemPath", [""])[0], form.get("destPath", [""])[0])
        elif path == "/api/v2/rss/markAsRead":
            rss_mark_as_read(form.get("itemPath", [""])[0], (form.get("id") or [None])[0])
        elif path == "/api/v2/rss/refreshItem":
            rss_refresh_item(form.get("itemPath", [""])[0])
        elif path == "/api/v2/rss/setRule":
            rule_name = form.get("ruleName", [""])[0]
            if rule_name:
                RSS_RULES[rule_name] = json.loads(form.get("ruleDef", ["{}"])[0])
        elif path == "/api/v2/rss/renameRule":
            old_name = form.get("ruleName", [""])[0]
            new_name = form.get("newRuleName", [""])[0]
            if old_name in RSS_RULES and new_name:
                RSS_RULES[new_name] = RSS_RULES.pop(old_name)
        elif path == "/api/v2/rss/removeRule":
            RSS_RULES.pop(form.get("ruleName", [""])[0], None)
        elif path == "/api/v2/search/start":
            if len(SEARCH_JOBS) >= SEARCH_MAX_JOBS:
                self._send("", "text/plain", code=409)
                return
            job_id = max(SEARCH_JOBS, default=0) + 1
            SEARCH_JOBS[job_id] = {
                "pattern": form.get("pattern", [""])[0],
                "plugins": form.get("plugins", ["enabled"])[0].split("|"),
                "started": time.time(),
                "stopped": False,
            }
            self._send(json.dumps({"id": job_id}))
            return
        elif path == "/api/v2/search/stop":
            job = SEARCH_JOBS.get(int(form.get("id", ["0"])[0]))
            if job:
                job["stopped"] = True
        elif path == "/api/v2/search/delete":
            SEARCH_JOBS.pop(int(form.get("id", ["0"])[0]), None)
        elif path == "/api/v2/search/enablePlugin":
            enable = form.get("enable", ["true"])[0] == "true"
            for n in form.get("names", [""])[0].split("|"):
                if n in SEARCH_PLUGINS:
                    SEARCH_PLUGINS[n]["enabled"] = enable
        elif path == "/api/v2/search/uninstallPlugin":
            for n in form.get("names", [""])[0].split("|"):
                SEARCH_PLUGINS.pop(n, None)
        elif path == "/api/v2/search/installPlugin":
            for src in form.get("sources", [""])[0].split("|"):
                name = src.rstrip("/").rsplit("/", 1)[-1].removesuffix(".py") or "plugin"
                SEARCH_PLUGINS[name] = {
                    "name": name, "fullName": name.title(), "version": "1.0", "url": src,
                    "enabled": True,
                    "supportedCategories": [{"id": "all", "name": "All categories"}],
                }
        elif path == "/api/v2/app/setPreferences":
            PREFERENCES.update(json.loads(form.get("json", ["{}"])[0]))
        elif path == "/api/v2/transfer/setDownloadLimit":
            SPEED_LIMITS["dl"] = int(form.get("limit", ["0"])[0])
        elif path == "/api/v2/transfer/setUploadLimit":
            SPEED_LIMITS["up"] = int(form.get("limit", ["0"])[0])
        elif path == "/api/v2/transfer/toggleSpeedLimitsMode":
            SPEED_LIMITS["alt_mode"] = not SPEED_LIMITS["alt_mode"]

        self._send("Ok.", "text/plain")  # generic success for any other action

    def do_GET(self):
        path = urlparse(self.path).path
        self._trace("GET", path)
        if not self._api_key_ok(path):
            return
        qs = self._qs()
        if path == "/api/v2/sync/maindata":
            try:
                client_rid = int(qs.get("rid", ["0"])[0])
            except ValueError:
                client_rid = 0
            with _SYNC_LOCK:
                body = json.dumps(maindata_response(client_rid))
            self._send(body)
        elif path == "/api/v2/transfer/info":
            self._send(json.dumps(TRANSFER_INFO))
        elif path == "/api/v2/transfer/speedLimitsMode":
            self._send("1" if SPEED_LIMITS["alt_mode"] else "0", "text/plain")
        elif path == "/api/v2/transfer/downloadLimit":
            self._send(str(SPEED_LIMITS["dl"]), "text/plain")
        elif path == "/api/v2/transfer/uploadLimit":
            self._send(str(SPEED_LIMITS["up"]), "text/plain")
        elif path == "/api/v2/app/version":
            # API keys only exist from 5.2, so report a matching version in that mode.
            self._send("v5.2.0" if API_KEY else "v4.6.0", "text/plain")
        elif path == "/api/v2/app/webapiVersion":
            self._send("2.14.1" if API_KEY else "2.9.3", "text/plain")
        elif path == "/api/v2/app/preferences":
            self._send(json.dumps(PREFERENCES))
        elif path == "/api/v2/torrents/properties":
            self._send(json.dumps(properties_for((qs.get("hash") or [""])[0])))
        elif path == "/api/v2/torrents/files":
            self._send(json.dumps(files_for((qs.get("hash") or [""])[0])))
        elif path == "/api/v2/torrents/pieceStates":
            self._send(json.dumps(pieces_for((qs.get("hash") or [""])[0])))
        elif path == "/api/v2/torrents/trackers":
            self._send(json.dumps(trackers_for((qs.get("hash") or [""])[0])))
        elif path == "/api/v2/torrents/info":
            self._send(json.dumps(torrents_info(qs)))
        elif path == "/api/v2/sync/torrentPeers":
            self._send(json.dumps(peers_for((qs.get("hash") or [""])[0])))
        elif path == "/api/v2/log/main":
            self._send(json.dumps(logs_response(qs)))
        elif path == "/api/v2/rss/items":
            self._send(json.dumps(RSS_ITEMS))
        elif path == "/api/v2/rss/rules":
            self._send(json.dumps(RSS_RULES))
        elif path == "/api/v2/rss/matchingArticles":
            self._send(json.dumps(rss_matching_articles((qs.get("ruleName") or [""])[0])))
        elif path == "/api/v2/search/plugins":
            self._send(json.dumps(list(SEARCH_PLUGINS.values())))
        elif path == "/api/v2/search/status":
            job_id = int((qs.get("id") or ["0"])[0])
            job = SEARCH_JOBS.get(job_id)
            if job is None:
                self._send("", "text/plain", code=404)
            else:
                self._send(json.dumps([{
                    "id": job_id,
                    "status": "Running" if _search_running(job) else "Stopped",
                    "total": len(_search_hits(job)),
                }]))
        elif path == "/api/v2/search/results":
            job_id = int((qs.get("id") or ["0"])[0])
            job = SEARCH_JOBS.get(job_id)
            if job is None:
                self._send("", "text/plain", code=404)
            else:
                limit = int((qs.get("limit") or ["0"])[0])
                offset = int((qs.get("offset") or ["0"])[0])
                hits = _search_hits(job)
                page = hits[offset:offset + limit] if limit else hits[offset:]
                self._send(json.dumps({
                    "results": page,
                    "status": "Running" if _search_running(job) else "Stopped",
                    "total": len(hits),
                }))
        elif path == "/api/v2/auth/logout":
            self._send("Ok.", "text/plain")
        else:
            # Unknown GET: log so we can spot anything the app needs but we missed.
            import sys
            print(f"[mock] unhandled GET {path}", file=sys.stderr)
            self._send("Ok.", "text/plain")


def lan_ip():
    s = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
    try:
        s.connect(("8.8.8.8", 80))
        return s.getsockname()[0]
    except Exception:
        return "127.0.0.1"
    finally:
        s.close()


if __name__ == "__main__":
    ip = lan_ip()
    print(f"Mock qBittorrent API on http://0.0.0.0:{PORT}")
    print(f"In the app add a server -> HTTP, host = {ip}, port = {PORT}, user/pass = anything")
    print(f"{len(TORRENTS)} torrents, {len(CATEGORIES)} categories, {len(TAGS)} tags")
    ThreadingHTTPServer(("0.0.0.0", PORT), Handler).serve_forever()
