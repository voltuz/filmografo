package it.filmografo.tv.data

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.Uri
import android.provider.Settings
import it.filmografo.tv.BuildConfigCompat
import it.filmografo.tv.Graph
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.util.concurrent.TimeUnit

/** A release published on GitHub: its version (tag without the "v"), notes and the APK attached to it. */
data class Release(val version: String, val notes: String, val apkUrl: String, val size: Long)

sealed interface UpdateState {
    /** The release this state is about, if any (the gear dot shows while there is one). */
    val release: Release? get() = null

    data object Idle : UpdateState
    data object Checking : UpdateState
    data object UpToDate : UpdateState
    /** [needsPermission]: the last Update press found installs from Filmografo not allowed yet. */
    data class Available(override val release: Release, val needsPermission: Boolean = false) : UpdateState
    data class Downloading(override val release: Release, val progress: Float) : UpdateState
    data class Installing(override val release: Release) : UpdateState
    data class Failed(override val release: Release?, val message: String?) : UpdateState
}

/**
 * Updates the app from the latest GitHub release of the (public) repository. The requests go to GitHub with a
 * client of their own: no token, no server address, nothing about the user.
 */
object Updater {
    private const val LATEST = "https://api.github.com/repos/voltuz/filmografo/releases/latest"
    private const val CHECK_EVERY_MS = 6 * 60 * 60 * 1000L

    private val http = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .build()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val _state = MutableStateFlow<UpdateState>(UpdateState.Idle)
    val state: StateFlow<UpdateState> = _state.asStateFlow()
    private var lastCheck = 0L

    private val busy get() = _state.value.let {
        it is UpdateState.Checking || it is UpdateState.Downloading || it is UpdateState.Installing
    }

    /** Called whenever the app comes to the front: checks at most every 6 h (a failed check is retried at the
     *  next resume), and carries on with an update that was waiting for the "install apps" permission. */
    fun onResume(context: Context) {
        val s = _state.value
        if (s is UpdateState.Available && s.needsPermission && context.packageManager.canRequestPackageInstalls()) {
            install(context, s.release)
            return
        }
        check(force = false, context)
    }

    /** [force]: asked for in Settings, so it always runs and shows its errors. */
    fun check(force: Boolean, context: Context? = null) {
        if (busy) return
        val now = System.currentTimeMillis()
        if (!force && now - lastCheck < CHECK_EVERY_MS) return
        lastCheck = now
        val before = _state.value
        if (force) _state.value = UpdateState.Checking
        scope.launch {
            _state.value = try {
                val latest = withContext(Dispatchers.IO) { fetchLatest() }
                if (latest != null && isNewer(latest.version, BuildConfigCompat.VERSION)) UpdateState.Available(latest)
                else UpdateState.UpToDate
            } catch (e: Exception) {
                if (!force) lastCheck = 0L // e.g. the network is still waking up with the Shield: try again next time
                if (force) UpdateState.Failed(null, e.message) else before
            }
            resumeAfterPermission(context)
        }
    }

    /** The app was restarted by the "install unknown apps" switch in the middle of an update: carry on. */
    private fun resumeAfterPermission(context: Context?) {
        val s = _state.value as? UpdateState.Available ?: return
        val prefs = Graph.prefs
        if (prefs.updateAwaitingPermission != s.release.version || context == null) return
        prefs.updateAwaitingPermission = ""
        if (context.packageManager.canRequestPackageInstalls()) install(context, s.release)
        else _state.value = s.copy(needsPermission = true)
    }

