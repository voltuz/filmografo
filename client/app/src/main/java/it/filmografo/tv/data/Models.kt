package it.filmografo.tv.data

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class Card(
    val id: Long,
    val type: String,
    val title: String,
    @SerialName("original_title") val originalTitle: String? = null,
    val year: Int? = null,
    val poster: String? = null,
    val backdrop: String? = null,
    val still: String? = null,
    val badges: List<String> = emptyList(),
    val progress: Float = 0f,
    @SerialName("position_ms") val positionMs: Long = 0,
    val watched: Boolean = false,
    // episodes
    val season: Int? = null,
    val episode: Int? = null,
    @SerialName("show_id") val showId: Long? = null,
    @SerialName("show_title") val showTitle: String? = null,
    val overview: String? = null,
    @SerialName("runtime_min") val runtimeMin: Int? = null,
    val genres: List<String> = emptyList(),
    // shows
    @SerialName("episode_count") val episodeCount: Int? = null,
    @SerialName("watched_count") val watchedCount: Int? = null,
) {
    val isEpisode get() = type == "episode"
    val isShow get() = type == "show"
    val episodeCode get() = if (season != null && episode != null) "S%02dE%02d".format(season, episode) else ""
}

@Serializable
data class HomeRow(val id: String, val title: String, val kind: String, val items: List<Card>)

@Serializable
data class Home(val rows: List<HomeRow>)

@Serializable
data class CastMember(val id: Long? = null, val name: String? = null, val character: String? = null,
                      val profile: String? = null)

/** Director, Screenplay, Writer, Director of Photography (films) or Creator (series), as TMDB names the jobs. */
@Serializable
data class CrewMember(val id: Long? = null, val name: String? = null, val job: String? = null, val profile: String? = null)

@Serializable
data class PersonSection(val role: String, val title: String, val items: List<Card> = emptyList())

@Serializable
data class Person(val name: String, val profile: String? = null, val sections: List<PersonSection> = emptyList())

@Serializable
data class Resume(
    @SerialName("position_ms") val positionMs: Long = 0,
    @SerialName("file_id") val fileId: Long? = null,
    val audio: String? = null,
    val sub: String? = null,
)

@Serializable
data class DvInfo(val profile: Int? = null, val level: Int? = null, val el: Boolean = false)

@Serializable
data class VideoInfo(
    val codec: String? = null,
    val width: Int? = null,
    val height: Int? = null,
    @SerialName("bit_depth") val bitDepth: Int? = null,
    val fps: Double? = null,
    val hdr: List<String> = emptyList(),
    val dv: DvInfo? = null,
)

@Serializable
data class AudioInfo(
    val index: Int? = null,
    val codec: String? = null,
    val channels: Int? = null,
    val lang: String? = null,
    val title: String? = null,
    val label: String = "",
    val atmos: Boolean = false,
    val commentary: Boolean = false,
)

@Serializable
data class SubInfo(
    val index: Int? = null,
    val format: String = "",
    val lang: String? = null,
    val title: String? = null,
    val forced: Boolean = false,
    val sdh: Boolean = false,
)

@Serializable
data class Chapter(@SerialName("start_ms") val startMs: Long, val title: String? = null)

@Serializable
data class MediaInfo(
    val container: String? = null,
    @SerialName("duration_ms") val durationMs: Long = 0,
    val bitrate: Long? = null,
    val video: VideoInfo? = null,
    val audio: List<AudioInfo> = emptyList(),
    val subs: List<SubInfo> = emptyList(),
    val chapters: List<Chapter> = emptyList(),
    val badges: List<String> = emptyList(),
)

@Serializable
data class ExternalSub(
    val id: Long,
    val lang: String? = null,
    val forced: Boolean = false,
    val sdh: Boolean = false,
    val codec: String,
    val url: String,
    /** "sidecar" (next to the video on the NAS), "download" (from [provider]) or "upload" (from the panel). */
    val source: String = "sidecar",
    val provider: String? = null,
    val label: String? = null,
)

