package it.filmografo.tv.data

import android.content.Context
import android.content.SharedPreferences
import it.filmografo.tv.ui.Lang
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

class ApiException(val code: Int, message: String, val body: String = "") : IOException(message) {
    /** The server's own message (FastAPI's {"detail": "..."}), already in the app's language. */
    val detail: String? get() = runCatching {
        (Json.parseToJsonElement(body) as? kotlinx.serialization.json.JsonObject)?.get("detail")
            ?.let { (it as? kotlinx.serialization.json.JsonPrimitive)?.content }
    }.getOrNull()
}

/** User settings, stored on the Shield. */
class Prefs(context: Context) {
    private val sp: SharedPreferences = context.getSharedPreferences("filmografo", Context.MODE_PRIVATE)

    var serverUrl: String
        get() = sp.getString("server", DEFAULT_SERVER) ?: DEFAULT_SERVER
        set(v) = sp.edit().putString("server", v.trim().trimEnd('/')).apply()
    var token: String
        get() = sp.getString("token", "") ?: ""
        set(v) = sp.edit().putString("token", v.trim()).apply()
    val configured get() = sp.contains("token")
    fun clearToken() = sp.edit().remove("token").apply()

    /** Dolby Vision profile 7 discs: true = Dolby Vision, false = HDR10 base layer. */
    var dvProfile7: Boolean
        get() = sp.getBoolean("dv7", true)
        set(v) = sp.edit().putBoolean("dv7", v).apply()
    /** Switch the TV refresh rate to the film's frame rate (23.976 → 23.976 Hz). */
    var matchFrameRate: Boolean
        get() = sp.getBoolean("match_fps", true)
        set(v) = sp.edit().putBoolean("match_fps", v).apply()
    var subtitleScale: Float
        get() = sp.getFloat("sub_scale", 1f)
        set(v) = sp.edit().putFloat("sub_scale", v).apply()
    var theme: String
        get() = sp.getString("theme", "espresso") ?: "espresso"
        set(v) = sp.edit().putString("theme", v).apply()
    /** UI language: "it" or "en". */
    var language: String
        get() = sp.getString("lang", "it") ?: "it"
        set(v) = sp.edit().putString("lang", v).apply()
    var showStats: Boolean
        get() = sp.getBoolean("stats", false)
        set(v) = sp.edit().putBoolean("stats", v).apply()
    /** Seconds jumped by Left / the back button and by Right / the forward button in the player. */
    var skipBackS: Int
        get() = sp.getInt("skip_back", 10)
        set(v) = sp.edit().putInt("skip_back", v).apply()
    var skipForwardS: Int
        get() = sp.getInt("skip_fwd", 30)
        set(v) = sp.edit().putInt("skip_fwd", v).apply()
    /** Language of the online subtitle search (ISO 639-2, e.g. "fre"); "" = automatic (app language, then English). */
    var subSearchLang: String
        get() = sp.getString("sub_search_lang", "") ?: ""
        set(v) = sp.edit().putString("sub_search_lang", v).apply()

    /** The version whose update popup was answered "Later": it isn't shown again for that version. */
    var updateDismissed: String
        get() = sp.getString("update_dismissed", "") ?: ""
        set(v) = sp.edit().putString("update_dismissed", v).apply()

    /** The version whose install is waiting for "install unknown apps" to be allowed. Android kills the app when
     *  that switch changes, so this survives the restart and the update carries on as soon as the app is back. */
    var updateAwaitingPermission: String
        get() = sp.getString("update_awaiting_permission", "") ?: ""
        set(v) = sp.edit().putString("update_awaiting_permission", v).apply()

    /** Subtitle delay set in the player for one video file (ms, positive = later). 0 is not stored. */
    fun subDelayMs(fileId: Long): Long = sp.getLong("sub_delay_$fileId", 0L)
    fun setSubDelayMs(fileId: Long, ms: Long) {
        if (ms == 0L) sp.edit().remove("sub_delay_$fileId").apply()
        else sp.edit().putLong("sub_delay_$fileId", ms).apply()
    }

    /** Audio delay set in the player for one video file (ms, positive = audio later). 0 is not stored. */
    fun audioDelayMs(fileId: Long): Long = sp.getLong("audio_delay_$fileId", 0L)
    fun setAudioDelayMs(fileId: Long, ms: Long) {
        if (ms == 0L) sp.edit().remove("audio_delay_$fileId").apply()
        else sp.edit().putLong("audio_delay_$fileId", ms).apply()
    }

