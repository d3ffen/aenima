package com.fuwanime

import com.fuwanime.data.remote.MiraiScheduleParse
import org.junit.Assert.assertEquals
import org.junit.Test

class MiraiScheduleParseTest {
    @Test
    fun baseNameVariantsDropSeasonAndYearSuffixes() {
        assertEquals(listOf("Akane-banashi 2nd Season", "Akane-banashi"), MiraiScheduleParse.variants("Akane-banashi 2nd Season"))
        assertEquals(listOf("Bonobono (TV 2016)", "Bonobono"), MiraiScheduleParse.variants("Bonobono (TV 2016)"))
        assertEquals(listOf("Frieren: Beyond Journey's End", "Frieren"), MiraiScheduleParse.variants("Frieren: Beyond Journey's End"))
        assertEquals(listOf("Naruto"), MiraiScheduleParse.variants("Naruto"))
    }

    @Test
    fun cardHtmlIsParsedIntoTitleDayAndRiyadhTime() {
        val html = """
            <div class="anime-card"
                 data-next-airing="2027-01-09 17:30:00"
                 data-airing="2027-01-09 17:30:00"
                 data-aired="false"
                 data-id="856359">
              <div class="anime-poster"><img src="https://miraianime.net/wp-content/uploads/a.jpg" alt="Akane-banashi 2nd Season"></div>
              <div class="anime-details">
                <h3 title="Akane-banashi 2nd Season"><a href="https://miraianime.net/anime/akane-banashi-2nd-season/">Akane-banashi 2nd Season</a></h3>
                <div class="episode-number-box"><span class="episode-number">1</span></div>
                <div class="airing-info">
                  <div><i class="fas fa-calendar-alt"></i> السبت </div>
                  <div><i class="fas fa-clock"></i> 17:30 </div>
                </div>
              </div>
            </div>
        """.trimIndent()
        val cards = MiraiScheduleParse.cards(html)
        assertEquals(1, cards.size)
        assertEquals("Akane-banashi 2nd Season", cards[0].title)
        assertEquals("SATURDAY", cards[0].day.name)
        assertEquals("2027-01-09 17:30", cards[0].airTime)
    }

    @Test
    fun unknownDayIsSkipped() {
        val cards = MiraiScheduleParse.cards(
            """<div class="anime-card" data-airing=""><h3 title="X"></h3><i class="fas fa-calendar-alt"></i> غير </div>""",
        )
        assertEquals(0, cards.size)
    }
}
