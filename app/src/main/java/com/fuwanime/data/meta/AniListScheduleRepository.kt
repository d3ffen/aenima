package com.fuwanime.data.meta

import com.fuwanime.data.Anime
import com.fuwanime.data.AnimeRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * The weekly airing schedule (Schedule tab), from AniList's `airingSchedules` GraphQL field. The old animein schedule
 * endpoint answers behind a Cloudflare challenge and Animekompi is not in this fork's catalogue, so AniList is the
 * schedule source: every entry is then resolved to the Anime3rb title of the same name (so tapping a card opens the
 * Arabic catalogue entry and plays); AniList-only titles (no 3rb match) are dropped instead of leading to a dead page.
 */
class AniListScheduleRepository(
    private val api: AniListApi,
    private val anime: AnimeRepository,
) {
    /** Airing entries with `airingAt` in `[fromSec, toSec)` (epoch seconds), as Arabic-catalogue Anime. */
    suspend fun day(fromSec: Long, toSec: Long): Result<List<Anime>> = withContext(Dispatchers.IO) {
        runCatching {
            val response = api.query(GraphQlRequest(SCHEDULE_QUERY, mapOf("from" to fromSec, "to" to toSec)))
            val entries = response.data?.page?.airingSchedules.orEmpty()
                .filter { it.media != null && it.airingAt > 0 }
                .sortedBy { it.airingAt }
            withTimeoutOrNull(DAY_TIMEOUT_MS) {
                coroutineScope {
                    entries.map { e -> async { resolve(e) } }.awaitAll()
                }
            }?.filterNotNull().orEmpty()
        }
    }

    /** One airing entry -> the 3rb title with the same name (Arabic or alternative), with nextAirTime filled in. */
    private suspend fun resolve(entry: AniListAiringSchedule): Anime? {
        val media = entry.media ?: return null
        val names = listOfNotNull(media.title.romaji, media.title.english)
            .map { it.trim() }.filter { it.isNotEmpty() }
            .distinct()
        for (name in names) {
            val hits = runCatching { anime.anime3rbSearch(name) }.getOrNull()?.getOrNull().orEmpty()
            val key = titleKey(name)
            val hit = hits.firstOrNull { titleKey(it.title) == key }
                ?: hits.firstOrNull { a ->
                    val alt = a.alternativeTitles.split(',').map { titleKey(it) }
                    key in alt
                }
            if (hit != null) {
                return hit.copy(nextAirTime = localTime(entry.airingAt), airedStart = hit.airedStart.ifBlank { fuzzyDate(media) })
            }
        }
        return null
    }

    private fun fuzzyDate(media: AniListMedia): String {
        val y = media.startDate?.year ?: return ""
        val m = media.startDate.month ?: return "$y"
        val d = media.startDate.day ?: return "%04d-%02d".format(Locale.US, y, m)
        return "%04d-%02d-%02d".format(Locale.US, y, m, d)
    }

    private fun localTime(epochSec: Long): String =
        SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date(epochSec * 1000))

    private fun titleKey(value: String): String = value.lowercase().filter { it.isLetterOrDigit() }

    private companion object {
        const val DAY_TIMEOUT_MS = 25_000L
    }
}