    /** Language of the audio track last picked by hand in the player (ISO 639-1, "en"); null = automatic. */
    var lastAudioLang: String?
        get() = sp.getString("last_audio_lang", null)
        set(v) = sp.edit().apply { if (v == null) remove("last_audio_lang") else putString("last_audio_lang", v) }.apply()
    /** Subtitles last picked by hand: "off", "en" or "en|forced"; null = automatic. */
    var lastSubChoice: String?
        get() = sp.getString("last_sub_choice", null)
        set(v) = sp.edit().apply { if (v == null) remove("last_sub_choice") else putString("last_sub_choice", v) }.apply()
    fun clearRememberedLanguages() = sp.edit().remove("last_audio_lang").remove("last_sub_choice").apply()

    companion object {
        /** No built-in address: it comes from the setup screen or from deploy/install-shield.sh. */
        const val DEFAULT_SERVER = ""
        /** Shown as a hint in the empty setup field. */
        const val SERVER_HINT = "http://192.168.1.10:8484"
    }
}

class Api(private val prefs: Prefs) {
    val json = Json { ignoreUnknownKeys = true; explicitNulls = false; coerceInputValues = true }

    /**
     * Shared by the API, the image loader and the player, so every request carries the token, and the app's
     * language as Accept-Language (the server answers with its own text, like row titles, in that language).
     */
    val http: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .addInterceptor { chain ->
            val req = chain.request()
            val ours = runCatching { req.url.host == prefs.serverUrl.toHttpUrl().host }.getOrDefault(false)
            val b = req.newBuilder()
            if (req.header("Accept-Language") == null) b.header("Accept-Language", Lang.code)
            if (ours && prefs.token.isNotEmpty() && req.header("Authorization") == null) {
                b.header("Authorization", "Bearer ${prefs.token}")
            }
            chain.proceed(b.build())
        }
        .build()

    /** Absolute URL for a server path like /api/img/poster/abc.jpg. */
    fun url(path: String?): String? = when {
        path == null -> null
        path.startsWith("http") -> path
        else -> prefs.serverUrl + path
    }

