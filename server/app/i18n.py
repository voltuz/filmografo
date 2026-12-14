"""Server-made text in the client's language (Italian or English).

The language comes from each request's Accept-Language header (the TV app and the control panel send their
own setting); without one it is Italian. It is kept in a context variable, so code deep in the library or the
speed test can call t() without passing the language around.

Messages are written in Italian in the code and looked up here by that Italian text; "{name}" placeholders are
filled after translation. A text missing from EN stays Italian.
"""
from __future__ import annotations

import re
from contextvars import ContextVar

LANGS = ("it", "en")
_lang: ContextVar[str] = ContextVar("lang", default="it")


def lang() -> str:
    return _lang.get()


def set_lang(code: str):
    return _lang.set(code if code in LANGS else "it")


def from_header(value: str | None) -> str:
    """'en-GB,en;q=0.9' → 'en'. Only the first (preferred) language counts."""
    first = (value or "").split(",")[0].strip().lower()
    return "en" if first.startswith("en") else "it"


def t(text: str, **kw) -> str:
    out = EN.get(text, text) if _lang.get() == "en" else text
    return out.format(**kw) if kw else out


def num(x: float) -> str:
    """8.974 · 99 · 0,4 in Italian; 8,974 · 99 · 0.4 in English."""
    if _lang.get() == "en":
        return f"{x:,.0f}" if x >= 10 else f"{x:.1f}"
    return f"{x:,.0f}".replace(",", ".") if x >= 10 else f"{x:.1f}".replace(".", ",")


_EPISODE = re.compile(r"Episodio (\d+)")


def stored_title(title: str | None) -> str | None:
    """Placeholder titles written into the database in Italian (episodes without TMDB data)."""
    if title and _lang.get() == "en":
        m = _EPISODE.fullmatch(title)
        if m:
            return f"Episode {m.group(1)}"
    return title


class Middleware:
    """Pure ASGI middleware: sets the language for the whole request, exception handlers included."""

    def __init__(self, app):
        self.app = app

    async def __call__(self, scope, receive, send):
        if scope["type"] != "http":
            return await self.app(scope, receive, send)
        header = next((v.decode("latin-1") for k, v in scope.get("headers", []) if k == b"accept-language"), None)
        token = set_lang(from_header(header))
        try:
            await self.app(scope, receive, send)
        finally:
            _lang.reset(token)


