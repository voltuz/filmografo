package it.filmografo.tv.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import it.filmografo.tv.Graph
import java.util.Locale

/**
 * Every piece of text the app shows, in Italian ([It]) and English ([En]). Screens read it through [Lang.s].
 * Fixed text is a property; anything with numbers or names in it is a function (plurals included).
 * Brand names (Filmografo, TMDB, Criterion Collection) and words that are the same in both languages
 * (Audio, Video, Info, Cast, Server, Buffer) stay where they are used.
 */
interface Strings {
    // ---------------------------------------------------------------- shared
    fun serverUnreachable(detail: String): String
    val watched: String
    val unknownLanguage: String
    fun episodes(n: Int): String
    fun minutes(n: Int): String
    fun hoursMinutes(h: Int, m: Int): String
    fun minutesLeft(n: Int): String
    val play: String
    val resume: String
    val subtitles: String
    val settings: String
    val connectionTest: String

    // ---------------------------------------------------------------- tabs (App.kt)
    val tabHome: String
    val tabMovies: String
    val tabShows: String
    val tabCollections: String
    val tabLists: String
    val tabSearch: String

    // ---------------------------------------------------------------- home
    val emptyLibrary: String
    fun resumedAt(time: String): String

    // ---------------------------------------------------------------- film / episode page
    fun seasonEpisode(season: Int, episode: Int): String
    /** Followed directly by the names. */
    val directedBy: String
    /** Followed directly by the names. */
    val createdBy: String
    val fileUnavailable: String
    fun resumeFrom(time: String): String
    val fromStart: String
    fun version(n: Int): String
    val inWatchlist: String
    val addToWatchlist: String
    val markWatched: String
    val series: String
    fun saga(name: String): String
    /** Bonus content: the film page's button, the list's heading, and its empty state. */
    fun extrasButton(n: Int): String
    val extras: String
    fun extrasCount(n: Int): String
    val noExtras: String
    val extrasHoldHint: String
    val chooseVersion: String
    /** Appended to "Dolby Vision P7" for dual-layer discs. */
    val dualLayer: String
    /** A subtitle in the technical info box: language, forced, external file. */
    fun subtitleTrack(language: String, forced: Boolean, external: Boolean): String

    // ---------------------------------------------------------------- series page
    fun ofEpisodesWatched(watched: Int, total: Int): String
    val seasonWatched: String
    val markSeasonWatched: String

    // ---------------------------------------------------------------- library tabs, collections, lists, search
    val nothingToShow: String
    val sortTitle: String
    val sortAdded: String
    val sortYear: String
    val sortRating: String
    fun titles(n: Int): String
    fun shows(n: Int): String
    fun films(n: Int): String
    val collectionsSubtitle: String
    val kindDirector: String
    val kindSaga: String
    val kindGenre: String
    val kindDecade: String
    val kindCriterion: String
    val listsSubtitle: String
    val newListName: String
    val createList: String
    val listFallback: String
    val deleteList: String
    val searchHint: String
    fun noResults(query: String): String

    // ---------------------------------------------------------------- library refresh (Refresh.kt)
    val lookingForNew: String
    val refreshFailed: String
    val libraryUpdated: String
    val nothingNew: String
    fun newMovies(n: Int): String
    fun newShows(n: Int): String
    fun newEpisodes(n: Int): String
    val refreshing: String
    val refresh: String

    // ---------------------------------------------------------------- first setup
    val setupIntro: String
    val serverAddress: String
    val tokenLabel: String
    val connecting: String
    val connect: String
    fun connectionFailed(message: String?): String

    // ---------------------------------------------------------------- settings
    val language: String
    val appearance: String
    val inUse: String
    val selectToUse: String
    val themeEspresso: String
    val themeAntracite: String
    val playback: String
    val dv7Title: String
    val dv7On: String
    val dv7Off: String
    val matchRateTitle: String
    val matchRateSubtitle: String
    val statsTitle: String
    val statsSubtitle: String
    val subtitleSize: String
    val rememberedLanguages: String
    fun rememberedLanguagesValue(audio: String, subs: String): String
    val rememberedLanguagesHint: String
    val automaticLower: String
    val subSmall: String
    val subNormal: String
    val subLarge: String
    val subHuge: String
    val skipBack: String
    val skipBackHint: String
    val skipForward: String
    val skipForwardHint: String
    val network: String
    val connectionTestHint: String
    val pressAgainToSignOut: String
    val changeServer: String
    val tmdbNotice: String

