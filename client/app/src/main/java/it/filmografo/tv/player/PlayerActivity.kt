package it.filmografo.tv.player

import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
import android.util.Log
import android.view.KeyEvent
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.ComposeView
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.DecoderReuseEvaluation
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.audio.AudioCapabilities
import androidx.media3.exoplayer.audio.AudioCapabilitiesReceiver
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.CaptionStyleCompat
import androidx.media3.ui.PlayerView
import androidx.media3.ui.SubtitleView
import it.filmografo.tv.Graph
import it.filmografo.tv.data.Card
import it.filmografo.tv.data.Detail
import it.filmografo.tv.data.MediaFile
import it.filmografo.tv.data.PlaybackSync
import it.filmografo.tv.data.ApiException
import it.filmografo.tv.data.ExternalSub
import it.filmografo.tv.data.ProgressBody
import it.filmografo.tv.data.SubDownloadBody
import it.filmografo.tv.data.SubResult
import it.filmografo.tv.ui.FilmografoTheme
import it.filmografo.tv.ui.Lang
import it.filmografo.tv.ui.langName
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/** Survives the activity, so the last progress report is not lost when the player closes. */
private val reportScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

@UnstableApi
class PlayerActivity : ComponentActivity(), PlayerActions {
    companion object {
        const val EXTRA_ITEM = "item"
        const val EXTRA_FILE = "file"
        const val EXTRA_FROM_START = "from_start"
        /** A bonus clip's id (GET /api/extras/{id}), instead of [EXTRA_ITEM]. */
        const val EXTRA_BONUS = "bonus"
        private const val UP_NEXT_SECONDS = 15
        private const val AUTO = "auto"
        private const val CONTROLS_TIMEOUT_MS = 5000L
        /** The timeline alone (brought up by Left/Right on the bare film) goes away this long after playback resumes. */
        private const val TIMELINE_TIMEOUT_MS = 1500L
        private const val MAX_SUB_DELAY_MS = 60_000L
        private const val MAX_AUDIO_DELAY_MS = 2_000L
        /** HDMI must be quiet this long after the last audio failure before the player is rebuilt. */
        private const val HDMI_SETTLE_MS = 2_000L
        private const val MAX_AUDIO_REBUILDS = 3
        private const val SYNC_REPEAT_MS = 125L
        /** Holding a skip key: the playhead steps at this pace, not at the remote's raw repeat rate. */
        private const val SCRUB_REPEAT_MS = 125L
        /** A held skip that stops sending keys (lost release, focus moved) seeks after this long anyway. */
        private const val SCRUB_COMMIT_MS = 600L
        private val EXT_ID = Regex("ext-(\\d+)$")
        private val PROVIDER_NAMES = mapOf("opensubtitles" to "OpenSubtitles", "subdl" to "SubDL")
        /** Languages the online search offers: the ones the server can ask OpenSubtitles and SubDL for (ISO 639-2). */
        private val SEARCH_LANGS = listOf("fre", "ger", "spa", "por", "jpn", "dut", "swe", "dan", "nor", "fin", "pol",
            "rus", "gre", "tur", "chi", "kor", "ara", "heb", "cze", "hun", "rum", "hrv", "slv", "srp")
    }

    private val ui = PlayerUi()
    private lateinit var player: ExoPlayer
    private lateinit var playerView: PlayerView
    private lateinit var overlay: ComposeView

    private var detail: Detail? = null
    private var file: MediaFile? = null
    private var tracksApplied = false
    private var audioPref: String? = null
    private var subPref: String? = null
    private var upNextAtMs = Long.MAX_VALUE
    private var upNextCancelled = false
    private var upNextStartedAt = 0L
    private var loopJob: Job? = null
    private val stats = StatsCollector()
    private val subtitleDelay = SubtitleDelay()
    private val audioDelay = AudioDelay()
    private var lastSyncRepeat = 0L
    /** While a skip key is held: where the playhead is drawn. The film seeks there when the key is released. */
    private var scrubTarget: Long? = null
    private var scrubJob: Job? = null
    private var lastScrubStep = 0L
    /** The subtitle panel shows the online search (or its results) instead of the tracks. */
    private var onlineMode = false
    /** A subtitle just downloaded: select it (and keep the audio) once the reloaded file reports its tracks. */
    private var pendingSubId: Long? = null
    private var keepAudioKey: String? = null
    /** The last online results page, shown again when Back leaves the language list. */
    private var lastOnlineRows: List<TrackOption>? = null
    /** The online panel shows the language list (Back returns to the results). */
    private var onLangPage = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        ui.showStats = Graph.prefs.showStats

        playerView = PlayerView(this).apply {
            useController = false // our own Compose controls (PlayerOverlay.kt) follow the app theme
            resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
            setShutterBackgroundColor(Color.BLACK)
            setKeepContentOnPlayerReset(false)
            subtitleView?.apply {
                setApplyEmbeddedStyles(true)
                setFractionalTextSize(SubtitleView.DEFAULT_TEXT_SIZE_FRACTION * Graph.prefs.subtitleScale)
                setStyle(CaptionStyleCompat(Color.WHITE, Color.TRANSPARENT, Color.TRANSPARENT,
                    CaptionStyleCompat.EDGE_TYPE_OUTLINE, Color.BLACK, null))
                setBottomPaddingFraction(0.06f)
            }
        }
        overlay = ComposeView(this).apply {
            setContent { FilmografoTheme { PlayerOverlay(ui, this@PlayerActivity) } }
        }
        val root = FrameLayout(this)
        root.setBackgroundColor(Color.BLACK)
        val match = android.view.ViewGroup.LayoutParams.MATCH_PARENT
        root.addView(playerView as View, android.view.ViewGroup.LayoutParams(match, match))
        root.addView(overlay as View, android.view.ViewGroup.LayoutParams(match, match))
        setContentView(root)

