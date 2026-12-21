<p align="center">
  <img src="docs/header.png" alt="Filmografo — direct play from your NAS to the NVIDIA Shield. Never re-encoded." width="100%">
</p>

<p align="center">
  <img alt="Android TV · NVIDIA Shield" src="https://img.shields.io/badge/Android%20TV-NVIDIA%20Shield-2E251F?style=flat-square&logo=nvidia&logoColor=76B900">
  <img alt="Synology · Docker" src="https://img.shields.io/badge/Synology-Docker-2E251F?style=flat-square&logo=docker&logoColor=2496ED">
  <img alt="Kotlin · Compose for TV" src="https://img.shields.io/badge/Kotlin-Compose%20for%20TV-2E251F?style=flat-square&logo=kotlin&logoColor=A97BFF">
  <img alt="Python · FastAPI" src="https://img.shields.io/badge/Python-FastAPI-2E251F?style=flat-square&logo=fastapi&logoColor=009688">
  <img alt="Dolby Vision · Atmos" src="https://img.shields.io/badge/Dolby%20Vision-Atmos-D98A5F?style=flat-square&logo=dolby&logoColor=white">
  <a href="LICENSE"><img alt="MIT License" src="https://img.shields.io/badge/license-MIT-2E251F?style=flat-square"></a>
</p>

<p align="center">
  <b>A private, direct-play media center</b>: a small server on a Synology NAS and an Android TV app for the
  NVIDIA Shield. Built for one rule: <b>the video is never re-encoded.</b> The server only ever sends the
  original file bytes; the Shield decodes in hardware and bitstreams surround audio to the AV receiver.
</p>

<p align="center">
  <a href="../../releases/latest"><b>Download the latest APK</b></a> ·
  <a href="#1-install-the-server-on-the-synology">Install</a> ·
  <a href="#control-panel">Control panel</a> ·
  <a href="#using-it">Using it</a>
</p>

## A look around

### On the TV