    // ---------------------------------------------------------------- connection test
    val speedTestSubtitle: String
    val startTest: String
    val repeatTest: String
    val speedTestIntro: String
    fun testFailed(message: String): String
    fun stepOf(step: Int, total: Int): String
    fun lastTest(time: String): String
    val underLoad: String
    val retransmitted: String
    val cable: String
    val ghz24: String
    val metricDownload: String
    val metricSlowest: String
    val metricUpload: String
    val metricLatency: String
    val metricJitter: String
    val metricLoadedLatency: String
    val metricLoss: String
    val metricDisk: String
    val metricNetwork: String
    fun linkSpeed(mbps: Int): String
    val whatItMeans: String
    /** Date and time of the last test, for java.text.SimpleDateFormat. */
    val lastTestDatePattern: String
    // steps (data/SpeedTest.kt)
    val stepConnecting: String
    val stepLatency: String
    val stepDownload: String
    val stepUpload: String
    val stepDisk: String
    val stepResult: String

    // ---------------------------------------------------------------- player: controls, sync bar, up next
    val pause: String
    val subtitleDelay: String
    val subsLater: String
    val audioDelay: String
    val audioLater: String
    val audioEarlier: String
    val subsEarlier: String
    val noDelay: String
    val reset: String
    val syncHelp: String
    fun nextEpisodeIn(seconds: Int): String
    val playNow: String
    val cancel: String

    // ---------------------------------------------------------------- player: errors and track panel
    fun cantLoadTitle(message: String?): String
    val noFileAvailable: String
    fun playbackError(code: String, message: String): String
    /** Short tag in a subtitle's label. */
    val forcedTag: String
    /** Short tag in a subtitle's label. */
    val externalTag: String
    val sync: String
    fun delayOf(value: String): String
    val resetDelay: String
    val none: String
    val commentary: String
    val externalFile: String
    /** Subtitles found online, in the player's subtitle panel. */
    val searchOnline: String
    val searchOnlineDetail: String
    val searching: String
    val backToSubtitles: String
    /** The row at the top of the online results that changes the search language. */
    fun searchLanguage(name: String): String
    val changeLanguage: String
    /** The default search languages, as shown on that row ("Italiano e inglese"). */
    val autoSearchLanguages: String
    /** The "automatic" choice in the language list. */
    val autoSearchLanguagesChoice: String
    val chooseSubLanguage: String
    /** Home long-press menu: open the title's page. */
    val details: String
    /** Home long-press menu: clear the resume point, which takes the title out of "Continua a guardare". */
    val resetProgress: String
    /** Same menu, on a series' next episode not started yet: takes the series out of "Continua a guardare". */
    val removeFromContinue: String
    val crew: String
    val roleDirector: String
    val roleWriter: String
    val rolePhotography: String
    val roleCreator: String

    // ---------------------------------------------------------------- app updates (UpdateDialog.kt, Settings)
    val updates: String
    fun updateAvailable(version: String): String
    fun installedVersion(version: String): String
    val updateNow: String
    val updateLater: String
    val update: String
    val checkUpdates: String
    val checkingUpdates: String
    val upToDate: String
    fun downloadingUpdate(percent: Int): String
    val installingUpdate: String
    val allowInstalls: String
    fun updateFailed(detail: String?): String
    val noSubsFound: String
    val searchFailed: String
    val downloadingSub: String
    val downloadFailed: String
    val syncedTag: String
    fun downloadsN(n: Int): String
    val aiTag: String
    fun downloadedFrom(provider: String): String
    val uploadedFile: String

    // ---------------------------------------------------------------- player: stats panel
    val statRange: String
    val statVideoDecoder: String
    val statAudioOutput: String
    val statAudioDecoder: String
    val statDroppedFrames: String
    val statSource: String
    fun pcmOutput(channels: Int, khz: Int): String
    fun dvPlaying(codecs: String, hdr: String): String
    fun dvBaseLayer(hdr: String, profile: Int?): String
    fun statDelay(value: String): String
    val noneLower: String
    fun statBuffer(seconds: Long, mbps: Long): String
    val sourceOriginal: String
}

