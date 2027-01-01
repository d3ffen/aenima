package com.fuwanime.ui.explore

import com.fuwanime.R
import com.fuwanime.data.manga.titleKey
import com.fuwanime.data.manga.Manga
import com.fuwanime.data.manga.dedupeByTitle
import androidx.annotation.StringRes
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.fuwanime.data.Anime
import com.fuwanime.data.AnimeRepository
import com.fuwanime.data.LibraryRepository
import com.fuwanime.data.SortOrder
import com.fuwanime.data.hasMatureGenre
import com.fuwanime.data.remote.isRajadonghuaId
import com.fuwanime.data.local.SettingsStore
import com.fuwanime.data.manga.MangaRepository
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import com.fuwanime.data.remote.AnimeApiService
import com.fuwanime.util.UiText
import com.fuwanime.util.friendlyText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class StatusFilter(@StringRes val label: Int) {
    ALL(R.string.browse_all), ONGOING(R.string.common_status_airing), FINISHED(R.string.common_status_finished),
}

/** [apiType] is the API's `type` value; null means no type filter. Donghua is source-scoped. */
enum class TypeFilter(@StringRes val label: Int, val apiType: String?, val a3Type: String? = null) {
    ALL(R.string.browse_all, null),
    SERIES(R.string.browse_type_series, "SERIES", "tv"),
    MOVIE(R.string.browse_type_movie, "MOVIE", "movie"),
    LIVE_ACTION(R.string.browse_type_live_action, "LIVE ACTION"),
    ONA(R.string.browse_type_ona, "ONA", "ona"),
    OVA(R.string.browse_type_ova, "OVA", "ova"),
    SPECIAL(R.string.browse_type_special, "SPECIAL", "special"),
    DONGHUA(R.string.browse_type_donghua, "DONGHUA"),
    MANGA(R.string.browse_type_manga2, "MANGA"),
    MANHWA(R.string.browse_type_manhwa, "MANHWA"),
    MANHUA(R.string.browse_type_manhua, "MANHUA"),
    LIGHT_NOVEL(R.string.browse_type_light_novel, "LIGHT_NOVEL");

    /** Content-type match for manga results (Manhwa/Manhua from the source's own type). */
    fun matchesManga(manga: Manga): Boolean = when (this) {
        ALL -> true
        MANGA -> manga.type?.equals("Manga", true) == true
        MANHWA -> manga.type?.equals("Manhwa", true) == true
        MANHUA -> manga.type?.equals("Manhua", true) == true
        LIGHT_NOVEL -> false
        else -> true
    }

    /**
     * Donghua is served by its own source and only shown under [DONGHUA]; ALL and SERIES keep the
     * normal anime catalogs so the two never mix by accident.
     */
    fun matches(anime: Anime): Boolean = when {
        anime.type.equals("DONGHUA", true) || isRajadonghuaId(anime.id) -> this == DONGHUA
        this == DONGHUA -> false
        apiType == null -> true
        else -> anime.type.trim().replace('-', ' ').equals(apiType, ignoreCase = true)
    }

    /** Raw type-string match for places without an [Anime] (e.g. formatting a stored type). */
    fun matches(type: String): Boolean =
        apiType == null || type.trim().replace('-', ' ').equals(apiType, ignoreCase = true)
}

/** Which catalogs a search touches; manga never mixes into an anime-only run (and vice versa). */
enum class SearchKind(@StringRes val label: Int) {
    ANIME(R.string.browse_kind_anime),
    MANGA(R.string.browse_kind_manga),
    ALL(R.string.browse_kind_all);

    val includesAnime: Boolean get() = this != MANGA
    val includesManga: Boolean get() = this != ANIME
}

/** The 18+ switch is the only age control; no in-place age facet can override it. */
data class ExploreFilters(
    val query: String = "",
    val kind: SearchKind = SearchKind.ANIME,
    /** Every selected genre must match (AND). */
    val genres: Set<String> = emptySet(),
    val status: StatusFilter = StatusFilter.ALL,
    val type: TypeFilter = TypeFilter.ALL,
    val sort: SortOrder = SortOrder.POPULAR,
) {
    val activeCount: Int get() = genres.size + listOfNotNull(
        status.takeIf { it != StatusFilter.ALL },
        type.takeIf { it != TypeFilter.ALL },
    ).size
}