        buildPlayer()
        hdmiAudio = AudioCapabilitiesReceiver(this) { onHdmiAudioChanged(it) }.also { it.register() }
        val itemId = intent.getLongExtra(EXTRA_ITEM, -1)
        val fileId = intent.getLongExtra(EXTRA_FILE, -1).takeIf { it > 0 }
        val bonusId = intent.getLongExtra(EXTRA_BONUS, -1).takeIf { it > 0 }
        lifecycleScope.launch { start(itemId, fileId, intent.getBooleanExtra(EXTRA_FROM_START, false), bonusId) }
    }

    private fun buildPlayer() {
        val http = OkHttpDataSource.Factory(Graph.api.http)
        val dataSource = DefaultDataSource.Factory(this, http)
        val loadControl = DefaultLoadControl.Builder()
            // 4K remuxes run at 50–100 Mb/s: cap the buffer by size, not time.
            .setBufferDurationsMs(15_000, 60_000, 2_500, 5_000)
            .setTargetBufferBytes(192 * 1024 * 1024)
            .setPrioritizeTimeOverSizeThresholds(false)
            .build()
        player = ExoPlayer.Builder(this, FilmografoRenderersFactory(this, Graph.prefs.dvProfile7, subtitleDelay, audioDelay))
            .setMediaSourceFactory(DefaultMediaSourceFactory(dataSource))
            .setTrackSelector(DefaultTrackSelector(this))
            .setLoadControl(loadControl)
            .setSeekBackIncrementMs(10_000)
            .setSeekForwardIncrementMs(30_000)
            .setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA)
                .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(), true)
            // No "becoming noisy" pause: on the Shield an HDMI audio reconfiguration fires it.
            .setHandleAudioBecomingNoisy(false)
            .build()
        player.addListener(listener)
        player.addAnalyticsListener(stats)
        player.addAnalyticsListener(audioWatch)
        playerView.player = player
    }

    // ---------------------------------------------------------------- loading
    private suspend fun start(itemId: Long, fileId: Long?, fromStart: Boolean, bonusId: Long? = null) {
        ui.loading = true; ui.error = null; ui.upNext = null; ui.controls = false
        ui.veiled = true
        val d = try { if (bonusId != null) Graph.api.extra(bonusId) else Graph.api.item(itemId) } catch (e: Exception) {
            ui.error = Lang.s.cantLoadTitle(e.message); delay(4000); finish(); return
        }
        val f = d.files.firstOrNull { it.id == fileId } ?: d.files.firstOrNull { it.id == d.resume?.fileId } ?: d.files.firstOrNull()
        if (f == null) { ui.error = Lang.s.noFileAvailable; delay(3000); finish(); return }
        detail = d; file = f
        if (d.type == "episode") {
            ui.title = d.showTitle ?: d.title
            ui.subtitle = "S%02dE%02d · %s".format(d.season ?: 0, d.episode ?: 0, d.title)
        } else if (d.isExtra) {
            ui.title = d.showTitle ?: d.title
            ui.subtitle = if (d.showTitle != null) "${Lang.s.extras} · ${d.title}" else Lang.s.extras
        } else {
            ui.title = d.title
            ui.subtitle = listOfNotNull(d.year?.toString(), file?.edition, it.filmografo.tv.ui.formatRuntime(d.runtimeMin)).joinToString(" · ")
        }
        ui.backdrop = d.backdrop ?: d.still
        ui.controls = false; ui.sheet = null
        audioPref = d.resume?.audio?.takeUnless { it == AUTO }; subPref = d.resume?.sub?.takeUnless { it == AUTO }
        tracksApplied = false
        positioned = false
        pendingSubId = null; keepAudioKey = null; onlineMode = false; ui.sheetTitle = null
        scrubJob?.cancel(); scrubJob = null; scrubTarget = null
        upNextCancelled = false
        upNextAtMs = computeUpNextAt(d, f)
        stats.reset(f.info)
        ui.syncing = false
        setSubDelay(Graph.prefs.subDelayMs(delayKey(d, f)), save = false)
        setAudioDelay(Graph.prefs.audioDelayMs(delayKey(d, f)), save = false)

        if (Graph.prefs.matchFrameRate && DisplayModes.switchTo(this, f.info.video?.fps)) {
            delay(1500) // let the TV and the receiver re-lock before audio starts
            awaitHdmiAudio()
        }
        ui.veiled = false // the TV shows a picture again (or never stopped): now the loading screen

        val startMs = if (fromStart) 0L else d.resume?.positionMs ?: 0L
        audioRebuild?.cancel(); audioRebuilds = 0 // the new file starts with the formats as they are now
        player.setMediaItem(buildMediaItem(d, f), startMs)
        player.prepare()
        player.playWhenReady = true
        startLoop()
    }

    /** The original file plus its external subtitles (NAS sidecars, downloaded, uploaded) as side-loaded tracks. */
    private fun buildMediaItem(d: Detail, f: MediaFile): MediaItem {
        val subs = f.externalSubs.mapNotNull { s ->
            val mime = when (s.codec) {
                "srt" -> MimeTypes.APPLICATION_SUBRIP; "ass", "ssa" -> MimeTypes.TEXT_SSA; "vtt" -> MimeTypes.TEXT_VTT
                else -> null
            } ?: return@mapNotNull null
            MediaItem.SubtitleConfiguration.Builder(Uri.parse(Graph.api.url(s.url)))
                .setMimeType(mime)
                .setLanguage(iso2(s.lang))
                .setLabel(listOfNotNull(langName(s.lang), if (s.forced) Lang.s.forcedTag else null,
                    if (s.sdh) "SDH" else null, Lang.s.externalTag).joinToString(" · "))
                .setSelectionFlags(if (s.forced) C.SELECTION_FLAG_FORCED else 0)
                .setId("ext-${s.id}")
                .build()
        }
        return MediaItem.Builder()
            .setUri(Graph.api.url(f.url))
            .setMediaId(d.id.toString())
            .setSubtitleConfigurations(subs)
            .build()
    }

    /** The external subtitle a side-loaded track comes from (its format id ends in "ext-<id>"). */
    private fun externalSubOf(f: Format): ExternalSub? {
        val id = EXT_ID.find(f.id ?: return null)?.groupValues?.get(1)?.toLongOrNull() ?: return null
        return file?.externalSubs?.firstOrNull { it.id == id }
    }

    /**
     * While HDMI re-syncs after a refresh-rate switch the Shield briefly reports "PCM only". Tracks chosen in
     * that window would be decoded instead of bitstreamed, so wait (max 4 s) until the receiver's formats are back.
     */
    private suspend fun awaitHdmiAudio() {
        repeat(16) {
            if (receiverPresent(AudioCapabilities.getCapabilities(this))) return
            delay(250)
        }
    }

    private fun receiverPresent(caps: AudioCapabilities) =
        caps.supportsEncoding(C.ENCODING_AC3) || caps.supportsEncoding(C.ENCODING_E_AC3)

    // ---------------------------------------------------------------- HDMI resyncs during playback
    // The TV or receiver can resync HDMI under a loaded film (a mode change, HDR switching on, the TV waking up).
    // The AudioTrack then dies ("write failed: -6") and Media3 falls back to PCM-only capabilities, which it only
    // drops again on an HDMI audio broadcast the Shield doesn't always send: Dolby/DTS were decoded instead of
    // bitstreamed for the rest of the film, and a track Android revived itself could land on the stereo mixer
    // (5.1 played as 2.0). So once HDMI has been quiet for a moment, the player is rebuilt at the same spot: a fresh
    // one reads the receiver's real formats and opens a fresh output.
    private var hdmiAudio: AudioCapabilitiesReceiver? = null
    private var audioRebuild: Job? = null
    private var lastHdmiEventAt = 0L
    private var audioRebuilds = 0

    private val audioWatch = object : AnalyticsListener {
        override fun onAudioSinkError(eventTime: AnalyticsListener.EventTime, audioSinkError: Exception) {
            Log.w("HdmiAudio", "audio output failed: ${audioSinkError.message}")
            if (audioRebuilds >= MAX_AUDIO_REBUILDS) return // something other than a resync: don't loop
            lastHdmiEventAt = SystemClock.elapsedRealtime()
            if (audioRebuild?.isActive == true) return
            audioRebuild = lifecycleScope.launch {
                while (true) {
                    delay(250)
                    val quiet = SystemClock.elapsedRealtime() - lastHdmiEventAt >= HDMI_SETTLE_MS
                    if (quiet && receiverPresent(AudioCapabilities.getCapabilities(this@PlayerActivity))) break
                }
                audioRebuilds++
                rebuildPlayer()
            }
        }
    }

    private fun onHdmiAudioChanged(caps: AudioCapabilities) {
        Log.i("HdmiAudio", "receiver formats changed: $caps")
        if (audioRebuild?.isActive == true) lastHdmiEventAt = SystemClock.elapsedRealtime() // still resyncing
    }

    /** The same file, position, tracks and play/pause state on a new player. */
    private fun rebuildPlayer() {
        val item = player.currentMediaItem ?: return
        val pos = player.currentPosition
        val play = player.playWhenReady
        val params = player.trackSelectionParameters
        Log.i("HdmiAudio", "HDMI settled: rebuilding the player at ${pos / 1000} s")
        player.removeListener(listener)
        player.removeAnalyticsListener(stats)
        player.removeAnalyticsListener(audioWatch)
        player.release()
        buildPlayer()
        player.trackSelectionParameters = params // the overrides name the same track groups in the reloaded file
        player.setMediaItem(item, pos)
        player.prepare()
        player.playWhenReady = play
    }

    private fun computeUpNextAt(d: Detail, f: MediaFile): Long {
        if (d.type != "episode" || d.next == null) return Long.MAX_VALUE
        val dur = f.info.durationMs
        val credits = f.info.chapters.lastOrNull {
            it.title?.contains(Regex("credit|titoli|coda|end", RegexOption.IGNORE_CASE)) == true
        }?.startMs
        val fallback = if (dur > 0) dur - 30_000 else Long.MAX_VALUE
        return credits?.takeIf { it > dur / 2 } ?: fallback
    }

    private fun iso2(lang: String?) = when (lang) {
        "ita" -> "it"; "eng" -> "en"; "fre", "fra" -> "fr"; "ger", "deu" -> "de"; "spa" -> "es"; "jpn" -> "ja"
        else -> lang
    }

    // ---------------------------------------------------------------- loop: progress, up next, stats
    private fun startLoop() {
        loopJob?.cancel()
        loopJob = lifecycleScope.launch {
            var lastReport = System.currentTimeMillis()
            while (isActive) {
                delay(if (ui.controls) 250 else 500)
                // "Will it play", not "is it playing right now": while it rebuffers after a seek the button
                // must not flash to Riproduci.
                ui.playing = player.playWhenReady
                ui.position = scrubTarget ?: player.currentPosition.coerceAtLeast(0)
                ui.duration = player.duration.takeIf { it != C.TIME_UNSET && it > 0 } ?: (file?.info?.durationMs ?: 0)
                ui.buffered = if (ui.duration > 0) player.bufferedPosition.toFloat() / ui.duration else 0f
                // The timeline alone counts from when the film plays again after the seek, so you still see where
                // it landed; the full controls count from the last key, as before.
                if (ui.controls && ui.timelineOnly && (!player.isPlaying || scrubTarget != null)) touched()
                val timeout = if (ui.timelineOnly) TIMELINE_TIMEOUT_MS else CONTROLS_TIMEOUT_MS
                if (ui.controls && ui.sheet == null && player.isPlaying &&
                    System.currentTimeMillis() - ui.controlsShownAt > timeout) hideControls()
                if (ui.showStats) ui.stats = stats.lines(player)
                if (player.isPlaying && System.currentTimeMillis() - lastReport > 10_000) {
                    report(); lastReport = System.currentTimeMillis()
                }
                val next = detail?.next
                if (next != null && !upNextCancelled && player.currentPosition >= upNextAtMs) {
                    if (ui.upNext == null) { ui.upNext = next; ui.syncing = false; upNextStartedAt = System.currentTimeMillis() }
                    val left = UP_NEXT_SECONDS - ((System.currentTimeMillis() - upNextStartedAt) / 1000).toInt()
                    ui.countdown = left.coerceAtLeast(0)
                    if (left <= 0) { playNext(); }
                }
            }
        }
    }

    /** Only tracks the user picked by hand are remembered; the automatic choice is sent as "auto". */
    private fun currentPrefs(): Pair<String?, String?> {
        if (!tracksApplied) return (audioPref ?: AUTO) to (subPref ?: AUTO)
        val (a, t) = TrackRules.selected(player.currentTracks)
        val audio = a?.let { TrackRules.audioKey(it) }?.takeIf { it != autoAudioKey } ?: audioPref ?: AUTO
        val text = TrackRules.textKey(t).takeIf { it != autoTextKey } ?: subPref ?: AUTO
        return audio to text
    }
    private var autoAudioKey: String? = null
    private var autoTextKey: String? = null
    /**
     * The file has loaded at its start position. Before that the player's position is 0 (or still the previous
     * episode's), so leaving during loading must not report it: it would wipe the title's resume point.
     */
    private var positioned = false

    /** [final]: the player is closing; the screens it goes back to wait for this report before reloading. */
    private fun report(finished: Boolean = false, final: Boolean = false) {
        val d = detail ?: return
        val f = file ?: return
        val dur = player.duration.takeIf { it != C.TIME_UNSET && it > 0 } ?: f.info.durationMs
        if (!finished && !positioned) return
        val pos = if (finished) dur else player.currentPosition
        if (dur <= 0) return
        val (audio, sub) = currentPrefs()
        val body = ProgressBody(pos, dur, f.id, audio, sub)
        val job = reportScope.launch {
            runCatching { if (d.isExtra) Graph.api.extraProgress(d.id, body) else Graph.api.progress(d.id, body) }
        }
        if (final) PlaybackSync.track(job)
    }

    override fun playNext() {
        val next = detail?.next ?: return
        report(finished = true)
        upNextCancelled = true // stop the loop from firing again while the next episode loads
        ui.upNext = null
        playerView.requestFocus()
        lifecycleScope.launch { start(next.id, null, fromStart = false) }
    }

    override fun cancelNext() {
        upNextCancelled = true
        ui.upNext = null
        playerView.requestFocus()
    }

    // ---------------------------------------------------------------- player events
    private val listener = object : Player.Listener {
        override fun onTracksChanged(tracks: Tracks) {
            if (tracks.groups.isEmpty()) return
            if (!onlineMode) ui.sheet?.let { ui.options = trackOptions(it) }
            pendingSubId?.let { id ->
                // The file was reloaded with a subtitle just downloaded: turn it on, keep the audio as it was.
                val texts = TrackRules.picks(tracks, C.TRACK_TYPE_TEXT)
                val text = texts.firstOrNull { externalSubOf(it.format)?.id == id }
                if (text == null && texts.none { externalSubOf(it.format) != null }) return@let // side-loaded tracks not there yet
                pendingSubId = null
                val audio = TrackRules.chooseAudio(tracks, keepAudioKey ?: audioPref, detail?.originalLanguage, rememberedAudio())
                player.trackSelectionParameters = if (text != null) TrackRules.apply(player.trackSelectionParameters, audio, text)
                    else player.trackSelectionParameters
                if (text != null) rememberSub(text.format)
                tracksApplied = true
                return
            }
            if (!tracksApplied) {
                // "Automatic" includes the language last picked by hand, so a title that just follows it is saved
                // as "auto" and keeps following it; only a different pick is saved for the title.
                val rAudio = rememberedAudio(); val rSub = rememberedSub()
                val autoAudio = TrackRules.chooseAudio(tracks, null, detail?.originalLanguage, rAudio)
                val autoText = TrackRules.chooseText(tracks, autoAudio?.format, null, rSub)
                autoAudioKey = autoAudio?.let { TrackRules.audioKey(it.format) }
                autoTextKey = TrackRules.textKey(autoText?.format)
                val audio = TrackRules.chooseAudio(tracks, audioPref, detail?.originalLanguage, rAudio)
                val text = TrackRules.chooseText(tracks, audio?.format, subPref, rSub)
                player.trackSelectionParameters = TrackRules.apply(player.trackSelectionParameters, audio, text)
                tracksApplied = true
                Log.i("Tracks", "audio=${audio?.let { TrackRules.audioKey(it.format) }} (title=$audioPref remembered=$rAudio " +
                    "original=${detail?.originalLanguage}) text=${TrackRules.textKey(text?.format)} (title=$subPref remembered=$rSub)")
            }
        }

        override fun onPlaybackStateChanged(state: Int) {
            if (state == Player.STATE_READY) { ui.loading = false; positioned = true }
            if (state == Player.STATE_ENDED) {
                if (detail?.next != null && !upNextCancelled) playNext()
                else { report(finished = true, final = true); finish() }
            }
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            if (!isPlaying && player.playbackState == Player.STATE_READY) report()
        }

        override fun onPlayerError(error: PlaybackException) {
            ui.loading = false
            ui.error = Lang.s.playbackError(error.errorCodeName, error.cause?.message ?: error.message ?: "")
        }
    }

    // ---------------------------------------------------------------- remote control
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (ui.upNext != null) {
            if (event.keyCode == KeyEvent.KEYCODE_BACK && event.action == KeyEvent.ACTION_UP) { cancelNext(); return true }
            if (event.keyCode == KeyEvent.KEYCODE_BACK) return true
            return super.dispatchKeyEvent(event)
        }
        val down = event.action == KeyEvent.ACTION_DOWN
        val code = event.keyCode
        // Media keys work in every state.
        if (down) when (code) {
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_HEADSETHOOK -> { playPause(); showControls(); return true }
            KeyEvent.KEYCODE_MEDIA_PLAY -> { player.play(); return true }
            KeyEvent.KEYCODE_MEDIA_PAUSE -> { player.pause(); showControls(); return true }
        }
        if (code == KeyEvent.KEYCODE_MEDIA_FAST_FORWARD || code == KeyEvent.KEYCODE_MEDIA_REWIND) {
            skipKey(code == KeyEvent.KEYCODE_MEDIA_FAST_FORWARD, event)
            if (down) showTimelineIfHidden()
            return true
        }
        if (ui.syncing) { syncKey(event); return true }
        if (ui.sheet != null) {
            if (code == KeyEvent.KEYCODE_BACK) {
                if (!down) when {
                    onLangPage -> lastOnlineRows?.let { showOnline(it, focusFirstResult = true) } ?: backToTracks()
                    onlineMode -> backToTracks()
                    else -> { ui.sheet = null; touched() }
                }
                return true
            }
            return super.dispatchKeyEvent(event)
        }
        if (ui.controls) {
            if (code == KeyEvent.KEYCODE_BACK) { if (!down) hideControls(); return true }
            touched()
            return super.dispatchKeyEvent(event)
        }
        // Controls hidden.
        if (down) when (code) {
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_DPAD_DOWN,
            KeyEvent.KEYCODE_DPAD_UP -> { showControls(); return true }
            // Left/Right on the bare film: move once and bring up just the timeline, already selected. If the key
            // stays down, its repeats reach the timeline, which goes on scrubbing.
            KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT -> {
                skipKey(code == KeyEvent.KEYCODE_DPAD_RIGHT, event); showTimelineIfHidden(); return true
            }
            KeyEvent.KEYCODE_INFO -> { toggleStats(); return true }
        }
        if (code in listOf(KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_DPAD_DOWN,
                KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_DPAD_UP)) return true
        return super.dispatchKeyEvent(event)
    }

    // ---------------------------------------------------------------- subtitle and audio delay
    private fun rememberedAudio() = Graph.prefs.lastAudioLang
    private fun rememberedSub() = Graph.prefs.lastSubChoice
    /** A track picked by hand sets the language the next titles start with (not from a bonus clip). */
    private fun rememberAudio(f: Format) {
        if (detail?.isExtra != true) TrackRules.lang(f)?.let { Graph.prefs.lastAudioLang = it }
    }
    private fun rememberSub(f: Format?) {
        if (detail?.isExtra != true) TrackRules.subChoice(f)?.let { Graph.prefs.lastSubChoice = it }
    }

    private val syncingAudio get() = ui.syncKind == "audio"
    private fun syncValue() = if (syncingAudio) ui.audioDelayMs else ui.subDelayMs
    private fun setSyncValue(ms: Long) = if (syncingAudio) setAudioDelay(ms) else setSubDelay(ms)

    /** Sync bar keys. On the value: Left/Right adjust, Down goes to Azzera, OK closes. On Azzera: OK resets, Up goes back. */
    private fun syncKey(event: KeyEvent) {
        val code = event.keyCode
        if (code == KeyEvent.KEYCODE_BACK) { if (event.action == KeyEvent.ACTION_UP) ui.syncing = false; return }
        if (event.action != KeyEvent.ACTION_DOWN) return
        val ok = code == KeyEvent.KEYCODE_DPAD_CENTER || code == KeyEvent.KEYCODE_ENTER || code == KeyEvent.KEYCODE_NUMPAD_ENTER
        if (ui.syncOnReset) {
            when {
                ok && event.repeatCount == 0 -> { setSyncValue(0); ui.syncOnReset = false }
                code == KeyEvent.KEYCODE_DPAD_UP -> ui.syncOnReset = false
            }
            return
        }
        when (code) {
            KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT -> {
                val now = android.os.SystemClock.uptimeMillis()
                // Held: a steady pace, not the remote's raw repeat rate; after about a second, bigger steps.
                if (event.repeatCount > 0 && now - lastSyncRepeat < SYNC_REPEAT_MS) return
                lastSyncRepeat = now
                val big = event.repeatCount >= 8
                val step = if (syncingAudio) (if (big) 50L else 10L) else (if (big) 500L else 100L)
                setSyncValue(syncValue() + if (code == KeyEvent.KEYCODE_DPAD_RIGHT) step else -step)
            }
            KeyEvent.KEYCODE_DPAD_DOWN -> ui.syncOnReset = true
            else -> if (ok && event.repeatCount == 0) ui.syncing = false
        }
    }

    /** The subtitle and audio delays are kept per file; bonus clips have ids of their own, stored negated so they can't clash. */
    private fun delayKey(d: Detail?, f: MediaFile) = if (d?.isExtra == true) -f.id else f.id

    private fun setSubDelay(ms: Long, save: Boolean = true) {
        val v = ms.coerceIn(-MAX_SUB_DELAY_MS, MAX_SUB_DELAY_MS)
        subtitleDelay.us = v * 1000
        ui.subDelayMs = v
        stats.subDelayMs = v
        if (save) file?.let { Graph.prefs.setSubDelayMs(delayKey(detail, it), v) }
    }

    private fun setAudioDelay(ms: Long, save: Boolean = true) {
        val v = ms.coerceIn(-MAX_AUDIO_DELAY_MS, MAX_AUDIO_DELAY_MS)
        audioDelay.us = v * 1000
        ui.audioDelayMs = v
        stats.audioDelayMs = v
        if (save) file?.let { Graph.prefs.setAudioDelayMs(delayKey(detail, it), v) }
    }

    private fun openSync(kind: String) {
        ui.syncKind = kind
        ui.sheet = null
        hideControls()
        ui.syncOnReset = false
        ui.syncing = true
    }

    // ---------------------------------------------------------------- PlayerActions (used by the overlay)
    private fun showControls(timelineOnly: Boolean = false) {
        if (ui.loading || ui.upNext != null || ui.syncing) return
        ui.controlsShownAt = System.currentTimeMillis()
        ui.timelineOnly = timelineOnly
        ui.shownCount++
        ui.controls = true
        // Keep subtitles above the controls (just the timeline needs less room).
        playerView.subtitleView?.setBottomPaddingFraction(if (timelineOnly) 0.14f else 0.24f)
    }

    private fun showTimelineIfHidden() {
        if (ui.controls) touched() else showControls(timelineOnly = true)
    }

    override fun expandControls() {
        touched()
        ui.timelineOnly = false
        playerView.subtitleView?.setBottomPaddingFraction(0.24f)
    }

    // timelineOnly is left as is: resetting it here would flash the buttons in while the controls fade out.
    override fun hideControls() {
        commitScrub()
        ui.controls = false
        playerView.subtitleView?.setBottomPaddingFraction(0.06f)
        ui.sheet = null
        playerView.requestFocus()
    }

    override fun touched() { ui.controlsShownAt = System.currentTimeMillis() }

    override fun playPause() {
        if (player.playWhenReady) player.pause() else player.play()
        ui.playing = !ui.playing
    }

    override fun seekBy(ms: Long) {
        commitScrub()
        player.seekTo(clampPosition(player.currentPosition + ms))
        ui.position = player.currentPosition
    }

    private fun clampPosition(ms: Long): Long {
        val dur = player.duration.takeIf { it != C.TIME_UNSET } ?: Long.MAX_VALUE
        return ms.coerceIn(0, (dur - 1000).coerceAtLeast(0))
    }

    override fun skipKey(forward: Boolean, event: KeyEvent) {
        if (ui.loading) return
        if (event.action == KeyEvent.ACTION_UP) { commitScrub(); return }
        if (event.action != KeyEvent.ACTION_DOWN) return
        touched()
        val base = (if (forward) Graph.prefs.skipForwardS else Graph.prefs.skipBackS) * 1000L
        if (event.repeatCount == 0) { seekBy(if (forward) base else -base); return }
        val now = android.os.SystemClock.uptimeMillis()
        if (now - lastScrubStep < SCRUB_REPEAT_MS) return
        lastScrubStep = now
        // The longer the key is held, the bigger the steps (never smaller than the skip from Impostazioni).
        val held = event.eventTime - event.downTime
        val step = maxOf(base, when {
            held >= 5000 -> 120_000L; held >= 3000 -> 60_000L; held >= 1500 -> 30_000L; else -> 0L
        })
        val target = clampPosition((scrubTarget ?: player.currentPosition) + if (forward) step else -step)
        scrubTarget = target
        ui.position = target
        scrubJob?.cancel()
        scrubJob = lifecycleScope.launch { delay(SCRUB_COMMIT_MS); commitScrub() }
    }

    /** The held skip key was released: seek to where the playhead was moved. */
    private fun commitScrub() {
        scrubJob?.cancel(); scrubJob = null
        val target = scrubTarget ?: return
        scrubTarget = null
        player.seekTo(target)
        ui.position = target
    }

    override fun toggleStats() {
        ui.showStats = !ui.showStats
        ui.stats = stats.lines(player)
    }

    override fun openSheet(kind: String) {
        commitScrub()
        touched()
        onlineMode = false
        ui.sheetTitle = null
        ui.sheetFocus = -1
        ui.options = trackOptions(kind)
        ui.sheet = kind
    }

    /** Audio / subtitle choices labelled with what ffprobe found on the NAS (e.g. "TrueHD Atmos 7.1"). */
    private fun trackOptions(kind: String): List<TrackOption> {
        val info = file?.info
        val type = if (kind == "audio") C.TRACK_TYPE_AUDIO else C.TRACK_TYPE_TEXT
        val groups = player.currentTracks.groups.filter { it.type == type }
        val out = mutableListOf<TrackOption>()
        if (type == C.TRACK_TYPE_TEXT) {
            val none = groups.none { g -> (0 until g.length).any { g.isTrackSelected(it) } }
            if (!none) {
                out += TrackOption(Lang.s.sync, Lang.s.delayOf(formatSubDelay(ui.subDelayMs)), false) { openSync("sub") }
                if (ui.subDelayMs != 0L) out += TrackOption(Lang.s.resetDelay, null, false) {
                    setSubDelay(0)
                    ui.options = trackOptions(kind)
                }
            }
            out += TrackOption(Lang.s.none, null, none) {
                player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
                    .clearOverridesOfType(C.TRACK_TYPE_TEXT).setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true).build()
                rememberSub(null)
                ui.options = trackOptions(kind)
            }
        } else if (groups.isNotEmpty()) {
            out += TrackOption(Lang.s.sync, Lang.s.delayOf(formatAudioDelay(ui.audioDelayMs)), false) { openSync("audio") }
            if (ui.audioDelayMs != 0L) out += TrackOption(Lang.s.resetDelay, null, false) {
                setAudioDelay(0)
                ui.options = trackOptions(kind)
            }
        }
        // The NAS lists tracks in file order, Media3 renderer by renderer: put ours back in file order
        // before pairing them with its labels (see TrackRules.fileOrder).
        val rows = groups.flatMap { g -> (0 until g.length).map { g to it } }.sortedBy { (g, _) -> TrackRules.fileOrder(g) }
        val embeddedFormats = rows.map { (g, i) -> g.getTrackFormat(i) }.filterNot { it.id?.contains("ext-") == true }
        val audioInfo = if (type != C.TRACK_TYPE_AUDIO) emptyList() else pairInfo(embeddedFormats, info?.audio.orEmpty()) { f, a ->
            (a.channels == null || f.channelCount <= 0 || a.channels == f.channelCount) && (f.label ?: "") == (a.title ?: "")
        }
        val subInfo = if (type != C.TRACK_TYPE_TEXT) emptyList() else
            pairInfo(embeddedFormats, info?.subs.orEmpty()) { f, s -> (f.label ?: "") == (s.title ?: "") }
        var embedded = 0
        for ((g, i) in rows) {
            val f = g.getTrackFormat(i)
            val external = f.id?.contains("ext-") == true
            val (title, detail) = if (type == C.TRACK_TYPE_AUDIO) {
                val a = audioInfo.getOrNull(embedded)
                val lang = langName(a?.lang ?: f.language)
                (a?.label?.let { "$lang · $it" } ?: lang) to listOfNotNull(
                    if (a?.commentary == true) Lang.s.commentary else null, a?.title?.takeIf { it.isNotBlank() }).joinToString(" · ").ifEmpty { null }
            } else if (external) {
                val ext = externalSubOf(f)
                (f.label ?: langName(f.language)) to when (ext?.source) {
                    "download" -> Lang.s.downloadedFrom(PROVIDER_NAMES[ext.provider] ?: ext.provider ?: "?") +
                        (ext.label?.let { " · $it" } ?: "")
                    "upload" -> Lang.s.uploadedFile + (ext.label?.let { " · $it" } ?: "")
                    else -> Lang.s.externalFile
                }
            } else {
                val sInfo = subInfo.getOrNull(embedded)
                val lang = langName(sInfo?.lang ?: f.language)
                val extra = listOfNotNull(if (sInfo?.forced == true) Lang.s.forcedTag else null, if (sInfo?.sdh == true) "SDH" else null)
                (if (extra.isEmpty()) lang else "$lang (${extra.joinToString(", ")})") to
                    listOfNotNull(sInfo?.format, sInfo?.title?.takeIf { it.isNotBlank() }).joinToString(" · ").ifEmpty { null }
            }
            if (!external) embedded++
            if (!g.isTrackSupported(i, true)) continue
            out += TrackOption(title, detail, g.isTrackSelected(i)) {
                player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
                    .setTrackTypeDisabled(type, false)
                    .setOverrideForType(androidx.media3.common.TrackSelectionOverride(g.mediaTrackGroup, i)).build()
                if (type == C.TRACK_TYPE_AUDIO) rememberAudio(f) else rememberSub(f)
                ui.options = trackOptions(kind)
            }
        }
        // Online search works on library files only (a bonus clip has no title or hash the sites know).
        if (type == C.TRACK_TYPE_TEXT && file != null && detail?.isExtra != true) {
            out += TrackOption(Lang.s.searchOnline, Lang.s.searchOnlineDetail, false) { searchOnline() }
        }
        return out
    }

    /**
     * The NAS's entry for each embedded track, both lists in file order. Paired by position when the counts
     * agree; otherwise (Media3 skipped a track it cannot read) by [same], so a skipped track shifts no label.
     */
    private fun <T> pairInfo(formats: List<Format>, infos: List<T>, same: (Format, T) -> Boolean): List<T?> {
        if (formats.size == infos.size) return infos
        var next = 0
        return formats.map { f ->
            val k = (next until infos.size).firstOrNull { same(f, infos[it]) } ?: return@map null
            next = k + 1
            infos[k]
        }
    }

    // ---------------------------------------------------------------- subtitles from the internet
    /** [focusFirstResult]: the list starts with the language row; focus the row below it (the first result). */
    private fun showOnline(options: List<TrackOption>, focusFirstResult: Boolean = false, title: String? = null) {
        onlineMode = true
        onLangPage = false
        ui.sheetTitle = title ?: Lang.s.searchOnline.trimEnd('…', '.')
        ui.options = options
        ui.sheetFocus = if (focusFirstResult && options.size > 1) 1 else -1
        ui.sheetPage++
        touched()
    }

    private fun backToTracks() {
        onlineMode = false
        onLangPage = false
        ui.sheetTitle = null
        ui.options = trackOptions("subs")
        ui.sheetFocus = -1
        ui.sheetPage++
        touched()
    }

    /** The languages sent to the search: the one chosen in the panel, else the app's language and English. */
    private fun searchLangs() = Graph.prefs.subSearchLang.ifEmpty { if (Lang.code == "en") "eng" else "ita,eng" }

    /** First row of every results page: shows the search language, opens the list to change it. */
    private fun languageRow(): TrackOption {
        val chosen = Graph.prefs.subSearchLang
        val name = if (chosen.isEmpty()) Lang.s.autoSearchLanguages else langName(chosen)
        return TrackOption(Lang.s.searchLanguage(name), Lang.s.changeLanguage, false) { showLanguages() }
    }

    /** Automatic, then Italian and English, then the rest by name. Picking one searches again in it. */
    private fun showLanguages() {
        val chosen = Graph.prefs.subSearchLang
        val pick = { code: String -> { Graph.prefs.subSearchLang = code; searchOnline() } }
        val langs = listOf("ita", "eng") + SEARCH_LANGS.sortedBy { langName(it) }
        val rows = listOf(TrackOption(Lang.s.autoSearchLanguagesChoice, null, chosen.isEmpty(), pick(""))) +
            langs.map { TrackOption(langName(it), null, it == chosen, pick(it)) }
        showOnline(rows, title = Lang.s.chooseSubLanguage)
        onLangPage = true
    }

    private fun errorText(e: Throwable) = (e as? ApiException)?.detail ?: e.message

    /** Search by the title's TMDB id (and this file's hash, for OpenSubtitles) in the app's language, then English. */
    private fun searchOnline() {
        val f = file ?: return
        val back = TrackOption(Lang.s.backToSubtitles, null, false) { backToTracks() }
        val langs = searchLangs()
        lastOnlineRows = null
        showOnline(listOf(TrackOption(Lang.s.searching, null, false) {}))
        lifecycleScope.launch {
            val r = runCatching { Graph.api.subSearch(f.id, langs) }
            // Gone from the panel meanwhile, or another search started (a new language was picked).
            if (!onlineMode || onLangPage || ui.sheet != "subs" || file?.id != f.id || langs != searchLangs()) return@launch
            r.onSuccess { res ->
                val rows = res.results.take(60).map { x ->
                    TrackOption(listOfNotNull(langName(x.lang), x.name.ifBlank { null }).joinToString(" · "),
                        listOfNotNull(x.providerName, if (x.downloads > 0) Lang.s.downloadsN(x.downloads) else null,
                            if (x.hashMatch) Lang.s.syncedTag else null, if (x.sdh) "SDH" else null,
                            if (x.forced) Lang.s.forcedTag else null, if (x.ai) Lang.s.aiTag else null).joinToString(" · "),
                        false) { downloadOnline(x) }
                }
                val errors = res.errors.map { TrackOption(it.message, null, false) { backToTracks() } }
                val empty = if (rows.isEmpty()) listOf(TrackOption(Lang.s.noSubsFound, null, false) { backToTracks() }) else emptyList()
                val page = listOf(languageRow()) + rows + empty + errors + back
                lastOnlineRows = page
                showOnline(page, focusFirstResult = true)
            }.onFailure { e ->
                val page = listOf(languageRow(), TrackOption(Lang.s.searchFailed, errorText(e), false) { backToTracks() }, back)
                lastOnlineRows = page
                showOnline(page, focusFirstResult = true)
            }
        }
    }

    /** Download one result, reload the file with it (same position) and turn it on. */
    private fun downloadOnline(x: SubResult) {
        val d = detail ?: return
        val f = file ?: return
        val back = TrackOption(Lang.s.backToSubtitles, null, false) { backToTracks() }
        showOnline(listOf(TrackOption(Lang.s.downloadingSub, x.name.ifBlank { null }, false) {}))
        lifecycleScope.launch {
            val r = runCatching {
                Graph.api.subDownload(f.id, SubDownloadBody(x.provider, x.ref, x.lang, x.forced, x.sdh, x.name.ifBlank { null }))
            }
            if (file?.id != f.id) return@launch
            r.onSuccess { res ->
                val updated = f.copy(externalSubs = f.externalSubs + res.sub)
                file = updated
                keepAudioKey = TrackRules.selected(player.currentTracks).first?.let { TrackRules.audioKey(it) }
                pendingSubId = res.sub.id
                onlineMode = false
                ui.sheetTitle = null
                ui.sheet = null
                hideControls()
                // New side-loaded tracks need a new media source: a short rebuffer at the same position.
                val wasPlaying = player.playWhenReady
                player.setMediaItem(buildMediaItem(d, updated), player.currentPosition)
                player.prepare()
                player.playWhenReady = wasPlaying
            }.onFailure { e ->
                if (onlineMode && ui.sheet == "subs") {
                    showOnline(listOf(TrackOption(Lang.s.downloadFailed, errorText(e), false) { backToTracks() }, back))
                }
            }
        }
    }

    private var resumeOnStart = false

    // Runs before the screen below comes back and reloads: send the position now, so it already counts.
    override fun onPause() {
        super.onPause()
        commitScrub()
        report(final = true)
    }

    // A refresh-rate switch makes the Shield stop and restart the activity while HDMI resyncs,
    // so a stop is not "the user left": pause, then carry on when we are visible again.
    override fun onStop() {
        super.onStop()
        commitScrub()
        report()
        resumeOnStart = player.playWhenReady
        player.pause()
    }

    override fun onStart() {
        super.onStart()
        if (resumeOnStart) { player.play(); resumeOnStart = false }
    }

    override fun onDestroy() {
        hdmiAudio?.unregister()
        audioRebuild?.cancel()
        loopJob?.cancel()
        player.release()
        DisplayModes.restore(this)
        super.onDestroy()
    }
}

