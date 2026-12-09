"""Connection test between a client (the Shield, or a browser on the control panel) and the NAS.

The client drives it:
  POST /api/speedtest/start            → id, key and UDP port for this run
  GET  /api/speedtest/ping             → tiny reply, for round-trip times over HTTP
  UDP  <key><seq>… to udp_port         → echoed back as is: packet loss, RTT, jitter (the Shield only;
                                          browsers can't send UDP)
  GET  /api/speedtest/download?id      → incompressible bytes for N seconds on one connection, like playback
  POST /api/speedtest/upload?id        → the server counts what arrives
  GET  /api/speedtest/disk?id          → how fast the NAS reads a big media file
  POST /api/speedtest/finish?id        → the client's raw measurements → the full report with plain-language
                                          findings, computed here so the Shield and the panel say the same thing
"""
from __future__ import annotations

import asyncio
import logging
import os
import random
import secrets
import statistics
import time
from pathlib import Path

from fastapi import APIRouter, HTTPException, Query, Request
from fastapi.responses import Response, StreamingResponse
from pydantic import BaseModel

from . import db, i18n
from .i18n import t
from .auth import api
from .config import settings

log = logging.getLogger("filmografo.speedtest")
router = APIRouter(prefix="/api/speedtest", dependencies=[api])

KEY_BYTES = 8
SESSION_TTL_S = 600
MAX_DOWNLOAD_S = 15
CHUNK = 1 << 20
PEAK_FACTOR = 1.5  # remux bitrates peak well above their average

_sessions: dict[str, dict] = {}
_buffer: bytes | None = None
_udp_port: int | None = None


def _payload() -> bytes:
    """8 MB of random bytes, generated once: incompressible, so nothing on the way can shrink it."""
    global _buffer
    if _buffer is None:
        _buffer = os.urandom(8 * CHUNK)
    return _buffer


def _session(sid: str) -> dict:
    s = _sessions.get(sid)
    if s is None or s["expires"] < time.time():
        raise HTTPException(404, t("test scaduto: ricomincia"))
    return s


# ---------------------------------------------------------------- UDP echo (packet loss)
class _Echo(asyncio.DatagramProtocol):
    def connection_made(self, transport):
        self.transport = transport

    def datagram_received(self, data: bytes, addr):
        # Only packets of a running test are answered, with exactly the bytes received (no amplification).
        if len(data) < KEY_BYTES or len(data) > 1500:
            return
        key = data[:KEY_BYTES]
        now = time.time()
        if any(s["key"] == key and s["expires"] > now for s in _sessions.values()):
            self.transport.sendto(data, addr)


async def start_udp_echo():
    global _udp_port
    loop = asyncio.get_running_loop()
    try:
        transport, _ = await loop.create_datagram_endpoint(_Echo, local_addr=("0.0.0.0", settings.udp_port))
    except OSError as e:
        log.warning("UDP echo for the connection test not available (port %s): %s", settings.udp_port, e)
        return None
    _udp_port = transport.get_extra_info("sockname")[1]
    return transport


# ---------------------------------------------------------------- TCP retransmissions (browsers)
def _tcp_counters() -> tuple[int, int] | None:
    """(segments sent, segments retransmitted) for this container's network stack, from /proc/net/snmp."""
    try:
        lines = [ln.split() for ln in Path("/proc/net/snmp").read_text().splitlines() if ln.startswith("Tcp:")]
        stats = dict(zip(lines[0][1:], map(int, lines[1][1:])))
        return stats["OutSegs"], stats["RetransSegs"]
    except (OSError, KeyError, IndexError, ValueError):
        return None


# ---------------------------------------------------------------- endpoints
class StartIn(BaseModel):
    client: str = "shield"
    device: str | None = None


