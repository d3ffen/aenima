package com.fuwanime

import com.fuwanime.data.nobar.EchoGuard
import com.fuwanime.ui.navigation.parseNobarLink
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NobarUiLogicTest {
    @Test fun echoGuardIsActiveFor1500ms() {
        var t = 1_000L
        val g = EchoGuard({ t })
        assertFalse(g.active)
        g.mark()
        t = 2_499; assertTrue(g.active)
        t = 2_500; assertFalse(g.active)
    }

    @Test fun deepLinkYieldsNormalizedCode() {
        assertEquals("ABC234", parseNobarLink("aniarab://nobar/abc234"))
        assertEquals("ABC234", parseNobarLink("aniarab://nobar/ABC234/"))
        assertNull(parseNobarLink("aniarab://nobar/ABC23"))
        assertNull(parseNobarLink("aniarab://nobar/ABC230"))
        assertNull(parseNobarLink("aniarab://anilist/ABC234"))
        assertNull(parseNobarLink(null))
    }
}