/** Collects what the Shield is actually doing, for the stats panel. */
@UnstableApi
class StatsCollector : AnalyticsListener {
    private var videoDecoder: String? = null
    private var audioDecoder: String? = null
    private var videoFormat: Format? = null
    private var audioFormat: Format? = null
    private var audioOutput: String? = null
    private var dropped = 0
    private var bitrateEstimate = 0L
    /** Shown on the subtitle line when not 0. */
    var subDelayMs = 0L
    /** Shown on the audio line when not 0. */
    var audioDelayMs = 0L

    /** What ffprobe on the NAS found in the file: frame rate and HDR come from here (MKV tags are often missing). */
    private var probe: it.filmografo.tv.data.MediaInfo? = null

    fun reset(info: it.filmografo.tv.data.MediaInfo? = null) {
        videoDecoder = null; audioDecoder = null; videoFormat = null; audioFormat = null; audioOutput = null; dropped = 0
        probe = info
    }

    override fun onVideoDecoderInitialized(t: AnalyticsListener.EventTime, name: String, initMs: Long, durMs: Long) { videoDecoder = name }
    override fun onAudioDecoderInitialized(t: AnalyticsListener.EventTime, name: String, initMs: Long, durMs: Long) { audioDecoder = name }
    override fun onVideoInputFormatChanged(t: AnalyticsListener.EventTime, f: Format, e: DecoderReuseEvaluation?) { videoFormat = f }
    override fun onAudioInputFormatChanged(t: AnalyticsListener.EventTime, f: Format, e: DecoderReuseEvaluation?) { audioFormat = f }
    override fun onDroppedVideoFrames(t: AnalyticsListener.EventTime, count: Int, elapsedMs: Long) { dropped += count }
    override fun onBandwidthEstimate(t: AnalyticsListener.EventTime, loadMs: Int, bytes: Long, bitrate: Long) { bitrateEstimate = bitrate }
    override fun onAudioTrackInitialized(t: AnalyticsListener.EventTime, config: AudioSink.AudioTrackConfig) {
        // Bitstreamed audio goes through no decoder: don't keep showing the one of the previous track.
        if (config.encoding != C.ENCODING_PCM_16BIT && config.encoding != C.ENCODING_PCM_FLOAT &&
            config.encoding != C.ENCODING_PCM_24BIT && config.encoding != C.ENCODING_PCM_32BIT) audioDecoder = null
        audioOutput = when (config.encoding) {
            C.ENCODING_DOLBY_TRUEHD -> "Passthrough TrueHD (bitstream)"
            C.ENCODING_E_AC3_JOC -> "Passthrough DD+ Atmos (bitstream)"
            C.ENCODING_E_AC3 -> "Passthrough DD+ (bitstream)"
            C.ENCODING_AC3 -> "Passthrough Dolby Digital (bitstream)"
            C.ENCODING_DTS_HD -> "Passthrough DTS-HD (bitstream)"
            C.ENCODING_DTS_UHD_P2 -> "Passthrough DTS:X (bitstream)"
            C.ENCODING_DTS -> "Passthrough DTS (bitstream)"
            else -> Lang.s.pcmOutput(Integer.bitCount(config.channelConfig), config.sampleRate / 1000)
        }
    }

