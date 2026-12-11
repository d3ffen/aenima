package com.fuwanime.data.manga

import android.app.Application
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * 3asq is a Madara theme, so every reader is a regex over its markup. The fixtures below are trimmed copies of the
 * live pages (2026-12-10), including the details that bite: the excerpt div's own attributes, the leading space in
 * `data-src`, and the chapter ids that double as reader paths.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class Manga3asqParseTest {
    private val detail = """
        <div class="post-title"><h1> Berserk </h1></div>
        <div class="summary_image"><a href="https://3asq.online/manga/berserk/">
          <img data-src="https://3asq.online/wp-content/uploads/2019/04/berserk.jpg" class="img-responsive"></a></div>
        <div class="post-content_item"><div class="summary-heading"><h5> أسماء أخرى </h5></div>
          <div class="summary-content"> Berserk, بيرسيرك </div></div>
        <div class="post-content_item"><div class="summary-heading"><h5> الكاتب </h5></div>
          <div class="summary-content"><div class="author-content"><a href="/manga-author/x/">Kentarou Miura</a></div></div></div>
        <div class="post-content_item"><div class="summary-heading"><h5> التصنيفات </h5></div>
          <div class="summary-content"><div class="genres-content"><a href="/g/action/">أكشن</a>, <a href="/g/drama/">دراما</a></div></div></div>
        <div class="post-content_item"><div class="summary-heading"><h5> النوع </h5></div>
          <div class="summary-content"> مانجا </div></div>
        <div class="post-content_item"><div class="summary-heading"><h5> سنة الإصدار </h5></div>
          <div class="summary-content"> 1990 </div></div>
        <div class="post-content_item"><div class="summary-heading"><h5> الحالة </h5></div>
          <div class="summary-content"> مستمر </div></div>
        <div class="manga-excerpt summary__content show-more"><p><span style="font-family: x;">
          حكاية الفارس الأسود الغامض غاتس الذي يجوب الأرض لاختبار قوته، إلى أن يلتقي بغريفيث.</span></p></div>
    """.trimIndent()

    @Test fun detailReadsTheArabicInfoTable() {
        val m = parseManga3asqDetail(detail, "berserk")
        assertEquals("3s:berserk", m.id)
        assertEquals("Berserk", m.title)
        assertEquals(MangaStatus.ONGOING, m.status)
        assertEquals("Manga", m.type)
        assertEquals(1990, m.year)
        assertEquals("Kentarou Miura", m.author)
        assertEquals(listOf("أكشن", "دراما"), m.tags)
        assertTrue(m.altTitles.any { it.contains("بيرسيرك") })
        assertEquals("https://3asq.online/wp-content/uploads/2019/04/berserk.jpg", m.coverUrl)
    }

    @Test fun excerptAttributesNeverLeakIntoTheDescription() {
        val description = parseManga3asqDetail(detail, "berserk").description
        assertTrue(description.startsWith("حكاية الفارس"))
        assertTrue(description.endsWith("بغريفيث."))
        assertFalse(description.contains("class="))
        assertFalse(description.contains("font-family"))
    }

    @Test fun chaptersCarryReaderPathIds() {
        val html = """
            <ul class="main version-chap">
              <li class="wp-manga-chapter    "><a href="https://3asq.online/manga/berserk/364/">364 - نهاية الرحلة</a>
                <span class="chapter-release-date"><span class="timediff"><i>26 نوفمبر، 2026</i></span></span></li>
              <li class="wp-manga-chapter    "><a href="https://3asq.online/manga/berserk/363/">363</a>
                <span class="chapter-release-date"><span class="timediff"><i>منذ يومين</i></span></span></li>
            </ul>
            <div class="pagination"><span class="page"><a href="/?t=2" data-page="2">2</a></span></div>
        """.trimIndent()
        val chapters = parseManga3asqChapters(html, "berserk")
        assertEquals(listOf("3s:berserk/364", "3s:berserk/363"), chapters.map { it.id })
        assertEquals(listOf("364", "363"), chapters.map { it.number })
        assertEquals("نهاية الرحلة", chapters[0].title)
        assertEquals(null, chapters[1].title)
        assertEquals("ar", chapters[0].language)
        assertTrue(chapters[0].publishAt > 0) // absolute Arabic date
        assertEquals(0L, chapters[1].publishAt) // "منذ يومين" stays unknown
        assertEquals(2, parseManga3asqChapterPages(html))
    }

    @Test fun readerImagesTrimTheLeadingSpace() {
        val html = """
            <div class="reading-content">
              <img id="image-0" data-src=" https://3asq.online/wp-content/uploads/WP-manga/data/manga_5ca/00a.png" class="wp-manga-chapter-img img-responsive">
              <img id="image-1" data-src=" https://3asq.online/wp-content/uploads/WP-manga/data/manga_5ca/01a.png" class="wp-manga-chapter-img img-responsive">
              <img src="https://3asq.online/wp-content/themes/madara/logo.png" class="site-logo">
            </div>
        """.trimIndent()
        assertEquals(
            listOf(
                "https://3asq.online/wp-content/uploads/WP-manga/data/manga_5ca/00a.png",
                "https://3asq.online/wp-content/uploads/WP-manga/data/manga_5ca/01a.png",
            ),
            parseManga3asqPages(html),
        )
    }

    @Test fun archiveCardsKeepSlugTitleAndCover() {
        val html = """
            <div class="page-item-detail manga "><div class="item-thumb" data-post-id="18408">
              <a href="https://3asq.online/manga/tower-of-god-s3-2/" title="Tower Of God s3">
                <img data-src="https://3asq.online/wp-content/uploads/2024/10/tog3.jpg" class="img-responsive"></a></div></div>
        """.trimIndent()
        val cards = parseManga3asqCards(html)
        assertEquals(1, cards.size)
        assertEquals("3s:tower-of-god-s3-2", cards[0].id)
        assertEquals("Tower Of God s3", cards[0].title)
        assertEquals("https://3asq.online/wp-content/uploads/2024/10/tog3.jpg", cards[0].coverUrl)
    }

    @Test fun ajaxSearchMapsTitleAndSlug() {
        val json = """{"success":true,"data":[
            {"title":"Naruto","url":"https:\/\/3asq.online\/manga\/naruto\/","type":"manga"},
            {"title":"Naruto - Digital Colored","url":"https:\/\/3asq.online\/manga\/naruto-digital-colored\/","type":"manga"}]}"""
        val hits = parseManga3asqSearch(json)
        assertEquals(listOf("3s:naruto", "3s:naruto-digital-colored"), hits.map { it.id })
        assertEquals("Naruto", hits[0].title)
    }

    @Test fun dateParsingHandlesArabicMonths() {
        assertTrue(asqDate("26 نوفمبر، 2026") > 0)
        assertEquals(0L, asqDate("منذ يومين"))
        assertEquals(0L, asqDate(null))
    }
}