@router.post("/start")
def start(body: StartIn):
    now = time.time()
    for sid in [k for k, s in _sessions.items() if s["expires"] < now]:
        _sessions.pop(sid, None)
    sid = secrets.token_hex(8)
    key = secrets.token_bytes(KEY_BYTES)
    _sessions[sid] = {"key": key, "expires": now + SESSION_TTL_S, "client": body.client[:20],
                      "device": (body.device or "")[:120], "started": now}
    return {"id": sid, "key": key.hex(), "udp_port": _udp_port, "max_download_s": MAX_DOWNLOAD_S}


@router.get("/ping")
def ping():
    return Response(b"pong", media_type="text/plain", headers={"Cache-Control": "no-store"})


@router.get("/download")
def download(id: str, seconds: float = Query(8, gt=0, le=MAX_DOWNLOAD_S)):
    s = _session(id)
    data = memoryview(_payload())

    def stream():
        before = _tcp_counters()
        sent, i = 0, 0
        end = time.monotonic() + seconds
        try:
            while time.monotonic() < end:
                off = (i % 8) * CHUNK
                yield bytes(data[off:off + CHUNK])
                sent += CHUNK
                i += 1
        finally:
            after = _tcp_counters()
            s["download_sent"] = sent
            if before and after and after[0] > before[0]:
                s["retrans_pct"] = round(100 * (after[1] - before[1]) / (after[0] - before[0]), 3)

    return StreamingResponse(stream(), media_type="application/octet-stream",
                             headers={"Cache-Control": "no-store", "Content-Encoding": "identity"})


@router.post("/upload")
async def upload(id: str, request: Request):
    _session(id)
    total, began = 0, time.monotonic()  # the body starts arriving right after the headers
    async for chunk in request.stream():
        total += len(chunk)
    seconds = max(time.monotonic() - began, 1e-6)
    return {"bytes": total, "seconds": round(seconds, 6), "mbps": round(total * 8 / seconds / 1e6, 1)}


