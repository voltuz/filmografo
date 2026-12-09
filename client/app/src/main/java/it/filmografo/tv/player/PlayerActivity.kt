package it.filmografo.tv.player

import android.graphics.Color
import android.net.Uri
import android.os.Bundle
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
import it.filmografo.tv.data.ProgressBody
import it.filmografo.tv.ui.FilmografoTheme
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

/** State the Compose overlay (stats, Up Next, errors) reads. */
class PlayerUi {
    var title by mutableStateOf("")
    var loading by mutableStateOf(true)
    var error by mutableStateOf<String?>(null)
    var showStats by mutableStateOf(false)
    var stats by mutableStateOf<List<Pair<String, String>>>(emptyList())
    var upNext by mutableStateOf<Card?>(null)
    var countdown by mutableStateOf(0)
}

@UnstableApi
class PlayerActivity : ComponentActivity() {
    companion object {
        const val EXTRA_ITEM = "item"
        const val EXTRA_FILE = "file"
        const val EXTRA_FROM_START = "from_start"
        private const val UP_NEXT_SECONDS = 15
        private const val AUTO = "auto"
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

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        ui.showStats = Graph.prefs.showStats

        playerView = PlayerView(this).apply {
            useController = true
            controllerShowTimeoutMs = 4000
            controllerAutoShow = false
            setShowSubtitleButton(true)
            setShowNextButton(false)
            setShowPreviousButton(false)
            setShowShuffleButton(false)
            setShowVrButton(false)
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
            setContent { FilmografoTheme { PlayerOverlay(ui, onPlayNext = ::playNext, onCancelNext = ::cancelUpNext) } }
        }
        val root = FrameLayout(this)
        root.setBackgroundColor(Color.BLACK)
        val match = android.view.ViewGroup.LayoutParams.MATCH_PARENT
        root.addView(playerView as View, android.view.ViewGroup.LayoutParams(match, match))
        root.addView(overlay as View, android.view.ViewGroup.LayoutParams(match, match))
        setContentView(root)

        buildPlayer()
        val itemId = intent.getLongExtra(EXTRA_ITEM, -1)
        val fileId = intent.getLongExtra(EXTRA_FILE, -1).takeIf { it > 0 }
        lifecycleScope.launch { start(itemId, fileId, intent.getBooleanExtra(EXTRA_FROM_START, false)) }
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
        player = ExoPlayer.Builder(this, FilmografoRenderersFactory(this, Graph.prefs.dvProfile7))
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
        playerView.player = player
    }

