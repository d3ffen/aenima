package com.fuwanime.data.remote

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import android.app.Application

/**
 * Anime3rb `/api/v1/home`, checked against a payload saved from the live API on 2026-12-14.
 * Robolectric runs it because `org.json` is an Android class: the plain-JVM stub returns null for every getter.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class Anime3rbHomeTest {
    private fun fixture(): String =
        checkNotNull(javaClass.classLoader?.getResourceAsStream("a3/home.json")) { "missing fixture a3/home.json" }
            .bufferedReader().use { it.readText() }

    @Test fun sectionsCarryTheFourRails() {
        val home = Anime3rbParse.home(fixture())
        assertEquals(
            listOf("catalog:seasonal", "catalog:top-rated", "catalog:classics", "latest_titles"),
            home.sections.map { it.key },
        )
        val seasonal = home.sections.first { it.key == "catalog:seasonal" }
        assertTrue("seasonal should not be empty", seasonal.items.isNotEmpty())
        val first = seasonal.items.first()
        assertEquals("Black Clover 2nd Season", first.title)
        assertEquals("a3:black-clover-2nd-season", first.id)
        assertTrue("poster should be absolute", first.poster.startsWith("https://"))
        assertEquals("SERIES", first.type)
    }

    @Test fun latestVideosBecomeReleases() {
        val home = Anime3rbParse.home(fixture())
        assertTrue("latest episodes should not be empty", home.latestEpisodes.isNotEmpty())
        val first = home.latestEpisodes.first()
        assertEquals("Ao no Hako Season 2", first.anime.title)
        assertEquals("a3:ao-no-hako-season-2", first.anime.id)
        assertEquals("10", first.episodeLabel)
        assertTrue("updatedAt should be an ISO date", first.updatedAt.startsWith("2026-"))
    }

    @Test fun malformedPayloadYieldsAnEmptyHome() {
        val home = Anime3rbParse.home("""{"data":{}}""")
        assertTrue(home.sections.isEmpty())
        assertTrue(home.latestEpisodes.isEmpty())
        assertTrue(Anime3rbParse.home("not json").sections.isEmpty())
    }
}