@router.get("/disk")
def disk(id: str, seconds: float = Query(3, gt=0, le=6)):
    """Read part of one of the biggest films, from a random place (so it's not in the NAS's memory cache)."""
    s = _session(id)
    with db.connect() as con:
        rows = con.execute("SELECT path, size FROM file WHERE missing=0 ORDER BY size DESC LIMIT 10").fetchall()
    rows = [r for r in rows if r["size"] > 64 * CHUNK]
    if not rows:
        return {"mbps": None, "reason": t("nessun file abbastanza grande")}
    r = random.choice(rows)
    span = min(r["size"] // 2, 1536 * CHUNK)
    offset = random.randrange(0, r["size"] - span) // 4096 * 4096
    total = 0
    try:
        fd = os.open(r["path"], os.O_RDONLY)
    except OSError as e:
        return {"mbps": None, "reason": str(e)}
    try:
        if hasattr(os, "posix_fadvise"):
            os.posix_fadvise(fd, offset, span, os.POSIX_FADV_DONTNEED)
        os.lseek(fd, offset, os.SEEK_SET)
        start_t = time.monotonic()
        while total < span and time.monotonic() - start_t < seconds:
            n = len(os.read(fd, 4 * CHUNK))
            if n == 0:
                break
            total += n
        elapsed = max(time.monotonic() - start_t, 1e-6)
    finally:
        os.close(fd)
    mbps = round(total * 8 / elapsed / 1e6, 1)
    s["disk"] = {"mbps": mbps, "file": Path(r["path"]).name}
    return s["disk"]


# ---------------------------------------------------------------- report
class UdpRun(BaseModel):
    sent: int = 0
    received: int = 0
    rtts_ms: list[float] = []
    duplicates: int = 0
    reordered: int = 0


class FinishIn(BaseModel):
    network: dict | None = None          # {"type": "wifi"|"ethernet"|"other", "rssi", "link_mbps", "freq_mhz", ...}
    ping_ms: list[float] = []            # idle HTTP round trips
    ping_failed: int = 0
    loaded_ping_ms: list[float] = []     # HTTP round trips while the download runs (browsers)
    udp_idle: UdpRun | None = None       # the Shield
    udp_loaded: UdpRun | None = None
    download_bins: list[int] = []        # bytes received in each 250 ms
    bin_ms: int = 250
    upload_bytes: int = 0
    upload_seconds: float = 0


def _latency(samples: list[float]) -> dict | None:
    if not samples:
        return None
    jitter = statistics.mean(abs(a - b) for a, b in zip(samples, samples[1:])) if len(samples) > 1 else 0.0
    return {"min": round(min(samples), 1), "avg": round(statistics.mean(samples), 1),
            "median": round(statistics.median(samples), 1), "max": round(max(samples), 1),
            "jitter": round(jitter, 1), "count": len(samples)}


def _loss(run: UdpRun | None) -> float | None:
    if run is None or run.sent == 0:
        return None
    return round(100 * max(0, run.sent - run.received) / run.sent, 2)


def _throughput(bins: list[int], bin_ms: int) -> tuple[float | None, float | None, list[float]]:
    """Average after the first second (TCP warm-up), and the slowest whole second: playback stalls on dips."""
    per_s = 1000 / bin_ms
    skip = int(per_s)
    body = bins[skip:] if len(bins) > skip + per_s else bins
    if not body:
        return None, None, []
    avg = sum(body) * 8 / (len(body) * bin_ms / 1000) / 1e6
    k = max(1, int(per_s))
    windows = [sum(body[i:i + k]) * 8 / 1e6 for i in range(0, len(body) - k + 1, k)] or [avg]
    per_second = [round(w, 1) for w in windows]
    return round(avg, 1), round(min(min(windows), avg), 1), per_second


def _library_needs() -> dict:
    with db.connect() as con:
        rows = con.execute(
            "SELECT f.info, f.path, COALESCE(s.title, i.title) AS title, i.season, i.episode, i.type FROM file f "
            "JOIN item i ON i.id=f.item_id LEFT JOIN item s ON s.id=i.parent_id WHERE f.missing=0").fetchall()
    rates = []
    for r in rows:
        b = (db.loads(r["info"], {}) or {}).get("bitrate")
        if b:
            label = r["title"] if r["type"] != "episode" else f"{r['title']} S{r['season'] or 0}E{r['episode'] or 0}"
            rates.append((b / 1e6, label))
    if not rates:
        return {"max_mbps": None, "files": 0}
    rates.sort(reverse=True)
    return {"max_mbps": round(rates[0][0], 1), "max_title": rates[0][1], "files": len(rates),
            "rates": [round(x, 1) for x, _ in rates]}


def _finding(level: str, title: str, detail: str = "") -> dict:
    return {"level": level, "title": title, "detail": detail}


def up_symmetric(down: float, up: float | None) -> bool:
    """Both directions stuck at the same ceiling points at the link, not at the server or the app."""
    return up is None or 0.7 <= up / down <= 1.4


def _fmt(x: float) -> str:
    """8.974 · 99 · 0,4 (Italian) or 8,974 · 99 · 0.4 (English)."""
    return i18n.num(x)


def report(session: dict, m: FinishIn) -> dict:
    avg, worst, per_second = _throughput(m.download_bins, m.bin_ms)
    upload = round(m.upload_bytes * 8 / m.upload_seconds / 1e6, 1) if m.upload_seconds > 0 else None
    shield = session["client"] == "shield"
    idle_rtts = (m.udp_idle.rtts_ms if m.udp_idle and m.udp_idle.rtts_ms else m.ping_ms)
    loaded_rtts = (m.udp_loaded.rtts_ms if m.udp_loaded and m.udp_loaded.rtts_ms else m.loaded_ping_ms)
    latency, loaded = _latency(idle_rtts), _latency(loaded_rtts)
    loss, loss_loaded = _loss(m.udp_idle), _loss(m.udp_loaded)
    retrans = session.get("retrans_pct")
    disk = session.get("disk")
    lib = _library_needs()
    net = m.network or {}
    f: list[dict] = []

    # Speed against what the library needs.
    if avg is not None and lib["max_mbps"]:
        need = lib["max_mbps"] * PEAK_FACTOR
        floor = min(avg, worst or avg)
        too_fast = [x for x in lib["rates"] if x * PEAK_FACTOR > floor]
        if floor >= need:
            f.append(_finding("ok", t("Abbastanza veloce per tutta la libreria"),
                              t("Il file più esigente, {title}, ha una media di {avg} Mb/s e nei picchi può arrivare "
                                "a circa {peak} Mb/s: anche il secondo più lento del test ({floor} Mb/s) basta.",
                                title=lib["max_title"], avg=_fmt(lib["max_mbps"]), peak=_fmt(need), floor=_fmt(floor))))
        elif floor >= lib["max_mbps"]:
            f.append(_finding("warn", t("Al limite per i file più pesanti"),
                              t("{n} file potrebbero fermarsi a caricare nei punti più pesanti, per esempio {title} "
                                "({avg} Mb/s di media, picchi fino a {peak}).",
                                n=len(too_fast), title=lib["max_title"], avg=_fmt(lib["max_mbps"]), peak=_fmt(need))))
        else:
            f.append(_finding("bad", t("Troppo lenta per una parte della libreria"),
                              t("{n} file su {total} superano la velocità misurata nei momenti più lenti ({floor} Mb/s): "
                                "si fermeranno a caricare. Il più pesante è {title} ({avg} Mb/s di media).",
                                n=len(too_fast), total=lib["files"], floor=_fmt(floor), title=lib["max_title"],
                                avg=_fmt(lib["max_mbps"]))))
    if avg and worst is not None and worst < 0.6 * avg:
        f.append(_finding("warn", t("Velocità instabile"),
                          t("Durante il test è scesa fino a {worst} Mb/s contro una media di {avg}. Succede soprattutto "
                            "in Wi-Fi, con interferenze o altri dispositivi che scaricano.",
                            worst=_fmt(worst), avg=_fmt(avg))))
    link = next((f"{_fmt(cap / 1000)} Gb/s" if cap % 1000 else f"{cap // 1000} Gb/s"
                 for cap in (10000, 5000, 2500, 1000) if avg and 0.8 * cap <= avg <= 1.05 * cap), None)
    if link:
        f.append(_finding("info", t("Al massimo di un collegamento da {link}", link=link),
                          t("{avg} Mb/s è quasi tutto quello che un collegamento da {link} può dare: la rete non è un "
                            "problema.", avg=_fmt(avg), link=link)))

    # Packet loss (UDP on the Shield, TCP retransmissions for browsers).
    if loss is not None:
        worst_loss = max(loss, loss_loaded or 0)
        if worst_loss == 0:
            f.append(_finding("ok", t("Nessun pacchetto perso"), t("Né a rete libera né durante lo scaricamento.")))
        elif worst_loss < 1:
            f.append(_finding("warn", t("Qualche pacchetto perso ({pct}%)", pct=_fmt(worst_loss)),
                              t("Poco, ma su una rete di casa dovrebbe essere zero: di solito è il Wi-Fi.")))
        else:
            f.append(_finding("bad", t("Perdita di pacchetti alta ({pct}%)", pct=_fmt(worst_loss)),
                              t("Rallenta molto lo streaming: controlla il segnale Wi-Fi o il cavo di rete.")))
    elif retrans is not None:
        if retrans < 0.5:
            f.append(_finding("ok", t("Nessuna perdita rilevante"),
                              t("Il NAS ha dovuto ritrasmettere il {pct}% dei dati.", pct=_fmt(retrans))))
        elif retrans < 2:
            f.append(_finding("warn", t("Qualche perdita ({pct}% ritrasmesso)", pct=_fmt(retrans)),
                              t("Di solito è il Wi-Fi di questo dispositivo.")))
        else:
            f.append(_finding("bad", t("Molte perdite ({pct}% ritrasmesso)", pct=_fmt(retrans)),
                              t("Il collegamento perde pacchetti: controlla Wi-Fi o cavi.")))

    # Latency.
    if latency:
        ms = _fmt(latency["avg"])
        if latency["avg"] < 5:
            f.append(_finding("ok", t("Latenza ottima ({ms} ms)", ms=ms), t("Normale per una rete di casa.")))
        elif latency["avg"] < 30:
            f.append(_finding("info", t("Latenza un po' alta ({ms} ms)", ms=ms),
                              t("Non disturba la riproduzione, ma in una rete di casa via cavo starebbe sotto i 2 ms.")))
        else:
            f.append(_finding("warn", t("Latenza alta ({ms} ms)", ms=ms),
                              t("Avvio e salti nel film saranno più lenti. Tipico di un Wi-Fi debole o di un ripetitore.")))
        if latency["jitter"] > 10:
            f.append(_finding("info", t("Latenza irregolare (variazione {ms} ms)", ms=_fmt(latency["jitter"])),
                              t("Le risposte arrivano a tempi molto diversi: segno di Wi-Fi congestionato.")))
    if latency and loaded and loaded["avg"] - latency["avg"] > 50:
        f.append(_finding("info", t("Con la rete piena la latenza sale a {ms} ms", ms=_fmt(loaded["avg"])),
                          t("Durante lo scaricamento le risposte rallentano molto (bufferbloat). Per i film va bene, "
                            "ma è il motivo per cui salti e cambi di traccia possono sembrare lenti.")))

    # Network link.
    if net.get("type") == "ethernet":
        f.append(_finding("ok", t("Collegato via cavo"), t("La scelta migliore per i file 4K.")))
        if avg and up_symmetric(avg, upload) and 80 <= avg <= 105:
            f.append(_finding("warn", t("Il cavo va a 100 Mb/s"),
                              t("Il collegamento si è fermato al limite dei vecchi 100 Mb/s: un cavo rovinato o di "
                                "categoria bassa, oppure una porta lenta dello switch. Con un collegamento gigabit "
                                "andrebbe circa 9 volte più veloce.")))
        elif avg and 120 <= avg < 600:
            f.append(_finding("info", t("Via cavo ci si aspetterebbe di più ({avg} Mb/s)", avg=_fmt(avg)),
                              t("Un cavo gigabit diretto arriva a circa 900 Mb/s. In mezzo c'è probabilmente qualcosa "
                                "di più lento: adattatori powerline (rete elettrica), un ripetitore o sistema mesh, o "
                                "uno switch lento. Se i film non si fermano non serve cambiare nulla.")))
    elif net.get("type") == "wifi":
        rssi, freq = net.get("rssi"), net.get("freq_mhz")
        band = ("6 GHz" if freq and freq >= 5925 else "5 GHz" if freq and freq >= 4900
                else f"{_fmt(2.4)} GHz" if freq else None)
        link = net.get("link_mbps")
        extra = ", ".join(x for x in [band and t("banda {band}", band=band),
                                      link and t("collegamento a {link} Mb/s", link=link)] if x)
        if rssi is not None:
            if rssi >= -60:
                f.append(_finding("ok", t("Segnale Wi-Fi buono ({rssi} dBm)", rssi=rssi), extra))
            elif rssi >= -70:
                f.append(_finding("warn", t("Segnale Wi-Fi discreto ({rssi} dBm)", rssi=rssi),
                                  (extra + ". " if extra else "")
                                  + t("Avvicinare il router o usare un cavo aiuta con i file pesanti.")))
            else:
                f.append(_finding("bad", t("Segnale Wi-Fi debole ({rssi} dBm)", rssi=rssi),
                                  (extra + ". " if extra else "")
                                  + t("Per i film 4K serve un cavo di rete o un punto di accesso più vicino.")))
        if freq and freq < 3000:
            f.append(_finding("warn", t("Wi-Fi a {ghz} GHz", ghz=_fmt(2.4)),
                              t("È la banda più lenta e disturbata: collega il Shield alla rete a 5 GHz o, meglio, "
                                "con un cavo.")))

    # NAS disk.
    if disk and disk.get("mbps") is not None:
        if lib["max_mbps"] and disk["mbps"] < lib["max_mbps"] * PEAK_FACTOR:
            f.append(_finding("warn", t("Il disco del NAS legge a {mbps} Mb/s", mbps=_fmt(disk["mbps"])),
                              t("Più lento della rete per i file più pesanti: il collo di bottiglia potrebbe essere lui "
                                "(dischi occupati, RAID in ricostruzione, molte attività insieme).")))
        else:
            f.append(_finding("ok", t("Il disco del NAS legge a {mbps} Mb/s", mbps=_fmt(disk["mbps"])),
                              t("Più che sufficiente: non è lui a limitare lo streaming.")))

    if upload is not None:
        f.append(_finding("info", t("Upload {mbps} Mb/s", mbps=_fmt(upload)),
                          t("Per guardare i film conta solo la velocità verso il dispositivo.")))
    if not shield:
        f.append(_finding("info", t("Test fatto da questo browser"),
                          t("Misura il collegamento tra questo computer o telefono e il NAS, non quello del Shield: "
                            "per il Shield usa Impostazioni → Test della connessione sul TV.")))

    order = {"bad": 0, "warn": 1, "ok": 2, "info": 3}
    f.sort(key=lambda x: order[x["level"]])
    level = "bad" if any(x["level"] == "bad" for x in f) else "warn" if any(x["level"] == "warn" for x in f) else "ok"
    verdict = t({"ok": "Connessione ottima per Filmografo", "warn": "Funziona, con qualche limite",
                 "bad": "Ci sono problemi che possono bloccare la riproduzione"}[level])
    return {
        "time": time.time(), "client": session["client"], "device": session["device"],
        "verdict": {"level": level, "title": verdict},
        "download_mbps": avg, "download_worst_mbps": worst, "download_per_second": per_second,
        "upload_mbps": upload, "latency": latency, "loaded_latency": loaded,
        "loss_pct": loss, "loss_loaded_pct": loss_loaded, "retrans_pct": retrans,
        "udp": {"sent": (m.udp_idle.sent if m.udp_idle else 0) + (m.udp_loaded.sent if m.udp_loaded else 0),
                "reordered": (m.udp_idle.reordered if m.udp_idle else 0) + (m.udp_loaded.reordered if m.udp_loaded else 0),
                "duplicates": (m.udp_idle.duplicates if m.udp_idle else 0) + (m.udp_loaded.duplicates if m.udp_loaded else 0)}
               if m.udp_idle else None,
        "ping_failed": m.ping_failed, "disk": disk, "network": m.network,
        "library": {k: v for k, v in lib.items() if k != "rates"}, "findings": f,
    }


@router.post("/finish")
def finish(id: str, body: FinishIn):
    s = _session(id)
    rep = report(s, body)
    rep["id"] = id
    with db.connect() as con:
        con.execute("INSERT OR REPLACE INTO speedtest(id, time, client, device, report) VALUES (?,?,?,?,?)",
                    (id, rep["time"], rep["client"], rep["device"], db.dumps(rep)))
        con.execute("DELETE FROM speedtest WHERE id NOT IN (SELECT id FROM speedtest ORDER BY time DESC LIMIT 100)")
    _sessions.pop(id, None)
    log.info("connection test (%s): %s Mb/s down, %s up, %s ms, loss %s%%", rep["client"], rep["download_mbps"],
             rep["upload_mbps"], (rep["latency"] or {}).get("avg"), rep["loss_pct"] if rep["loss_pct"] is not None
             else rep["retrans_pct"])
    return rep


@router.get("/history")
def history(limit: int = Query(30, ge=1, le=100)):
    with db.connect() as con:
        return [db.loads(r["report"]) for r in con.execute("SELECT report FROM speedtest ORDER BY time DESC LIMIT ?", (limit,))]
