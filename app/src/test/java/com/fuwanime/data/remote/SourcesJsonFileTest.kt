package com.fuwanime.data.remote

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** CI guard for the file maintainers edit by hand: it must parse, and every key must be a real source id. */
class SourcesJsonFileTest {
    private val ids = setOf("as", "3s", "a3", "sh", "km", "wt", "kk", "mp", "rk", "kr", "ak", "rj", "od", "nv", "nb")

    @Test fun committedFileParsesAndUsesRegistryIds() {
        val file = generateSequence(File("").absoluteFile) { it.parentFile }.map { File(it, "sources.json") }.first { it.isFile }
        val text = file.readText()
        assertTrue(text.length < SOURCES_MAX_BYTES)
        assertNotNull(parseRemoteSourcesOrNull(text))
        val entries = com.squareup.moshi.Moshi.Builder().build().adapter(Map::class.java).fromJson(text)!!["sources"] as Map<*, *>
        assertEquals(ids, entries.keys)
        entries.values.forEach { e ->
            e as Map<*, *>
            assertTrue(setOf("enabled", "minVersionCode", "baseUrl").containsAll(e.keys))
            assertTrue(e["enabled"] is Boolean)
        }
        val r = parseRemoteSources(text)
        // The fork ships the Arabic catalogues on and the Indonesian anime ones off; the file is the contract.
        entries.forEach { (id, e) ->
            e as Map<*, *>
            assertEquals("enabled flag for $id", e["enabled"] as Boolean, r.isEnabled(id as String, 0))
        }
        assertTrue(r.isEnabled("a3", 0))
        assertTrue(r.isEnabled("3s", 0))
        // This fork runs no watch-party relay of its own, so no entry carries a host: the feature stays hidden until
        // the fork owner deploys server/nobar and adds `baseUrl` to the `nb` entry (see docs/ar-fork.md).
        ids.forEach { assertEquals(it, null, r.host(it)) }
    }
}
