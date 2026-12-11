package com.fuwanime.data.remote

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import android.app.Application
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The Arabic plot that replaces a legacy English/Indonesian synopsis must come from the right title, or not at all.
 * Robolectric runs it because `org.json` is an Android class: the plain-JVM stub returns null for every getter.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class Anime3rbSynopsisTest {
    private fun hit(name: String, plot: String, alts: List<String> = emptyList()) = buildString {
        append("""{"id":1,"slug":"""").append(name.lowercase().replace(' ', '-')).append("""","name":"""").append(name).append('"')
        append(""","plot_summary":"""").append(plot).append('"')
        if (alts.isNotEmpty()) append(""","alternative_names":[""").append(alts.joinToString(",") { "\"$it\"" }).append("]")
        append("}")
    }

    private fun payload(vararg hits: String) = """{"took_ms":3,"data":[${hits.joinToString(",")}]}"""

    @Test fun matchesOnTheExactName() {
        val json = payload(
            hit("One Piece", "ينجو مونكي دي لوفي من دوامة بحرية ويقرر الإبحار بحثا عن الكنز."),
        )
        assertEquals("ينجو مونكي دي لوفي من دوامة بحرية ويقرر الإبحار بحثا عن الكنز.", Anime3rbParse.synopsisFromSearch(json, "one piece"))
    }

    @Test fun matchesThroughAnAlternativeName() {
        val json = payload(
            hit("Shingeki no Kyojin", "بعد سقوط الجدار يلتحق إرين بفيلق الاستطلاع.", listOf("Attack on Titan", "هجوم العمالقة")),
        )
        assertTrue(Anime3rbParse.synopsisFromSearch(json, "Attack on Titan")!!.startsWith("بعد سقوط"))
    }

    @Test fun skipsAPlotThatIsNotArabic() {
        val json = payload(hit("One Piece", "Luffy escapes a whirlpool and sets sail."))
        assertNull(Anime3rbParse.synopsisFromSearch(json, "one piece"))
    }

    @Test fun noMatchMeansNoPlot() {
        val json = payload(hit("One Piece", "ينجو مونكي دي لوفي من دوامة بحرية."))
        assertNull(Anime3rbParse.synopsisFromSearch(json, "bleach"))
    }

    @Test fun prefixIsOnlyAFallback() {
        val json = payload(
            hit("Naruto Shippuuden", "يعود ناروتو بعد سنتين من التدريب.", listOf("Naruto: Shippuuden")),
            hit("Naruto", "قبل مولده هاجم ثعلب شرير قرية كونوها."),
        )
        // An exact hit wins over the earlier prefix hit.
        assertEquals("قبل مولده هاجم ثعلب شرير قرية كونوها.", Anime3rbParse.synopsisFromSearch(json, "Naruto"))
    }

    @Test fun recognisesArabicAndOtherScripts() {
        assertTrue(Anime3rbParse.hasArabic("هجوم العمالقة"))
        assertTrue(Anime3rbParse.hasArabic("Attack on Titan — هجوم العمالقة"))
        assertFalse(Anime3rbParse.hasArabic("Attack on Titan"))
        assertFalse(Anime3rbParse.hasArabic("Shingeki no Kyojin"))
    }
}
