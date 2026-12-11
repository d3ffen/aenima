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
        // The fork offers Arabic + English + Chinese; a Malay phone gets the Arabic default instead of `ms`.
        assertEquals("ar", resolveAppLocale(null, Locale("ms", "MY")).language)
        assertEquals("ar", resolveAppLocale(null, Locale("id", "ID")).language)
    }

    @Test fun anyChineseBecomesSimplified() = assertEquals(Locale.SIMPLIFIED_CHINESE, resolveAppLocale(null, Locale.TRADITIONAL_CHINESE))

    @Test fun legalArabicStaysArabic() = assertEquals("ar", legalLocale(Locale.forLanguageTag("ar")).language)

    @Test fun legalMalayShowsEnglish() = assertEquals(Locale.ENGLISH, legalLocale(Locale("ms")))

    @Test fun legalChineseShowsEnglish() = assertEquals(Locale.ENGLISH, legalLocale(Locale.SIMPLIFIED_CHINESE))
}
