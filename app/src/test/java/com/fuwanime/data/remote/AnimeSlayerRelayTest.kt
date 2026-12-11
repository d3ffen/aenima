package com.fuwanime.data.remote

import android.app.Application
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Anime Slayer hands out two relays per episode; `…/la/public/api/f2?n=<slug>\<n>` answers with the real host pages
 * (streamtape / vinovo / firestream on the 2026-12-11 payloads). These readers decide whether we can play at all.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class AnimeSlayerRelayTest {
    /** Trimmed from `episodes/get-episodes-new` for "Juuou Mujin Dandivine" episode 10. */
    private val fresh = """
        {"response":{"data":[{"episode_id":"87769","episode_number":"10","episode_urls":[
          {"episode_url_id":"1","episode_server_name":"cdn",
           "episode_url":"https:\/\/anslayer.com\/anime\/public\/v-qs.php?f=juuou_mujin_dandivine\u0026e=10|cbm"},
          {"episode_url_id":"2","episode_server_name":"muilt",
           "episode_url":"https:\/\/anslayer.com\/la\/public\/api\/f2?n=juuou_mujin_dandivine\\10"}]}],"count":1}}
    """.trimIndent()

    @Test fun readsTheRelaysOfTheRequestedEpisode() {
        val relays = relayTargets(fresh, "as:14631:87769")
        assertEquals(2, relays.size)
        assertTrue(relays[0].startsWith("https://anslayer.com/anime/public/v-qs.php"))
        assertTrue(relays[1].startsWith("https://anslayer.com/la/public/api/f2?"))
        assertTrue(relays[1].endsWith("""\10""")) // the literal backslash is part of their format
    }

    @Test fun onlyTheFreshEndpointShapeIsNeededButTheDetailShapeIsAccepted() {
        // detail payloads nest the same urls under response.episodes.data
        val detail = """{"response":{"episodes":{"data":[{"episode_id":"9735","episode_urls":[
            {"episode_url":"https:\/\/streamtape.to\/v\/abc"}]}]}}}"""
        assertEquals(listOf("https://streamtape.to/v/abc"), relayTargets(detail, "as:1:9735"))
    }

    @Test fun otherEpisodesAndMissingIdsYieldNothing() {
        assertEquals(emptyList<String>(), relayTargets(fresh, "as:14631:99999"))
        assertEquals(emptyList<String>(), relayTargets(fresh, "as:14631"))
        assertEquals(emptyList<String>(), relayTargets("not json", "as:1:2"))
    }

    @Test fun readsTheHostArrayOfTheRelay() {
        val body = """["https:\/\/streamtape.to\/v\/3W8Dl4Z2G9SRzM","https:\/\/vinovo.to\/e\/488kqe44i6v14x","https:\/\/firestream.to\/v\/POVT1H8f"]"""
        assertEquals(
            listOf(
                "https://streamtape.to/v/3W8Dl4Z2G9SRzM",
                "https://vinovo.to/e/488kqe44i6v14x",
                "https://firestream.to/v/POVT1H8f",
            ),
            hostList(body),
        )
    }

    @Test fun wrappedAndJunkRelayAnswersAreTolerated() {
        assertEquals(listOf("https://vixeo.io/e/x"), hostList("""{"data":["https://vixeo.io/e/x"]}"""))
        assertEquals(emptyList<String>(), hostList("404 page not found"))
        assertEquals(emptyList<String>(), hostList(""))
    }
}
