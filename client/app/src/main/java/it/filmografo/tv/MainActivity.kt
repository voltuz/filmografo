package it.filmografo.tv

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import it.filmografo.tv.ui.App

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // One-time provisioning from the PC (adb shell am start … --es fg_token …), so the long
        // token never has to be typed with the remote. Ignored once the app is configured.
        if (!Graph.prefs.configured) {
            intent.getStringExtra("fg_server")?.let { Graph.prefs.serverUrl = it }
            intent.getStringExtra("fg_token")?.let { Graph.prefs.token = it }
        }
        setContent { App() }
        handlePlayIntent(intent)
    }

    override fun onResume() {
        super.onResume()
        it.filmografo.tv.data.Updater.onResume(this)
    }

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        handlePlayIntent(intent)
    }

    /** `adb shell am start … --el fg_play <itemId>`: start a title directly (used for testing from the PC). */
    private fun handlePlayIntent(intent: android.content.Intent?) {
        val extra = intent?.getLongExtra("fg_extra", -1L) ?: -1L  // `--el fg_extra <id>`: a bonus clip
        if (extra > 0 && Graph.prefs.configured) {
            startActivity(android.content.Intent(this, it.filmografo.tv.player.PlayerActivity::class.java).apply {
                putExtra(it.filmografo.tv.player.PlayerActivity.EXTRA_BONUS, extra)
                putExtra(it.filmografo.tv.player.PlayerActivity.EXTRA_FROM_START, intent?.getBooleanExtra("fg_from_start", false) ?: false)
            })
            return
        }
        val id = intent?.getLongExtra("fg_play", -1L) ?: -1L
        if (id <= 0 || !Graph.prefs.configured) return
        startActivity(android.content.Intent(this, it.filmografo.tv.player.PlayerActivity::class.java).apply {
            putExtra(it.filmografo.tv.player.PlayerActivity.EXTRA_ITEM, id)
            intent?.getLongExtra("fg_file", -1L)?.takeIf { f -> f > 0 }?.let { f -> putExtra(it.filmografo.tv.player.PlayerActivity.EXTRA_FILE, f) }
            putExtra(it.filmografo.tv.player.PlayerActivity.EXTRA_FROM_START, intent?.getBooleanExtra("fg_from_start", false) ?: false)
        })
    }
}