object It : Strings {
    override fun serverUnreachable(detail: String) = "Non riesco a raggiungere il server.\n$detail"
    override val watched = "Visto"
    override val unknownLanguage = "Sconosciuta"
    override fun episodes(n: Int) = if (n == 1) "1 episodio" else "$n episodi"
    override fun minutes(n: Int) = "$n min"
    override fun hoursMinutes(h: Int, m: Int) = "$h h $m min"
    override fun minutesLeft(n: Int) = "mancano $n min"
    override val play = "Riproduci"
    override val resume = "Riprendi"
    override val subtitles = "Sottotitoli"
    override val settings = "Impostazioni"
    override val connectionTest = "Test della connessione"

    override val tabHome = "Home"
    override val tabMovies = "Film"
    override val tabShows = "Serie TV"
    override val tabCollections = "Collezioni"
    override val tabLists = "Liste"
    override val tabSearch = "Cerca"

    override val emptyLibrary = "La libreria è vuota. Il server sta ancora scansionando?"
    override fun resumedAt(time: String) = "ripreso a $time"

    override fun seasonEpisode(season: Int, episode: Int) = "Stagione $season, episodio $episode"
    override val directedBy = "Regia di "
    override val createdBy = "Creata da "
    override val fileUnavailable = "File non disponibile"
    override fun resumeFrom(time: String) = "Riprendi da $time"
    override val fromStart = "Dall'inizio"
    override fun version(n: Int) = "Versione $n"
    override val inWatchlist = "In lista"
    override val addToWatchlist = "Da vedere"
    override val markWatched = "Segna come visto"
    override val series = "Serie"
    override fun saga(name: String) = "Saga: $name"
    override fun extrasButton(n: Int) = "Contenuti extra ($n)"
    override val extras = "Contenuti extra"
    override fun extrasCount(n: Int) = if (n == 1) "1 contenuto" else "$n contenuti"
    override val noExtras = "Nessun contenuto extra"
    override val extrasHoldHint = "Tieni premuto OK per ripartire dall'inizio"
    override val chooseVersion = "Scegli la versione"
    override val dualLayer = " (doppio strato)"
    override fun subtitleTrack(language: String, forced: Boolean, external: Boolean) =
        language + (if (forced) " (forzati)" else "") + (if (external) " esterni" else "")

    override fun ofEpisodesWatched(watched: Int, total: Int) = "$watched di $total episodi visti"
    override val seasonWatched = "Stagione vista"
    override val markSeasonWatched = "Segna stagione come vista"

    override val nothingToShow = "Niente da mostrare."
    override val sortTitle = "Titolo"
    override val sortAdded = "Aggiunti"
    override val sortYear = "Anno"
    override val sortRating = "Voto"
    override fun titles(n: Int) = if (n == 1) "1 titolo" else "$n titoli"
    override fun shows(n: Int) = "$n serie"
    override fun films(n: Int) = "$n film"
    override val collectionsSubtitle = "Registi, saghe, generi e decenni"
    override val kindDirector = "Regista"
    override val kindSaga = "Saga"
    override val kindGenre = "Genere"
    override val kindDecade = "Decennio"
    override val kindCriterion = "Edizioni"
    override val listsSubtitle = "Le tue raccolte personali"
    override val newListName = "Nome della nuova lista"
    override val createList = "Crea lista"
    override val listFallback = "Lista"
    override val deleteList = "Elimina lista"
    override val searchHint = "Titolo, regista o attore"
    override fun noResults(query: String) = "Nessun risultato per “$query”"

    override val lookingForNew = "Cerco nuovi contenuti…"
    override val refreshFailed = "Aggiornamento non riuscito"
    override val libraryUpdated = "Libreria aggiornata"
    override val nothingNew = "Nessun nuovo contenuto"
    override fun newMovies(n: Int) = if (n == 1) "1 nuovo film" else "$n nuovi film"
    override fun newShows(n: Int) = if (n == 1) "1 nuova serie" else "$n nuove serie"
    override fun newEpisodes(n: Int) = if (n == 1) "1 nuovo episodio" else "$n nuovi episodi"
    override val refreshing = "Aggiorno…"
    override val refresh = "Aggiorna"

