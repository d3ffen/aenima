package com.fuwanime.data.remote

import com.fuwanime.data.Anime
import com.fuwanime.data.Episode
import com.fuwanime.data.LatestRelease
import com.fuwanime.data.EpisodeStream
import com.fuwanime.data.StreamSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

const val A3_PREFIX = "a3:"

fun isAnime3rbId(id: String): Boolean = id.startsWith(A3_PREFIX)

/** Encodes identity as a3:<slug> for a title and a3:<slug>:<number> for an episode. */
object Anime3rbId {
    fun anime(slug: String): String = "$A3_PREFIX$slug"
    fun episode(slug: String, number: String): String = "$A3_PREFIX$slug:$number"

    fun parts(id: String): Pair<String, String?>? {
        if (!isAnime3rbId(id)) return null
        val body = id.removePrefix(A3_PREFIX)
        val i = body.indexOf(':')
        val slug = if (i < 0) body else body.substring(0, i)
        if (slug.isBlank()) return null
        return slug to if (i < 0) null else body.substring(i + 1).ifBlank { null }
    }
}

data class A3Page(val items: List<Anime>, val hasMore: Boolean, val page: Int = 1)

data class A3Genre(val slug: String, val name: String)

/** One curated rail of `/api/v1/home` (`catalog:seasonal`, `catalog:top-rated`, `catalog:classics`, `latest_titles`). */
data class A3Section(val key: String, val title: String, val items: List<Anime>)

/** The home payload: every rail plus the newest episodes feed. */
data class A3Home(val sections: List<A3Section>, val latestEpisodes: List<LatestRelease>)

/**
 * Anime3rb (anime3rb.com), the Arabic catalogue this fork ships as its primary source (verified 2026-12-10).
 * It is the only Arabic source with a documented-ish JSON surface, so nothing here scrapes listings:
 * - Titles:  GET /api/v1/titles?page=N[&type=tv]  -> {data[], meta{current_page,last_page}, sort{by,dir}}
 *            the server's default order is addition_date desc, so page 1 is the newest additions.
 * - Search:  GET /api/v1/search?q=<q>             -> {data[], took_ms}
 * - Detail:  GET /api/v1/titles/<slug>            -> {data{..., episodes[], genres[]}} as JSON
 * - Genres:  GET /api/v1/genres                   -> {data[{slug,name}]}
 * - Stream:  GET /episode/<slug>/<n> (HTML) carries an escaped JSON blob with a signed `video_url`;
 *            that player page holds `var video_sources = [{src,label,res,premium}]` with signed mp4 urls.
 *            The 1080p entry is premium (empty src), the free tiers are 1080p/720p/480p.
 * Titles, synopses and episode names all arrive in Arabic, which is the point of the fork.
 */
