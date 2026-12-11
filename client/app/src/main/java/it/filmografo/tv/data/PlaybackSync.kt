package it.filmografo.tv.data

import kotlinx.coroutines.Job
import kotlinx.coroutines.withTimeoutOrNull

/**
 * The player's last progress report, sent as it closes. Screens behind it reload as soon as they come back
 * (before the player has even stopped), so they wait for that report first: otherwise a film just finished
 * would still sit in "Continua a guardare", not marked Visto.
 */
object PlaybackSync {
    @Volatile private var pending: Job? = null

    fun track(job: Job) { pending = job }

    /** Waits for the last report to reach the server, at most 3 s, so a server that doesn't answer blocks nothing. */
    suspend fun settle() {
        val job = pending ?: return
        withTimeoutOrNull(3000) { job.join() }
        if (pending === job && job.isCompleted) pending = null
    }
}