    // ---------------------------------------------------------------- loading
    private suspend fun start(itemId: Long, fileId: Long?, fromStart: Boolean) {
        ui.loading = true; ui.error = null; ui.upNext = null
        val d = try { Graph.api.item(itemId) } catch (e: Exception) {
            ui.error = "Impossibile caricare il titolo: ${e.message}"; delay(4000); finish(); return
        }
        val f = d.files.firstOrNull { it.id == fileId } ?: d.files.firstOrNull { it.id == d.resume?.fileId } ?: d.files.firstOrNull()
        if (f == null) { ui.error = "Nessun file disponibile"; delay(3000); finish(); return }
        detail = d; file = f
        ui.title = if (d.type == "episode") "${d.showTitle ?: ""} · S%02dE%02d · ${d.title}".format(d.season ?: 0, d.episode ?: 0) else d.title
        audioPref = d.resume?.audio?.takeUnless { it == AUTO }; subPref = d.resume?.sub?.takeUnless { it == AUTO }
        tracksApplied = false
        upNextCancelled = false
        upNextAtMs = computeUpNextAt(d, f)
        stats.reset(f.info)

        if (Graph.prefs.matchFrameRate && DisplayModes.switchTo(this, f.info.video?.fps)) {
            delay(1500) // let the TV and the receiver re-lock before audio starts
        }

        val subs = f.externalSubs.mapNotNull { s ->
            val mime = when (s.codec) {
                "srt" -> MimeTypes.APPLICATION_SUBRIP; "ass", "ssa" -> MimeTypes.TEXT_SSA; "vtt" -> MimeTypes.TEXT_VTT
                else -> null
            } ?: return@mapNotNull null
            MediaItem.SubtitleConfiguration.Builder(Uri.parse(Graph.api.url(s.url)))
                .setMimeType(mime)
                .setLanguage(iso2(s.lang))
                .setLabel(listOfNotNull(langName(s.lang), if (s.forced) "forzati" else null,
                    if (s.sdh) "SDH" else null, "esterni").joinToString(" · "))
                .setSelectionFlags(if (s.forced) C.SELECTION_FLAG_FORCED else 0)
                .setId("ext-${s.id}")
                .build()
        }
        val item = MediaItem.Builder()
            .setUri(Graph.api.url(f.url))
            .setMediaId(d.id.toString())
            .setSubtitleConfigurations(subs)
            .build()
        val startMs = if (fromStart) 0L else d.resume?.positionMs ?: 0L
        player.setMediaItem(item, startMs)
        player.prepare()
        player.playWhenReady = true
        startLoop()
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
                delay(500)
                if (ui.showStats) ui.stats = stats.lines(player)
                if (player.isPlaying && System.currentTimeMillis() - lastReport > 10_000) {
                    report(); lastReport = System.currentTimeMillis()
                }
                val next = detail?.next
                if (next != null && !upNextCancelled && player.currentPosition >= upNextAtMs) {
                    if (ui.upNext == null) { ui.upNext = next; upNextStartedAt = System.currentTimeMillis() }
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

    private fun report(finished: Boolean = false) {
        val d = detail ?: return
        val f = file ?: return
        val dur = player.duration.takeIf { it != C.TIME_UNSET && it > 0 } ?: f.info.durationMs
        val pos = if (finished) dur else player.currentPosition
        if (dur <= 0) return
        val (audio, sub) = currentPrefs()
        val body = ProgressBody(pos, dur, f.id, audio, sub)
        reportScope.launch { runCatching { Graph.api.progress(d.id, body) } }
    }

    private fun playNext() {
        val next = detail?.next ?: return
        report(finished = true)
        upNextCancelled = true // stop the loop from firing again while the next episode loads
        ui.upNext = null
        playerView.requestFocus()
        lifecycleScope.launch { start(next.id, null, fromStart = false) }
    }

    private fun cancelUpNext() {
        upNextCancelled = true
        ui.upNext = null
        playerView.requestFocus()
    }

    // ---------------------------------------------------------------- player events
    private val listener = object : Player.Listener {
        override fun onTracksChanged(tracks: Tracks) {
            if (tracks.groups.isEmpty()) return
            if (!tracksApplied) {
                val autoAudio = TrackRules.chooseAudio(tracks, null, detail?.originalLanguage)
                val autoText = TrackRules.chooseText(tracks, autoAudio?.format, null)
                autoAudioKey = autoAudio?.let { TrackRules.audioKey(it.format) }
                autoTextKey = TrackRules.textKey(autoText?.format)
                val audio = TrackRules.chooseAudio(tracks, audioPref, detail?.originalLanguage)
                val text = TrackRules.chooseText(tracks, audio?.format, subPref)
                player.trackSelectionParameters = TrackRules.apply(player.trackSelectionParameters, audio, text)
                tracksApplied = true
            }
        }

        override fun onPlaybackStateChanged(state: Int) {
            if (state == Player.STATE_READY) ui.loading = false
            if (state == Player.STATE_ENDED) {
                if (detail?.next != null && !upNextCancelled) playNext()
                else { report(finished = true); finish() }
            }
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            if (!isPlaying && player.playbackState == Player.STATE_READY) report()
        }

        override fun onPlayerError(error: PlaybackException) {
            ui.loading = false
            ui.error = "Errore di riproduzione (${error.errorCodeName}).\n${error.cause?.message ?: error.message ?: ""}"
        }
    }

    // ---------------------------------------------------------------- remote control
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (ui.upNext != null) {
            if (event.keyCode == KeyEvent.KEYCODE_BACK && event.action == KeyEvent.ACTION_UP) { cancelUpNext(); return true }
            if (event.keyCode == KeyEvent.KEYCODE_BACK) return true
            return super.dispatchKeyEvent(event)
        }
        val controllerVisible = playerView.isControllerFullyVisible
        if (event.action == KeyEvent.ACTION_DOWN && !controllerVisible) {
            when (event.keyCode) {
                KeyEvent.KEYCODE_DPAD_LEFT -> { player.seekBack(); playerView.showController(); return true }
                KeyEvent.KEYCODE_DPAD_RIGHT -> { player.seekForward(); playerView.showController(); return true }
                KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_INFO -> {
                    ui.showStats = !ui.showStats; ui.stats = stats.lines(player); return true
                }
            }
        }
        if (event.keyCode == KeyEvent.KEYCODE_BACK && controllerVisible) {
            if (event.action == KeyEvent.ACTION_UP) playerView.hideController()
            return true
        }
        return playerView.dispatchKeyEvent(event) || super.dispatchKeyEvent(event)
    }

    private var resumeOnStart = false

    // A refresh-rate switch makes the Shield stop and restart the activity while HDMI resyncs,
    // so a stop is not "the user left": pause, then carry on when we are visible again.
    override fun onStop() {
        super.onStop()
        report()
        resumeOnStart = player.playWhenReady
        player.pause()
    }

    override fun onStart() {
        super.onStart()
        if (resumeOnStart) { player.play(); resumeOnStart = false }
    }

    override fun onDestroy() {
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
        audioOutput = when (config.encoding) {
            C.ENCODING_DOLBY_TRUEHD -> "Passthrough TrueHD (bitstream)"
            C.ENCODING_E_AC3_JOC -> "Passthrough DD+ Atmos (bitstream)"
            C.ENCODING_E_AC3 -> "Passthrough DD+ (bitstream)"
            C.ENCODING_AC3 -> "Passthrough Dolby Digital (bitstream)"
            C.ENCODING_DTS_HD -> "Passthrough DTS-HD (bitstream)"
            C.ENCODING_DTS_UHD_P2 -> "Passthrough DTS:X (bitstream)"
            C.ENCODING_DTS -> "Passthrough DTS (bitstream)"
            else -> "PCM ${config.channelConfig.let { Integer.bitCount(it) }} canali, ${config.sampleRate / 1000} kHz"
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
        val gamut = when {
            playingDv -> "Dolby Vision ${v?.codecs ?: ""} (livello base $hdr)"
            pv?.dv != null -> "$hdr (strato base del Dolby Vision P${pv.dv.profile})"
            else -> hdr
        }
        val fps = pv?.fps ?: v?.frameRate?.toDouble()?.takeIf { it > 0 }
        val buffered = (player.bufferedPosition - player.currentPosition).coerceAtLeast(0) / 1000
        return listOfNotNull(
            "Video" to (v?.let { "${it.codecs ?: it.sampleMimeType} · ${it.width}×${it.height} · ${fps?.let { f -> "%.3f fps".format(f) } ?: "?"}" } ?: "–"),
            "Gamma" to gamut,
            "Decoder video" to (videoDecoder ?: "–"),
            "Audio" to (a?.let { "${it.sampleMimeType} · ${it.channelCount} ch · ${it.language ?: "?"}" } ?: "–"),
            "Uscita audio" to (audioOutput ?: "–"),
            audioDecoder?.let { "Decoder audio" to it },
            "Sottotitoli" to (TrackRules.selected(player.currentTracks).second?.let { t ->
                listOfNotNull(t.language, t.label, t.sampleMimeType?.substringAfter('/')).joinToString(" · ")
            } ?: "nessuno"),
            "Buffer" to "$buffered s · ${bitrateEstimate / 1_000_000} Mb/s rete",
            "Fotogrammi persi" to dropped.toString(),
            "Sorgente" to "file originale dal NAS (nessuna ricodifica)",
        )
    }
}