class Anime3rbSource(
    client: OkHttpClient,
    private val base: () -> String = { BASE },
    /** Directory for the last `/api/v1/home` and `/api/v1/titles?page=1` payloads: instant and offline Home. */
    private val cacheDir: java.io.File? = null,
) {
    private val client = client.newBuilder().callTimeout(CALL_TIMEOUT_S, TimeUnit.SECONDS).build()

    val currentBase: String get() = base()

    private fun request(url: String, referer: String? = null): Request.Builder =
        Request.Builder().url(url).header("User-Agent", UA).header("Accept-Language", "ar, en;q=0.8")
            .apply { if (referer != null) header("Referer", referer) }

    private suspend fun get(url: String, referer: String? = null): String = withContext(Dispatchers.IO) {
        // Anime3rb answers 503 when a burst hits it; two short retries turn that into a normal answer.
        var last: IOException? = null
        for (attempt in 0..2) {
            val r = runCatching { client.newCall(request(url, referer).build()).execute() }.getOrNull()
            if (r == null) {
                last = IOException("Anime3rb: network error")
            } else {
                r.use { resp ->
                    if (resp.isSuccessful) return@withContext resp.body?.string().orEmpty()
                    last = IOException("Anime3rb HTTP ${resp.code}")
                    if (resp.code != 503 && resp.code != 429) throw last!!
                }
            }
            if (attempt < 2) Thread.sleep(500L * (attempt + 1))
        }
        throw last ?: IOException("Anime3rb: request failed")
    }

    private fun cacheFile(name: String): java.io.File? = cacheDir?.let { java.io.File(it, name) }

    private fun writeCache(name: String, json: String) {
        val file = cacheFile(name) ?: return
        runCatching {
            file.parentFile?.mkdirs()
            val tmp = java.io.File(file.parentFile, file.name + ".tmp")
            tmp.writeText(json)
            if (!tmp.renameTo(file)) {
                file.writeText(json)
                tmp.delete()
            }
        }
    }

    private fun readCache(name: String): String? =
        runCatching { cacheFile(name)?.takeIf { it.exists() }?.readText() }.getOrNull()

    /** The last `/api/v1/home` payload saved on disk, or null when there is none yet. */
    fun cachedHome(): A3Home? =
        readCache("home.json")?.let { Anime3rbParse.home(it) }?.takeIf { it.sections.isNotEmpty() || it.latestEpisodes.isNotEmpty() }

    /** The last saved first page of the titles list (used by the "Newest additions" rail), or null. */
    fun cachedBrowse(): A3Page? =
        readCache("browse1.json")?.let { Anime3rbParse.page(it) }?.takeIf { it.items.isNotEmpty() }

    /**
     * Titles list. The API's working filters (verified 2027-01-01):
     * [type] = site slug (tv, movie, ova, ona, special, tv-special, music, unknown, cm, pv),
     * [genre] = one genre slug (arrays are ignored), [status] = list of "running" | "finished",
     * [sortBy] = addition_date | name | release_date | rate, [sortDir] = asc | desc.
     * (`year` / `season` are silently ignored by the server, so they are not sent.)
     * The default order is addition_date desc = newest additions first.
     */
    suspend fun browse(
        page: Int = 1,
        type: String? = null,
        genre: String? = null,
        status: List<String> = emptyList(),
        sortBy: String? = null,
        sortDir: String? = null,
    ): A3Page {
        val url = buildString {
            append(base()).append("/api/v1/titles?page=").append(page.coerceAtLeast(1))
            if (!type.isNullOrBlank()) append("&type=").append(URLEncoder.encode(type, "UTF-8"))
            if (!genre.isNullOrBlank()) append("&genre=").append(URLEncoder.encode(genre, "UTF-8"))
            status.filter { it.isNotBlank() }.forEach { append("&status[]=").append(URLEncoder.encode(it, "UTF-8")) }
            if (!sortBy.isNullOrBlank()) append("&sort_by=").append(URLEncoder.encode(sortBy, "UTF-8"))
            if (!sortDir.isNullOrBlank()) append("&sort_dir=").append(URLEncoder.encode(sortDir, "UTF-8"))
        }
        val json = get(url)
        if (page == 1 && type.isNullOrBlank() && genre.isNullOrBlank() && status.isEmpty() && sortBy.isNullOrBlank()) {
            writeCache("browse1.json", json)
        }
        return Anime3rbParse.page(json)
    }

    suspend fun latest(page: Int = 1): A3Page = browse(page)

    suspend fun search(query: String): List<Anime> {
        val q = query.trim()
        if (q.isEmpty()) return emptyList()
        return Anime3rbParse.titles(get("${base()}/api/v1/search?q=" + URLEncoder.encode(q, "UTF-8")))
    }

    /**
     * Arabic plot for a title we only know by name (legacy catalogue rows, Kuramanime/Otakudesu entries): one search
     * on 3asq, matched on the name or its alternative names. Null when 3asq has no match or the hit has no Arabic text.
     */
    suspend fun synopsisFor(title: String): String? {
        val q = title.trim()
        if (q.isEmpty()) return null
        val json = runCatching { get("${base()}/api/v1/search?q=" + URLEncoder.encode(q, "UTF-8")) }.getOrNull() ?: return null
        return Anime3rbParse.synopsisFromSearch(json, q)
    }

    @Volatile private var genreCache: List<A3Genre>? = null

    /** The 77 genres with Arabic names; cached in memory for the process (the list changes rarely). */
    suspend fun genres(): List<A3Genre> {
        genreCache?.takeIf { it.isNotEmpty() }?.let { return it }
        return Anime3rbParse.genres(get("${base()}/api/v1/genres")).also { if (it.isNotEmpty()) genreCache = it }
    }

    /** Curated rails (`sections[]`) and the newest episodes (`latest_videos`) in one request. */
    suspend fun home(): A3Home {
        val json = get("${base()}/api/v1/home")
        writeCache("home.json", json)
        return Anime3rbParse.home(json)
    }

    suspend fun detail(animeId: String): Anime {
        val slug = Anime3rbId.parts(animeId)?.first ?: throw IOException("Invalid Anime3rb id")
        return Anime3rbParse.detail(get("${base()}/api/v1/titles/$slug"), slug)
    }

    /** Newest first, like the site's own list. */
    suspend fun episodes(animeId: String): List<Episode> {
        val slug = Anime3rbId.parts(animeId)?.first ?: throw IOException("Invalid Anime3rb id")
        return Anime3rbParse.episodes(get("${base()}/api/v1/titles/$slug"), slug)
    }

    suspend fun stream(episodeId: String): EpisodeStream {
        val (slug, number) = Anime3rbId.parts(episodeId) ?: throw IOException("Invalid Anime3rb episode id")
        val n = number ?: throw IOException("Missing Anime3rb episode number")
        val pageUrl = "${base()}/episode/$slug/$n"
        val html = get(pageUrl)
        val playerUrl = Anime3rbParse.playerUrl(html) ?: throw IOException("Anime3rb: no player on the episode page")
        val sources = Anime3rbParse.sources(get(playerUrl, pageUrl))
        val episode = Episode(id = episodeId, number = n, title = Anime3rbParse.episodeTitle(html, n))
        return EpisodeStream(episode, sources.sortedByDescending { it.height }.distinctBy { it.url })
    }

    companion object {
        const val BASE = "https://anime3rb.com"
        const val UA = "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0 Mobile Safari/537.36"
        private const val CALL_TIMEOUT_S = 20L
    }
}

