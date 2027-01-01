package com.fuwanime.data

import com.fuwanime.R
import com.fuwanime.ui.player.firstByPriority
import com.fuwanime.util.UiText
import com.fuwanime.util.UiTextException
import androidx.annotation.StringRes
import com.fuwanime.data.remote.Anime3rbParse
import com.fuwanime.data.remote.AnimeSlayerId
import com.fuwanime.data.remote.AnimeSlayerSource
import com.fuwanime.data.remote.animeSlayerTitleMatches
import com.fuwanime.data.remote.hasArabicScript
import com.fuwanime.data.remote.Anime3rbSource
import com.fuwanime.data.remote.AnimeApiService
import com.fuwanime.data.remote.AnimekompiSource
import com.fuwanime.data.remote.OtakudesuSource
import com.fuwanime.data.remote.KuramanimeSource
import com.fuwanime.data.remote.RajadonghuaSource
import com.fuwanime.data.remote.isAnime3rbId
import com.fuwanime.data.remote.isAnimeSlayerId
import com.fuwanime.data.remote.isAnimekompiId
import com.fuwanime.data.remote.isKuramanimeId
import com.fuwanime.data.remote.isOtakudesuId
import com.fuwanime.data.remote.isRajadonghuaId
import com.fuwanime.data.manga.Coalescer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap

enum class SortOrder(val apiValue: String, @StringRes val label: Int) {
    POPULAR("views", R.string.common_sort_popular),
    TITLE("alphabet", R.string.common_sort_title),
    LATEST("latest", R.string.common_sort_latest),
}

/**
 * Remote data with a small in-memory cache so screens can show what they already know
 * (e.g. a poster tapped on Home) while the full payload loads.
 */
/** [cachedApi] answers from the disk cache only (see ForceCache); it backs the cache-first read on Beranda. */
/** Overall cap for the fallback lookup so a dead mirror cannot hold the player spinner. */
private const val ALTERNATE_TIMEOUT_MS = 12_000L
/** A detail screen must not hang on the Arabic-plot search: after this the catalogue's own plot is shown. */
private const val ARABIC_PLOT_TIMEOUT_MS = 5_000L

/** `/api/v1/home` is one big payload; keep its result for a few minutes so rails do not refetch it per screen. */
private const val A3_HOME_TIMEOUT_MS = 15_000L
private const val A3_HOME_TTL_MS = 5 * 60_000L