/** One subtitle found online (GET /api/files/{id}/subs/search). */
@Serializable
data class SubResult(
    val provider: String,
    @SerialName("provider_name") val providerName: String = "",
    val ref: String,
    val lang: String? = null,
    val name: String = "",
    val downloads: Int = 0,
    val sdh: Boolean = false,
    val forced: Boolean = false,
    /** Made for this exact file: the timing matches for sure. */
    @SerialName("hash_match") val hashMatch: Boolean = false,
    val ai: Boolean = false,
)

@Serializable
data class SubSearchError(val provider: String = "", val message: String = "")

@Serializable
data class SubSearch(val results: List<SubResult> = emptyList(), val errors: List<SubSearchError> = emptyList())

@Serializable
data class SubDownloadBody(
    val provider: String,
    val ref: String,
    val lang: String? = null,
    val forced: Boolean = false,
    val sdh: Boolean = false,
    val label: String? = null,
)

@Serializable
data class SubDownload(val sub: ExternalSub, val remaining: Int? = null)

@Serializable
data class MediaFile(
    val id: Long,
    val name: String,
    val size: Long,
    val url: String,
    val edition: String? = null,
    val label: String = "",
    val info: MediaInfo = MediaInfo(),
    @SerialName("external_subs") val externalSubs: List<ExternalSub> = emptyList(),
)

@Serializable
data class Season(
    val season: Int,
    val title: String,
    @SerialName("episode_count") val episodeCount: Int,
    @SerialName("watched_count") val watchedCount: Int,
)

@Serializable
data class Detail(
    val id: Long,
    val type: String,
    val title: String,
    @SerialName("original_title") val originalTitle: String? = null,
    val year: Int? = null,
    val poster: String? = null,
    val backdrop: String? = null,
    val still: String? = null,
    val badges: List<String> = emptyList(),
    val watched: Boolean = false,
    val overview: String? = null,
    val tagline: String? = null,
    val genres: List<String> = emptyList(),
    val directors: List<String> = emptyList(),
    val cast: List<CastMember> = emptyList(),
    val crew: List<CrewMember> = emptyList(),
    val collection: String? = null,
    val rating: Double? = null,
    @SerialName("runtime_min") val runtimeMin: Int? = null,
    @SerialName("air_date") val airDate: String? = null,
    val criterion: Boolean = false,
    @SerialName("original_language") val originalLanguage: String? = null,
    @SerialName("in_watchlist") val inWatchlist: Boolean = false,
    val resume: Resume? = null,
    val files: List<MediaFile> = emptyList(),
    // episode
    val season: Int? = null,
    val episode: Int? = null,
    @SerialName("show_id") val showId: Long? = null,
    @SerialName("show_title") val showTitle: String? = null,
    val next: Card? = null,
    // show
    val seasons: List<Season> = emptyList(),
    @SerialName("next_up") val nextUp: Card? = null,
    @SerialName("episode_count") val episodeCount: Int? = null,
    @SerialName("watched_count") val watchedCount: Int? = null,
    // film: how many bonus clips it has (button on its page)
    @SerialName("extras_count") val extrasCount: Int = 0,
    // bonus clip (type "extra", GET /api/extras/{id}): the film it belongs to
    @SerialName("parent_id") val parentId: Long? = null,
) {
    val isExtra get() = type == "extra"
}

/** One bonus clip in a film's list (GET /api/items/{id}/extras). */
@Serializable
data class ExtraCard(
    val id: Long,
    val title: String,
    @SerialName("duration_ms") val durationMs: Long = 0,
    val quality: String? = null,
    val badges: List<String> = emptyList(),
    val progress: Float = 0f,
    @SerialName("position_ms") val positionMs: Long = 0,
    val watched: Boolean = false,
)

/** A folder of a film's bonus content; [title] is null when the film has only one. */
@Serializable
data class ExtraSection(val title: String? = null, val items: List<ExtraCard> = emptyList())

@Serializable
data class Extras(
    @SerialName("item_id") val itemId: Long,
    val title: String,
    val year: Int? = null,
    val backdrop: String? = null,
    val poster: String? = null,
    val sections: List<ExtraSection> = emptyList(),
)