    override val setupIntro = "Collega l'app al server sul NAS."
    override val serverAddress = "Indirizzo del server"
    override val tokenLabel = "Token (FILMOGRAFO_TOKEN nel file .env sul NAS)"
    override val connecting = "Connessione…"
    override val connect = "Connetti"
    override fun connectionFailed(message: String?) = "Connessione non riuscita: $message"

    override val language = "Lingua"
    override val appearance = "Aspetto"
    override val inUse = "In uso"
    override val selectToUse = "Tocca per usarlo"
    override val themeEspresso = "Espresso"
    override val themeAntracite = "Antracite & ambra"
    override val playback = "Riproduzione"
    override val dv7Title = "Dolby Vision profilo 7"
    override val dv7On = "Dischi UHD in Dolby Vision (strato base + RPU)"
    override val dv7Off = "Dischi UHD come HDR10 (strato base)"
    override val matchRateTitle = "Adatta la frequenza del TV"
    override val matchRateSubtitle = "23,976 Hz per i film, 25/50 Hz per i contenuti europei"
    override val statsTitle = "Statistiche durante la riproduzione"
    override val statsSubtitle = "Decoder, gamma dinamica, passthrough audio, buffer"
    override val subtitleSize = "Dimensione sottotitoli"
    override val rememberedLanguages = "Lingue ricordate"
    override fun rememberedLanguagesValue(audio: String, subs: String) = "Audio: $audio · Sottotitoli: $subs"
    override val rememberedLanguagesHint = "L'ultima scelta fatta nel lettore vale per i titoli successivi. Azzera per tornare alla scelta automatica."
    override val automaticLower = "automatica"
    override val subSmall = "Piccoli"
    override val subNormal = "Normali"
    override val subLarge = "Grandi"
    override val subHuge = "Enormi"
    override val skipBack = "Salto indietro"
    override val skipBackHint = "Tasto ← del telecomando e pulsante indietro del player"
    override val skipForward = "Salto avanti"
    override val skipForwardHint = "Tasto → del telecomando e pulsante avanti del player"
    override val network = "Rete"
    override val connectionTestHint = "Velocità, latenza e pacchetti persi verso il NAS, con i consigli per i file 4K"
    override val pressAgainToSignOut = "Premi di nuovo per scollegarti"
    override val changeServer = "Cambia server"
    override val tmdbNotice = "Titoli, trame e immagini da TMDB (themoviedb.org). Questo prodotto usa l'API di TMDB ma non è " +
        "approvato né certificato da TMDB."

    override val speedTestSubtitle = "Velocità, latenza e pacchetti persi tra questo Shield e il NAS"
    override val startTest = "Avvia il test"
    override val repeatTest = "Ripeti il test"
    override val speedTestIntro = "Dura circa 25 secondi. Mentre è in corso, meglio non guardare altro sulla stessa rete."
    override fun testFailed(message: String) = "Test non riuscito: $message"
    override fun stepOf(step: Int, total: Int) = "Passo $step di $total"
    override fun lastTest(time: String) = "Ultimo test, $time"
    override val underLoad = "sotto carico"
    override val retransmitted = "ritrasmesso"
    override val cable = "Cavo"
    override val ghz24 = "2,4 GHz"
    override val metricDownload = "Download"
    override val metricSlowest = "Secondo più lento"
    override val metricUpload = "Upload"
    override val metricLatency = "Latenza"
    override val metricJitter = "Variazione (jitter)"
    override val metricLoadedLatency = "Latenza sotto carico"
    override val metricLoss = "Pacchetti persi"
    override val metricDisk = "Disco del NAS"
    override val metricNetwork = "Rete"
    override fun linkSpeed(mbps: Int) = "collegamento $mbps Mb/s"
    override val whatItMeans = "Cosa significa"
    override val lastTestDatePattern = "d MMMM, HH:mm"
    override val stepConnecting = "Mi collego al server…"
    override val stepLatency = "Misuro latenza e pacchetti persi…"
    override val stepDownload = "Misuro la velocità di download…"
    override val stepUpload = "Misuro la velocità di upload…"
    override val stepDisk = "Misuro la lettura dal disco del NAS…"
    override val stepResult = "Preparo il risultato…"