    fun lines(player: Player): List<Pair<String, String>> {
        val v = videoFormat
        val a = audioFormat
        val pv = probe?.video
        val hdr = pv?.hdr?.filter { it != "DV" }?.joinToString(" ")?.ifEmpty { null } ?: when (v?.colorInfo?.colorTransfer) {
            C.COLOR_TRANSFER_ST2084 -> "HDR10"; C.COLOR_TRANSFER_HLG -> "HLG"; else -> "SDR"
        }
        val playingDv = v?.sampleMimeType == MimeTypes.VIDEO_DOLBY_VISION && videoDecoder?.contains("DOVI", true) != false
        val str = Lang.s
        val gamut = when {
            playingDv -> str.dvPlaying(v?.codecs ?: "", hdr)
            pv?.dv != null -> str.dvBaseLayer(hdr, pv.dv.profile)
            else -> hdr
        }
        val fps = pv?.fps ?: v?.frameRate?.toDouble()?.takeIf { it > 0 }
        val buffered = (player.bufferedPosition - player.currentPosition).coerceAtLeast(0) / 1000
        return listOfNotNull(
            "Video" to (v?.let { "${it.codecs ?: it.sampleMimeType} · ${it.width}×${it.height} · ${fps?.let { f -> String.format(Lang.locale, "%.3f fps", f) } ?: "?"}" } ?: "–"),
            str.statRange to gamut,
            str.statVideoDecoder to (videoDecoder ?: "–"),
            "Audio" to (a?.let { listOfNotNull(it.sampleMimeType, "${it.channelCount} ch", it.language ?: "?", it.label,
                audioDelayMs.takeIf { d -> d != 0L }?.let { d -> str.statDelay(formatAudioDelay(d)) }).joinToString(" · ") } ?: "–"),
            str.statAudioOutput to (audioOutput ?: "–"),
            audioDecoder?.let { str.statAudioDecoder to it },
            str.subtitles to (TrackRules.selected(player.currentTracks).second?.let { t ->
                listOfNotNull(t.language, t.label, t.sampleMimeType?.substringAfter('/'),
                    subDelayMs.takeIf { it != 0L }?.let { str.statDelay(formatSubDelay(it)) }).joinToString(" · ")
            } ?: str.noneLower),
            "Buffer" to str.statBuffer(buffered, bitrateEstimate / 1_000_000),
            str.statDroppedFrames to dropped.toString(),
            str.statSource to str.sourceOriginal,
        )
    }
}