@Serializable
data class CollectionSummary(
    val id: String,
    val title: String,
    val kind: String,
    val count: Int,
    val posters: List<String?> = emptyList(),
)

@Serializable
data class UserList(val id: Long, val name: String, val count: Int = 0)

@Serializable
data class NextResponse(val next: Card? = null)

@Serializable
data class ProgressBody(
    @SerialName("position_ms") val positionMs: Long,
    @SerialName("duration_ms") val durationMs: Long,
    @SerialName("file_id") val fileId: Long? = null,
    val audio: String? = null,
    val sub: String? = null,
)

@Serializable
data class ProgressResult(val watched: Boolean = false)

@Serializable
data class WatchedBody(val watched: Boolean, val season: Int? = null)

@Serializable
data class ScanStatus(
    val running: Boolean = false,
    val phase: String = "",
    @SerialName("files_seen") val filesSeen: Int = 0,
    @SerialName("files_probed") val filesProbed: Int = 0,
    val errors: List<String> = emptyList(),
    @SerialName("scan_id") val scanId: Int = 0,
    @SerialName("new_movies") val newMovies: Int = 0,
    @SerialName("new_shows") val newShows: Int = 0,
    @SerialName("new_episodes") val newEpisodes: Int = 0,
)

@Serializable
data class ScanStarted(@SerialName("scan_id") val scanId: Int = 0)

// ---------------------------------------------------------------- connection test

@Serializable
data class SpeedStart(val id: String, val key: String, @SerialName("udp_port") val udpPort: Int? = null)

@Serializable
data class NetworkInfo(
    val type: String = "other",
    val rssi: Int? = null,
    @SerialName("link_mbps") val linkMbps: Int? = null,
    @SerialName("freq_mhz") val freqMhz: Int? = null,
    @SerialName("rx_mbps") val rxMbps: Int? = null,
    @SerialName("tx_mbps") val txMbps: Int? = null,
)

@Serializable
data class UdpRun(
    val sent: Int,
    val received: Int,
    @SerialName("rtts_ms") val rttsMs: List<Double>,
    val duplicates: Int = 0,
    val reordered: Int = 0,
)

@Serializable
data class SpeedFinish(
    val network: NetworkInfo? = null,
    @SerialName("ping_ms") val pingMs: List<Double> = emptyList(),
    @SerialName("ping_failed") val pingFailed: Int = 0,
    @SerialName("udp_idle") val udpIdle: UdpRun? = null,
    @SerialName("udp_loaded") val udpLoaded: UdpRun? = null,
    @SerialName("download_bins") val downloadBins: List<Long> = emptyList(),
    @SerialName("bin_ms") val binMs: Int = 250,
    @SerialName("upload_bytes") val uploadBytes: Long = 0,
    @SerialName("upload_seconds") val uploadSeconds: Double = 0.0,
)

@Serializable
data class UploadResult(val bytes: Long = 0, val seconds: Double = 0.0)

@Serializable
data class Latency(val min: Double = 0.0, val avg: Double = 0.0, val max: Double = 0.0, val jitter: Double = 0.0)

@Serializable
data class Finding(val level: String, val title: String, val detail: String = "")

@Serializable
data class Verdict(val level: String, val title: String)

@Serializable
data class DiskResult(val mbps: Double? = null, val file: String? = null)

@Serializable
data class SpeedReport(
    val id: String = "",
    val time: Double = 0.0,
    val client: String = "",
    val verdict: Verdict = Verdict("ok", ""),
    @SerialName("download_mbps") val downloadMbps: Double? = null,
    @SerialName("download_worst_mbps") val downloadWorstMbps: Double? = null,
    @SerialName("upload_mbps") val uploadMbps: Double? = null,
    val latency: Latency? = null,
    @SerialName("loaded_latency") val loadedLatency: Latency? = null,
    @SerialName("loss_pct") val lossPct: Double? = null,
    @SerialName("loss_loaded_pct") val lossLoadedPct: Double? = null,
    @SerialName("retrans_pct") val retransPct: Double? = null,
    val disk: DiskResult? = null,
    val network: NetworkInfo? = null,
    val findings: List<Finding> = emptyList(),
)