    override val pause = "Pausa"
    override val subtitleDelay = "Ritardo sottotitoli"
    override val subsLater = "sottotitoli dopo"
    override val audioDelay = "Ritardo audio"
    override val audioLater = "audio dopo l'immagine"
    override val audioEarlier = "audio prima dell'immagine"
    override val subsEarlier = "sottotitoli prima"
    override val noDelay = "nessun ritardo"
    override val reset = "Azzera"
    override val syncHelp = "◀ ▶ regola  ·  ▼ Azzera  ·  OK fatto"
    override fun nextEpisodeIn(seconds: Int) = "Prossimo episodio tra $seconds s"
    override val playNow = "Riproduci ora"
    override val cancel = "Annulla"

    override fun cantLoadTitle(message: String?) = "Impossibile caricare il titolo: $message"
    override val noFileAvailable = "Nessun file disponibile"
    override fun playbackError(code: String, message: String) = "Errore di riproduzione ($code).\n$message"
    override val forcedTag = "forzati"
    override val externalTag = "esterni"
    override val sync = "Sincronizzazione"
    override fun delayOf(value: String) = "Ritardo $value"
    override val resetDelay = "Azzera ritardo"
    override val none = "Nessuno"
    override val commentary = "Commento"
    override val externalFile = "File esterno"
    override val searchOnline = "Cerca online…"
    override val searchOnlineDetail = "OpenSubtitles, SubDL"
    override val searching = "Ricerca in corso…"
    override val backToSubtitles = "← Torna ai sottotitoli"
    override fun searchLanguage(name: String) = "Lingua: $name"
    override val changeLanguage = "Cambia lingua della ricerca"
    override val autoSearchLanguages = "italiano e inglese"
    override val autoSearchLanguagesChoice = "Automatica (italiano e inglese)"
    override val chooseSubLanguage = "Lingua dei sottotitoli"
    override val details = "Scheda"
    override val resetProgress = "Resetta avanzamento"
    override val removeFromContinue = "Rimuovi da Continua a guardare"
    override val crew = "Regia e troupe"
    override val roleDirector = "Regia"
    override val roleWriter = "Sceneggiatura"
    override val rolePhotography = "Fotografia"
    override val roleCreator = "Ideazione"
    override val updates = "Aggiornamenti"
    override fun updateAvailable(version: String) = "Filmografo $version disponibile"
    override fun installedVersion(version: String) = "Versione installata: $version"
    override val updateNow = "Aggiorna ora"
    override val updateLater = "Più tardi"
    override val update = "Aggiorna"
    override val checkUpdates = "Cerca aggiornamenti"
    override val checkingUpdates = "Ricerca in corso…"
    override val upToDate = "Hai l'ultima versione"
    override fun downloadingUpdate(percent: Int) = "Download… $percent %"
    override val installingUpdate = "Installazione…"
    override val allowInstalls = "Prima consenti a Filmografo di installare app: nella schermata che si apre attiva Filmografo, poi riapri Filmografo: l'aggiornamento riparte da solo."
    override fun updateFailed(detail: String?) = "Aggiornamento non riuscito" + (detail?.let { ": $it" } ?: "")
    override val noSubsFound = "Nessun sottotitolo trovato"
    override val searchFailed = "Ricerca non riuscita"
    override val downloadingSub = "Download in corso…"
    override val downloadFailed = "Download non riuscito"
    override val syncedTag = "sincronizzato"
    override fun downloadsN(n: Int) = "%,d download".format(Locale.ITALY, n)
    override val aiTag = "tradotto da IA"
    override fun downloadedFrom(provider: String) = "Scaricato · $provider"
    override val uploadedFile = "Caricato dal pannello"

    override val statRange = "Gamma"
    override val statVideoDecoder = "Decoder video"
    override val statAudioOutput = "Uscita audio"
    override val statAudioDecoder = "Decoder audio"
    override val statDroppedFrames = "Fotogrammi persi"
    override val statSource = "Sorgente"
    override fun pcmOutput(channels: Int, khz: Int) = "PCM $channels canali, $khz kHz"
    override fun dvPlaying(codecs: String, hdr: String) = "Dolby Vision $codecs (livello base $hdr)"
    override fun dvBaseLayer(hdr: String, profile: Int?) = "$hdr (strato base del Dolby Vision P$profile)"
    override fun statDelay(value: String) = "ritardo $value"
    override val noneLower = "nessuno"
    override fun statBuffer(seconds: Long, mbps: Long) = "$seconds s · $mbps Mb/s rete"
    override val sourceOriginal = "file originale dal NAS (nessuna ricodifica)"
}