EN: dict[str, str] = {
    # ---- errors (HTTPException details, ValueError texts)
    "accesso richiesto": "sign-in required",
    "troppi tentativi: riprova tra qualche minuto": "too many attempts: try again in a few minutes",
    "la password deve avere almeno 6 caratteri": "the password must be at least 6 characters long",
    "la password è già impostata": "the password is already set",
    "password errata": "wrong password",
    "la password attuale non è corretta": "the current password is not correct",
    "percorso non valido": "invalid path",
    "la cartella deve trovarsi dentro {root}": "the folder must be inside {root}",
    "la cartella non esiste": "the folder does not exist",
    "cartella non trovata": "folder not found",
    "{root} non è accessibile dal server": "{root} is not reachable from the server",
    "impossibile leggere la cartella: {error}": "cannot read the folder: {error}",
    "non trovato": "not found",
    "nessun file per questo titolo": "no files for this title",
    "imposta prima il token TMDB": "set the TMDB token first",
    "lingua non supportata": "language not supported",
    "intervallo non valido (0–1440 minuti)": "invalid interval (0–1440 minutes)",
    "token non valido": "invalid token",
    "file non trovato": "file not found",
    "sottotitolo non trovato": "subtitle not found",
    # ---- subtitles from the internet / uploaded
    "nessuna fonte di sottotitoli configurata": "no subtitle source is set up",
    "fonte di sottotitoli non configurata": "that subtitle source is not set up",
    "download non riuscito": "download failed",
    "il file scaricato non è un sottotitolo valido": "the downloaded file is not a valid subtitle",
    "nessun sottotitolo nel file scaricato": "no subtitle in the downloaded file",
    "in questo pacchetto non c'è l'episodio": "this pack does not contain the episode",
    "sottotitolo troppo grande": "subtitle too large",
    "formato non supportato (.srt, .ass, .ssa, .vtt, .sup)": "unsupported format (.srt, .ass, .ssa, .vtt, .sup)",
    "il file è vuoto": "the file is empty",
    "i file sul NAS non si possono eliminare da qui (cartella in sola lettura)":
        "files on the NAS cannot be deleted from here (read-only folder)",
    "OpenSubtitles: nome utente o password errati": "OpenSubtitles: wrong username or password",
    "OpenSubtitles: chiave API non valida": "OpenSubtitles: invalid API key",
    "OpenSubtitles: troppe richieste, riprova tra poco": "OpenSubtitles: too many requests, try again shortly",
    "OpenSubtitles: download giornalieri esauriti ({msg})": "OpenSubtitles: daily downloads used up ({msg})",
    "OpenSubtitles: accesso negato (controlla chiave API e account)":
        "OpenSubtitles: access denied (check the API key and the account)",
    "OpenSubtitles: chiave valida (senza account i download sono limitati)":
        "OpenSubtitles: key is valid (downloads are limited without an account)",
    "OpenSubtitles: collegato, {n} download rimasti oggi": "OpenSubtitles: connected, {n} downloads left today",
    "SubDL: chiave API non valida": "SubDL: invalid API key",
    "SubDL: chiave valida": "SubDL: key is valid",
    "{name}: nessuna risposta": "{name}: no answer",
    "{name}: ricerca non riuscita": "{name}: search failed",
    "{name}: non raggiungibile": "{name}: unreachable",
    "immagine non disponibile": "image not available",
    "nome vuoto": "empty name",
    "esiste già una lista con questo nome": "a list with this name already exists",
    "lista non trovata": "list not found",
    "la lista 'Da vedere' non si può eliminare": "the Watchlist can't be deleted",
    "test scaduto: ricomincia": "test expired: start again",
    "tipo non valido": "invalid type",
    "si sovrappone a una cartella già presente: {path}": "overlaps a folder that is already there: {path}",
    # ---- TMDB connection test
    "nessun token impostato": "no token set",
    "TMDB non raggiungibile: {error}": "TMDB not reachable: {error}",
    "risposta inattesa ({status})": "unexpected response ({status})",
    "connessione riuscita": "connection works",
    # ---- library
    "Da vedere": "Watchlist",
    "Continua a guardare": "Continue watching",
    "Film aggiunti di recente": "Recently added movies",
    "Serie TV": "TV shows",
    "Regia di {name}": "Directed by {name}",
    "Non ancora visti": "Not watched yet",
    "Speciali": "Specials",
    "Stagione {n}": "Season {n}",
    "Anni {yy}": "{decade}s",
    "Regia": "Director",
    "Sceneggiatura": "Screenplay",
    "Fotografia": "Cinematography",
    "Ideazione": "Created by",
    "Interpretazioni": "Acting",
    "Extra {n}": "Extra {n}",
    # ---- speed test
    "nessun file abbastanza grande": "no file large enough",
    "Abbastanza veloce per tutta la libreria": "Fast enough for the whole library",
    "Il file più esigente, {title}, ha una media di {avg} Mb/s e nei picchi può arrivare a circa {peak} Mb/s: "
    "anche il secondo più lento del test ({floor} Mb/s) basta.":
        "The most demanding file, {title}, averages {avg} Mb/s and can peak at about {peak} Mb/s: even the slowest "
        "second of the test ({floor} Mb/s) is enough.",
    "Al limite per i file più pesanti": "Borderline for the heaviest files",
    "{n} file potrebbero fermarsi a caricare nei punti più pesanti, per esempio {title} ({avg} Mb/s di media, "
    "picchi fino a {peak}).":
        "{n} files may stop to buffer in their heaviest moments, for example {title} ({avg} Mb/s on average, "
        "peaks up to {peak}).",
    "Troppo lenta per una parte della libreria": "Too slow for part of the library",
    "{n} file su {total} superano la velocità misurata nei momenti più lenti ({floor} Mb/s): si fermeranno a "
    "caricare. Il più pesante è {title} ({avg} Mb/s di media).":
        "{n} of {total} files need more than the speed measured at the slowest moments ({floor} Mb/s): they will "
        "stop to buffer. The heaviest is {title} ({avg} Mb/s on average).",
    "Velocità instabile": "Unsteady speed",
    "Durante il test è scesa fino a {worst} Mb/s contro una media di {avg}. Succede soprattutto in Wi-Fi, con "
    "interferenze o altri dispositivi che scaricano.":
        "During the test it dropped to {worst} Mb/s against an average of {avg}. It happens mostly on Wi-Fi, with "
        "interference or other devices downloading.",
    "Al massimo di un collegamento da {link}": "At the limit of a {link} link",
    "{avg} Mb/s è quasi tutto quello che un collegamento da {link} può dare: la rete non è un problema.":
        "{avg} Mb/s is nearly all a {link} link can carry: the network is not a problem.",
    "Nessun pacchetto perso": "No packets lost",
    "Né a rete libera né durante lo scaricamento.": "Neither on an idle network nor while downloading.",
    "Qualche pacchetto perso ({pct}%)": "Some packets lost ({pct}%)",
    "Poco, ma su una rete di casa dovrebbe essere zero: di solito è il Wi-Fi.":
        "Not much, but on a home network it should be zero: it is usually the Wi-Fi.",
    "Perdita di pacchetti alta ({pct}%)": "High packet loss ({pct}%)",
    "Rallenta molto lo streaming: controlla il segnale Wi-Fi o il cavo di rete.":
        "It slows streaming down a lot: check the Wi-Fi signal or the network cable.",
    "Nessuna perdita rilevante": "No significant loss",
    "Il NAS ha dovuto ritrasmettere il {pct}% dei dati.": "The NAS had to resend {pct}% of the data.",
    "Qualche perdita ({pct}% ritrasmesso)": "Some loss ({pct}% resent)",
    "Di solito è il Wi-Fi di questo dispositivo.": "Usually it is this device's Wi-Fi.",
    "Molte perdite ({pct}% ritrasmesso)": "Heavy loss ({pct}% resent)",
    "Il collegamento perde pacchetti: controlla Wi-Fi o cavi.": "The link is losing packets: check the Wi-Fi or cables.",
    "Latenza ottima ({ms} ms)": "Excellent latency ({ms} ms)",
    "Normale per una rete di casa.": "Normal for a home network.",
    "Latenza un po' alta ({ms} ms)": "Latency a bit high ({ms} ms)",
    "Non disturba la riproduzione, ma in una rete di casa via cavo starebbe sotto i 2 ms.":
        "It doesn't affect playback, but on a wired home network it would be under 2 ms.",
    "Latenza alta ({ms} ms)": "High latency ({ms} ms)",
    "Avvio e salti nel film saranno più lenti. Tipico di un Wi-Fi debole o di un ripetitore.":
        "Starting and skipping will be slower. Typical of weak Wi-Fi or a repeater.",
    "Latenza irregolare (variazione {ms} ms)": "Irregular latency (varies by {ms} ms)",
    "Le risposte arrivano a tempi molto diversi: segno di Wi-Fi congestionato.":
        "Replies arrive at very different times: a sign of congested Wi-Fi.",
    "Con la rete piena la latenza sale a {ms} ms": "Under load, latency rises to {ms} ms",
    "Durante lo scaricamento le risposte rallentano molto (bufferbloat). Per i film va bene, ma è il motivo per cui "
    "salti e cambi di traccia possono sembrare lenti.":
        "While downloading, replies slow down a lot (bufferbloat). Fine for movies, but it is why skips and track "
        "changes can feel slow.",
    "Collegato via cavo": "Wired connection",
    "La scelta migliore per i file 4K.": "The best choice for 4K files.",
    "Il cavo va a 100 Mb/s": "The cable runs at 100 Mb/s",
    "Il collegamento si è fermato al limite dei vecchi 100 Mb/s: un cavo rovinato o di categoria bassa, oppure una "
    "porta lenta dello switch. Con un collegamento gigabit andrebbe circa 9 volte più veloce.":
        "The link stopped at the old 100 Mb/s limit: a damaged or low-category cable, or a slow switch port. "
        "A gigabit link would be about 9 times faster.",
    "Via cavo ci si aspetterebbe di più ({avg} Mb/s)": "A wired link should do better ({avg} Mb/s)",
    "Un cavo gigabit diretto arriva a circa 900 Mb/s. In mezzo c'è probabilmente qualcosa di più lento: adattatori "
    "powerline (rete elettrica), un ripetitore o sistema mesh, o uno switch lento. Se i film non si fermano non "
    "serve cambiare nulla.":
        "A direct gigabit cable reaches about 900 Mb/s. Something slower is probably in between: powerline "
        "adapters, a repeater or mesh system, or a slow switch. If movies don't stop, there is nothing to change.",
    "banda {band}": "{band} band",
    "collegamento a {link} Mb/s": "link at {link} Mb/s",
    "Segnale Wi-Fi buono ({rssi} dBm)": "Good Wi-Fi signal ({rssi} dBm)",
    "Segnale Wi-Fi discreto ({rssi} dBm)": "Fair Wi-Fi signal ({rssi} dBm)",
    "Avvicinare il router o usare un cavo aiuta con i file pesanti.":
        "Moving the router closer or using a cable helps with heavy files.",
    "Segnale Wi-Fi debole ({rssi} dBm)": "Weak Wi-Fi signal ({rssi} dBm)",
    "Per i film 4K serve un cavo di rete o un punto di accesso più vicino.":
        "4K movies need a network cable or a closer access point.",
    "Wi-Fi a {ghz} GHz": "Wi-Fi at {ghz} GHz",
    "È la banda più lenta e disturbata: collega il Shield alla rete a 5 GHz o, meglio, con un cavo.":
        "It is the slowest and busiest band: connect the Shield to the 5 GHz network or, better, with a cable.",
    "Il disco del NAS legge a {mbps} Mb/s": "The NAS disk reads at {mbps} Mb/s",
    "Più lento della rete per i file più pesanti: il collo di bottiglia potrebbe essere lui (dischi occupati, RAID "
    "in ricostruzione, molte attività insieme).":
        "Slower than the network for the heaviest files: it may be the bottleneck (busy disks, a RAID rebuild, "
        "many tasks at once).",
    "Più che sufficiente: non è lui a limitare lo streaming.": "More than enough: it is not what limits streaming.",
    "Upload {mbps} Mb/s": "Upload {mbps} Mb/s",
    "Per guardare i film conta solo la velocità verso il dispositivo.":
        "For watching movies only the speed towards the device matters.",
    "Test fatto da questo browser": "Test run from this browser",
    "Misura il collegamento tra questo computer o telefono e il NAS, non quello del Shield: per il Shield usa "
    "Impostazioni → Test della connessione sul TV.":
        "It measures the link between this computer or phone and the NAS, not the Shield's: for the Shield use "
        "Settings → Connection test on the TV.",
    "Connessione ottima per Filmografo": "Great connection for Filmografo",
    "Funziona, con qualche limite": "Works, with some limits",
    "Ci sono problemi che possono bloccare la riproduzione": "There are problems that can stall playback",
}
