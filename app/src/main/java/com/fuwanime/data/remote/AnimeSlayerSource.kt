package com.fuwanime.data.remote

import com.fuwanime.data.Anime
import com.fuwanime.data.Episode
import com.fuwanime.data.EpisodeStream
import com.fuwanime.data.StreamSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

const val AS_PREFIX = "as:"

fun isAnimeSlayerId(id: String): Boolean = id.startsWith(AS_PREFIX)

/** "as:<animeId>" for a title, "as:<animeId>:<episodeId>" for an episode. */
object AnimeSlayerId {
    fun anime(animeId: String): String = "$AS_PREFIX$animeId"
    fun episode(animeId: String, episodeId: String): String = "$AS_PREFIX$animeId:$episodeId"

    fun animeId(id: String): String = id.removePrefix(AS_PREFIX).substringBefore(':')
    fun episodeId(id: String): String? = id.removePrefix(AS_PREFIX).substringAfter(':', "").ifBlank { null }
}

data class AsPage(val items: List<Anime>, val hasMore: Boolean)

/**
 * Anime Slayer (anslayer.com) — the Arabic catalogue behind the `com.anslayer` app (v1.5.5, pulled from the phone and
 * decompiled on 2026-12-11). Recovered from `x3/d` (base url) and `a4/a` (the OkHttp interceptor):
 *
 *   base     https://anslayer.com/anime/public/
 *   headers  Client-Id: android-app2
 *            Client-Secret: 7befba6263cc14c90d2f1d6da2c5cf9b251bfbbd
 *            Accept: application/json          (added for POST/PUT/PATCH: Content-Type: application/x-www-form-urlencoded)
 *
 * Endpoints used here (the app registers 77; these are the public catalogue ones):
 *   GET animes/get-published-animes?json={" _offset":0,"_limit":20,"_order_by":"latest_first","list_type":"…"}
 *       list_type ∈ latest_episodes | anime_list | currently_airing | latest_updated_episode | top_anime | top_tv |
 *                   top_movie | featured | filter | schedule … ;  _order_by ∈ latest_first | anime_name_asc |
 *                   anime_year_desc | anime_rating_desc | best_match …
 *       search = list_type "filter" + the `anime_name` key (that is the name the app sends).
 *   GET anime/get-anime-details?anime_id=<id>&fetch_episodes=Yes&more_info=No
 *       -> anime_description / anime_genres / anime_keywords are Arabic, and episodes[].episode_name is
 *          "الحلقة : N"; each episode carries episode_urls[] (episode_server_name + episode_url).
 *
 * Playback: their `episode_urls` are their own PHP relays (`…/vq.php?f=<slug>&e=<n>` on anslayer.com and
 * `a-reslayer.com/la/public/api/f?n=<slug>`), which answer 404 / do not resolve at all today, and the real player is
 * their Zipline (Kotlin/JS) runtime + EZV Player app (`com.player.easy`). This source therefore serves the catalogue,
 * the Arabic description and the episode list; `stream()` reports what is playable (nothing) and playback is delegated
 * to the Anime3rb catalogue by [com.fuwanime.data.AnimeRepository].
 */