object En : Strings {
    override fun serverUnreachable(detail: String) = "Can't reach the server.\n$detail"
    override val watched = "Watched"
    override val unknownLanguage = "Unknown"
    override fun episodes(n: Int) = if (n == 1) "1 episode" else "$n episodes"
    override fun minutes(n: Int) = "$n min"
    override fun hoursMinutes(h: Int, m: Int) = "$h h $m min"
    override fun minutesLeft(n: Int) = "$n min left"
    override val play = "Play"
    override val resume = "Resume"
    override val subtitles = "Subtitles"
    override val settings = "Settings"
    override val connectionTest = "Connection test"

    override val tabHome = "Home"
    override val tabMovies = "Movies"
    override val tabShows = "TV Shows"
    override val tabCollections = "Collections"
    override val tabLists = "Lists"
    override val tabSearch = "Search"

    override val emptyLibrary = "The library is empty. Is the server still scanning?"
    override fun resumedAt(time: String) = "stopped at $time"

    override fun seasonEpisode(season: Int, episode: Int) = "Season $season, episode $episode"
    override val directedBy = "Directed by "
    override val createdBy = "Created by "
    override val fileUnavailable = "File not available"
    override fun resumeFrom(time: String) = "Resume from $time"
    override val fromStart = "Start over"
    override fun version(n: Int) = "Version $n"
    override val inWatchlist = "On watchlist"
    override val addToWatchlist = "Watchlist"
    override val markWatched = "Mark as watched"
    override val series = "Series"
    override fun saga(name: String) = "Saga: $name"
    override fun extrasButton(n: Int) = "Bonus content ($n)"
    override val extras = "Bonus content"
    override fun extrasCount(n: Int) = if (n == 1) "1 clip" else "$n clips"
    override val noExtras = "No bonus content"
    override val extrasHoldHint = "Hold OK to start over"
    override val chooseVersion = "Choose a version"
    override val dualLayer = " (dual layer)"
    override fun subtitleTrack(language: String, forced: Boolean, external: Boolean): String {
        val tags = listOfNotNull(if (forced) "forced" else null, if (external) "external" else null)
        return if (tags.isEmpty()) language else "$language (${tags.joinToString(", ")})"
    }

    override fun ofEpisodesWatched(watched: Int, total: Int) = "$watched of $total episodes watched"
    override val seasonWatched = "Season watched"
    override val markSeasonWatched = "Mark season as watched"

    override val nothingToShow = "Nothing to show."
    override val sortTitle = "Title"
    override val sortAdded = "Added"
    override val sortYear = "Year"
    override val sortRating = "Rating"
    override fun titles(n: Int) = if (n == 1) "1 title" else "$n titles"
    override fun shows(n: Int) = if (n == 1) "1 show" else "$n shows"
    override fun films(n: Int) = if (n == 1) "1 movie" else "$n movies"
    override val collectionsSubtitle = "Directors, sagas, genres and decades"
    override val kindDirector = "Director"
    override val kindSaga = "Saga"
    override val kindGenre = "Genre"
    override val kindDecade = "Decade"
    override val kindCriterion = "Editions"
    override val listsSubtitle = "Your personal lists"
    override val newListName = "New list name"
    override val createList = "Create list"
    override val listFallback = "List"
    override val deleteList = "Delete list"
    override val searchHint = "Title, director or actor"
    override fun noResults(query: String) = "No results for “$query”"

    override val lookingForNew = "Looking for new titles…"
    override val refreshFailed = "Refresh failed"
    override val libraryUpdated = "Library updated"
    override val nothingNew = "Nothing new"
    override fun newMovies(n: Int) = if (n == 1) "1 new movie" else "$n new movies"
    override fun newShows(n: Int) = if (n == 1) "1 new show" else "$n new shows"
    override fun newEpisodes(n: Int) = if (n == 1) "1 new episode" else "$n new episodes"
    override val refreshing = "Refreshing…"
    override val refresh = "Refresh"

