package com.fuwanime.data.manga

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import okhttp3.FormBody
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.IOException
import java.util.Calendar
import java.util.TimeZone

const val ASQ_PREFIX = "3s:"

/** "3s:<mangaSlug>" for a title, "3s:<mangaSlug>/<chapterSlug>" for a chapter (the chapter URL is the two slugs). */
object Manga3asqId {
    fun manga(slug: String): String = "$ASQ_PREFIX$slug"
    fun chapter(mangaSlug: String, chapterSlug: String): String = "$ASQ_PREFIX$mangaSlug/$chapterSlug"

    fun mangaSlug(id: String): String = id.removePrefix(ASQ_PREFIX).substringBefore('/')

    fun chapterSlug(id: String): String? =
        id.removePrefix(ASQ_PREFIX).substringAfter('/', "").trim('/').ifBlank { null }
}

private fun asqSlugFromPath(url: String): String? =
    Regex("""/manga/([^/?#"]+)/?""").find(url)?.groupValues?.get(1)?.takeIf { it.isNotBlank() && it != "feed" }

/** Arabic month names as they appear in 3asq's chapter dates ("26 نوفمبر، 2026"). */
private val ASQ_MONTHS = listOf(
    "يناير", "فبراير", "مارس", "أبريل", "مايو", "يونيو", "يوليو", "أغسطس", "سبتمبر", "أكتوبر", "نوفمبر", "ديسمبر",
)

/** Chapter dates are either absolute ("26 نوفمبر، 2026") or relative ("منذ يومين"); only the first form is parsed. */
fun asqDate(text: String?): Long {
    if (text.isNullOrBlank()) return 0L
    val m = Regex("""(\d{1,2})\s+([^\s،,]+)[،,\s]+(\d{4})""").find(text) ?: return 0L
    val day = m.groupValues[1].toIntOrNull() ?: return 0L
    val month = ASQ_MONTHS.indexOfFirst { it == m.groupValues[2] }.takeIf { it >= 0 } ?: return 0L
    val year = m.groupValues[3].toIntOrNull() ?: return 0L
    return Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply {
        clear(); set(year, month, day, 0, 0, 0)
    }.timeInMillis
}

/** The ajax search (`wp-manga-search-manga`): {"success":true,"data":[{"title","url","type"}]}. */
fun parseManga3asqSearch(json: String): List<Manga> = runCatching {
    val arr = JSONObject(json).optJSONArray("data") ?: return@runCatching emptyList()
    (0 until arr.length()).mapNotNull { i ->
        val o = arr.optJSONObject(i) ?: return@mapNotNull null
        val slug = asqSlugFromPath(o.optString("url")) ?: return@mapNotNull null
        Manga(
            id = Manga3asqId.manga(slug),
            title = htmlLine(o.optString("title")).ifBlank { slug },
            coverUrl = null,
            description = "",
            tags = emptyList(),
            status = MangaStatus.UNKNOWN,
            year = null,
            author = null,
        )
    }
}.getOrDefault(emptyList())

