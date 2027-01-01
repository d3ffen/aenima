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
import java.io.IOException

val OFFLINE_EMPTY = UiText(R.string.common_offline_empty)

/** One load of the Beranda feed. [popular]/[latest] are null when that call failed; [error] only when nothing useful came back. */
data class FeedResult(
    val popular: List<Anime>?,
    val today: List<Anime>,
    val season: List<Anime>,
    /** Anime3rb `catalog:top-rated` ("الأعلى تقييمًا"). */
    val topRated: List<Anime> = emptyList(),
    /** Anime3rb `catalog:classics` ("أعمال كلاسيكية"). */
    val classics: List<Anime> = emptyList(),
    val latest: List<LatestRelease>?,
    val error: Throwable?,
) {
    val hasData: Boolean get() = !popular.isNullOrEmpty() || season.isNotEmpty() || topRated.isNotEmpty() ||
        classics.isNotEmpty() || !latest.isNullOrEmpty()
}

class HomeFeedLoader(private val anime: AnimeRepository, private val today: Day) {

    suspend fun fetch(cacheOnly: Boolean): FeedResult = coroutineScope {
        if (cacheOnly) {
            // Cache-first Home: read the payload saved by an earlier run (instant start / offline), no network.
            val home = anime.arabicCachedHome()
            val popular = anime.arabicCachedPopular()
            val sections = home?.sections.orEmpty()
            fun items(key: String) = sections.firstOrNull { it.key == key }?.items.orEmpty()
            val season = items("catalog:seasonal")
            val topRated = items("catalog:top-rated")
            val classics = items("catalog:classics")
            if ((popular.isNullOrEmpty()) && season.isEmpty() && topRated.isEmpty() && classics.isEmpty() && home?.latestEpisodes.isNullOrEmpty()) {
                return@coroutineScope FeedResult(popular = null, today = emptyList(), season = emptyList(), latest = null, error = IOException("no cached feed"))
            }
            return@coroutineScope FeedResult(
                popular = popular,
                today = emptyList(),
                season = season,
                topRated = topRated,
                classics = classics,
                latest = (home?.latestEpisodes.orEmpty()).take(LATEST_LIMIT),
                error = null,
            )
        }
        // Arabic only: 3rb + Anime Slayer. The old animein API (Rapsodi) and its schedule rail are gone, so nothing
        // that no Arabic catalogue carries can reach the Beranda screen.
        val popularJob = async { anime.arabicPopular(page = 1) }
        // Every rail below comes from the Anime3rb home payload (cached in the repository, one request for all).
        val seasonJob = async { anime.arabicAirNow() }
        val topRatedJob = async { anime.arabicTopRated() }
        val classicsJob = async { anime.arabicClassics() }
        val latestJob = async { anime.arabicLatestEpisodes() }

        val popular = popularJob.await()
        val season = seasonJob.await().getOrDefault(emptyList())
        val topRated = topRatedJob.await().getOrDefault(emptyList())
        val classics = classicsJob.await().getOrDefault(emptyList())
        FeedResult(
            popular = popular.getOrNull(),
            today = emptyList(), // no Arabic schedule endpoint; the rail stays hidden
            season = season,
            topRated = topRated,
            classics = classics,
            latest = latestJob.await().getOrNull()?.take(LATEST_LIMIT),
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
        popular = result.popular.orEmpty().distinctBy { it.id },
        today = result.today.distinctBy { it.id },
        thisSeason = result.season.distinctBy { it.id },
        topRated = result.topRated.distinctBy { it.id },
        classics = result.classics.distinctBy { it.id },
        latest = result.latest.orEmpty().distinctBy { it.anime.id },
        loading = false,
        syncing = true,
        stale = true,
    )
    result.error == null -> HomeFeed(
        popular = (result.popular ?: popular).distinctBy { it.id },
        today = result.today.distinctBy { it.id },
        thisSeason = result.season.distinctBy { it.id },
        topRated = result.topRated.distinctBy { it.id },
        classics = result.classics.distinctBy { it.id },
        latest = (result.latest ?: latest).distinctBy { it.anime.id },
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
