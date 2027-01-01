package com.fuwanime.data.remote

import com.fuwanime.data.Anime
import com.fuwanime.data.AnimeRepository
import com.fuwanime.util.Day
import com.fuwanime.util.airTime
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * The weekly airing schedule (Schedule tab + Home "today" strip), from Mirai Anime's
 * <https://miraianime.net/schedule/> page.
 *
 * The page itself only paints an empty grid: a tiny inline `schedule_vars = {ajax_url, nonce}` block and
 * `anime-schedule.js` POST `action=get_anime_schedule&day=all&_ajax_nonce=<nonce>` to `admin-ajax.php`, which answers
 * `{success, data:{html, last_updated}}` where `html` is the full week's cards (title, poster, day, HH:mm, next
 * episode, `data-airing`). The site lists every time in Riyadh time (Asia/Riyadh).
 *
 * Every entry is resolved to the Anime3rb title of the same name so a tap opens the Arabic catalogue entry and plays
 * from 3rb; titles that exist only on Mirai Anime are dropped instead of leading to a dead page.
 */
class MiraiScheduleRepository(
    client: OkHttpClient,
    private val anime: AnimeRepository,
    private val base: () -> String = { BASE },
) {
    private val client = client.newBuilder().callTimeout(CALL_TIMEOUT_S, TimeUnit.SECONDS).build()

    @Volatile private var nonce: String? = null
    @Volatile private var cachedAt: Long = 0L
    @Volatile private var cachedEntries: List<MiraiScheduleParse.Card> = emptyList()

    /** Resolved titleKey -> Anime (null = searched once, no 3rb match). Guarded by its own monitor. */
    private val resolved = LinkedHashMap<String, Anime?>()

    /** Airing entries of [day], resolved to Anime3rb titles, earliest first. */
    suspend fun day(day: Day): Result<List<Anime>> = withContext(Dispatchers.IO) {
        runCatching {
            val entries = entries().filter { it.day == day }
            if (entries.isEmpty()) return@runCatching emptyList()
            withTimeoutOrNull(DAY_TIMEOUT_MS) {
                val gate = Semaphore(2)
                coroutineScope {
                    entries.map { e -> async { gate.withPermit { resolve(e) } } }.awaitAll()
                }
            }?.filterNotNull().orEmpty()
                .distinctBy { it.id }
                .sortedBy { airTime(it.nextAirTime).ifBlank { "99" } }
        }
    }

    private fun entries(): List<MiraiScheduleParse.Card> {
        val now = System.currentTimeMillis()
        if (cachedEntries.isNotEmpty() && now - cachedAt < CACHE_TTL_MS) return cachedEntries
        val fresh = fetchEntries()
        cachedEntries = fresh
        cachedAt = now
        return fresh
    }

    private fun fetchEntries(): List<MiraiScheduleParse.Card> {
        var token = nonce ?: fetchNonce().also { nonce = it }
        var json = runCatching { requestSchedule(token) }.getOrNull()
        if (json == null || !json.optBoolean("success", false)) {
            // The WordPress nonce expires (12-24h): fetch a fresh page and retry once.
            token = fetchNonce().also { nonce = it }
            json = requestSchedule(token)
        }
        val html = json.optJSONObject("data")?.optString("html").orEmpty()
        if (html.isBlank()) throw IOException("Mirai schedule: empty answer")
        return MiraiScheduleParse.cards(html)
    }

    private fun fetchNonce(): String {
        val req = Request.Builder().url("${base()}/schedule/")
            .header("User-Agent", UA).header("Accept-Language", "ar, en;q=0.8").build()
        client.newCall(req).execute().use { r ->
            if (!r.isSuccessful) throw IOException("Mirai schedule HTTP ${r.code}")
            val body = r.body?.string().orEmpty()
            return Regex(""""nonce"\s*:\s*"([A-Za-z0-9]+)"""").find(body)?.groupValues?.get(1)
                ?: throw IOException("Mirai schedule: nonce not found")
        }
    }

    private fun requestSchedule(token: String): JSONObject {
        val form = FormBody.Builder()
            .add("action", "get_anime_schedule")
            .add("day", "all")
            .add("_ajax_nonce", token)
            .build()
        val req = Request.Builder().url("${base()}/wp-admin/admin-ajax.php")
            .header("User-Agent", UA).header("Accept-Language", "ar, en;q=0.8")
            .header("Referer", "${base()}/schedule/").header("X-Requested-With", "XMLHttpRequest")
            .post(form).build()
        client.newCall(req).execute().use { r ->
            if (!r.isSuccessful) throw IOException("Mirai schedule HTTP ${r.code}")
            return JSONObject(r.body?.string().orEmpty())
        }
    }

    /** Mirai title -> Anime3rb title (same normalised name, or one of its alternative names), with the air time. */
    private suspend fun resolve(e: MiraiScheduleParse.Card): Anime? {
        val key = MiraiScheduleParse.titleKey(e.title)
        if (key.isBlank()) return null
        synchronized(resolved) { if (resolved.containsKey(key)) return resolved[key] }
        var hit: Anime? = null
        for (q in MiraiScheduleParse.variants(e.title)) {
            val hits = runCatching { anime.anime3rbSearch(q, includeMature = true) }
                .getOrNull()?.getOrNull().orEmpty()
            hit = hits.firstOrNull { MiraiScheduleParse.titleKey(it.title) == key }
                ?: hits.firstOrNull { h ->
                    MiraiScheduleParse.names(h).any { it == key || (it.length >= 4 && key.startsWith(it)) }
                }
            if (hit != null) break
        }
        synchronized(resolved) { resolved[key] = hit }
        return hit?.copy(nextAirTime = e.airTime)
    }

    private companion object {
        const val UA = "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0 Mobile Safari/537.36"
        const val BASE = "https://miraianime.net"
        const val CALL_TIMEOUT_S = 30L
        const val CACHE_TTL_MS = 30 * 60 * 1000L
        const val DAY_TIMEOUT_MS = 45_000L
    }
}

/** Pure parsing helpers for the Mirai Anime schedule (kept separate so JVM tests need no network/Android). */
internal object MiraiScheduleParse {
    data class Card(val title: String, val day: Day, val airTime: String)

    fun cards(html: String): List<Card> {
        val chunks = html.split("<div class=\"anime-card\"").drop(1)
        return chunks.mapNotNull { c ->
            val title = Regex("""<h3 title="([^"]+)"""").find(c)?.groupValues?.get(1)
                ?.let(::decodeEntities)?.trim().orEmpty()
            if (title.isBlank()) return@mapNotNull null
            val day = dayOf(Regex("""fa-calendar-alt"></i>\s*([^<\s]+)""").find(c)?.groupValues?.get(1)) ?: return@mapNotNull null
            val airing = Regex("""data-airing="([^"]+)"""").find(c)?.groupValues?.get(1)?.trim().orEmpty()
            val time = Regex("""fa-clock"></i>\s*([0-9]{1,2}:[0-9]{2})""").find(c)?.groupValues?.get(1).orEmpty()
            val airTime = airing.take(16).takeIf { it.length == 16 } ?: time
            Card(title, day, airTime)
        }
    }

    fun dayOf(name: String?): Day? = when (name?.trim()) {
        "السبت" -> Day.SATURDAY
        "الأحد" -> Day.SUNDAY
        "الإثنين", "الاثنين" -> Day.MONDAY
        "الثلاثاء" -> Day.TUESDAY
        "الأربعاء" -> Day.WEDNESDAY
        "الخميس" -> Day.THURSDAY
        "الجمعة" -> Day.FRIDAY
        else -> null
    }

    fun names(anime: Anime): List<String> =
        (listOf(anime.title) + anime.alternativeTitles.split(',')).map(::titleKey).filter { it.isNotEmpty() }

    /**
     * Search queries for a Mirai title: the full title, then the base name without a season suffix
     * ("Akane-banashi 2nd Season" -> "Akane-banashi") or year tag, then the part before a colon.
     */
    fun variants(title: String): List<String> {
        val out = LinkedHashSet<String>()
        val full = title.trim()
        if (full.isNotEmpty()) out += full
        val base = full
            .replace(Regex("""\s+\d+(?:st|nd|rd|th)\s+Season\b.*$""", RegexOption.IGNORE_CASE), "")
            .replace(Regex("""\s+Season\s+\d+\b.*$""", RegexOption.IGNORE_CASE), "")
            .replace(Regex("""\s*\((?:TV|ONA|OVA|Movie)(?:\s*\d{4})?\)\s*$""", RegexOption.IGNORE_CASE), "")
            .replace(Regex("""\s*\(\d{4}\)\s*$"""), "")
            .trim()
        if (base.isNotEmpty() && base != full) out += base
        base.substringBefore(':').trim().takeIf { it.length >= 4 && it != base }?.let { out += it }
        return out.toList()
    }

    fun titleKey(value: String): String = value.lowercase().filter { it.isLetterOrDigit() }

    private fun decodeEntities(value: String): String = value
        .replace("&quot;", "\"").replace("&#039;", "'").replace("&#8217;", "’")
        .replace("&amp;", "&").replace("&lt;", "<").replace("&gt;", ">")
}