class AnimeSlayerSource(
    client: OkHttpClient,
    private val base: () -> String = { BASE },
) {
    private val client = client.newBuilder().callTimeout(CALL_TIMEOUT_S, TimeUnit.SECONDS).build()

    private fun request(url: String): Request.Builder = Request.Builder()
        .url(url)
        .header("Client-Id", CLIENT_ID)
        .header("Client-Secret", CLIENT_SECRET)
        .header("Accept", "application/json")
        .header("Accept-Language", "ar")
        .header("User-Agent", UA)

    private suspend fun get(url: String): String = withContext(Dispatchers.IO) {
        client.newCall(request(url).build()).execute().use { r ->
            if (!r.isSuccessful) throw IOException("AnimeSlayer HTTP ${r.code}")
            r.body?.string().orEmpty()
        }
    }

    private suspend fun published(body: (StringBuilder) -> Unit): String {
        val json = StringBuilder("{")
        body(json)
        json.append('}')
        val url = "${base()}animes/get-published-animes?json=" + URLEncoder.encode(json.toString(), "UTF-8")
        return get(url)
    }

    /** [listType] e.g. "anime_list", "latest_episodes", "top_anime", "currently_airing". */
    suspend fun browse(page: Int = 1, listType: String = "anime_list", orderBy: String = "latest_first"): AsPage {
        val offset = (page - 1).coerceAtLeast(0) * PAGE_SIZE
        val json = published { sb ->
            sb.append("\"_offset\":").append(offset)
            sb.append(",\"_limit\":").append(PAGE_SIZE)
            sb.append(",\"_order_by\":\"").append(orderBy).append('"')
            sb.append(",\"list_type\":\"").append(listType).append('"')
            sb.append(",\"just_info\":\"Yes\"")
        }
        return AnimeSlayerParse.page(json)
    }

    suspend fun latest(page: Int = 1): AsPage = browse(page, "latest_episodes")

    suspend fun search(query: String): List<Anime> {
        val q = query.trim()
        if (q.isEmpty()) return emptyList()
        val json = published { sb ->
            sb.append("\"_offset\":0,\"_limit\":").append(SEARCH_LIMIT)
            sb.append(",\"_order_by\":\"best_match\"")
            sb.append(",\"list_type\":\"filter\"")
            sb.append(",\"anime_name\":").append(JSONObject.quote(q))
            sb.append(",\"just_info\":\"Yes\"")
        }
        return AnimeSlayerParse.titles(json)
    }

    suspend fun detail(animeId: String): Anime {
        val id = AnimeSlayerId.animeId(animeId)
        if (id.isBlank()) throw IOException("Invalid AnimeSlayer id")
        return AnimeSlayerParse.detail(get("${base()}anime/get-anime-details?anime_id=$id&fetch_episodes=Yes&more_info=No"), id)
    }

    /** Newest first, like the app's own list. */
    suspend fun episodes(animeId: String): List<Episode> {
        val id = AnimeSlayerId.animeId(animeId)
        if (id.isBlank()) throw IOException("Invalid AnimeSlayer id")
        val json = get("${base()}anime/get-anime-details?anime_id=$id&fetch_episodes=Yes&more_info=No")
        return AnimeSlayerParse.episodes(json, id)
    }

    /** Their relays are dead for third parties (404 / NXDOMAIN), so nothing playable is reported. */
    suspend fun stream(episodeId: String): EpisodeStream {
        val animeId = AnimeSlayerId.animeId(episodeId)
        val episode = AnimeSlayerParse.episodeOf(
            get("${base()}anime/get-anime-details?anime_id=$animeId&fetch_episodes=Yes&more_info=No"),
            episodeId,
        )
        return EpisodeStream(episode, emptyList<StreamSource>())
    }

    companion object {
        const val BASE = "https://anslayer.com/anime/public/"
        const val CLIENT_ID = "android-app2"
        const val CLIENT_SECRET = "7befba6263cc14c90d2f1d6da2c5cf9b251bfbbd"
        const val UA = "okhttp/4.12.0"
        private const val CALL_TIMEOUT_S = 20L
        private const val PAGE_SIZE = 24
        private const val SEARCH_LIMIT = 24
    }
}

/** Pure readers over the Anime Slayer payloads, kept apart from the network so they can be tested on fixtures. */
object AnimeSlayerParse {
    private fun JSONObject.str(key: String): String = if (isNull(key)) "" else optString(key).trim()

    private fun JSONArray.objects(): List<JSONObject> = (0 until length()).mapNotNull { optJSONObject(it) }

    private fun data(root: JSONObject): List<JSONObject> =
        root.optJSONObject("response")?.optJSONArray("data")?.objects().orEmpty()

    private fun status(raw: String): String = when {
        raw.contains("Currently", true) || raw.contains("Airing", true) -> "ONGOING"
        raw.contains("Finished", true) || raw.contains("Completed", true) -> "COMPLETED"
        raw.contains("Not Yet", true) || raw.contains("Upcoming", true) -> "UPCOMING"
        else -> raw.uppercase()
    }

    private fun type(raw: String): String = when (raw.lowercase()) {
        "tv", "tv series", "series" -> "SERIES"
        "movie", "film" -> "MOVIE"
        "ova" -> "OVA"
        "ona" -> "ONA"
        "special", "tv special" -> "SPECIAL"
        else -> raw.uppercase()
    }

    /** "دراما, رومانسي, مدرسي" -> ["دراما", "رومانسي", "مدرسي"] */
    private fun genres(raw: String): List<String> =
        raw.split(',', '،').map { it.trim() }.filter { it.isNotEmpty() }