    override val setupIntro = "Connect the app to the server on your NAS."
    override val serverAddress = "Server address"
    override val tokenLabel = "Token (FILMOGRAFO_TOKEN in the .env file on the NAS)"
    override val connecting = "Connecting…"
    override val connect = "Connect"
    override fun connectionFailed(message: String?) = "Connection failed: $message"

    override val language = "Language"
    override val appearance = "Appearance"
    override val inUse = "In use"
    override val selectToUse = "Select to use"
    override val themeEspresso = "Espresso"
    override val themeAntracite = "Charcoal & amber"
    override val playback = "Playback"
    override val dv7Title = "Dolby Vision profile 7"
    override val dv7On = "UHD discs in Dolby Vision (base layer + RPU)"
    override val dv7Off = "UHD discs as HDR10 (base layer)"
    override val matchRateTitle = "Match the TV's refresh rate"
    override val matchRateSubtitle = "23.976 Hz for films, 25/50 Hz for European content"
    override val statsTitle = "Stats during playback"
    override val statsSubtitle = "Decoder, dynamic range, audio passthrough, buffer"
    override val subtitleSize = "Subtitle size"
    override val rememberedLanguages = "Remembered languages"
    override fun rememberedLanguagesValue(audio: String, subs: String) = "Audio: $audio · Subtitles: $subs"
    override val rememberedLanguagesHint = "Your last pick in the player carries over to the next titles. Reset to go back to the automatic choice."
    override val automaticLower = "automatic"
    override val subSmall = "Small"
    override val subNormal = "Normal"
    override val subLarge = "Large"
    override val subHuge = "Huge"
    override val skipBack = "Skip back"
    override val skipBackHint = "The remote's ← key and the player's back button"
    override val skipForward = "Skip forward"
    override val skipForwardHint = "The remote's → key and the player's forward button"
    override val network = "Network"
    override val connectionTestHint = "Speed, latency and packet loss to the NAS, with advice for 4K files"
    override val pressAgainToSignOut = "Press again to disconnect"
    override val changeServer = "Change server"
    override val tmdbNotice = "Titles, plots and images from TMDB (themoviedb.org). This product uses the TMDB API but is " +
        "not endorsed or certified by TMDB."

    override val speedTestSubtitle = "Speed, latency and packet loss between this Shield and the NAS"
    override val startTest = "Start the test"
    override val repeatTest = "Run it again"
    override val speedTestIntro = "Takes about 25 seconds. While it runs, better not to stream anything else on the same network."
    override fun testFailed(message: String) = "Test failed: $message"
    override fun stepOf(step: Int, total: Int) = "Step $step of $total"
    override fun lastTest(time: String) = "Last test, $time"
    override val underLoad = "under load"
    override val retransmitted = "retransmitted"
    override val cable = "Ethernet"
    override val ghz24 = "2.4 GHz"
    override val metricDownload = "Download"
    override val metricSlowest = "Slowest second"
    override val metricUpload = "Upload"
    override val metricLatency = "Latency"
    override val metricJitter = "Jitter"
    override val metricLoadedLatency = "Latency under load"
    override val metricLoss = "Packet loss"
    override val metricDisk = "NAS disk"
    override val metricNetwork = "Network"
    override fun linkSpeed(mbps: Int) = "link $mbps Mb/s"
    override val whatItMeans = "What it means"
    override val lastTestDatePattern = "d MMMM, HH:mm"
    override val stepConnecting = "Connecting to the server…"
    override val stepLatency = "Measuring latency and packet loss…"
    override val stepDownload = "Measuring download speed…"
    override val stepUpload = "Measuring upload speed…"
    override val stepDisk = "Measuring how fast the NAS disk reads…"
    override val stepResult = "Putting the results together…"

    override val pause = "Pause"
    override val subtitleDelay = "Subtitle delay"
    override val subsLater = "subtitles later"
    override val audioDelay = "Audio delay"
    override val audioLater = "audio after the picture"
    override val audioEarlier = "audio before the picture"
    override val subsEarlier = "subtitles earlier"
    override val noDelay = "no delay"
    override val reset = "Reset"
    override val syncHelp = "◀ ▶ adjust  ·  ▼ Reset  ·  OK done"
    override fun nextEpisodeIn(seconds: Int) = "Next episode in $seconds s"
    override val playNow = "Play now"
    override val cancel = "Cancel"