/** Archive cards (`div.page-item-detail`): link, title attribute and the lazyloaded cover. */
fun parseManga3asqCards(html: String): List<Manga> =
    html.split("""<div class="page-item-detail""").drop(1).mapNotNull { chunk ->
        val slug = asqSlugFromPath(Regex("""href="([^"]+)"""").find(chunk)?.groupValues?.get(1).orEmpty())
            ?: return@mapNotNull null
        val title = Regex("""title="([^"]*)"""").find(chunk)?.groupValues?.get(1)?.let(::htmlLine).orEmpty().ifBlank { slug }
        val cover = Regex("""(?:data-src|src)="\s*(https?://[^"]+)"""").find(chunk)?.groupValues?.get(1)
            ?.takeIf { "/uploads/" in it }
        Manga(
            id = Manga3asqId.manga(slug),
            title = title,
            coverUrl = cover,
            description = "",
            tags = emptyList(),
            status = MangaStatus.UNKNOWN,
            year = null,
            author = null,
        )
    }.distinctBy { it.id }

/** "summary-heading h5" -> "summary-content" pairs of the info table, tags stripped. */
private fun asqInfoRows(html: String): Map<String, String> =
    Regex("""<div class="post-content_item">\s*<div class="summary-heading">\s*<h5>\s*([^<]+?)\s*</h5>\s*</div>\s*<div class="summary-content">(.*?)</div>\s*</div>""", RegexOption.DOT_MATCHES_ALL)
        .findAll(html)
        .associate { m -> htmlLine(m.groupValues[1]) to htmlText(m.groupValues[2]) }

private fun asqStatus(raw: String?): MangaStatus = when {
    raw == null -> MangaStatus.UNKNOWN
    "مكتمل" in raw -> MangaStatus.COMPLETED
    "مستمر" in raw || "مستمرة" in raw || "يعرض" in raw -> MangaStatus.ONGOING
    "متوقف" in raw -> MangaStatus.HIATUS
    "ملغ" in raw -> MangaStatus.CANCELLED
    else -> MangaStatus.UNKNOWN
}

private fun asqType(raw: String?): String? = when {
    raw == null -> null
    "مانهوا" in raw || "مانهو" in raw -> "Manhwa"
    "مانوا" in raw || "مانهوا صينية" in raw || "مانها" in raw -> "Manhua"
    "مانجا" in raw -> "Manga"
    else -> null
}

fun parseManga3asqDetail(html: String, slug: String): Manga {
    val rows = asqInfoRows(html)
    val title = Regex("""<div class="post-title">\s*<h1>\s*([^<]+)<""").find(html)?.groupValues?.get(1)?.let(::htmlLine)?.ifBlank { null }
        ?: Regex("""<meta property="og:title" content="([^"]+)"""").find(html)?.groupValues?.get(1)?.let(::htmlLine)
        ?: slug
    val cover = Regex("""class="summary_image"[\s\S]{0,400}?(?:data-src|src)="([^"]+)"""")
        .find(html)?.groupValues?.get(1)
        ?: Regex("""<meta property="og:image" content="([^"]+)"""").find(html)?.groupValues?.get(1)
    val genres = Regex("""class="genres-content"([\s\S]{0,1500}?)</div>""").find(html)?.groupValues?.get(1)
        ?.let { block -> Regex("""<a[^>]*>([^<]+)</a>""").findAll(block).map { htmlLine(it.groupValues[1]) }.toList() }
        .orEmpty()
    val alt = rows["أسماء أخرى"].orEmpty()
        .split(',', '،')
        .map { it.trim() }
        .filter { it.isNotBlank() && it != "-" }
    // Start at "<div" so the attribute text itself never leaks into the description.
    val description = Regex("""<div class="manga-excerpt[^"]*"[\s\S]{0,6000}?</div>""").find(html)?.value?.let(::htmlText).orEmpty()
        .ifBlank { Regex("""<div class="summary__content[^"]*"[\s\S]{0,6000}?</div>""").find(html)?.value?.let(::htmlText).orEmpty() }
    return Manga(
        id = Manga3asqId.manga(slug),
        title = title,
        coverUrl = cover,
        description = description,
        tags = dedupeGenreNames(genres.asIterable()),
        status = asqStatus(rows["الحالة"]),
        year = Regex("""(\d{4})""").find(rows["سنة الإصدار"].orEmpty())?.groupValues?.get(1)?.toIntOrNull(),
        author = rows["الكاتب"]?.trim()?.takeIf { it.isNotBlank() && it != "-" },
        altTitles = alt,
        type = asqType(rows["النوع"]),
    )
}

/** `<li class="wp-manga-chapter">` items of one chapters page; newest first, like the site. */
fun parseManga3asqChapters(html: String, mangaSlug: String): List<MangaChapter> =
    Regex("""<li class="wp-manga-chapter[^"]*">([\s\S]*?)</li>""").findAll(html).mapNotNull { m ->
        val block = m.groupValues[1]
        val href = Regex("""href="([^"]+)"""").find(block)?.groupValues?.get(1) ?: return@mapNotNull null
        val chapterSlug = Regex("""/manga/[^/]+/([^/?#"]+)/?""").find(href)?.groupValues?.get(1)
            ?: return@mapNotNull null
        val label = Regex("""<a[^>]*>([\s\S]*?)</a>""").find(block)?.groupValues?.get(1)?.let(::htmlLine).orEmpty()
        val date = Regex("""class="timediff">\s*<i>([^<]*)</i>""").find(block)?.groupValues?.get(1)
        MangaChapter(
            id = Manga3asqId.chapter(mangaSlug, chapterSlug),
            number = Regex("""(\d+(?:\.\d+)?)""").find(label)?.groupValues?.get(1)?.trimStart('0')?.ifEmpty { "0" },
            title = label.substringAfter(" - ", "").trim().ifBlank { null },
            language = "ar",
            group = null,
            pages = 1,
            externalUrl = null,
            publishAt = asqDate(date),
        )
    }.distinctBy { it.id }.toList()

/** Highest `data-page` in the chapters pagination, 1 when the list fits one page. */
fun parseManga3asqChapterPages(html: String): Int =
    Regex("""data-page="(\d+)"""").findAll(html).mapNotNull { it.groupValues[1].toIntOrNull() }.maxOrNull() ?: 1

/** Reader images: `img.wp-manga-chapter-img` keeps the real url in `data-src` (with a stray leading space). */
fun parseManga3asqPages(html: String): List<String> =
    Regex("""<img[^>]+class="[^"]*wp-manga-chapter-img[^"]*"[^>]*>""").findAll(html).mapNotNull { m ->
        val tag = m.value
        val raw = Regex("""data-src="\s*([^"]+)"""").find(tag)?.groupValues?.get(1)
            ?: Regex("""src="\s*([^"]+)"""").find(tag)?.groupValues?.get(1)
        val url = raw?.trim()?.let { if (it.startsWith("//")) "https:$it" else it }
        url?.takeIf { "/uploads/" in it }
    }.distinct().toList()

/**
 * 3asq (العاشق, "3asq.online") — the Arabic manga catalogue of this fork (verified 2026-12-10). Madara 7.1.5 on
 * WordPress, so every listing is HTML and the chapter lists are AJAX:
 * - search:   POST /wp-admin/admin-ajax.php action=wp-manga-search-manga&title=<q>  -> JSON
 * - browse:   GET  /manga/[page/N/]?m_orderby=latest|views                          -> 21 cards per page
 * - detail:   GET  /manga/<slug>/                                                   -> info rows, genres, cover
 * - chapters: POST /manga/<slug>/ajax/chapters/?t=<page>                            -> 50 <li> per page
 * - pages:    GET  /manga/<slug>/<chapterSlug>/                                     -> img.wp-manga-chapter-img
 * `wp-admin/admin-ajax.php?action=manga_get_chapters&manga=<id>` answers 400 on this install (nonce-guarded), so the
 * per-manga chapters route above is used instead; admin-ajax itself is reachable (heartbeat still answers 200).
 */
class Manga3asqSource(
    private val client: OkHttpClient,
    private val remoteHost: () -> String? = { null },
) : MangaSource {
    override val id = "3s"
    override val hosts = listOf("3asq.online")
    override val dohHosts get() = hosts + listOfNotNull(remoteHost())

    private val site: String get() = "https://${remoteHost() ?: HOST}"

    override fun requestHeaders(url: HttpUrl): Map<String, String> {
        val host = remoteHost() ?: HOST
        return if (url.host == host || url.host.endsWith(".$host")) mapOf("Referer" to "$site/") else emptyMap()
    }

    private fun request(url: String): Request.Builder =
        Request.Builder().url(url).header("User-Agent", UA).header("Referer", "$site/")

    private suspend fun get(url: String): String = withContext(Dispatchers.IO) {
        client.newCall(request(url).build()).execute().use { r ->
            if (!r.isSuccessful) throw IOException("3asq HTTP ${r.code}")
            r.body?.string().orEmpty()
        }
    }

    /** The chapters route is a POST with no body; the page number is the `t` query parameter. */
    private suspend fun postChapters(url: String): String = withContext(Dispatchers.IO) {
        client.newCall(request(url).post(FormBody.Builder().build()).build()).execute().use { r ->
            if (!r.isSuccessful) throw IOException("3asq HTTP ${r.code}")
            r.body?.string().orEmpty()
        }
    }

    suspend fun search(query: String): List<Manga> {
        val q = query.trim()
        if (q.isEmpty()) return emptyList()
        val body = FormBody.Builder()
            .add("action", "wp-manga-search-manga")
            .add("title", q)
            .build()
        val json = withContext(Dispatchers.IO) {
            client.newCall(
                Request.Builder().url("$site/wp-admin/admin-ajax.php")
                    .header("User-Agent", UA).header("Referer", "$site/")
                    .header("X-Requested-With", "XMLHttpRequest")
                    .post(body).build(),
            ).execute().use { r ->
                if (!r.isSuccessful) throw IOException("3asq search HTTP ${r.code}")
                r.body?.string().orEmpty()
            }
        }
        return parseManga3asqSearch(json)
    }

    /** [order] POPULAR -> most viewed, LATEST/RELEVANCE -> newest additions. 21 cards per page. */
    suspend fun browse(order: MangaOrder = MangaOrder.LATEST, page: Int = 1): MangaPage {
        val orderBy = if (order == MangaOrder.POPULAR) "views" else "latest"
        val path = if (page <= 1) "manga/" else "manga/page/$page/"
        val items = parseManga3asqCards(get("$site/$path?m_orderby=$orderBy"))
        val total = if (items.isEmpty()) 0 else Int.MAX_VALUE
        return MangaPage(items, total, (page - 1) * CARDS_PER_PAGE)
    }

    override suspend fun find(names: List<String>): Manga? =
        firstHit(names, 3) { name -> search(name).firstOrNull { sameTitle(name, it.title, it.altTitles) } }

    override suspend fun detail(id: String): Manga {
        val slug = mangaSlugOf(id) ?: throw IOException("Invalid 3asq id")
        return parseManga3asqDetail(get("$site/manga/$slug/"), slug)
    }

    /** Page 1 carries the whole pagination, so the remaining pages are fetched at once. */
    override suspend fun chapters(id: String): List<MangaChapter> {
        val slug = mangaSlugOf(id) ?: throw IOException("Invalid 3asq id")
        val first = postChapters("$site/manga/$slug/ajax/chapters/?t=1")
        val firstBatch = parseManga3asqChapters(first, slug)
        if (firstBatch.isEmpty()) return emptyList()
        val lastPage = parseManga3asqChapterPages(first).coerceIn(1, MAX_CHAPTER_PAGES)
        if (lastPage == 1) return firstBatch
        val rest = coroutineScope {
            (2..lastPage).map { p ->
                async { runCatching { parseManga3asqChapters(postChapters("$site/manga/$slug/ajax/chapters/?t=$p"), slug) }.getOrDefault(emptyList()) }
            }.awaitAll().flatten()
        }
        return (firstBatch + rest).distinctBy { it.id }
    }

    override suspend fun pages(chapterId: String): List<String> {
        val slug = mangaSlugOf(chapterId) ?: throw IOException("Invalid 3asq id")
        val chapter = Manga3asqId.chapterSlug(chapterId) ?: throw IOException("Missing 3asq chapter slug")
        return parseManga3asqPages(get("$site/manga/$slug/$chapter/"))
    }

    private fun mangaSlugOf(id: String): String? = Manga3asqId.mangaSlug(id).takeIf { it.isNotBlank() }

    private companion object {
        const val HOST = "3asq.online"
        const val CARDS_PER_PAGE = 21
        /** One Piece is at ~1200 chapters = 25 pages; 80 pages keeps a runaway request bounded. */
        const val MAX_CHAPTER_PAGES = 80
        const val UA = "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0 Mobile Safari/537.36"
    }
}
