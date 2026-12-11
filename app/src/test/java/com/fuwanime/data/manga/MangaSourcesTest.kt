package com.fuwanime.data.manga

import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The six production sources in registry order, built with an inert client (nothing is requested). */
internal fun testSources(enabled: (String) -> Boolean = { true }): MangaSources {
    val client = OkHttpClient()
    return MangaSources(
        // Arabic only: 3asq is the single registered manga source in this fork.
        listOf(Manga3asqSource(client)),
        enabled,
    )
}

class MangaSourcesTest {
    @Test fun idsAreUniqueAndMatchTheLegacyPrefixes() {
        val ids = testSources().all.map { it.id }
        assertEquals(ids.distinct(), ids)
        assertEquals(listOf(ASQ_PREFIX), ids.map { "$it:" })
        assertEquals(MANGA_SOURCE_IDS, ids)
    }

    @Test fun rankFollowsRegistryOrderAndMatchesSourceRank() {
        val s = testSources()
        val ranks = listOf("3s:1", "sh:1").map(s::rank)
        assertEquals(listOf(0, 1), ranks) // an unknown prefix ranks last
        listOf("3s:1", "zz:1").forEach { assertEquals(s.rank(it), sourceRank(it)) }
        assertTrue(s.rank("3s:1") < s.rank("zz:1"))
    }

    @Test fun unknownPrefixHasNoSource() {
        assertNull(testSources().forId("zz:1"))
        assertNull(testSources().forId("sh"))
    }

    @Test fun forIdRoutesByPrefix() {
        val s = testSources()
        assertEquals("3s", s.forId("3s:abc")?.id)
        assertNull(s.forId("sh:abc"))
    }

    @Test fun aDisabledSourceIsNotListedButStillResolves() {
        val s = testSources(enabled = { it != "3s" })
        assertFalse(s.list.any { it.id == "3s" })
        assertEquals(0, s.list.size)
        assertNotNull(s.forId("3s:slug"))
        assertFalse(s.isEnabled("3s"))
    }

    @Test fun theArabicSourceAcceptsEveryFormat() {
        val asq = testSources().forId("3s:1")!!
        fun manga(type: String?) = Manga("3s:1", "T", null, "", emptyList(), MangaStatus.ONGOING, null, null, type = type)
        assertTrue(asq.accepts(manga(null)))
        assertTrue(asq.accepts(manga("Manga")))
        assertTrue(asq.accepts(manga("Manhwa")))
        assertTrue(asq.accepts(manga("Manhua")))
    }

    @Test fun dohDomainsFollowTheRegisteredSource() {
        val d = testSources().dohDomains
        assertEquals(setOf("3asq.online"), d)
    }

    @Test fun requestHeadersComeFromTheOwningSource() {
        val s = testSources()
        fun headers(url: String) = s.all.firstNotNullOfOrNull { it.requestHeaders(url.toHttpUrl()).takeIf(Map<String, String>::isNotEmpty) }
        // 3asq asks for a same-site Referer on its own hosts and nothing anywhere else.
        val own = headers("https://3asq.online/wp-content/uploads/x.jpg")
        assertEquals("https://3asq.online/", own?.get("Referer"))
        assertNull(headers("https://example.com/x.jpg"))
    }
}