Screenshots in English; Italian is the default and one setting away (see [Language](#language--lingua)).

<table>
  <tr>
    <td width="50%"><img src="docs/screenshots/tv-home.jpg" alt="Home"><br>
      <sub><b>Home</b> — the film you're on fills the screen; Continue watching, recently added, Criterion, directors.</sub></td>
    <td width="50%"><img src="docs/screenshots/tv-film-page.jpg" alt="Film page"><br>
      <sub><b>Film page</b> — 4K · Dolby Vision P7 · Atmos badges, every version of the film, and the tech sheet read from the file.</sub></td>
  </tr>
  <tr>
    <td><img src="docs/screenshots/tv-films.jpg" alt="Movies"><br>
      <sub><b>Movies</b> — the whole library, sortable by title, date added, year or rating, both ways.</sub></td>
    <td><img src="docs/screenshots/tv-series.jpg" alt="Series"><br>
      <sub><b>Series</b> — next episode to play, seasons with watched counts, episode stills.</sub></td>
  </tr>
  <tr>
    <td><img src="docs/screenshots/tv-player.jpg" alt="Player"><br>
      <sub><b>Player</b> — selectable timeline: Left/Right skip by your own step, Up hides, Down shows the buttons.</sub></td>
    <td><img src="docs/screenshots/tv-player-stats.jpg" alt="Player stats"><br>
      <sub><b>Info</b> — hardware decoder, HDR, audio passthrough, buffer: and the source is the original file, never re-encoded.</sub></td>
  </tr>
  <tr>
    <td colspan="2" align="center"><img src="docs/screenshots/tv-connection-test.jpg" alt="Connection test" width="60%"><br>
      <sub><b>Connection test</b> — speed (and its slowest second), latency, packet loss and NAS disk speed, judged against the heaviest file in your library.</sub></td>
  </tr>
</table>

### In the browser — the control panel at `http://NAS_IP:8484`

<table>
  <tr>
    <td width="50%"><img src="docs/screenshots/panel-overview.jpg" alt="Overview"><br>
      <sub><b>Overview</b> — what's playing now, the library in numbers, scans, disk space, recently added.</sub></td>
    <td width="50%"><img src="docs/screenshots/panel-title.jpg" alt="A title in the library"><br>
      <sub><b>Library</b> — every file and track of a title; fix a wrong match by searching TMDB.</sub></td>
  </tr>
  <tr>
    <td><img src="docs/screenshots/panel-folders.jpg" alt="Folders"><br>
      <sub><b>Folders</b> — pick library folders from any shared folder on the NAS (read-only).</sub></td>
    <td><img src="docs/screenshots/panel-connection.jpg" alt="Connection"><br>
      <sub><b>Connection</b> — the same connection test from the browser, and the history of every test.</sub></td>
  </tr>
</table>

## How it works

<p align="center">
  <img src="docs/architecture.png" alt="Synology NAS (Docker, FastAPI, SQLite) sends the original file bytes over HTTP range requests to the NVIDIA Shield app, which decodes in hardware and sends 4K HDR video and bitstream audio over HDMI to the TV and AV receiver. TMDB provides metadata to the NAS; any browser on the home network reaches the control panel on port 8484." width="100%">
</p>

## Features

- **Direct play only.** The server image ships `ffprobe` (to read file info) and deliberately removes
  the `ffmpeg` binary. There is no transcode or remux code path anywhere.
- **Formats:** MKV/MP4/M4V/AVI/MOV/TS/M2TS/WebM/MPEG · HEVC, AVC, VP9, MPEG-2 · Dolby Vision
  profiles 5/7/8 (P7 dual-layer UHD remuxes included), HDR10, HDR10+, HLG · TrueHD/Atmos, DD+/Atmos,
  Dolby Digital, DTS, DTS-HD MA, FLAC, LPCM, AAC, Opus · PGS, VobSub, SRT, ASS, WebVTT, sidecar `.srt`
  files (Windows-1252 files are converted to UTF-8 on the fly).
- **Subtitles from the internet:** missing ones can be searched on **OpenSubtitles.com** and **SubDL** from the
  player (Sottotitoli → *Cerca online…*) or the control panel, or uploaded by hand in the panel. See
  [Online subtitles](#online-subtitles--sottotitoli-online).
- **Bonus content:** a separate folder of Blu-ray extras (featurettes, documentaries, trailers), attached to
  each film and browsed from its page (*Contenuti extra*). See [Bonus content](#bonus-content--contenuti-extra).
- **Library:** scene-style and MakeMKV file names (`Heat_t00.mkv` in a `Heat/` folder), several versions
  of the same film (4K / 1080p, Theatrical / Director's Cut), season packs, `Extras/` folders ignored.
- **Metadata from TMDB in Italian** (or English, French, German, Spanish; English fallback): posters,
  backdrops, plot, cast, director, collections. Matching uses the file name, the folder name and the year;
  ambiguous titles prefer the better-known film. Wrong matches can be pinned by hand (see below).
- **Home:** Continua a guardare, Da vedere (watchlist), recently added, Criterion row, director rows.
  Also Film / Serie TV grids, Collezioni (Criterion, saga, director, genre, decade), custom lists, search.
- **Playback:** resume, watched state (≥ 92 %), Up Next countdown for episodes, output refresh rate
  switched to the film (23.976 → 23.976 Hz, 24 → 24 Hz, 25 → 50 Hz), subtitle and audio delay (remembered
  per file), stats panel.
- **Track rules:** original-language audio (from TMDB) in the best quality available, subtitles in the app's
  language (Italian films with the app in Italian: Italian audio + forced Italian subtitles only; the same for
  English). Choices you make in the player are remembered per title, and their language carries over to the
  next titles (pick English subtitles once and later films start with English subtitles; turning subtitles off
  carries over too). Impostazioni → *Lingue ricordate* shows them and resets them to automatic.
- **Italian or English:** the TV app and the control panel each have their own language setting (see
  [Language](#language--lingua)); TMDB metadata can be fetched in either.
- **Look:** warm, quiet and simple — two themes to pick in Impostazioni (**Espresso** with terracotta,
  **Antracite & ambra**), switchable on the fly; top tabs; Fraunces for titles, Nunito for text.

### Audio output on the Shield

| Format | What the receiver gets |
|---|---|
| TrueHD / Atmos, DD+ / Atmos, Dolby Digital, DTS | the original bitstream (passthrough) |
| DTS-HD MA, DTS:X | **multichannel PCM, decoded on the Shield.** The Shield's audio driver rejects DTS-HD through Android's AudioTrack API. 5.1/7.1 leaves the Shield as 32-bit PCM over a direct HDMI output, which keeps 24-bit DTS-HD MA at full precision; DTS:X plays as 7.1 without height objects |
| FLAC, LPCM, AAC, Opus | multichannel PCM (normal Android decoding), 32-bit for 5.1/7.1 like DTS-HD |

Stereo and mono PCM go through Android's mixer, which outputs 16-bit; the Shield has no direct 48 kHz stereo output, so 24-bit stereo tracks lose their lowest 8 bits.

**Turn off Dolby audio processing** on the Shield (Settings → Device Preferences → Display & Sound → Advanced sound settings). With it on, the Shield routes the app's decoded PCM through its Dolby mixer and sends Dolby Digital Plus to HDMI instead (measured with a DTS-HD MA film: 5.1 PCM in, E-AC3 out). With it off, the same film leaves the Shield as 6-channel PCM.

## Requirements

- Synology NAS with **Container Manager** (Docker) and SSH. Tested on a DS923+, DSM 7.4.1.
- NVIDIA Shield TV (Android 11) on the same network. Tested with Dolby Vision and HDR on an LG TV,
  audio via an HDMI/eARC receiver.
- A free [TMDB](https://www.themoviedb.org/) account (API Read Access Token).
- A PC with Git Bash (Windows) or any bash, `ssh`, and the Android build tools (below) to build the APK.

---

## 1. Install the server on the Synology

### One-time NAS setup

1. **Enable SSH:** DSM → Control Panel → Terminal & SNMP → *Enable SSH service*.
2. **Enable home folders:** DSM → Control Panel → User & Group → Advanced → *Enable user home service*.
3. **SSH key** (from the PC, PowerShell):
   ```powershell
   ssh-keygen -t ed25519
   type $env:USERPROFILE\.ssh\id_ed25519.pub | ssh USER@NAS_IP "mkdir -p ~/.ssh && chmod 700 ~/.ssh && cat >> ~/.ssh/authorized_keys && chmod 600 ~/.ssh/authorized_keys && chmod 755 ~"
   ```
4. **Passwordless sudo** for Docker (the deploy script needs it):
   ```bash
   ssh -t USER@NAS_IP "echo 'USER ALL=(ALL) NOPASSWD: ALL' | sudo tee /etc/sudoers.d/USER && sudo chmod 440 /etc/sudoers.d/USER"
   ```
   DSM updates can remove this file. If deploys start asking for a password, run it again.
   Undo with `sudo rm /etc/sudoers.d/USER`.

### Deploy

From the repository root:

```bash
NAS=USER@NAS_IP bash deploy/deploy.sh
```

To skip typing the addresses every time, copy `deploy/local.env.example` to `deploy/local.env` (git-ignored)
and fill in `NAS=` and `SHIELD=`; then `bash deploy/deploy.sh` and `bash deploy/install-shield.sh` are enough.

This copies `server/` and `deploy/docker-compose.yml` to `/volume1/docker/filmografo/`, creates
`.env` with a random `FILMOGRAFO_TOKEN` on the first run, backs up the database (`data/backup-*.db`, last 5
kept), builds the image and starts the container on port **8484**. Run the same command to update.

The whole of `/volume1` is mounted **read-only** (at the same path as in DSM): the server can browse your
shared folders but never writes to them.

### Control panel

Open **http://NAS_IP:8484** in any browser on the home network. The first visit asks you to choose a
password; after that the browser stays signed in for 30 days.

| Section | What you can do |
|---|---|
| **Panoramica** | what's playing now, library numbers, last/next scan, free space, recently added and watched |
| **Cartelle** | add library folders with a folder picker (each one *Film* or *Serie TV*), switch them off, scan one, remove |
| **Scansioni** | quick or full scan with live progress, automatic interval, history with errors |
| **Libreria** | every title with filters (*non riconosciuti*, *file mancanti*); files and tracks; fix a match by searching TMDB; refresh metadata; mark watched; reset progress; forget missing files |
| **Liste** | create, rename, delete lists, remove titles |
| **Connessione** | connection test from the browser, and the history of every test (the Shield's too) |
| **Impostazioni** | TMDB token (with a test), metadata language, scan interval, the Shield's token (show / regenerate), panel password |
| **Manutenzione** | live server log, database backup download, image cache, restart the server |

Settings take effect immediately. `.env` only seeds them on the very first start (`MOVIES_DIR` /
`SHOWS_DIR` there become the first two folders); after that the panel owns them. Put the TMDB *API Read
Access Token* in Impostazioni → Metadati.

## 2. Build the Shield app

A ready-made APK is attached to each [release](../../releases). Download `filmografo-<version>.apk` and skip to
step 3 (`APK=path/to/filmografo-<version>.apk bash deploy/install-shield.sh SHIELD_IP`). Build it yourself only if
you change the app.

### Toolchain (one time, no Android Studio needed)

1. JDK 21: unzip [Temurin 21](https://adoptium.net/) to e.g. `C:\Android\jdk-21…`
2. [Android command-line tools](https://developer.android.com/studio#command-line-tools-only):
   unzip to `C:\Android\sdk\cmdline-tools\latest`, then:
   ```bash
   export JAVA_HOME="C:/Android/jdk-21.0.13.1+2"
   SDK=/c/Android/sdk/cmdline-tools/latest/bin/sdkmanager.bat
   yes | $SDK --sdk_root="C:/Android/sdk" --licenses
   $SDK --sdk_root="C:/Android/sdk" "platform-tools" "platforms/android-36" "build-tools/36.1.0"
   ```
3. Point Gradle at the SDK: create `client/local.properties` containing `sdk.dir=C\:\\Android\\sdk`.

Adjust the paths in [`deploy/build-apk.sh`](deploy/build-apk.sh) if you installed elsewhere.

### Build

```bash
bash deploy/build-apk.sh
# → client/app/build/outputs/apk/release/filmografo-<version>.apk (and app-release.apk)
```

The release build is signed with the local debug key (fine for sideloading).

## 3. Install on the Shield

1. On the Shield: Settings → Device Preferences → About → press **Build** 7 times, then
   Developer options → turn on **Network debugging**.
2. From the PC (the first time, accept *Allow debugging?* on the TV):
   ```bash
   NAS=USER@NAS_IP bash deploy/install-shield.sh SHIELD_IP
   ```
   This installs the APK and passes the server address and token to the app, so nothing has to be
   typed with the remote. Without it, the app shows a setup screen asking for both.
3. Recommended Shield settings:
   - Display & Sound → Advanced → **Match content frame rate** and **Match content dynamic range**: on
   - Display & Sound → Audio → Surround sound → **Unchanged** / allow all formats (needed for passthrough)

## Using it

**Browsing:** Up from any screen reaches the tabs (Home, Film, Serie TV, Collezioni, Liste, Cerca, ⚙);
Down drops back into the page. Back returns to the card you came from, and from any tab to Home.

**Aggiorna** (on Home, Film, Serie TV and Collezioni) scans the NAS right away instead of waiting for
the next 15-minute scan, reloads the screen and shows how many new films, series and episodes it found.
On Film, pressing the selected sort (Titolo, Aggiunti, Anno, Voto) again reverses it; the arrow shows
the direction.

| Remote | In the player |
|---|---|
| Select / Up / Down | show the controls: skip back · play/pause · skip forward · **Audio** · **Sottotitoli** · **Info** |
| Left / Right (controls hidden) | skip back / forward (10 s / 30 s by default, set in Impostazioni) |
| Info | show/hide stats: decoder, HDR/Dolby Vision, passthrough, buffer |
| Play/Pause, ⏩ ⏪ | as labelled, in any state |
| Back | close the track panel → hide the controls → leave the player (progress is saved) |

The Audio and Sottotitoli panels label every track with what the NAS found in the file
(e.g. "Inglese · TrueHD Atmos 7.1"); a track you pick there is remembered for that title, and its language
becomes the starting choice for the next films and episodes (a title without that language falls back to the
rules above; picks inside bonus clips don't count).

**Subtitles out of sync?** Sottotitoli → **Sincronizzazione** opens a small bar at the top of the screen
while the film keeps playing: Left/Right move the subtitles earlier/later by 0.1 s (hold for 0.5 s steps),
Down then OK on **Azzera** resets to 0, OK or Back closes. The delay is remembered for that file; the panel
also has an *Azzera ritardo* row while a delay is set. It works for every subtitle kind, PGS included.

**Lip sync off?** Audio → **Sincronizzazione** opens the same bar for the sound: Left/Right move the audio
later/earlier by 10 ms (hold for 50 ms steps), up to ±2 s. Every film starts at 0 and the delay is remembered
for that file only. It works on every track, decoded or bitstreamed: the picture is moved against the sound,
the audio itself is untouched. (Measured on one setup: the TV and receiver played decoded PCM about 95 ms
and Dolby Digital about 60 ms ahead of the picture, so +60…+90 ms is the range to start from.)

**Missing subtitles?** Sottotitoli → **Cerca online…** searches OpenSubtitles and SubDL for this title, in the
app's language and in English. Results marked *sincronizzato* were made for this exact file (OpenSubtitles'
file hash), so their timing matches. Pick one: it is downloaded to the server, the film reloads at the same
point with the subtitle on, and next time it is picked by itself. Back returns to the track list.

**Test della connessione** (Impostazioni → Rete): about 25 s between the Shield and the NAS. It measures
download on one connection like playback (average and slowest second), upload, latency and jitter at rest
and under load, packet loss (UDP packets echoed on port 8484/udp), Wi-Fi signal/band/link speed, and how fast
the NAS disk reads. It ends with plain-language advice, compared against the heaviest file in your library.
The same test runs from a browser in the control panel (there, losses come from TCP retransmissions:
browsers can't send UDP).

**Impostazioni** (settings): language, theme, Dolby Vision P7 as Dolby Vision or as HDR10 base layer,
refresh-rate matching on/off, stats on/off, subtitle size, skip back / forward length (5–60 s),
change server (asks for a second press).

### Language / Lingua

Italian is the default everywhere; English is one setting away, separately for each part:

- **TV app:** Impostazioni → Lingua → *English*. The whole app switches at once, including what the server
  writes for it (home rows, seasons, connection-test advice, errors), and the automatic subtitle choice becomes
  English subtitles (none for English-language films, apart from forced ones).
- **Control panel:** Impostazioni → *Lingua del pannello* → *English*. Stored on the server, so every browser
  sees the same language, login screen included.
- **Metadata** (titles, plots, genres from TMDB): Impostazioni → *Lingua dei metadati* in the panel. Only titles
  fetched again get the new language: after changing it the panel offers to refresh every title with a full
  scan.

### Naming tips

Anything reasonable works. These help matching:

```
Film/Heat.1995.UHD.BluRay.2160p.DTS-HD.MA.5.1.HEVC.REMUX-FraMeSToR.mkv
Film/Apocalypse Now/Apocalypse Now Final Cut_t00.mkv        ← MakeMKV rip: the folder name is used
Film/Cinema Paradiso/Cinema Paradiso (Director's Cut).mkv   ← several editions of one film become versions
TV Series/The.Sopranos.S01.BluRay.1080p/The.Sopranos.S01E01….mkv
Film/Movie.2019.it.srt / Movie.2019.ita.forced.srt          ← sidecar subtitles next to the video
```

### Bonus content / Contenuti extra

Keep the discs' extras in a folder of their own, next to the films, one folder per film named like the film's
folder (a pack folder with one subfolder per film works too):

```
Film - Bonus Content/Heat/Heat - Disc 2_t00.mkv …                 ← MakeMKV rips are fine
Film - Bonus Content/Apocalypse Now - UHD/Apocalypse Now - extra/…   ← subfolders become sections
Film - Bonus Content/LOTR Appendices/1. The Fellowship Of The Ring/4. Designing Middle-Earth.mkv
```

Add it in the control panel → **Cartelle** as *Contenuti extra*. Each folder is matched to a film: same folder
name as the film's, else TMDB, else the film's title. The film's page on the TV then has a **Contenuti extra**
button that lists the clips, with resume and watched marks (they stay out of *Continua a guardare*). Clips take
their name from the file when it has one (`Designing Middle-Earth`); MakeMKV names become *Extra 1, 2…*.
In the panel's **Contenuti extra** page you can rename any clip, hide the junk (menu loops, warnings) and give a
folder to another film; those choices survive rescans. As always, clips are sent as their original bytes.

### Online subtitles / Sottotitoli online

Set up the sources once in the control panel → Impostazioni → **Sottotitoli online**:

- **OpenSubtitles.com:** a free API key (create an app at
  [opensubtitles.com/consumers](https://www.opensubtitles.com/consumers)) plus your OpenSubtitles username and
  password. Downloads count against that account (free tier: about 5–20 a day); the panel shows how many are left.
  The password is stored on the server, because OpenSubtitles needs it to log in.
- **SubDL:** a free API key from [subdl.com/panel/api](https://subdl.com/panel/api).

**Prova** checks both. Then, besides the player, every file in Libreria has **Cerca sottotitoli** (search,
choose a language or type a different title) and **Carica file** (your own `.srt` / `.ass` / `.ssa` / `.vtt` /
`.sup`). The NAS volume stays read-only: these subtitles are kept in the server's `data/subs/` folder, never next
to the video. They survive rescans, can be deleted from the panel (files on the NAS can't), and they are not in
the database backup (copy `data/subs/` too). The file is stored exactly as downloaded; like sidecars, text
subtitles are sent to the player as UTF-8.

### Fixing a wrong match

Control panel → **Libreria** → open the title → **Correggi abbinamento**, search TMDB and pick the right
one. The choice is stored in the database and survives rescans. (Scripted: `POST /api/items/ITEM_ID/match`
with `{"tmdb_id": 12104}`.)

## API

All endpoints need `Authorization: Bearer <FILMOGRAFO_TOKEN>` except `/api/ping`.

| | |
|---|---|
| `GET /api/home` | home rows |
| `GET /api/movies?sort=title\|added\|year\|rating[&reverse=true]`, `GET /api/shows?sort=title\|added\|year[&reverse=true]` | library |
| `GET /api/items/{id}` | details, versions, tracks, resume point |
| `GET /api/shows/{id}/seasons/{n}`, `GET /api/next/{episode_id}` | episodes |
| `GET /api/stream/{file_id}` | **original file bytes** (HTTP Range) |
| `GET /api/subs/{id}`, `GET /api/img/{kind}/{path}` | external subtitles (sidecar, downloaded, uploaded), cached TMDB images |
| `GET /api/files/{file_id}/subs/search[?langs=ita,eng&q=]` · `POST /api/files/{file_id}/subs/download` | search OpenSubtitles / SubDL; download one result (`{provider, ref, lang, forced, sdh, label}`) |
| `PUT /api/progress/{id}`, `POST /api/progress/{id}/reset`, `POST /api/watched/{id}` | playback state (reset: back to 0 and out of "Continua a guardare") |
| `GET /api/items/{id}/extras` · `GET /api/extras/{id}` · `GET /api/extras/{id}/stream` · `PUT /api/extras/{id}/progress` | a film's bonus content in sections; one clip (shaped like a title's details); its original bytes; its playback state |
| `GET /api/collections`, `GET /api/collections/{id}` | collections |
| `GET/POST /api/lists`, `PUT/DELETE /api/lists/{id}/items/{item}` | lists (1 = *Da vedere*) |
| `GET /api/search?q=` · `POST /api/items/{id}/match` | |
| `POST /api/scan[?full=true]` → `scan_id` · `GET /api/scan` | rescan; when `scan_id` is done, `new_movies` / `new_shows` / `new_episodes` count what it added |
| `/api/admin/*` | the control panel's API (session cookie, or the same Bearer token); `PUT /api/admin/files/{file_id}/subs?name=&lang=` with the file as body uploads a subtitle, `DELETE /api/admin/subs/{id}` removes one; `GET /api/admin/extras`, `PATCH /api/admin/extras/{id}` (`{title, hidden}`), `PUT /api/admin/extras/assign` (`{path, item_id}`) manage bonus content |

## Development

```
server/   FastAPI app (app/), tests (pytest), Dockerfile
client/   Android TV app (Kotlin, Compose for TV, Media3 1.9 + Jellyfin's media3-ffmpeg-decoder)
deploy/   docker-compose.yml, deploy.sh, build-apk.sh, install-shield.sh
```

```bash
cd server && python -m venv .venv && .venv/Scripts/pip install -r requirements-dev.txt
.venv/Scripts/python -m pytest
```

Media3 and `org.jellyfin.media3:media3-ffmpeg-decoder` must stay on the same minor version.

Logo (a 35 mm film canister): `python tools/make_logo.py` regenerates the app's vector mark, the control
panel's `icon.svg`, the TV banner and the README header from one definition; `python tools/make_diagram.py`
redraws `docs/architecture.png`. Both render with headless Edge/Chrome.

## Troubleshooting

- **Build fails with `classes.dex … used by another process`.** A Gradle daemon is holding the file.
  `build-apk.sh` already uses `--no-daemon`; otherwise run `./gradlew --stop`.
- **Deploy asks for a password.** A DSM update removed `/etc/sudoers.d/USER`; recreate it (step 1.4).
- **The app says it can't reach the server.** Check `http://NAS_IP:8484/api/ping` from a browser, then
  Impostazioni → *Cambia server*.
- **The receiver shows PCM for a DTS-HD film.** Expected, see *Audio output on the Shield*.
- **Titles have no posters.** No TMDB token: control panel → Impostazioni → Metadati, then *Prova*.
- **Forgot the panel password.** On the NAS, clear it and restart; the next visit asks for a new one:
  ```bash
  sudo /usr/local/bin/docker exec filmografo python -c "import sqlite3; c=sqlite3.connect('/data/filmografo.db'); c.execute(\"UPDATE setting SET value='null' WHERE key='panel_hash'\"); c.commit()"
  sudo /usr/local/bin/docker restart filmografo
  ```

## Credits

<a href="https://www.themoviedb.org/"><img src="https://www.themoviedb.org/assets/2/v4/logos/v2/blue_short-8e7b30f73a4020692ccca9c88bafe5dcb6f8a62a4c6bc55cd9ba82bb2cd95f6c.svg" alt="The Movie Database (TMDB)" height="18"></a>

Titles, plots, cast, posters and backdrops come from [The Movie Database (TMDB)](https://www.themoviedb.org/).
**This product uses the TMDB API but is not endorsed or certified by TMDB.** The same notice is in the app
(Impostazioni) and in the control panel (Impostazioni → Informazioni). Bring your own free TMDB API token.

- Playback: [AndroidX Media3](https://github.com/androidx/media) (ExoPlayer), plus Jellyfin's
  [media3-ffmpeg-decoder](https://github.com/jellyfin/jellyfin-androidx-media) for audio the Shield can't decode.
- Server: [FastAPI](https://fastapi.tiangolo.com/), [guessit](https://github.com/guessit-io/guessit), `ffprobe`
  from [FFmpeg](https://ffmpeg.org/).
- Fonts: [Fraunces](https://github.com/undercasetype/Fraunces) and [Nunito](https://github.com/googlefonts/nunito),
  both under the SIL Open Font License (texts in [`client/fonts-licenses/`](client/fonts-licenses)).
- Film posters and stills in the screenshots belong to their rights holders and are shown only to illustrate the app.

## License

The code is released under the [MIT License](LICENSE). The fonts keep their own license (SIL OFL 1.1).
