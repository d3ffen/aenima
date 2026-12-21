package com.fuwanime

import android.app.Application
import com.fuwanime.ui.legal.LegalText
import com.fuwanime.ui.legal.THIRD_PARTY_HOSTS
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "en", application = Application::class)
class LegalTextTest {
    @Test fun englishSections() {
        val res = testResources()
        assertEquals(12, LegalText.privacy(res).split("\n\n").size)
        assertEquals(10, LegalText.terms(res).split("\n\n").size)
        assertTrue(LegalText.privacy(res).contains("SUMMARY\nÆnima has no accounts"))
        assertTrue(LegalText.terms(res).contains("fork of the FuwaStream project"))
        assertTrue(LegalText.about(res).contains("DEVELOPER\n${LegalText.DEVELOPER_NAME}"))
        THIRD_PARTY_HOSTS.flatMap { it.domains }.forEach { assertTrue(it, LegalText.privacy(res).contains(it)) }
        assertTrue(LegalText.privacy(res).contains("mangatranslate"))
    }

    @Test fun aboutCreditsUpstream() {
        val about = LegalText.about(testResources())
        assertTrue(about.contains("BASED ON"))
        assertTrue(about.contains(LegalText.UPSTREAM_NAME))
        assertTrue(about.contains(LegalText.UPSTREAM_WEB))
        assertTrue(about.contains("GNU General Public License v3.0"))
        assertTrue(about.contains(LegalText.DEVELOPER_WEB))
    }
}