    fun toAnime(o: JSONObject): Anime? {
        val id = o.str("anime_id")
        if (id.isBlank()) return null
        val poster = o.str("anime_cover_image_url")
        val cover = o.str("anime_cover_image_full_url").ifBlank { o.str("anime_banner_image_url") }
        val keywords = o.str("anime_keywords")
        return Anime(
            id = AnimeSlayerId.anime(id),
            title = o.str("anime_name").ifBlank { o.str("anime_english_title") }.ifBlank { id },
            synopsis = o.str("anime_description"),
            alternativeTitles = keywords,
            poster = poster,
            cover = cover.ifBlank { poster },
            type = type(o.str("anime_type")),
            year = o.str("anime_release_year").take(4).takeIf { it.length == 4 && it.all(Char::isDigit) }.orEmpty(),
            status = status(o.str("anime_status")),
            genres = genres(o.str("anime_genres")),
        )
    }

    fun page(json: String): AsPage = runCatching {
        val root = JSONObject(json)
        val items = data(root).mapNotNull { toAnime(it) }
        val meta = root.optJSONObject("response")?.optJSONObject("meta_data")
        val limit = meta?.optString("_limit")?.toIntOrNull() ?: items.size
        AsPage(items, items.size >= limit && limit > 0)
    }.getOrDefault(AsPage(emptyList(), false))

    fun titles(json: String): List<Anime> =
        runCatching { data(JSONObject(json)).mapNotNull { toAnime(it) } }.getOrDefault(emptyList())

    fun detail(json: String, animeId: String): Anime {
        val o = JSONObject(json).optJSONObject("response") ?: throw IOException("AnimeSlayer: empty detail")
        return toAnime(o)?.copy(id = AnimeSlayerId.anime(animeId)) ?: throw IOException("AnimeSlayer: unreadable detail")
    }

    /** `response.episodes.data[]`, newest first. */
    fun episodes(json: String, animeId: String): List<Episode> = runCatching {
        val arr = JSONObject(json).optJSONObject("response")?.optJSONObject("episodes")?.optJSONArray("data")
            ?: return emptyList()
        arr.objects().mapNotNull { e ->
            val episodeId = e.str("episode_id").ifBlank { return@mapNotNull null }
            Episode(
                id = AnimeSlayerId.episode(animeId, episodeId),
                number = e.str("episode_number"),
                title = e.str("episode_name"),
            )
        }.sortedByDescending { it.sortKey }
    }.getOrDefault(emptyList())

    /** The one episode a stream request asked for, or null when the payload no longer carries it. */
    fun episodeOf(json: String, episodeId: String): Episode? {
        val animeId = AnimeSlayerId.animeId(episodeId)
        val wanted = AnimeSlayerId.episodeId(episodeId) ?: return null
        return episodes(json, animeId).firstOrNull { it.id == AnimeSlayerId.episode(animeId, wanted) }
    }

    /** Server links as the API reports them; empty for ids it does not know. */
    fun episodeUrls(json: String, episodeId: String): List<Pair<String, String>> = runCatching {
        val wanted = AnimeSlayerId.episodeId(episodeId) ?: return emptyList()
        val arr = JSONObject(json).optJSONObject("response")?.optJSONObject("episodes")?.optJSONArray("data")
            ?: return emptyList()
        arr.objects().firstOrNull { it.str("episode_id") == wanted }
            ?.optJSONArray("episode_urls")?.objects()
            ?.mapNotNull { u -> u.str("episode_url").ifBlank { null }?.let { u.str("episode_server_name") to it } }
            .orEmpty()
    }.getOrDefault(emptyList())
}

/** Case/punctuation-insensitive title match, used when borrowing another catalogue's Arabic description. */
internal fun animeSlayerTitleMatches(candidate: String, wanted: String): Boolean {
    fun norm(s: String) = s.lowercase().filter { it.isLetterOrDigit() }
    val a = norm(candidate)
    val b = norm(wanted)
    return a.isNotEmpty() && b.isNotEmpty() && (a == b || a.startsWith(b) || b.startsWith(a))
}

internal fun hasArabicScript(text: String): Boolean = text.any { it in '\u0600'..'\u06FF' }

/** True when [url] points at a page the app's own resolvers can turn into a playable file. */
internal fun isPlayableRelay(url: String): Boolean {
    val host = url.toHttpUrlOrNull()?.host ?: return false
    // Their own relays answer 404 for third parties; anything else (an mp4/m3u8 or a known host) is left to VideoHosts.
    return host != "anslayer.com" && !host.endsWith(".anslayer.com") && host != "a-reslayer.com"
}
