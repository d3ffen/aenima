package com.fuwanime.data.manga

import android.app.Application
import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Regression fixture captured from the live site: opening One Piece crashed the app. These parsers run over the real
 * 190 KB detail page, a real chapters page and a real reader page, so a regex that explodes on size shows up here.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class Manga3asqOnePieceTest {
    private fun fixture(name: String) = File("src/test/resources/asq/$name").readText()

    @Test fun detailOfALargePageParsesAndCarriesArabic() {
        val manga = parseManga3asqDetail(fixture("one-piece-detail.html"), "one-piece")
        assertTrue("title", manga.title.isNotBlank())
        assertTrue("description", manga.description.length > 40)
        assertTrue("genres", manga.tags.isNotEmpty())
    }

    @Test fun chaptersPageParses() {
        val chapters = parseManga3asqChapters(fixture("one-piece-chapters-1.html"), "one-piece")
        assertTrue("chapters", chapters.size >= 10)
        assertTrue("ids", chapters.all { it.id.startsWith("3s:one-piece/") })
    }

    @Test fun readerPageParses() {
        val pages = parseManga3asqPages(fixture("one-piece-reader.html"))
        assertTrue("pages", pages.size >= 5)
    }
}
