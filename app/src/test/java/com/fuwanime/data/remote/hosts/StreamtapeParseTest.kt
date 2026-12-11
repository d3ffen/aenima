package com.fuwanime.data.remote.hosts

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The page ships decoy links; only the sliced script line holds the working token. */
class StreamtapeParseTest {
    private val page = """
        <div id="ideoooolink" style="display:none;">/streamtape.to/get_video?id=3W8Dl4Z2G9SRzM&expires=1797073998&token=1Y88vFPje1zZ</div>
        <div id="captchalink" style="display:none;">/streamtape.to/get_video?id=3W8Dl4Z2G9SRzM&expires=1797073998&token=1Y88vFPjdefg</div>
        <script>document.getElementById('norobotlink').innerHTML = '//streamta' + ('xcdpe.to/get_video?id=3W8Dl4Z2G9SRzM&expires=1797073998&ip=F0yU&token=1Y88vFPje11z').substring(1).substring(2);</script>
    """.trimIndent()

    @Test fun rebuildsEverySlicedVariant() {
        val links = VideoHosts.parseStreamtapeLinks(page)
        assertTrue(links.isNotEmpty())
        assertEquals(1, links.size)
        assertEquals(
            "https://streamtape.to/get_video?id=3W8Dl4Z2G9SRzM&expires=1797073998&ip=F0yU&token=1Y88vFPje11z",
            links.single(),
        )
    }

    @Test fun hiddenDivsAreNotLinks() {
        val decoys = """<div id="ideoooolink">/streamtape.to/get_video?id=x&token=decoy</div>"""
        assertEquals(emptyList<String>(), VideoHosts.parseStreamtapeLinks(decoys))
    }

    @Test fun missingScriptYieldsNothing() = assertEquals(emptyList<String>(), VideoHosts.parseStreamtapeLinks("<html></html>"))
}