/** Pure readers over the site's JSON/HTML, kept apart from the network so they can be checked on fixtures. */
object Anime3rbParse {
    private val QUALITY_RE = Regex("""(1080|720|480|360)""")
    private val VIDEO_SOURCES_RE = Regex("""var\s+video_sources\s*=\s*(\[.*?\])\s*;""", RegexOption.DOT_MATCHES_ALL)
    private val PLAYER_URL_RE = Regex(""""video_url"\s*:\s*"(https://video\.vid3rb\.com/[^"\\]+)"""")

    /** org.json turns a JSON null into the string "null" on Android, so every read of a nullable field goes through here. */
    private fun JSONObject.str(key: String): String = if (isNull(key)) "" else optString(key).trim()

    private fun JSONArray.objects(): List<JSONObject> = (0 until length()).mapNotNull { optJSONObject(it) }

    private fun statusOf(raw: String): String = when (raw.lowercase()) {
        "running", "airing", "ongoing" -> "ONGOING"
        "finished", "completed", "complete" -> "COMPLETED"
        "upcoming", "not_yet_aired", "announced" -> "UPCOMING"
        else -> raw.uppercase()
    }

    /** "slice-of-life" -> "Slice Of Life". */
    private fun genreLabel(slug: String): String =
        slug.split('-', '_').filter { it.isNotBlank() }.joinToString(" ") { w -> w.replaceFirstChar { it.uppercaseChar() } }

    /**
     * The site's own type slugs ("tv", "movie", "ona", "tv-special") mapped to the canonical vocabulary the rest of
     * the app filters on (TypeFilter compares raw strings and localizes them with typeLabel); unknown slugs keep the
     * Arabic name the API sent.
     */
    private fun typeOf(o: JSONObject): String {
        val t = o.optJSONObject("type") ?: return ""
        val slug = t.str("slug").lowercase().replace('-', ' ')
        return when (slug) {
            "tv", "series", "tv series" -> "SERIES"
            "movie", "film" -> "MOVIE"
            "ona", "web" -> "ONA"
            "ova" -> "OVA"
            "special", "tv special", "music" -> "SPECIAL"
            else -> t.str("name").ifBlank { slug }
        }
    }

    fun toAnime(o: JSONObject): Anime? {
        val slug = o.str("slug")
        if (slug.isBlank()) return null
        // The API sends Arabic genre names (أكشن، شونين، غموض...); keep them as-is for the chips and filters.
        val genres = o.optJSONArray("genres")?.objects()
            ?.mapNotNull { g -> g.str("name").ifBlank { g.str("slug").ifBlank { null } } }
            ?.map { it.trim() }?.filter { it.isNotBlank() }.orEmpty()
        val alt = o.optJSONArray("alternative_names")?.let { a ->
            (0 until a.length()).mapNotNull { a.optString(it).trim().ifBlank { null } }
        }.orEmpty()
        val poster = o.str("poster_url")
        val cover = o.str("cover_url")
        val released = o.str("released_at")
        val studios = o.optJSONArray("creators")?.objects().orEmpty()
            .filter { it.optJSONObject("credit")?.str("slug") == "studio" }
            .flatMap { c -> c.optJSONArray("creators")?.objects().orEmpty().mapNotNull { x -> x.str("name").ifBlank { null } } }
        return Anime(
            id = Anime3rbId.anime(slug),
            title = o.str("name").ifBlank { slug },
            // Full Arabic plot when the payload carries it (detail), the short summary for list rows.
            synopsis = o.str("plot").ifBlank { o.str("plot_summary") },
            alternativeTitles = alt.joinToString(", "),
            poster = poster,
            cover = cover.ifBlank { poster },
            type = typeOf(o),
            year = released.take(4).takeIf { y -> y.length == 4 && y.all(Char::isDigit) }.orEmpty(),
            status = statusOf(o.str("status")),
            genres = genres,
            studio = studios.firstOrNull().orEmpty(),
            airedStart = released.take(10).takeIf { it.length == 10 } ?: "",
            ageRating = o.optJSONObject("age_rating")?.str("name").orEmpty(),
            releaseSeason = o.str("release_season"),
        )
    }

    fun page(json: String): A3Page {
        val root = JSONObject(json)
        val items = root.optJSONArray("data")?.objects()?.mapNotNull { o -> toAnime(o) }.orEmpty()
        val meta = root.optJSONObject("meta")
        val current = meta?.optInt("current_page", 1) ?: 1
        val last = meta?.optInt("last_page", current) ?: current
        return A3Page(items, current < last, current)
    }

    fun titles(json: String): List<Anime> =
        runCatching { JSONObject(json).optJSONArray("data")?.objects()?.mapNotNull { o -> toAnime(o) }.orEmpty() }.getOrDefault(emptyList())

    /**
     * `/api/v1/home`:
     *   data.sections[] = {key, title, items[]}      keys: catalog:seasonal, catalog:top-rated, catalog:classics, latest_titles
     *   data.latest_videos.items[] = {title{…}, episode{number,label,created_at,…}}
     */
    fun home(json: String): A3Home = runCatching {
        val data = JSONObject(json).optJSONObject("data") ?: return@runCatching A3Home(emptyList(), emptyList())
        val sections = data.optJSONArray("sections")?.objects().orEmpty().mapNotNull { s ->
            val key = s.str("key")
            if (key.isBlank()) return@mapNotNull null
            val items = s.optJSONArray("items")?.objects().orEmpty().mapNotNull { toAnime(it) }
            A3Section(key = key, title = s.str("title"), items = items)
        }
        val episodes = data.optJSONObject("latest_videos")?.optJSONArray("items")?.objects().orEmpty().mapNotNull { row ->
            val title = row.optJSONObject("title") ?: return@mapNotNull null
            val ep = row.optJSONObject("episode") ?: return@mapNotNull null
            val anime = toAnime(title) ?: return@mapNotNull null
            LatestRelease(
                anime = anime,
                episodeLabel = ep.str("label").ifBlank { ep.str("number") },
                updatedAt = ep.str("created_at"),
            )
        }
        A3Home(sections, episodes)
    }.getOrDefault(A3Home(emptyList(), emptyList()))

    /** True when the text already carries Arabic script (so a legacy English/Indonesian plot needs replacing). */
    fun hasArabic(text: String): Boolean = text.any { it in '\u0600'..'\u06FF' || it in '\u0750'..'\u077F' }

    private fun nameKey(value: String): String = value.lowercase().filter { it.isLetterOrDigit() }

    /**
     * The Arabic plot of the best match for [title] in a `/api/v1/search` payload: an exact normalised name (or
     * alternative name) first, then a one-way prefix match ("one piece" -> "One Piece Film: Red" is NOT a match, but
     * "naruto" -> "Naruto: Shippuuden" is only used when nothing exact exists). Null when no hit carries Arabic text.
     */
    fun synopsisFromSearch(json: String, title: String): String? {
        val hits = runCatching { JSONObject(json).optJSONArray("data")?.objects().orEmpty() }.getOrDefault(emptyList())
        val want = nameKey(title)
        if (want.isBlank()) return null
        fun names(o: JSONObject): List<String> = buildList {
            add(o.str("name"))
            o.optJSONArray("alternative_names")?.let { a -> (0 until a.length()).forEach { add(a.optString(it)) } }
        }.map(::nameKey).filter { it.isNotBlank() }
        val exact = hits.firstOrNull { names(it).any { n -> n == want } }
        val prefix = hits.firstOrNull { names(it).any { n -> n.startsWith(want) || want.startsWith(n) } }
        return (exact ?: prefix)?.let { h -> h.str("plot_summary").ifBlank { h.str("plot") } }
            ?.takeIf { it.isNotBlank() && hasArabic(it) }
    }

    fun genres(json: String): List<A3Genre> = runCatching {
        JSONObject(json).optJSONArray("data")?.objects()
            ?.mapNotNull { g -> g.str("slug").ifBlank { null }?.let { A3Genre(it, g.str("name").ifBlank { it }) } }
            .orEmpty()
    }.getOrDefault(emptyList())

    fun detail(json: String, slug: String): Anime {
        val data = JSONObject(json).optJSONObject("data") ?: throw IOException("Anime3rb: empty detail")
        val base = toAnime(data)?.copy(id = Anime3rbId.anime(slug)) ?: throw IOException("Anime3rb: unreadable detail")
        return base.copy(
            recommendations = data.optJSONArray("recommendations")?.objects().orEmpty().mapNotNull { toAnime(it) },
            relatedTitles = data.optJSONArray("related_titles")?.objects().orEmpty().mapNotNull { toAnime(it) },
        )
    }

    fun episodes(json: String, slug: String): List<Episode> = runCatching {
        val data = JSONObject(json).optJSONObject("data") ?: return emptyList()
        data.optJSONArray("episodes")?.objects().orEmpty().mapNotNull { e ->
            val number = e.str("number").ifBlank { e.str("label") }.ifBlank { return@mapNotNull null }
            Episode(
                id = Anime3rbId.episode(slug, number),
                number = number,
                title = e.str("name").ifBlank { e.str("heading") },
                thumbnail = e.str("image_url"),
                releaseDate = e.str("created_at").take(10),
                durationSeconds = e.optInt("duration_seconds", 0),
                isFiller = e.optBoolean("is_filler", false),
                mergedCount = e.optInt("merged_count", 1).coerceAtLeast(1),
            )
        }.sortedByDescending { it.sortKey }
    }.getOrDefault(emptyList())

    private fun unescapeEntities(html: String): String = html
        .replace("&quot;", "\"").replace("&#34;", "\"").replace("&amp;", "&").replace("\\/", "/")

    /** The signed player url the episode page hands to its Livewire player. */
    fun playerUrl(html: String): String? {
        val decoded = unescapeEntities(html)
        val raw = PLAYER_URL_RE.find(decoded)?.groupValues?.get(1) ?: return null
        return raw.replace("\\/", "/")
    }

    fun episodeTitle(html: String, number: String): String {
        val heading = Regex("""(?:title|heading)"?\s*:\s*"([^"]{0,120})"""").find(unescapeEntities(html))?.groupValues?.get(1)
        return heading?.trim()?.takeIf { it.isNotBlank() } ?: number
    }

    /** Every free mp4 tier on the player page; the premium tier ships an empty src and is skipped. */
    fun sources(playerHtml: String): List<StreamSource> {
        val block = VIDEO_SOURCES_RE.findAll(playerHtml).maxByOrNull { it.groupValues[1].length }?.groupValues?.get(1)
            ?: return emptyList()
        val arr = runCatching { JSONArray(block) }.getOrNull() ?: return emptyList()
        return arr.objects().mapNotNull { o ->
            val src = o.str("src")
            if (src.isBlank() || o.optBoolean("premium", false)) return@mapNotNull null
            val label = o.str("label").ifBlank { o.str("res") }
            val quality = QUALITY_RE.find(label)?.let { "${it.value}p" }
                ?: QUALITY_RE.find(src.substringAfterLast('/'))?.let { "${it.value}p" }
                ?: "Auto"
            StreamSource(url = src, quality = quality, server = "Anime3rb $quality")
        }
    }
}
