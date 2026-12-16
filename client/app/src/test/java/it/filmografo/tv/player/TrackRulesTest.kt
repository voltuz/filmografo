package it.filmografo.tv.player

import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.TrackGroup
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

@UnstableApi
class TrackRulesTest {
    private fun audio(lang: String, mime: String = MimeTypes.AUDIO_AC3, ch: Int = 6, label: String? = null, default: Boolean = false) =
        Format.Builder().setSampleMimeType(mime).setLanguage(lang).setChannelCount(ch).setLabel(label)
            .setSelectionFlags(if (default) C.SELECTION_FLAG_DEFAULT else 0).build()

    private fun sub(lang: String, forced: Boolean = false, sdh: Boolean = false) =
        Format.Builder().setSampleMimeType(MimeTypes.APPLICATION_PGS).setLanguage(lang)
            .setLabel(if (sdh) "SDH" else null)
            .setSelectionFlags(if (forced) C.SELECTION_FLAG_FORCED else 0).build()

    /** One group per track, ids in file order, all playable. */
    private fun tracks(vararg formats: Format) = Tracks(formats.mapIndexed { i, f ->
        Tracks.Group(TrackGroup(i.toString(), f), false, intArrayOf(C.FORMAT_HANDLED), booleanArrayOf(false))
    })

    private val film = tracks(
        audio("eng", MimeTypes.AUDIO_TRUEHD, 8, default = true),
        audio("ita", MimeTypes.AUDIO_AC3, 6),
        audio("ita", MimeTypes.AUDIO_E_AC3, 6),
        audio("eng", MimeTypes.AUDIO_AC3, 2, label = "Commentary"),
        sub("ita", forced = true),
        sub("ita"),
        sub("eng", sdh = true),
        sub("eng"),
        sub("eng", forced = true),
    )

    private fun lang(p: TrackRules.Pick?) = p?.let { TrackRules.lang(it.format) }

    @Test fun originalLanguageWithoutMemory() {
        val a = TrackRules.chooseAudio(film, null, "en", null)
        assertEquals(MimeTypes.AUDIO_TRUEHD, a?.format?.sampleMimeType)
        val t = TrackRules.chooseText(film, a?.format, null, null, appLanguage = "it")
        assertEquals("it", lang(t)); assertEquals(0, t!!.format.selectionFlags and C.SELECTION_FLAG_FORCED)
    }

    @Test fun rememberedAudioBeatsOriginalAndPicksBestQuality() {
        val a = TrackRules.chooseAudio(film, null, "en", "it")
        assertEquals("it", lang(a)); assertEquals(MimeTypes.AUDIO_E_AC3, a?.format?.sampleMimeType)
    }

    @Test fun missingRememberedAudioFallsBack() {
        val a = TrackRules.chooseAudio(film, null, "en", "ja")
        assertEquals(MimeTypes.AUDIO_TRUEHD, a?.format?.sampleMimeType)
    }

    @Test fun commentaryNeverWinsForRememberedLanguage() {
        val only = tracks(audio("eng", MimeTypes.AUDIO_AC3, 2, label = "Commentary"), audio("ita", default = true))
        assertEquals("it", lang(TrackRules.chooseAudio(only, null, null, "en")))
    }

    @Test fun titleChoiceBeatsRemembered() {
        val key = TrackRules.audioKey(audio("ita", MimeTypes.AUDIO_AC3, 6))
        val a = TrackRules.chooseAudio(film, key, "en", "en")
        assertEquals(MimeTypes.AUDIO_AC3, a?.format?.sampleMimeType); assertEquals("it", lang(a))
        assertNull(TrackRules.chooseText(film, a?.format, "off", "en", appLanguage = "it"))
    }

    @Test fun rememberedEnglishSubsEvenWithEnglishAudioAndItalianApp() {
        val a = TrackRules.chooseAudio(film, null, "en", null)
        val t = TrackRules.chooseText(film, a?.format, null, "en", appLanguage = "it")
        assertEquals("en", lang(t))
        assertEquals(0, t!!.format.selectionFlags and C.SELECTION_FLAG_FORCED)
        assertEquals(null, t.format.label) // the plain track, not SDH
    }

    @Test fun rememberedOffMeansNoSubs() {
        assertNull(TrackRules.chooseText(film, film.groups[0].getTrackFormat(0), null, "off", appLanguage = "it"))
    }

    @Test fun rememberedForced() {
        val t = TrackRules.chooseText(film, null, null, "en|forced", appLanguage = "it")
        assertEquals("en", lang(t)); assertEquals(C.SELECTION_FLAG_FORCED, t!!.format.selectionFlags and C.SELECTION_FLAG_FORCED)
    }

    @Test fun missingRememberedSubsFallBack() {
        val a = TrackRules.chooseAudio(film, null, "en", null)
        assertEquals("it", lang(TrackRules.chooseText(film, a?.format, null, "fr", appLanguage = "it")))
    }

    @Test fun subChoiceOfAPick() {
        assertEquals("off", TrackRules.subChoice(null))
        assertEquals("en", TrackRules.subChoice(sub("eng")))
        assertEquals("it|forced", TrackRules.subChoice(sub("ita", forced = true)))
    }
}