    private suspend fun call(method: String, path: String, body: RequestBody? = null): String =
        withContext(Dispatchers.IO) {
            val req = Request.Builder().url(prefs.serverUrl + path).method(method, body).build()
            http.newCall(req).execute().use { resp ->
                val text = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) throw ApiException(resp.code, "HTTP ${resp.code}: ${text.take(200)}", text)
                text
            }
        }

    private suspend inline fun <reified T> get(path: String): T = json.decodeFromString(call("GET", path))

    private fun jsonBody(s: String) = s.toRequestBody("application/json".toMediaType())
    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8").replace("+", "%20")

    suspend fun ping(): Boolean = runCatching { call("GET", "/api/lists"); true }.getOrElse { throw it }
    suspend fun home(): Home = get("/api/home")
    suspend fun movies(sort: String = "title", reverse: Boolean = false): List<Card> = get("/api/movies?sort=$sort&reverse=$reverse")
    suspend fun shows(sort: String = "title", reverse: Boolean = false): List<Card> = get("/api/shows?sort=$sort&reverse=$reverse")
    suspend fun item(id: Long): Detail = get("/api/items/$id")
    suspend fun season(showId: Long, season: Int): List<Card> = get("/api/shows/$showId/seasons/$season")
    suspend fun next(episodeId: Long): Card? = get<NextResponse>("/api/next/$episodeId").next
    suspend fun search(q: String): List<Card> = get("/api/search?q=${enc(q)}")
    suspend fun collections(): List<CollectionSummary> = get("/api/collections")
    suspend fun person(id: Long?, name: String): Person =
        get("/api/person?name=${enc(name)}" + (id?.let { "&id=$it" } ?: ""))
    suspend fun collection(id: String): List<Card> = get("/api/collections/${enc(id)}")
    suspend fun lists(): List<UserList> = get("/api/lists")
    suspend fun list(id: Long): List<Card> = get("/api/lists/$id")
    suspend fun createList(name: String): UserList =
        json.decodeFromString(call("POST", "/api/lists", jsonBody("""{"name":${json.encodeToString(kotlinx.serialization.serializer<String>(), name)}}""")))
    suspend fun deleteList(id: Long) { call("DELETE", "/api/lists/$id") }
    suspend fun addToList(listId: Long, itemId: Long) { call("PUT", "/api/lists/$listId/items/$itemId", jsonBody("{}")) }
    suspend fun removeFromList(listId: Long, itemId: Long) { call("DELETE", "/api/lists/$listId/items/$itemId") }

    suspend fun progress(itemId: Long, body: ProgressBody): ProgressResult =
        json.decodeFromString(call("PUT", "/api/progress/$itemId", jsonBody(json.encodeToString(ProgressBody.serializer(), body))))

    /** Resume point back to 0; takes the title (an episode: its series) out of "Continua a guardare". Server 1.5.2+. */
    suspend fun resetProgress(itemId: Long) { call("POST", "/api/progress/$itemId/reset", jsonBody("{}")) }

    suspend fun extras(itemId: Long): Extras = get("/api/items/$itemId/extras")
    /** A bonus clip, as a [Detail] of type "extra" with its one file. */
    suspend fun extra(id: Long): Detail = get("/api/extras/$id")
    suspend fun extraProgress(id: Long, body: ProgressBody): ProgressResult =
        json.decodeFromString(call("PUT", "/api/extras/$id/progress", jsonBody(json.encodeToString(ProgressBody.serializer(), body))))

    suspend fun setWatched(itemId: Long, watched: Boolean, season: Int? = null) {
        call("POST", "/api/watched/$itemId", jsonBody(json.encodeToString(WatchedBody.serializer(), WatchedBody(watched, season))))
    }

    /** Starts a library scan; returns the id of the scan that will cover this request. */
    suspend fun subSearch(fileId: Long, langs: String): SubSearch = get("/api/files/$fileId/subs/search?langs=${enc(langs)}")
    suspend fun subDownload(fileId: Long, body: SubDownloadBody): SubDownload = json.decodeFromString(SubDownload.serializer(),
        call("POST", "/api/files/$fileId/subs/download", jsonBody(json.encodeToString(SubDownloadBody.serializer(), body))))

    suspend fun scan(): Int = json.decodeFromString(ScanStarted.serializer(), call("POST", "/api/scan", jsonBody("{}"))).scanId
    suspend fun scanStatus(): ScanStatus = get("/api/scan")

    // ---------------------------------------------------------------- connection test (see SpeedTest.kt)
    suspend fun speedStart(device: String): SpeedStart = json.decodeFromString(SpeedStart.serializer(),
        call("POST", "/api/speedtest/start", jsonBody("""{"client":"shield","device":${json.encodeToString(kotlinx.serialization.serializer<String>(), device)}}""")))

    suspend fun speedPing() { call("GET", "/api/speedtest/ping") }

    /** Streams the test download, reporting every block as it arrives. */
    suspend fun speedDownload(id: String, seconds: Int, onBytes: (Int) -> Unit) = withContext(Dispatchers.IO) {
        val req = Request.Builder().url("${prefs.serverUrl}/api/speedtest/download?id=$id&seconds=$seconds")
            .header("Accept-Encoding", "identity").build()
        http.newBuilder().readTimeout(seconds + 15L, TimeUnit.SECONDS).build().newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) throw ApiException(resp.code, "HTTP ${resp.code}")
            val src = resp.body!!.byteStream()
            val buf = ByteArray(64 * 1024)
            while (true) {
                val n = src.read(buf)
                if (n < 0) break
                onBytes(n)
            }
        }
    }

    /** Sends random bytes for [seconds]; the server says how much arrived and how long it took. */
    suspend fun speedUpload(id: String, seconds: Double): UploadResult = withContext(Dispatchers.IO) {
        val chunk = ByteArray(256 * 1024).also { kotlin.random.Random.nextBytes(it) }
        val body = object : RequestBody() {
            override fun contentType() = "application/octet-stream".toMediaType()
            override fun writeTo(sink: okio.BufferedSink) {
                val end = System.nanoTime() + (seconds * 1e9).toLong()
                while (System.nanoTime() < end) sink.write(chunk)
            }
        }
        val req = Request.Builder().url("${prefs.serverUrl}/api/speedtest/upload?id=$id").post(body).build()
        http.newBuilder().writeTimeout(seconds.toLong() + 15, TimeUnit.SECONDS).build().newCall(req).execute().use { resp ->
            val text = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) throw ApiException(resp.code, "HTTP ${resp.code}")
            json.decodeFromString(UploadResult.serializer(), text)
        }
    }

    suspend fun speedDisk(id: String): DiskResult = get("/api/speedtest/disk?id=$id")

    suspend fun speedFinish(id: String, body: SpeedFinish): SpeedReport = json.decodeFromString(SpeedReport.serializer(),
        call("POST", "/api/speedtest/finish?id=$id", jsonBody(json.encodeToString(SpeedFinish.serializer(), body))))

    suspend fun speedHistory(): List<SpeedReport> = get("/api/speedtest/history?limit=10")

    companion object {
        const val WATCHLIST = 1L
    }
}