    override fun cantLoadTitle(message: String?) = "Couldn't load this title: $message"
    override val noFileAvailable = "No file available"
    override fun playbackError(code: String, message: String) = "Playback error ($code).\n$message"
    override val forcedTag = "forced"
    override val externalTag = "external"
    override val sync = "Sync"
    override fun delayOf(value: String) = "Delay $value"
    override val resetDelay = "Reset delay"
    override val none = "None"
    override val commentary = "Commentary"
    override val externalFile = "External file"
    override val searchOnline = "Search online…"
    override val searchOnlineDetail = "OpenSubtitles, SubDL"
    override val searching = "Searching…"
    override val backToSubtitles = "← Back to subtitles"
    override fun searchLanguage(name: String) = "Language: $name"
    override val changeLanguage = "Change the search language"
    override val autoSearchLanguages = "English"
    override val autoSearchLanguagesChoice = "Automatic (English)"
    override val chooseSubLanguage = "Subtitle language"
    override val details = "Details"
    override val resetProgress = "Reset progress"
    override val removeFromContinue = "Remove from Continue watching"
    override val crew = "Director & crew"
    override val roleDirector = "Director"
    override val roleWriter = "Screenplay"
    override val rolePhotography = "Cinematography"
    override val roleCreator = "Created by"
    override val updates = "Updates"
    override fun updateAvailable(version: String) = "Filmografo $version available"
    override fun installedVersion(version: String) = "Installed version: $version"
    override val updateNow = "Update now"
    override val updateLater = "Later"
    override val update = "Update"
    override val checkUpdates = "Check for updates"
    override val checkingUpdates = "Checking…"
    override val upToDate = "You have the latest version"
    override fun downloadingUpdate(percent: Int) = "Downloading… $percent %"
    override val installingUpdate = "Installing…"
    override val allowInstalls = "First allow Filmografo to install apps: switch Filmografo on in the screen that opens, then open Filmografo again: the update carries on by itself."
    override fun updateFailed(detail: String?) = "Update failed" + (detail?.let { ": $it" } ?: "")
    override val noSubsFound = "No subtitles found"
    override val searchFailed = "Search failed"
    override val downloadingSub = "Downloading…"
    override val downloadFailed = "Download failed"
    override val syncedTag = "in sync"
    override fun downloadsN(n: Int) = "%,d downloads".format(Locale.UK, n)
    override val aiTag = "AI translated"
    override fun downloadedFrom(provider: String) = "Downloaded · $provider"
    override val uploadedFile = "Uploaded from the panel"

    override val statRange = "Range"
    override val statVideoDecoder = "Video decoder"
    override val statAudioOutput = "Audio output"
    override val statAudioDecoder = "Audio decoder"
    override val statDroppedFrames = "Dropped frames"
    override val statSource = "Source"
    override fun pcmOutput(channels: Int, khz: Int) = "PCM $channels channels, $khz kHz"
    override fun dvPlaying(codecs: String, hdr: String) = "Dolby Vision $codecs (base layer $hdr)"
    override fun dvBaseLayer(hdr: String, profile: Int?) = "$hdr (Dolby Vision P$profile base layer)"
    override fun statDelay(value: String) = "delay $value"
    override val noneLower = "none"
    override fun statBuffer(seconds: Long, mbps: Long) = "$seconds s · $mbps Mb/s network"
    override val sourceOriginal = "original file from the NAS (no re-encoding)"
}

/**
 * The app's language, observable like [ThemeState]: Settings changes it and every screen recomposes at once.
 * Code outside Compose (the player, the stats panel, the connection test) reads [s] when it needs the text.
 * The server gets it too, as Accept-Language (data/Api.kt), so its own text comes back in the same language.
 */
object Lang {
    var code by mutableStateOf("it")
        private set

    val s: Strings get() = if (code == "en") En else It
    val locale: Locale get() = if (code == "en") Locale.UK else Locale.ITALY

    fun load() { code = normalize(Graph.prefs.language) }

    fun set(c: String) {
        val v = normalize(c)
        if (v == code) return
        Graph.prefs.language = v
        code = v
        // Screens already loaded hold the server's text in the old language: reload them.
        LibraryRefresh.reload()
    }

    private fun normalize(c: String) = if (c == "en") "en" else "it"
}