data class ExploreUiState(
    val filters: ExploreFilters = ExploreFilters(),
    val results: List<Anime> = emptyList(),
    val loading: Boolean = false,
    val loadingMore: Boolean = false,
    val endReached: Boolean = false,
    val error: UiText? = null,
    /** Anime3rb genres: slug to Arabic name, from /api/v1/genres (used by the genre sheet and chip labels). */
    val genres: List<Pair<String, String>> = emptyList(),
    /** Manga hits, only for kinds that include manga. */
    val mangaResults: List<Manga> = emptyList(),
    val mangaLoading: Boolean = false,
    val kuramanimeLoading: Boolean = false,
    val animekompiLoading: Boolean = false,
    val otakudesuLoading: Boolean = false,
    val anime3rbLoading: Boolean = false,
    val animeSlayerLoading: Boolean = false,
    val donghuaLoading: Boolean = false,
)

class ExploreViewModel(
    private val repo: AnimeRepository,
    private val library: LibraryRepository,
    private val mangaRepository: MangaRepository,
    private val settingsStore: SettingsStore,
    savedState: SavedStateHandle,
) : ViewModel() {

    private val _state = MutableStateFlow(
        ExploreUiState(filters = ExploreFilters(genres = setOfNotNull(savedState.get<String>("genre")?.takeIf { it.isNotBlank() }))),
    )
    val state: StateFlow<ExploreUiState> = _state.asStateFlow()

    val recentSearches: StateFlow<List<String>> =
        library.recentSearches.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** Default-on 18+ filter; it cannot be overridden from the browse UI. */
    val hideMature: StateFlow<Boolean> =
        settingsStore.hideMature.stateIn(viewModelScope, SharingStarted.Eagerly, true)

    /** Arabic only: Anime3rb is the single anime catalogue. */
    private var anime3rbRaw = emptyList<Anime>()
    private var anime3rbNextPage = 3
    private var anime3rbEnd = true
    private var anime3rbJob: Job? = null
    private var mangaJob: Job? = null
    private var loadJob: Job? = null
    private var debounceJob: Job? = null

    init {
        viewModelScope.launch {
            settingsStore.searchKind.first()
                .takeIf { it.isNotBlank() }
                ?.let { name -> runCatching { SearchKind.valueOf(name) }.getOrNull() }
                ?.let { kind -> _state.update { s -> s.copy(filters = s.filters.copy(kind = kind)) } }
            reload()
        }
        viewModelScope.launch {
            // The 77 Anime3rb genres with their Arabic names (slug -> name); cached by the catalog themselves.
            repo.anime3rbGenres().getOrNull()?.takeIf { it.isNotEmpty() }?.let { list ->
                _state.update { it.copy(genres = list) }
                // A genre preset (Home quick genres / saved state) arrived before the slug map: refetch so the
                // API -> slug filter applies to every page, not just the loaded ones.
                if (_state.value.filters.genres.size == 1 && a3GenreSlug(_state.value.filters) != null) reload()
            }
        }
        viewModelScope.launch {
            settingsStore.hideMature.distinctUntilChanged().drop(1).collect { reload() }
        }
    }

    fun onQueryChange(query: String) {
        _state.update { it.copy(filters = it.filters.copy(query = query)) }
        debounceJob?.cancel()
        debounceJob = viewModelScope.launch {
            delay(450)
            reload()
        }
    }

    fun submitSearch(query: String = _state.value.filters.query) {
        debounceJob?.cancel()
        _state.update { it.copy(filters = it.filters.copy(query = query)) }
        viewModelScope.launch { library.addSearch(query) }
        reload()
    }

    fun removeRecent(query: String) = viewModelScope.launch { library.removeSearch(query) }
    fun clearRecent() = viewModelScope.launch { library.clearSearches() }

    fun toggleGenre(genre: String) = updateFilters { it.copy(genres = if (genre in it.genres) it.genres - genre else it.genres + genre) }
    fun setStatus(status: StatusFilter) = updateFilters { it.copy(status = status) }
    fun setType(type: TypeFilter) = updateFilters { it.copy(type = if (type == TypeFilter.DONGHUA) TypeFilter.ALL else type) }
    fun setSort(sort: SortOrder) = updateFilters { it.copy(sort = sort) }

    fun setKind(kind: SearchKind) {
        if (_state.value.filters.kind == kind) return
        _state.update { it.copy(filters = it.filters.copy(kind = kind)) }
        viewModelScope.launch { settingsStore.setSearchKind(kind.name) }
        reload()
    }

    fun clearFilters() = updateFilters {
        it.copy(
            genres = emptySet(),
            status = StatusFilter.ALL,
            type = TypeFilter.ALL,
        )
    }

    /** The 18+ switch is authoritative: no UI facet can bring explicit titles back. */
    private fun animeAllowed(anime: Anime): Boolean =
        !hideMature.value || !anime.hasMatureGenre()

    /** Repository fetches respect the switch; there is no adult-only override anymore. */
    private fun includeMature(): Boolean = !hideMature.value

    private fun updateFilters(change: (ExploreFilters) -> ExploreFilters) {
        val before = _state.value.filters
        val after = change(before)
        if (after == before) return
        _state.update { it.copy(filters = after) }
        // Sort, query, type, status and genre all reach the Anime3rb query now.
        if (after.sort != before.sort || after.query != before.query || after.type != before.type ||
            after.genres != before.genres || after.status != before.status
        ) reload()
        else refilter(fillPage = true)
    }

    fun reload() {
        loadJob?.cancel()
        anime3rbJob?.cancel()
        mangaJob?.cancel()
        val f = _state.value.filters
        anime3rbRaw = emptyList()
        anime3rbNextPage = 3
        anime3rbEnd = true
        val showAnime = f.kind.includesAnime
        _state.update {
            it.copy(
                results = emptyList(),
                mangaResults = if (f.kind.includesManga) it.mangaResults else emptyList(),
                loading = showAnime,
                loadingMore = false,
                endReached = !showAnime,
                error = null,
                kuramanimeLoading = false,
                animekompiLoading = false,
                otakudesuLoading = false,
                animeSlayerLoading = false,
                donghuaLoading = false,
                anime3rbLoading = showAnime,
                mangaLoading = f.kind.includesManga,
            )
        }
        if (!showAnime) {
            _state.update { it.copy(mangaLoading = false) }
        } else {
            searchAnime3rb(f.query)
        }
        if (f.kind.includesManga) searchManga(f.query) else _state.update { it.copy(mangaResults = emptyList(), mangaLoading = false) }
    }

    private fun a3Status(f: ExploreFilters): List<String> = when (f.status) {
        StatusFilter.ALL -> emptyList()
        StatusFilter.ONGOING -> listOf("running")
        StatusFilter.FINISHED -> listOf("finished")
    }

    /** SortOrder -> Anime3rb `sort_by` / `sort_dir` (addition_date is the server default newest-first). */
    private fun a3Sort(f: ExploreFilters): Pair<String, String> = when (f.sort) {
        SortOrder.POPULAR -> "rate" to "desc"
        SortOrder.TITLE -> "name" to "asc"
        SortOrder.LATEST -> "addition_date" to "desc"
    }

    /** Single selected genre -> its Anime3rb slug (the API takes one slug; arrays are ignored). */
    private fun a3GenreSlug(f: ExploreFilters): String? {
        if (f.genres.size != 1) return null
        val name = f.genres.first()
        return _state.value.genres.firstOrNull { it.second == name }?.first
    }

    /** Fetch titles for [page] with the current Explore filters pushed down to the Anime3rb API. */
    private suspend fun a3Browse(f: ExploreFilters, page: Int): Result<List<Anime>> {
        val (sortBy, sortDir) = a3Sort(f)
        return repo.anime3rbBrowse(
            page = page,
            includeMature = includeMature(),
            type = f.type.a3Type,
            genre = a3GenreSlug(f),
            status = a3Status(f),
            sortBy = sortBy,
            sortDir = sortDir,
        )
    }

    /** Anime3rb is the only anime catalogue: search when typing, newest pages when the query is empty. */
    private fun searchAnime3rb(query: String) {
        anime3rbJob?.cancel()
        val q = query.trim()
        anime3rbJob = viewModelScope.launch {
            _state.update { it.copy(anime3rbLoading = true) }
            val result = try {
                if (q.length >= 2) {
                    anime3rbEnd = true
                    repo.anime3rbSearch(q, includeMature())
                } else {
                    val f = _state.value.filters
                    coroutineScope {
                        (1..2).map { page -> async { a3Browse(f, page).getOrDefault(emptyList()) } }
                            .awaitAll().flatten().let { Result.success(it) }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Result.failure(e)
            }
            val items = result.getOrDefault(emptyList()).let { if (q.length >= 2) it.take(50) else it }.distinctBy { it.id }
            anime3rbRaw = items
            anime3rbNextPage = 3
            anime3rbEnd = q.length >= 2 || items.isEmpty()
            _state.update {
                it.copy(
                    anime3rbLoading = false,
                    loading = false,
                    endReached = anime3rbEnd,
                    error = result.exceptionOrNull()?.takeIf { items.isEmpty() }?.friendlyText(),
                )
            }
            refilter(fillPage = false)
        }
    }

    fun loadMore() {
        val s = _state.value
        if (!s.filters.kind.includesAnime || s.endReached || s.loading || s.loadingMore || s.anime3rbLoading) return
        if (s.filters.query.trim().length >= 2) return
        if (loadJob?.isActive == true) return
        loadJob = viewModelScope.launch {
            _state.update { it.copy(loadingMore = true) }
            val page = anime3rbNextPage
            val result = try {
                a3Browse(_state.value.filters, page)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Result.failure(e)
            }
            val items = result.getOrDefault(emptyList())
            if (items.isEmpty() || result.isFailure) {
                anime3rbEnd = true
            }
            if (items.isNotEmpty()) {
                anime3rbNextPage = page + 1
                anime3rbRaw = (anime3rbRaw + items).distinctBy { it.id }
            }
            _state.update {
                it.copy(
                    loadingMore = false,
                    endReached = anime3rbEnd,
                    error = result.exceptionOrNull()?.friendlyText() ?: it.error,
                )
            }
            refilter(fillPage = false)
        }
    }

    /** Manga hits from 3asq, the only manga source this fork lists. */
    private fun searchManga(query: String) {
        mangaJob?.cancel()
        val q = query.trim()
        if (q.length < 2 || !_state.value.filters.kind.includesManga) {
            _state.update { it.copy(mangaResults = emptyList(), mangaLoading = false) }
            return
        }
        mangaJob = viewModelScope.launch {
            _state.update { it.copy(mangaLoading = true) }
            val items = try {
                mangaRepository.searchArabicOnly(q)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                emptyList()
            }
            val merged = dedupeByTitle(items.distinctBy { it.id })
                .filter { !hideMature.value || !it.hasMatureTag() }
                .take(60)
            _state.update { it.copy(mangaResults = merged, mangaLoading = false) }
            refilter(fillPage = false)
        }
    }

    private fun refilter(fillPage: Boolean): Int {
        val f = _state.value.filters
        val a3Filtered = if (!f.kind.includesAnime) emptyList() else anime3rbRaw.filter { a ->
            (f.query.trim().length >= 2 || matchesGenres(a, f.genres)) &&
                when (f.status) {
                    StatusFilter.ALL -> true
                    StatusFilter.ONGOING -> a.isOngoing
                    StatusFilter.FINISHED -> !a.isOngoing && !a.isUpcoming
                } &&
                f.type.matches(a) &&
                animeAllowed(a)
        }
        val merged = a3Filtered
            .distinctBy { it.id }
            .distinctBy { titleKey(it.title).ifEmpty { it.title.trim().lowercase() } }
        val mangaShown = if (f.kind.includesManga) {
            _state.value.mangaResults.filter { m ->
                matchesGenres(m, f.genres) &&
                    f.type.matchesManga(m) &&
                    (f.query.trim().length >= 2 || f.genres.isEmpty()) &&
                    (!hideMature.value || !m.hasMatureTag())
            }
        } else emptyList()
        _state.update { it.copy(results = merged, mangaResults = mangaShown) }
        if (fillPage && merged.size < MIN_BATCH && !_state.value.endReached) loadMore()
        return merged.size + mangaShown.size
    }

    private companion object {
        const val MIN_BATCH = 18
    }
}
