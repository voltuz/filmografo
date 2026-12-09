package it.filmografo.tv.player

import android.app.Activity
import android.hardware.display.DisplayManager
import android.os.Handler
import android.os.Looper
import android.view.Display
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Switches the HDMI output refresh rate to match the film (23.976 → 23.976 Hz, 25 → 50 Hz…),
 * keeping the current resolution. Avoids the judder of showing 24p on a 60 Hz signal.
 */
object DisplayModes {

    fun bestMode(display: Display, fps: Double): Display.Mode? {
        val current = display.mode
        val sameRes = display.supportedModes.filter {
            it.physicalWidth == current.physicalWidth && it.physicalHeight == current.physicalHeight
        }
        // Refresh rates that are an exact multiple of the frame rate (1× preferred, then 2×…).
        // 23.976 vs 24 differ by 0.1%: the tolerance must stay well below that.
        val matches = sameRes.mapNotNull { m ->
            val ratio = m.refreshRate / fps
            val k = ratio.roundToInt()
            val err = abs(ratio - k) / k
            if (k >= 1 && err < 0.0003) Triple(k, err, m) else null
        }
        return matches.minWithOrNull(compareBy({ it.first }, { it.second }))?.third
    }

    /** Requests the mode and waits (max 4 s) for the TV to resync. Returns true if a switch happened. */
    suspend fun switchTo(activity: Activity, fps: Double?): Boolean {
        if (fps == null || fps <= 0) return false
        val display = activity.display ?: return false
        val target = bestMode(display, fps) ?: return false
        if (target.modeId == display.mode.modeId) return false
        val dm = activity.getSystemService(DisplayManager::class.java)
        withTimeoutOrNull(4000) {
            suspendCancellableCoroutine { cont ->
                val listener = object : DisplayManager.DisplayListener {
                    override fun onDisplayChanged(id: Int) {
                        if (id == display.displayId && display.mode.modeId == target.modeId && cont.isActive) {
                            dm.unregisterDisplayListener(this)
                            cont.resume(Unit)
                        }
                    }
                    override fun onDisplayAdded(id: Int) {}
                    override fun onDisplayRemoved(id: Int) {}
                }
                dm.registerDisplayListener(listener, Handler(Looper.getMainLooper()))
                cont.invokeOnCancellation { dm.unregisterDisplayListener(listener) }
                activity.window.attributes = activity.window.attributes.apply { preferredDisplayModeId = target.modeId }
            }
        }
        return true
    }

    fun restore(activity: Activity) {
        activity.window.attributes = activity.window.attributes.apply { preferredDisplayModeId = 0 }
    }
}
