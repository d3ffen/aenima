package com.fuwanime.ui.home

import com.fuwanime.data.Anime
import com.fuwanime.data.AnimeRepository
import com.fuwanime.data.LatestRelease
import com.fuwanime.data.SortOrder
import com.fuwanime.util.Day
import com.fuwanime.R
import com.fuwanime.util.UiText
import com.fuwanime.util.friendlyText
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope

val OFFLINE_EMPTY = UiText(R.string.common_offline_empty)

/** One load of the Beranda feed. [popular]/[latest] are null when that call failed; [error] only when nothing useful came back. */
data class FeedResult(
    val popular: List<Anime>?,
    val today: List<Anime>,
    val season: List<Anime>,
    /** Anime Slayer's top_anime ranking: the "most watched" rail. */
    val mostWatched: List<Anime> = emptyList(),
    val latest: List<LatestRelease>?,
    val error: Throwable?,
) {
    val hasData: Boolean get() = !popular.isNullOrEmpty() || season.isNotEmpty() || !latest.isNullOrEmpty()
}

class HomeFeedLoader(private val anime: AnimeRepository, private val today: Day) {

    suspend fun fetch(cacheOnly: Boolean): FeedResult = coroutineScope {
        // Arabic only: 3rb + Anime Slayer. The old animein API (Rapsodi) and its schedule rail are gone, so nothing
        // that no Arabic catalogue carries can reach the Beranda screen.
        val popularJob = async { anime.arabicPopular(page = 1) }
        val seasonJob = async { anime.arabicAirNow() }
        val watchedJob = async { anime.arabicMostWatched() }

        val popular = popularJob.await()
        val season = seasonJob.await().getOrDefault(emptyList())
        val mostWatched = watchedJob.await().getOrDefault(emptyList())
        FeedResult(
            popular = popular.getOrNull(),
            today = emptyList(), // no Arabic schedule endpoint; the rail stays hidden
            season = season,
            mostWatched = mostWatched,
            latest = null, // the "latest episodes" rail came from the old API
            error = popular.exceptionOrNull()?.takeIf { season.isEmpty() },
        )
    }

    private companion object {
        const val LATEST_LIMIT = 20
    }
}

/**
 * Applies a load to the feed; null means "ignore it" (an empty or late cache read). Cached data shows at once and keeps
 * [HomeFeed.stale] until the network answers; a failed network load never replaces data already on screen.
 */
fun HomeFeed.reduce(
    result: FeedResult,
    fromCache: Boolean,
    online: Boolean,
    /** A network load the offline fallback answered from cache: show it, but keep it marked stale. */
    servedFromCache: Boolean = false,
): HomeFeed? = when {
    fromCache && (!stale && hasData) -> null
    fromCache && (result.error != null || !result.hasData) -> null
    fromCache -> HomeFeed(
        popular = result.popular.orEmpty(),
        today = result.today,
        thisSeason = result.season,
        mostWatched = result.mostWatched,
        latest = result.latest.orEmpty(),
        loading = false,
        syncing = true,
        stale = true,
    )
    result.error == null -> HomeFeed(
        popular = result.popular ?: popular,
        today = result.today,
        thisSeason = result.season,
        mostWatched = result.mostWatched.ifEmpty { mostWatched },
        latest = result.latest ?: latest,
        loading = false,
        stale = servedFromCache,
    )
    hasData -> copy(loading = false, refreshing = false, syncing = false, error = null)
    else -> copy(
        loading = false,
        refreshing = false,
        syncing = false,
        error = if (online) result.error.friendlyText() else OFFLINE_EMPTY,
    )
}

/** Back online: refresh only when what is on screen came from the cache. */
fun shouldAutoRefresh(feed: HomeFeed): Boolean = feed.stale