    private fun fetchLatest(): Release? {
        val req = Request.Builder().url(LATEST).header("Accept", "application/vnd.github+json").build()
        http.newCall(req).execute().use { r ->
            if (!r.isSuccessful) throw IOException("GitHub HTTP ${r.code}")
            val o = Json.parseToJsonElement(r.body!!.string()).jsonObject
            val tag = o["tag_name"]?.jsonPrimitive?.contentOrNull ?: return null
            val apk = o["assets"]?.jsonArray?.map { it.jsonObject }
                ?.firstOrNull { it["name"]?.jsonPrimitive?.contentOrNull?.endsWith(".apk") == true } ?: return null
            return Release(
                version = tag.removePrefix("v"),
                notes = o["body"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                apkUrl = apk["browser_download_url"]?.jsonPrimitive?.contentOrNull ?: return null,
                size = apk["size"]?.jsonPrimitive?.longOrNull ?: -1L,
            )
        }
    }

    /** Numeric comparison, so 1.10.0 is newer than 1.9.0. */
    fun isNewer(candidate: String, current: String): Boolean {
        fun parts(v: String) = v.substringBefore('-').split('.').map { it.toIntOrNull() ?: 0 }
        val a = parts(candidate); val b = parts(current)
        for (i in 0 until maxOf(a.size, b.size)) {
            val x = a.getOrElse(i) { 0 }; val y = b.getOrElse(i) { 0 }
            if (x != y) return x > y
        }
        return false
    }

    /**
     * Downloads [release]'s APK straight into a PackageInstaller session and commits it; Android then asks for
     * confirmation and replaces the app. Needs "install unknown apps" allowed for Filmografo: without it, opens
     * that switch and carries on by itself when the app comes back to the front with it on (see [onResume]).
     */
    fun install(context: Context, release: Release) {
        if (_state.value is UpdateState.Downloading || _state.value is UpdateState.Installing) return
        val app = context.applicationContext
        if (!app.packageManager.canRequestPackageInstalls()) {
            _state.value = UpdateState.Available(release, needsPermission = true)
            Graph.prefs.updateAwaitingPermission = release.version
            // Turning the switch on makes Android close Filmografo; reopened, it carries on (resumeAfterPermission).
            runCatching {
                context.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${app.packageName}"))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
            return
        }
        _state.value = UpdateState.Downloading(release, 0f)
        scope.launch {
            val installer = app.packageManager.packageInstaller
            var sessionId = -1
            try {
                withContext(Dispatchers.IO) {
                    val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
                        setAppPackageName(app.packageName)
                        if (release.size > 0) setSize(release.size)
                    }
                    sessionId = installer.createSession(params)
                    installer.openSession(sessionId).use { session ->
                        http.newCall(Request.Builder().url(release.apkUrl).build()).execute().use { r ->
                            if (!r.isSuccessful) throw IOException("HTTP ${r.code}")
                            val body = r.body ?: throw IOException("empty download")
                            val total = body.contentLength().takeIf { it > 0 } ?: release.size
                            session.openWrite("filmografo.apk", 0, total).use { out ->
                                body.byteStream().use { input ->
                                    val buf = ByteArray(64 * 1024)
                                    var done = 0L
                                    var shown = -1
                                    while (true) {
                                        val n = input.read(buf)
                                        if (n < 0) break
                                        out.write(buf, 0, n)
                                        done += n
                                        val pct = if (total > 0) (done * 100 / total).toInt() else 0
                                        if (pct != shown) { shown = pct; _state.value = UpdateState.Downloading(release, pct / 100f) }
                                    }
                                }
                                session.fsync(out)
                            }
                        }
                        _state.value = UpdateState.Installing(release)
                        pending = release
                        val pi = PendingIntent.getBroadcast(app, sessionId, Intent(app, UpdateReceiver::class.java),
                            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE)
                        session.commit(pi.intentSender)
                    }
                }
            } catch (e: Exception) {
                if (sessionId >= 0) runCatching { installer.abandonSession(sessionId) }
                _state.value = UpdateState.Failed(release, e.message)
            }
        }
    }

    /** The release being installed, so a cancelled confirmation can offer it again. */
    private var pending: Release? = null

    internal fun onCancelled() {
        _state.value = pending?.let { UpdateState.Available(it) } ?: UpdateState.Idle
    }

    internal fun onFailed(message: String?) {
        _state.value = UpdateState.Failed(pending, message)
    }
}

/** Receives the install session's status: asks the user to confirm, or reports a cancel or a failure. */
class UpdateReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                @Suppress("DEPRECATION")
                val confirm = intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT) ?: return
                context.startActivity(confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
            PackageInstaller.STATUS_SUCCESS -> Unit // Android replaces the app and restarts it
            PackageInstaller.STATUS_FAILURE_ABORTED -> Updater.onCancelled()
            else -> Updater.onFailed(intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE))
        }
    }
}
