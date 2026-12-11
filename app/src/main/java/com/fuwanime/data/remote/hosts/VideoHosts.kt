package com.fuwanime.data.remote.hosts

import com.fuwanime.data.StreamSource

/** Resolvers for video hosts whose stream URL is readable without running JavaScript. */
object VideoHosts {
    private val VIDEO_EXT = listOf(".mp4", ".mkv", ".webm", ".m3u8")

    /** [fetch] returns the page body or null on failure; any failure yields an empty list. */
    fun resolve(url: String, label: String, fetch: (String) -> String?): List<StreamSource> = runCatching {
        // Streamtape hides the file behind a sliced string; several variants exist and each rebuilds to a working mp4.
        if ("streamtape." in url) {
            val html = fetch(url) ?: return@runCatching emptyList()
            return@runCatching parseStreamtapeLinks(html).map { StreamSource(it, quality(label, it), label) }
        }
        val direct = when {
            "pixeldrain.com" in url -> pixeldrainDirect(url)
            "filedon." in url -> fetch(url)?.let(::parseFiledon)
            "krakenfiles.com" in url -> fetch(url)?.let(::parseKrakenfiles)
            // Vidhide/StreamWish/FileLions-style players and any other embed: only a packed eval yields a stream.
            else -> fetch(url)?.let(JsUnpacker::unpack)?.let(::parseUnpacked)
        }
        listOfNotNull(direct?.let { StreamSource(it, quality(label, it), label) })
    }.getOrDefault(emptyList())

    /** First `file:"...m3u8..."` (also inside `sources:[{file:...}]`) of an unpacked player script. */
    fun parseUnpacked(script: String): String? =
        Regex("""file\s*:\s*["'](https?://[^"']*\.m3u8[^"']*)["']""").find(script)?.groupValues?.get(1)

    /** https://pixeldrain.com/u/<id> (page) -> https://pixeldrain.com/api/file/<id> (direct file). */
    fun pixeldrainDirect(url: String): String {
        val id = Regex("""pixeldrain\.com/(?:u|api/file)/([A-Za-z0-9]+)""").find(url)?.groupValues?.get(1)
        return id?.let { "https://pixeldrain.com/api/file/$it" } ?: url
    }

    /** Filedon is an Inertia page: the props JSON sits HTML-escaped in div#app[data-page]. */
    fun parseFiledon(html: String): String? {
        val page = Regex("""data-page="([^"]*)"""").find(html)?.groupValues?.get(1) ?: return null
        val json = page.replace("&quot;", "\"").replace("&amp;", "&").replace("\\/", "/")
        // Only a url that points at a video file; the page also carries non-media urls (ziggy routes).
        return Regex(""""url"\s*:\s*"(https?://[^"]+)"""").findAll(json).map { it.groupValues[1] }
            .firstOrNull { u -> VIDEO_EXT.any { u.substringBefore('?').lowercase().endsWith(it) } }
    }

    /**
     * Streamtape hides the file behind sliced string literals, and ships decoys (hidden `ideoooolink`/`captchalink`
     * divs, and one expression that rebuilds to a valid host with a dead token):
     *   innerHTML = '//streamta' + ('defgpe.to/get_video?id=…&token=…').substring(4)
     * Every `"prefix" + ('literal').substring(n)…` expression is rebuilt here, so the list carries each variant and the
     * player can fall through to the next one when a token is stale. Verified against a live page: HTTP 206 video/mp4.
     */
    fun parseStreamtapeLinks(html: String): List<String> {
        val build = Regex("""(['"])(//[a-z0-9.\-]+)\1\s*\+\s*\(\s*(['"])([^'"]*get_video[^'"]*)\3\s*\)((?:\s*\.substring\(\d+\))+)""")
        val slice = Regex("""\.substring\((\d+)\)""")
        return build.findAll(html).mapNotNull { m ->
            var tail = m.groupValues[4]
            slice.findAll(m.groupValues[5]).forEach { s -> tail = tail.drop(s.groupValues[1].toIntOrNull() ?: 0) }
            val url = "https:" + m.groupValues[2] + tail
            url.takeIf { "get_video" in it && it.startsWith("https://") }
        }.distinct().toList()
    }

    fun parseKrakenfiles(html: String): String? {
        val raw = Regex("""<source[^>]+src="([^"]+)"""").find(html)?.groupValues?.get(1)
            ?: Regex("""data-src-url="([^"]+)"""").find(html)?.groupValues?.get(1)
            ?: return null
        return (if (raw.startsWith("//")) "https:$raw" else raw).replace("&amp;", "&")
    }

    /** Height from the label, then the URL (1080/720/480/360), else "Auto". */
    fun quality(label: String, url: String): String {
        val h = Regex("""(1080|720|480|360)""").find(label)?.value ?: Regex("""(1080|720|480|360)""").find(url.substringAfterLast('/'))?.value
        return h?.let { "${it}p" } ?: "Auto"
    }
}
