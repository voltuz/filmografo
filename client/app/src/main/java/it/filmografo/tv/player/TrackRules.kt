package it.filmografo.tv.player

import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.TrackGroup
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.TrackSelectionParameters
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import it.filmografo.tv.ui.Lang

/**
 * Default audio/subtitle choice (original language, subtitles in the app's language, [Lang.code]):
 *  - Audio: the film's original language (from TMDB; else the disc's default/first track), in the
 *    best quality available (Atmos/lossless/most channels). Commentary never wins.
 *  - Subtitles: with audio already in the app's language, only *forced* subs in that language; otherwise
 *    full subs in that language. With Italian as the app's language and no Italian subs, English subs
 *    when the audio is not English; with English there is no further fallback. Else none.
 *  - A choice the user made earlier for this title (saved on the server) always wins.
 *  - Next comes the language last picked by hand in the player, on any title (kept on the Shield): audio in
 *    that language, subtitles in that language (or off, if subtitles were last turned off). A title without a
 *    track in that language falls back to the rules above.
 */
@UnstableApi
object TrackRules {
    data class Pick(val group: TrackGroup, val index: Int) {
        val format: Format get() = group.getFormat(index)
    }

    fun lang(f: Format): String? = f.language?.lowercase()?.substringBefore('-')?.let {
        when (it) { "ita" -> "it"; "eng" -> "en"; "fre", "fra" -> "fr"; "ger", "deu" -> "de"; "jpn" -> "ja"; else -> it }
    }

    private fun isCommentary(f: Format) =
        (f.roleFlags and C.ROLE_FLAG_COMMENTARY) != 0 || f.label?.contains("comment", ignoreCase = true) == true

    private fun isForced(f: Format) =
        (f.selectionFlags and C.SELECTION_FLAG_FORCED) != 0 || f.label?.contains("forced", ignoreCase = true) == true ||
            f.label?.contains("forzat", ignoreCase = true) == true

    private fun isSdh(f: Format) =
        (f.roleFlags and (C.ROLE_FLAG_DESCRIBES_MUSIC_AND_SOUND or C.ROLE_FLAG_TRANSCRIBES_DIALOG)) != 0 ||
            f.label?.contains("sdh", ignoreCase = true) == true

    fun audioQuality(f: Format): Int {
        val m = f.sampleMimeType
        val codec = when {
            m == MimeTypes.AUDIO_TRUEHD -> 60
            m == MimeTypes.AUDIO_DTS_X -> 60
            m == MimeTypes.AUDIO_DTS_HD -> 55
            m == MimeTypes.AUDIO_FLAC || m == MimeTypes.AUDIO_RAW || m == MimeTypes.AUDIO_ALAC -> 50
            m == MimeTypes.AUDIO_E_AC3_JOC -> 45
            m == MimeTypes.AUDIO_E_AC3 -> 35
            m == MimeTypes.AUDIO_DTS -> 30
            m == MimeTypes.AUDIO_AC3 -> 25
            else -> 10
        }
        return codec + f.channelCount.coerceAtLeast(0)
    }

    /**
     * A track's position in the file. Media3 lists tracks renderer by renderer (a DTS-HD track decoded by
     * FFmpeg comes after the Dolby tracks), but names each group of the file after its index there ("3", or
     * "0:3" when side-loaded subtitles are merged in). Side-loaded subtitles go last, in the order they came.
     */
    fun fileOrder(g: Tracks.Group): Int =
        if (g.getTrackFormat(0).id?.contains("ext-") == true) Int.MAX_VALUE
        else g.mediaTrackGroup.id.substringAfterLast(':').toIntOrNull() ?: Int.MAX_VALUE

    /** Playable tracks of [type], in file order. */
    fun picks(tracks: Tracks, type: Int): List<Pick> =
        tracks.groups.filter { it.type == type }.sortedBy { fileOrder(it) }.flatMap { g ->
            (0 until g.length).filter { g.isTrackSupported(it, true) }.map { Pick(g.mediaTrackGroup, it) }
        }

