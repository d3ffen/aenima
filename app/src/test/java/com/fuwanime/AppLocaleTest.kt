package com.fuwanime

import com.fuwanime.util.legalLocale
import com.fuwanime.util.resolveAppLocale
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Test

class AppLocaleTest {
    @Test fun explicitTagWins() = assertEquals("en", resolveAppLocale("en", Locale("ar")).language)

    @Test fun systemLanguageUsedWhenSupported() = assertEquals("en", resolveAppLocale(null, Locale.US).language)

    @Test fun unsupportedSystemFallsBackToArabic() = assertEquals("ar", resolveAppLocale("", Locale.FRANCE).language)

    @Test fun malayAndIndonesianAreNoLongerShipped() {
        // The fork offers Arabic + English only; other system languages get the Arabic default.
        assertEquals("ar", resolveAppLocale(null, Locale("ms", "MY")).language)
        assertEquals("ar", resolveAppLocale(null, Locale("id", "ID")).language)
    }

    @Test fun chineseIsNoLongerShippedSoTheArabicDefaultWins() =
        assertEquals("ar", resolveAppLocale(null, Locale.TRADITIONAL_CHINESE).language)

    @Test fun legalArabicStaysArabic() = assertEquals("ar", legalLocale(Locale.forLanguageTag("ar")).language)

    @Test fun legalMalayShowsEnglish() = assertEquals(Locale.ENGLISH, legalLocale(Locale("ms")))

    @Test fun legalChineseShowsEnglish() = assertEquals(Locale.ENGLISH, legalLocale(Locale.SIMPLIFIED_CHINESE))
}