class AnimeRepository(
    private val api: AnimeApiService,
    private val cachedApi: AnimeApiService = api,
    /** Arabic catalogue; primary by design in this fork (no Indonesian subtitles). */
    private val anime3rb: Anime3rbSource? = null,
    /** Anime Slayer: Arabic catalogue + Arabic descriptions; playback is delegated to [anime3rb]. */
    private val animeSlayer: AnimeSlayerSource? = null,
    private val kuramanime: KuramanimeSource? = null,
    private val animekompi: AnimekompiSource? = null,
    private val rajadonghua: RajadonghuaSource? = null,
    private val otakudesu: OtakudesuSource? = null,
    /** Maintainer kill switch per source id ("kr", "ak", "rj", "od"). A disabled source is not browsed, searched or used for fallback streams. */
    private val enabled: (String) -> Boolean = { true },
    /** Global "Mature content" preference; false hides anime carrying explicit mature genres. */
    private val mature: suspend () -> Boolean = { false },
    scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
) {
    // Flights only (nothing cached afterwards): stream URLs carry expiring tokens.
    private val detailFlight = Coalescer<String, Result<AnimeDetail>>(scope)
    private val streamFlight = Coalescer<String, Result<EpisodeStream>>(scope)

    private val animeCache = ConcurrentHashMap<String, Anime>()

    /** Shinigami/Animekompi schedule cards have no genres; cache whether their detail is explicit. */
    private val animekompiAdult = ConcurrentHashMap<String, Boolean>()

    /** animeId -> (page -> episodes newest-first). Pages are fixed windows of 30 from the API. */
    private val episodePages = ConcurrentHashMap<String, MutableMap<Int, List<Episode>>>()
    private val episodeLock = Mutex()

    fun cachedAnime(id: String): Anime? = animeCache[id]

    /** Seeds the cache with what a list already shows, so the next screen can draw it before loading. */
    fun prime(anime: Anime) {
        if (anime.id.isNotBlank()) animeCache.putIfAbsent(anime.id, anime)
    }

    private suspend fun visible(list: List<Anime>): List<Anime> =
        if (mature()) list else list.filterNot { it.hasMatureGenre() }

    /** Lower-case genre name -> id for the genre endpoint; fetched once. */
    @Volatile
    private var genreIds: Map<String, String>? = null

    private fun remember(list: List<Anime>): List<Anime> {
        list.forEach { anime -> animeCache.merge(anime.id, anime, ::mergeAnime) }
        return list
    }

    /** Detail responses carry fields (studio) list responses lack, and vice versa; feeds without genres keep known ones. */
    private fun mergeAnime(old: Anime, new: Anime) = new.copy(
        studio = new.studio.ifBlank { old.studio },
        nextAirTime = new.nextAirTime.ifBlank { old.nextAirTime },
        cover = new.cover.ifBlank { old.cover },
        poster = new.poster.ifBlank { old.poster },
        genres = new.genres.ifEmpty { old.genres },
    )

    suspend fun explore(
        page: Int,
        sort: SortOrder = SortOrder.POPULAR,
        keyword: String = "",
        type: String? = null,
        genre: String? = null,
        cacheOnly: Boolean = false,
        /** Keep explicit titles even while the mature setting hides them (age facet "Dewasa"). */
        includeMature: Boolean = false,
    ): Result<List<Anime>> =
        io {
            val source = if (cacheOnly) cachedApi else api
            val q = keyword.trim()
            // Server endpoints are specialized: keyword search, type listing, or genre listing.
            // Prefer keyword when searching; otherwise prefer a selected genre for accurate genre browsing.
            val response = when {
                q.isNotBlank() -> source.explore(page = page, sort = sort.apiValue, keyword = q)
                genre != null -> {
                    val ids = ensureGenreIds()
                    val genreId = ids[genre.trim().lowercase()]
                    if (genreId != null) source.exploreByGenre(genreId, page, sort.apiValue)
                    else if (type != null) source.exploreByType(type = type, page = page, sort = sort.apiValue)
                    else source.explore(page = page, sort = sort.apiValue, keyword = "")
                }
                type != null -> source.exploreByType(type = type, page = page, sort = sort.apiValue)
                else -> source.explore(page = page, sort = sort.apiValue, keyword = "")
            }
            val items = response.data?.movie.orEmpty()
            val mapped = items.map { it.toAnime() }.distinctBy { it.id }
            remember(if (includeMature) mapped else visible(mapped))
        }

    private suspend fun ensureGenreIds(): Map<String, String> {
        genreIds?.let { return it }
        return try {
            api.genres().data?.genre.orEmpty()
                .filter { it.id.isNotBlank() && it.name.isNotBlank() }
                .associate { it.name.trim().lowercase() to it.id }
                .also { if (it.isNotEmpty()) genreIds = it }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (_: Exception) {
            emptyMap()
        }
    }

    /**
     * Pool for "Anime Serupa": the most watched titles of this anime's two most specific genres, filtered by the
     * server. Falls back to the general popular list when the genre list is unavailable. Rank with [rankSimilar].
     */
    suspend fun similarCandidates(anime: Anime): Result<List<Anime>> = io {
        val ids = ensureGenreIds()
        val seeds = seedGenres(anime.genres).mapNotNull { ids[it.trim().lowercase()] }
        val items = if (seeds.isEmpty()) {
            api.explore(page = 0, sort = SortOrder.POPULAR.apiValue, keyword = "").data?.movie.orEmpty()
        } else {
            coroutineScope {
                seeds.map { id -> async { api.exploreByGenre(id, 0, SortOrder.POPULAR.apiValue).data?.movie.orEmpty() } }
                    .awaitAll()
                    .flatten()
            }
        }
        remember(visible(items.map { it.toAnime() }.distinctBy { it.id }))
    }

    suspend fun latestReleases(limit: Int = 20, cacheOnly: Boolean = false): Result<List<LatestRelease>> = io {
        val releases = (if (cacheOnly) cachedApi else api).latestEpisodes(limit).data?.movie.orEmpty()
            .filter { it.id.isNotBlank() }
            .map { it.toLatestRelease() }
            .distinctBy { it.anime.id }
        remember(releases.map { it.anime })
        val merged = releases.map { r -> r.copy(anime = animeCache[r.anime.id] ?: r.anime) }
        if (mature()) merged else merged.filterNot { it.anime.hasMatureGenre() }
    }

    suspend fun schedule(day: String, cacheOnly: Boolean = false): Result<List<Anime>> = io {
        remember(visible((if (cacheOnly) cachedApi else api).schedule(day.lowercase()).data?.movie.orEmpty().map { it.toAnime() }))
    }

    /** Detail plus the franchise list ("S1", "Movie", …) that only the detail response carries. */
    suspend fun detailWithSeasons(id: String): Result<AnimeDetail> = detailFlight.get(id) { loadDetail(id) }

    private suspend fun loadDetail(id: String): Result<AnimeDetail> = io {
        val found = if (isAnimeSlayerId(id)) {
            val asSrc = animeSlayer ?: throw UiTextException(UiText(R.string.common_error_anime_not_found))
            AnimeDetail(animeCache.merge(id, asSrc.detail(id), ::mergeAnime)!!, emptyList())
        } else if (isAnime3rbId(id)) {
            val a3 = anime3rb ?: throw UiTextException(UiText(R.string.common_error_anime_not_found))
            val detail = a3.detail(id)
            AnimeDetail(
                animeCache.merge(id, detail, ::mergeAnime)!!,
                detail.relatedTitles.filter { it.id.isNotBlank() && it.id != id }.map { SeasonEntry(it, "") },
            )
        } else if (isAnimekompiId(id)) {
            val ak = animekompi ?: throw UiTextException(UiText(R.string.common_error_anime_not_found))
            AnimeDetail(animeCache.merge(id, ak.detail(id), ::mergeAnime)!!, emptyList())
        } else if (isKuramanimeId(id)) {
            val kr = kuramanime ?: throw UiTextException(UiText(R.string.common_error_anime_not_found))
            AnimeDetail(animeCache.merge(id, kr.detail(id), ::mergeAnime)!!, emptyList())
        } else if (isRajadonghuaId(id)) {
            val rjd = rajadonghua ?: throw UiTextException(UiText(R.string.common_error_anime_not_found))
            AnimeDetail(animeCache.merge(id, rjd.detail(id), ::mergeAnime)!!, emptyList())
        } else if (isOtakudesuId(id)) {
            val od = otakudesu ?: throw UiTextException(UiText(R.string.common_error_anime_not_found))
            AnimeDetail(animeCache.merge(id, od.detail(id), ::mergeAnime)!!, emptyList())
        } else {
            val data = api.detail(id).data
            val anime = data?.movie?.toAnime() ?: throw UiTextException(UiText(R.string.common_error_anime_not_found))
            val seasons = data.season.orEmpty()
                .filter { it.id.isNotBlank() }
                .map { SeasonEntry(it.toAnime(), it.season?.trim().orEmpty()) }
            AnimeDetail(animeCache.merge(id, anime, ::mergeAnime)!!, seasons)
        }
        // Arabic-first: a legacy or Indonesian catalogue carries an English/Indonesian plot, so 3asq's Arabic
        // description replaces it whenever it knows the title. The rest of the record is left as it came.
        found.copy(anime = animeCache.merge(id, withArabicSynopsis(found.anime), ::mergeAnime)!!)
    }

    /** Arabic synopsis cache, keyed by normalised title ("" = looked up, not found, so it is not searched again). */
    private val arabicPlots = ConcurrentHashMap<String, String>()

    /** [anime] with its plot replaced by 3asq's Arabic one; unchanged when the plot is Arabic already or 3asq misses. */
    private suspend fun withArabicSynopsis(anime: Anime): Anime {
        if (Anime3rbParse.hasArabic(anime.synopsis)) return anime
        val a3 = anime3rb?.takeIf { enabled("a3") } ?: return anime
        val key = titleKey(anime.title)
        if (key.isBlank()) return anime
        arabicPlots[key]?.let { cached -> return if (cached.isBlank()) anime else anime.copy(synopsis = cached) }
        var plot = runCatching { withTimeoutOrNull(ARABIC_PLOT_TIMEOUT_MS) { a3.synopsisFor(anime.title) } }.getOrNull()
        if (plot.isNullOrBlank()) {
            // Anime Slayer keeps an Arabic description of its own; second chance when 3asq/3rb has no Arabic plot.
            plot = runCatching {
                withTimeoutOrNull(ARABIC_PLOT_TIMEOUT_MS) {
                    animeSlayer?.search(anime.title)?.firstOrNull { animeSlayerTitleMatches(it.title, anime.title) }
                        ?.synopsis?.takeIf { hasArabicScript(it) }
                }
            }.getOrNull()
        }
        arabicPlots[key] = plot.orEmpty()
        return if (plot.isNullOrBlank()) anime else anime.copy(synopsis = plot)
    }

    suspend fun detail(id: String): Result<Anime> = detailWithSeasons(id).map { it.anime }

    suspend fun episodePage(animeId: String, page: Int, forceRefresh: Boolean = false): Result<List<Episode>> = io {
        if (!forceRefresh) {
            episodePages[animeId]?.get(page)?.let { return@io it }
        }
        val episodes = when {
            isAnimeSlayerId(animeId) ->
                // Anime Slayer returns the whole episode list with the detail payload.
                if (page != 0) emptyList()
                else (animeSlayer?.episodes(animeId).orEmpty()).sortedByDescending { it.sortKey }
            isAnime3rbId(animeId) ->
                // Anime3rb ships the full episode list with the detail payload, newest-first.
                if (page != 0) emptyList()
                else (anime3rb?.episodes(animeId).orEmpty()).sortedByDescending { it.sortKey }
            isAnimekompiId(animeId) ->
                // Animekompi returns the full list with the detail payload; newest-first on page 0.
                if (page != 0) emptyList()
                else (animekompi?.episodes(animeId).orEmpty())
            isKuramanimeId(animeId) ->
                // Kuramanime lists all episodes in one page; return newest-first on page 0 to match app convention.
                if (page != 0) emptyList()
                else (kuramanime?.episodes(animeId).orEmpty()).sortedByDescending { it.sortKey }
            isRajadonghuaId(animeId) ->
                // Raja Donghua also hands out the whole episode list at once.
                if (page != 0) emptyList()
                else (rajadonghua?.episodes(animeId).orEmpty()).sortedByDescending { it.sortKey }
            isOtakudesuId(animeId) ->
                // Otakudesu lists every episode on the detail page, newest first.
                if (page != 0) emptyList()
                else (otakudesu?.episodes(animeId).orEmpty()).sortedByDescending { it.sortKey }
            else -> {
                api.episodes(animeId, page = page).data?.episode.orEmpty().map { it.toEpisode() }
            }
        }
        episodeLock.withLock {
            episodePages.getOrPut(animeId) { ConcurrentHashMap() }[page] = episodes
        }
        episodes
    }

    /** Server-side substring match on the episode number, e.g. "10" -> 10, 100–109, 110, 210… */
    suspend fun searchEpisodes(animeId: String, query: String): Result<List<Episode>> = io {
        if (isAnimeSlayerId(animeId)) {
            val q = query.trim()
            val all = episodePages[animeId]?.get(0) ?: animeSlayer?.episodes(animeId).orEmpty().sortedByDescending { it.sortKey }
            all.filter { it.number.contains(q, ignoreCase = true) || it.title.contains(q, ignoreCase = true) }
        } else if (isAnime3rbId(animeId)) {
            val q = query.trim()
            val all = episodePages[animeId]?.get(0) ?: anime3rb?.episodes(animeId).orEmpty().sortedByDescending { it.sortKey }
            all.filter { it.number.contains(q, ignoreCase = true) || it.title.contains(q, ignoreCase = true) }
        } else if (isAnimekompiId(animeId)) {
            val q = query.trim()
            val all = episodePages[animeId]?.get(0) ?: animekompi?.episodes(animeId).orEmpty()
            all.filter { it.number.contains(q, ignoreCase = true) || it.title.contains(q, ignoreCase = true) }
        } else if (isKuramanimeId(animeId)) {
            val q = query.trim()
            val all = episodePages[animeId]?.get(0) ?: kuramanime?.episodes(animeId).orEmpty().sortedByDescending { it.sortKey }
            all.filter { it.number.contains(q, ignoreCase = true) || it.title.contains(q, ignoreCase = true) }
        } else if (isRajadonghuaId(animeId)) {
            val q = query.trim()
            val all = episodePages[animeId]?.get(0) ?: rajadonghua?.episodes(animeId).orEmpty().sortedByDescending { it.sortKey }
            all.filter { it.number.contains(q, ignoreCase = true) || it.title.contains(q, ignoreCase = true) }
        } else if (isOtakudesuId(animeId)) {
            val q = query.trim()
            val all = episodePages[animeId]?.get(0) ?: otakudesu?.episodes(animeId).orEmpty().sortedByDescending { it.sortKey }
            all.filter { it.number.contains(q, ignoreCase = true) || it.title.contains(q, ignoreCase = true) }
        } else {
            api.episodes(animeId, page = 0, search = query.trim()).data?.episode.orEmpty().map { it.toEpisode() }
        }
    }

    fun pageOf(animeId: String, episodeId: String): Int? =
        episodePages[animeId]?.entries?.firstOrNull { (_, eps) -> eps.any { it.id == episodeId } }?.key

    /**
     * Finds the chronologically adjacent episode, loading the neighbouring page when the
     * episode sits on a page boundary. [newer] = true means the next episode to watch.
     */
    suspend fun adjacentEpisode(animeId: String, episode: Episode, newer: Boolean): Episode? {
        val page = pageOf(animeId, episode.id) ?: locatePage(animeId, episode) ?: return null
        val list = episodePages[animeId]?.get(page) ?: return null
        val i = list.indexOfFirst { it.id == episode.id }
        if (i < 0) return null
        // Pages are newest-first, so "newer" means a lower index.
        return if (newer) {
            if (i > 0) list[i - 1]
            else if (page > 0) episodePage(animeId, page - 1).getOrNull()?.lastOrNull()
            else null
        } else {
            if (i < list.lastIndex) list[i + 1]
            else episodePage(animeId, page + 1).getOrNull()?.firstOrNull()
        }
    }

    /** For episodes opened from history: estimate the page from the episode number, then verify. */
    private suspend fun locatePage(animeId: String, episode: Episode): Int? {
        if (isAnimeSlayerId(animeId) || isAnime3rbId(animeId) || isAnimekompiId(animeId) || isKuramanimeId(animeId) || isRajadonghuaId(animeId) || isOtakudesuId(animeId)) {
            val page = pageOf(animeId, episode.id)
            if (page != null) return page
            // ensure page 0 loaded
            episodePage(animeId, 0).getOrNull()
            return pageOf(animeId, episode.id)
        }
        val latest = episodePage(animeId, 0).getOrNull()?.firstOrNull()?.sortKey ?: return null
        pageOf(animeId, episode.id)?.let { return it }
        val target = episode.sortKey
        if (target == Double.MAX_VALUE) return null
        val estimate = ((latest - target) / AnimeApiService.EPISODE_PAGE_SIZE).toInt().coerceAtLeast(0)
        for (candidate in listOf(estimate, estimate - 1, estimate + 1).filter { it >= 0 }) {
            val eps = episodePage(animeId, candidate).getOrNull() ?: continue
            if (eps.any { it.id == episode.id }) return candidate
        }
        return null
    }

    suspend fun stream(episodeId: String): Result<EpisodeStream> = streamFlight.get(episodeId) { loadStream(episodeId) }

    private suspend fun loadStream(episodeId: String): Result<EpisodeStream> = io {
        if (isAnimeSlayerId(episodeId)) {
            val asSrc = animeSlayer ?: throw UiTextException(UiText(R.string.common_error_stream_unavailable))
            // 1) Anime Slayer's own servers (their Arabic releases: the `muilt` relay -> streamtape/vinovo/firestream)
            val own = runCatching { asSrc.stream(episodeId) }.getOrNull()
            if (own != null && own.sources.isNotEmpty()) {
                own
            } else {
                // 2) nothing playable there: the same title+episode is looked up on the other catalogues (3rb first),
                // so the user still gets video; metadata and the episode list stay Anime Slayer's.
                val episode = own?.episode
                    ?: runCatching { asSrc.stream(episodeId).episode }.getOrNull()
                    ?: throw UiTextException(UiText(R.string.common_error_stream_unavailable))
                val title = runCatching { asSrc.detail(AnimeSlayerId.animeId(episodeId)).title }.getOrNull().orEmpty()
                alternateStream(title, episode.number).getOrElse {
                    throw UiTextException(UiText(R.string.common_error_stream_unavailable))
                }
            }
        } else if (isAnime3rbId(episodeId)) {
            val a3 = anime3rb ?: throw UiTextException(UiText(R.string.common_error_stream_unavailable))
            val stream = a3.stream(episodeId)
            if (stream.sources.isEmpty()) throw UiTextException(UiText(R.string.common_error_stream_unavailable))
            stream
        } else if (isAnimekompiId(episodeId)) {
            val ak = animekompi ?: throw UiTextException(UiText(R.string.common_error_stream_unavailable))
            val stream = ak.stream(episodeId)
            if (stream.sources.isEmpty()) throw UiTextException(UiText(R.string.common_error_stream_unavailable))
            stream
        } else if (isKuramanimeId(episodeId)) {
            val kr = kuramanime ?: throw UiTextException(UiText(R.string.common_error_stream_unavailable))
            val stream = kr.stream(episodeId)
            if (stream.sources.isEmpty()) throw UiTextException(UiText(R.string.common_error_stream_unavailable))
            stream
        } else if (isRajadonghuaId(episodeId)) {
            val rjd = rajadonghua ?: throw UiTextException(UiText(R.string.common_error_stream_unavailable))
            val stream = rjd.stream(episodeId)
            if (stream.sources.isEmpty()) throw UiTextException(UiText(R.string.common_error_stream_unavailable))
            stream
        } else if (isOtakudesuId(episodeId)) {
            val od = otakudesu ?: throw UiTextException(UiText(R.string.common_error_stream_unavailable))
            val stream = od.stream(episodeId)
            if (stream.sources.isEmpty()) throw UiTextException(UiText(R.string.common_error_stream_unavailable))
            stream
        } else {
            val data = api.stream(episodeId).data ?: throw UiTextException(UiText(R.string.common_error_stream_unavailable))
            val servers = data.server.orEmpty().filter { it.link.isNotBlank() }
            // Prefer direct files; other types are embed pages the native player can't open.
            val direct = servers.filter { it.type.equals("direct", ignoreCase = true) }
            val sources = (direct.ifEmpty { servers }).map { it.toSource() }
                .distinctBy { it.url }
                .sortedByDescending { it.height }
            EpisodeStream(episode = data.episode?.toEpisode(), sources = sources)
        }
    }

    /**
     * Finds the same title and episode on another catalogue when the legacy API's storage host is
     * blocked (storages.animein.net currently answers every media request with a Cloudflare 403).
     * Matching is exact after normalising case/punctuation, so it never silently plays a different show.
     */
    suspend fun alternateStream(title: String, episodeNumber: String): Result<EpisodeStream> = io {
        val key = titleKey(title)
        val number = episodeNumber.trim().substringBefore('.').trim()
        if (key.isBlank() || number.isBlank()) throw IOException("No alternate source")
        // One branch per catalogue, run in parallel; Otakudesu has priority (1080p downloads), then kr over ak however fast ak answers (#135).
        val branches = catalogueBranches(title, key, number).map { it.second }
        firstByPriority(ALTERNATE_TIMEOUT_MS, *branches.toTypedArray())?.let { return@io it }
        throw IOException("No alternate source")
    }

    /** Sources above [above]p for the same title and episode from every catalogue except the one whose id starts with [skipPrefix]. */
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    suspend fun higherSources(title: String, episodeNumber: String, skipPrefix: String?, above: Int): Result<List<StreamSource>> = io {
        val key = titleKey(title)
        val number = episodeNumber.trim().substringBefore('.').trim()
        if (key.isBlank() || number.isBlank()) return@io emptyList()
        val branches = catalogueBranches(title, key, number).filter { it.first != skipPrefix }.map { it.second }
        // Detached scope: a branch stuck in a blocking call ignores cancellation, so it must not hold the timeout.
        val scope = CoroutineScope(currentCoroutineContext().minusKey(Job) + SupervisorJob())
        val jobs = branches.map { b -> scope.async { runCatching { b() }.getOrNull() } }
        try {
            withTimeoutOrNull(ALTERNATE_TIMEOUT_MS) { jobs.awaitAll() }
            jobs.filter { it.isCompleted && !it.isCancelled }.flatMap { it.getCompleted()?.sources.orEmpty() }
                .filter { it.height > above }.distinctBy { it.url }
        } finally { scope.cancel() }
    }

    /** One lookup per enabled catalogue as (episode id prefix, lookup), in priority order: Otakudesu, Kuramanime, Animekompi. */
    private fun catalogueBranches(title: String, key: String, number: String): List<Pair<String, suspend () -> EpisodeStream?>> {
        suspend fun branch(
            search: suspend (String) -> List<Anime>,
            episodes: suspend (String) -> List<Episode>,
            stream: suspend (String) -> EpisodeStream?,
        ): EpisodeStream? {
            for (candidate in runCatching { search(title) }.getOrDefault(emptyList()).filter { titleKey(it.title) == key }) {
                val episode = runCatching { episodes(candidate.id) }.getOrDefault(emptyList())
                    .firstOrNull { episodeKey(it.number) == number } ?: continue
                val s = runCatching { stream(episode.id) }.getOrNull()
                if (s != null && s.sources.isNotEmpty()) return s
            }
            return null
        }
        // Arabic only: the Indonesian catalogues are never consulted, so a fallback stream can only come from 3rb.
        return listOfNotNull<Pair<String, suspend () -> EpisodeStream?>>(
            anime3rb?.takeIf { enabled("a3") }?.let { a3 -> "a3:" to { branch(a3::search, a3::episodes, a3::stream) } },
        )
    }

    /** Referer/Origin base for Animekompi and the Referer base for Rajadonghua downloads, following any remote override. */
    val animekompiBase: String get() = animekompi?.currentBase ?: AnimekompiSource.BASE
    val rajadonghuaBase: String get() = rajadonghua?.currentBase ?: RajadonghuaSource.BASE

    private fun titleKey(value: String): String = value.lowercase().filter { it.isLetterOrDigit() }

    /** Keeps the first entry per normalised title, so 3rb's row wins over the same title from Anime Slayer. */
    private fun dedupeByTitle(items: List<Anime>): List<Anime> =
        items.distinctBy { a -> titleKey(a.title).ifEmpty { a.id } }

    private fun episodeKey(value: String): String = value.trim().substringBefore('.').trim()

    // --- Kuramanime browse/search (additive source) ---

    suspend fun kuramanimeBrowse(order: String = "popular", page: Int = 1, includeMature: Boolean = false): Result<List<Anime>> = io {
        val kr = kuramanime?.takeIf { enabled("kr") } ?: return@io emptyList()
        val items = kr.browse(order, page).items
        remember(if (includeMature) items else visible(items))
    }

    suspend fun kuramanimeLatest(page: Int = 1, includeMature: Boolean = false): Result<List<Anime>> = io {
        val kr = kuramanime?.takeIf { enabled("kr") } ?: return@io emptyList()
        val items = kr.latest(page).items
        remember(if (includeMature) items else visible(items))
    }

    suspend fun kuramanimeSearch(query: String, includeMature: Boolean = false): Result<List<Anime>> = io {
        val kr = kuramanime?.takeIf { enabled("kr") } ?: return@io emptyList()
        val items = kr.search(query)
        remember(if (includeMature) items else visible(items))
    }

    suspend fun kuramanimeSchedule(day: String): Result<List<Anime>> = io {
        val kr = kuramanime?.takeIf { enabled("kr") } ?: return@io emptyList()
        remember(visible(kr.schedule(day)))
    }

    // --- Animekompi browse/search (additive source) ---

    suspend fun animekompiBrowse(order: String = "popular", page: Int = 1, includeMature: Boolean = false): Result<List<Anime>> = io {
        val ak = animekompi?.takeIf { enabled("ak") } ?: return@io emptyList()
        val items = ak.browse(order, page).items
        remember(if (includeMature) items else visible(items))
    }

    suspend fun animekompiLatest(page: Int = 1, includeMature: Boolean = false): Result<List<Anime>> = io {
        val ak = animekompi?.takeIf { enabled("ak") } ?: return@io emptyList()
        val items = ak.latest(page).items
        remember(if (includeMature) items else visible(items))
    }

    suspend fun animekompiSearch(query: String, includeMature: Boolean = false): Result<List<Anime>> = io {
        val ak = animekompi?.takeIf { enabled("ak") } ?: return@io emptyList()
        val items = ak.search(query)
        // /api/search omits genres (the example adult title only carries `uncensored`), so check details.
        remember(if (includeMature) items else filterAnimekompiAdults(items))
    }

    suspend fun animekompiSchedule(day: String): Result<List<Anime>> = io {
        val ak = animekompi?.takeIf { enabled("ak") } ?: return@io emptyList()
        val items = ak.schedule(day)
        // Schedule payloads carry no genres; resolve details only while the 18+ filter is on.
        val visibleItems = if (mature()) items else filterAnimekompiAdults(items)
        remember(visibleItems)
    }

    private suspend fun filterAnimekompiAdults(items: List<Anime>): List<Anime> {
        if (items.isEmpty()) return items
        val flags = coroutineScope {
            items.chunked(6).flatMap { chunk ->
                chunk.map { anime -> async { anime.hasMatureGenre() || isAnimekompiAdult(anime.id) } }.awaitAll()
            }
        }
        return items.filterIndexed { index, _ -> !flags[index] }
    }

    private suspend fun isAnimekompiAdult(id: String): Boolean {
        animekompiAdult[id]?.let { return it }
        val detail = runCatching { animekompi?.detail(id) }.getOrNull() ?: return false
        return detail.hasMatureGenre().also { animekompiAdult[id] = it }
    }

    // --- Raja Donghua browse/search (donghua-only additive source) ---

    suspend fun rajadonghuaBrowse(order: String = "popular", page: Int = 1, includeMature: Boolean = false): Result<List<Anime>> = io {
        val rjd = rajadonghua?.takeIf { enabled("rj") } ?: return@io emptyList()
        val items = rjd.browse(order, page).items
        remember(if (includeMature) items else visible(items))
    }

    suspend fun rajadonghuaLatest(page: Int = 1, includeMature: Boolean = false): Result<List<Anime>> = io {
        val rjd = rajadonghua?.takeIf { enabled("rj") } ?: return@io emptyList()
        val items = rjd.latest(page).items
        remember(if (includeMature) items else visible(items))
    }

    suspend fun rajadonghuaSearch(query: String, includeMature: Boolean = false): Result<List<Anime>> = io {
        val rjd = rajadonghua?.takeIf { enabled("rj") } ?: return@io emptyList()
        val items = rjd.search(query)
        remember(if (includeMature) items else visible(items))
    }

    // --- Otakudesu browse/search (additive source) ---

    /** Ongoing and complete listings, one page each; [order] "complete" reads the finished list. */
    /**
     * The Beranda feed, Arabic only: 3rb's catalogue plus Anime Slayer's latest, deduped by title. Nothing from the old
     * animein API (Rapsodi) is used any more, so a title that no Arabic catalogue carries cannot appear on Home.
     */
    /**
     * "Most popular": Anime3rb only. It used to merge Anime Slayer's latest episodes too, and those rows have no
     * playable server (its relays answer 404/525), so a card from that half of the list could never start.
     */
    suspend fun arabicPopular(page: Int = 1): Result<List<Anime>> = anime3rbBrowse(page)

    // --- Anime Slayer (Arabic catalogue + Arabic descriptions) ---

    suspend fun animeSlayerBrowse(page: Int = 1, includeMature: Boolean = false): Result<List<Anime>> = io {
        val src = animeSlayer?.takeIf { enabled("as") } ?: return@io emptyList()
        val items = src.browse(page).items
        remember(if (includeMature) items else visible(items))
    }

    suspend fun animeSlayerLatest(page: Int = 1, includeMature: Boolean = false): Result<List<Anime>> = io {
        val src = animeSlayer?.takeIf { enabled("as") } ?: return@io emptyList()
        val items = src.latest(page).items
        remember(if (includeMature) items else visible(items))
    }

    /**
     * Anime3rb's home payload, cached for a few minutes: one request feeds every rail below
     * (the seasonal list, top rated, classics, latest additions and the newest episodes).
     */
    @Volatile
    private var a3HomeCache: Pair<Long, com.fuwanime.data.remote.A3Home>? = null

    /**
     * Single-flight: the five rails ask for the payload at the same time on Home, so only the first caller fetches it
     * and the rest wait for that result (nine simultaneous requests got 503s from Anime3rb).
     */
    private val a3HomeMutex = Mutex()

    private suspend fun arabicHome(): com.fuwanime.data.remote.A3Home {
        val a3 = anime3rb?.takeIf { enabled("a3") } ?: return com.fuwanime.data.remote.A3Home(emptyList(), emptyList())
        a3HomeCache?.let { (at, home) -> if (System.currentTimeMillis() - at < A3_HOME_TTL_MS) return home }
        return a3HomeMutex.withLock {
            val now = System.currentTimeMillis()
            a3HomeCache?.let { (at, home) -> if (now - at < A3_HOME_TTL_MS) return@withLock home }
            val home = runCatching { withTimeoutOrNull(A3_HOME_TIMEOUT_MS) { a3.home() } }.getOrNull()
            if (home != null && (home.sections.isNotEmpty() || home.latestEpisodes.isNotEmpty())) {
                a3HomeCache = now to home
                return@withLock home
            }
            // Network down/slow: show the last payload saved on disk (instant/offline Home) instead of an empty screen.
            a3.cachedHome()?.let { return@withLock it }
            return@withLock a3HomeCache?.second ?: com.fuwanime.data.remote.A3Home(emptyList(), emptyList())
        }
    }

    /** The Home payload saved on disk by an earlier run, or null (used by the cache-first Home load). */
    suspend fun arabicCachedHome(): com.fuwanime.data.remote.A3Home? = withContext(Dispatchers.IO) {
        a3HomeCache?.second ?: anime3rb?.takeIf { enabled("a3") }?.cachedHome()
    }

    /** The saved first page of the "Newest additions" list, or null. */
    suspend fun arabicCachedPopular(): List<Anime>? = withContext(Dispatchers.IO) {
        val items = anime3rb?.takeIf { enabled("a3") }?.cachedBrowse()?.items ?: return@withContext null
        remember(visible(items))
    }

    private suspend fun a3Section(key: String, includeMature: Boolean): List<Anime> {
        val items = arabicHome().sections.firstOrNull { it.key == key }?.items.orEmpty()
        return remember(if (includeMature) items else visible(items))
    }

    /** Anime3rb `catalog:seasonal` ("أنميات الموسم"): the Now Airing rail, 3rb only so every card has a 3rb stream. */
    suspend fun arabicAirNow(includeMature: Boolean = false): Result<List<Anime>> = io {
        a3Section("catalog:seasonal", includeMature)
    }

    /** Anime3rb `catalog:top-rated` ("الأعلى تقييمًا"). */
    suspend fun arabicTopRated(includeMature: Boolean = false): Result<List<Anime>> = io {
        a3Section("catalog:top-rated", includeMature)
    }

    /** Anime3rb `catalog:classics` ("أعمال كلاسيكية"). */
    suspend fun arabicClassics(includeMature: Boolean = false): Result<List<Anime>> = io {
        a3Section("catalog:classics", includeMature)
    }

    /** Anime3rb `latest_titles` ("آخر الأنميات المضافة"). */
    suspend fun arabicLatestTitles(includeMature: Boolean = false): Result<List<Anime>> = io {
        a3Section("latest_titles", includeMature)
    }

    /** Anime3rb `latest_videos` ("أحدث الحلقات"): newest episodes across the catalogue, newest first. */
    suspend fun arabicLatestEpisodes(includeMature: Boolean = false): Result<List<LatestRelease>> = io {
        val releases = arabicHome().latestEpisodes
        if (includeMature) releases else releases.filterNot { it.anime.hasMatureGenre() }
    }

    suspend fun animeSlayerSearch(query: String, includeMature: Boolean = false): Result<List<Anime>> = io {
        val src = animeSlayer?.takeIf { enabled("as") } ?: return@io emptyList()
        val items = src.search(query)
        remember(if (includeMature) items else visible(items))
    }

    // --- Anime3rb browse/search (Arabic catalogue, the fork's primary source) ---

    /**
     * Anime3rb titles list. Optional API filters: [type] (tv/movie/ova/ona/special/tv-special/music/unknown/cm/pv),
     * [genre] (single genre slug), [status] ("running" | "finished"), [sortBy] (addition_date/name/release_date/rate),
     * [sortDir] (asc | desc). Without filters it is the newest-additions feed.
     */
    suspend fun anime3rbBrowse(
        page: Int = 1,
        includeMature: Boolean = false,
        type: String? = null,
        genre: String? = null,
        status: List<String> = emptyList(),
        sortBy: String? = null,
        sortDir: String? = null,
    ): Result<List<Anime>> = io {
        val a3 = anime3rb?.takeIf { enabled("a3") } ?: return@io emptyList()
        val fetched = runCatching { a3.browse(page, type, genre, status, sortBy, sortDir).items }
        val items = fetched.getOrNull() ?: run {
            // Page 1 failing (offline / 503): fall back to the last saved page so Home is not empty.
            if (page == 1 && type.isNullOrBlank() && genre.isNullOrBlank() && status.isEmpty() && sortBy.isNullOrBlank()) {
                a3.cachedBrowse()?.items ?: throw fetched.exceptionOrNull()!!
            }
            throw fetched.exceptionOrNull()!!
        }
        remember(if (includeMature) items else visible(items))
    }

    suspend fun anime3rbLatest(page: Int = 1, includeMature: Boolean = false): Result<List<Anime>> = io {
        val a3 = anime3rb?.takeIf { enabled("a3") } ?: return@io emptyList()
        val items = a3.latest(page).items
        remember(if (includeMature) items else visible(items))
    }

    suspend fun anime3rbSearch(query: String, includeMature: Boolean = false): Result<List<Anime>> = io {
        val a3 = anime3rb?.takeIf { enabled("a3") } ?: return@io emptyList()
        val items = a3.search(query)
        remember(if (includeMature) items else visible(items))
    }

    suspend fun anime3rbGenres(): Result<List<Pair<String, String>>> = io {
        val a3 = anime3rb?.takeIf { enabled("a3") } ?: return@io emptyList()
        a3.genres().map { it.slug to it.name }
    }

    suspend fun otakudesuBrowse(order: String = "ongoing", page: Int = 1, includeMature: Boolean = false): Result<List<Anime>> = io {
        val od = otakudesu?.takeIf { enabled("od") } ?: return@io emptyList()
        val items = od.browse(order, page).items
        remember(if (includeMature) items else visible(items))
    }

    suspend fun otakudesuSearch(query: String, includeMature: Boolean = false): Result<List<Anime>> = io {
        val od = otakudesu?.takeIf { enabled("od") } ?: return@io emptyList()
        val items = od.search(query)
        remember(if (includeMature) items else visible(items))
    }

    private suspend fun <T> io(block: suspend () -> T): Result<T> = withContext(Dispatchers.IO) {
        try {
            Result.success(block())
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }
}