    /** What a hand-picked subtitle choice remembers for the next titles: "off", "en" or "en|forced". */
    fun subChoice(f: Format?): String? = when {
        f == null -> "off"
        else -> lang(f)?.let { if (isForced(f)) "$it|forced" else it }
    }

    fun audioKey(f: Format) = "${lang(f)}|${f.sampleMimeType}|${f.channelCount}"
    fun textKey(f: Format?) = if (f == null) "off" else "${lang(f)}|${if (isForced(f)) 1 else 0}|${f.sampleMimeType}"

    /** [originalLanguage]: ISO 639-1 from TMDB ("en", "ko"…), so a disc that lists a German dub first still plays English. */
    /** [remembered]: the audio language last picked by hand on any title (ISO 639-1), see [subChoice]. */
    fun chooseAudio(tracks: Tracks, saved: String?, originalLanguage: String? = null, remembered: String? = null): Pick? {
        val all = picks(tracks, C.TRACK_TYPE_AUDIO)
        if (all.isEmpty()) return null
        saved?.let { key -> all.firstOrNull { audioKey(it.format) == key }?.let { return it } }
        val main = all.filterNot { isCommentary(it.format) }.ifEmpty { all }
        remembered?.let { r -> main.filter { lang(it.format) == r }.maxByOrNull { audioQuality(it.format) }?.let { return it } }
        val byOriginal = originalLanguage?.let { o -> main.filter { lang(it.format) == o } }.orEmpty()
        if (byOriginal.isNotEmpty()) return byOriginal.maxBy { audioQuality(it.format) }
        val original = main.firstOrNull { (it.format.selectionFlags and C.SELECTION_FLAG_DEFAULT) != 0 } ?: main.first()
        val sameLang = main.filter { lang(it.format) == lang(original.format) }
        return sameLang.maxBy { audioQuality(it.format) }
    }

    /**
     * Returns null for "no subtitles". [remembered]: the subtitles last picked by hand on any title, as
     * [subChoice] gives it ("off", "en", "en|forced"). [appLanguage]: the app's language ("it" or "en").
     */
    fun chooseText(tracks: Tracks, audio: Format?, saved: String?, remembered: String? = null,
                   appLanguage: String = Lang.code): Pick? {
        val all = picks(tracks, C.TRACK_TYPE_TEXT)
        if (saved != null) {
            if (saved == "off") return null
            all.firstOrNull { textKey(it.format) == saved }?.let { return it }
        }
        fun best(language: String) = all.filter { lang(it.format) == language && !isForced(it.format) }
            .sortedBy { if (isSdh(it.format)) 1 else 0 }.firstOrNull()
        if (remembered != null) {
            if (remembered == "off") return null
            val language = remembered.substringBefore('|')
            val pick = if (remembered.endsWith("|forced")) all.firstOrNull { lang(it.format) == language && isForced(it.format) }
                else best(language)
            if (pick != null) return pick
        }
        val audioLang = audio?.let { lang(it) }
        val preferred = appLanguage  // "it" or "en", the same 2-letter form lang() returns
        return when {
            audioLang == preferred -> all.firstOrNull { lang(it.format) == preferred && isForced(it.format) }
            else -> best(preferred) ?: if (preferred == "it" && audioLang != "en") best("en") else null
        }
    }

    fun apply(params: TrackSelectionParameters, audio: Pick?, text: Pick?): TrackSelectionParameters {
        val b = params.buildUpon()
        audio?.let { b.setOverrideForType(TrackSelectionOverride(it.group, it.index)) }
        if (text == null) {
            b.clearOverridesOfType(C.TRACK_TYPE_TEXT).setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
        } else {
            b.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false).setOverrideForType(TrackSelectionOverride(text.group, text.index))
        }
        return b.build()
    }

    /** The currently playing audio and text formats (null text = subtitles off). */
    fun selected(tracks: Tracks): Pair<Format?, Format?> {
        fun sel(type: Int) = tracks.groups.filter { it.type == type }.firstNotNullOfOrNull { g ->
            (0 until g.length).firstOrNull { g.isTrackSelected(it) }?.let { g.getTrackFormat(it) }
        }
        return sel(C.TRACK_TYPE_AUDIO) to sel(C.TRACK_TYPE_TEXT)
    }
}
