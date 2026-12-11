package com.fuwanime

import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element

/** Plain-JVM check that every locale ships the same keys with compatible format placeholders. */
class StringsCompletenessTest {
    private val res = File(System.getProperty("user.dir"), "src/main/res")
    private val placeholder = Regex("%\\d+\\$[sd]")

    /** key -> placeholders of the entry (plurals: items must agree with `other`, checked here). */
    private fun load(dir: String): Map<String, List<String>> {
        val out = mutableMapOf<String, List<String>>()
        File(res, dir).listFiles { f -> f.name.startsWith("strings") && f.name.endsWith(".xml") }.orEmpty().forEach { f ->
            val root = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(f).documentElement
            val nodes = root.childNodes
            for (i in 0 until nodes.length) {
                val e = nodes.item(i) as? Element ?: continue
                if (e.getAttribute("translatable") == "false") continue
                val name = e.getAttribute("name")
                when (e.tagName) {
                    "string" -> out[name] = placeholders(e.textContent)
                    "plurals" -> {
                        val items = e.getElementsByTagName("item")
                        val byQty = (0 until items.length).associate { (items.item(it) as Element).getAttribute("quantity") to placeholders(items.item(it).textContent) }
                        val other = byQty["other"] ?: error("plurals $name in $dir has no 'other'")
                        byQty.forEach { (q, p) -> assertEquals("plurals $name/$q in $dir", other, p) }
                        out[name] = other
                    }
                }
            }
        }
        return out
    }

    private fun placeholders(text: String) = placeholder.findAll(text).map { it.value }.sorted().toList()

    /** values/ is English (the fallback for every unsupported locale); Arabic is the product's primary language. */
    private val base = load("values")
    /** Locales that must translate every key, legal texts included. */
    private val complete = listOf("values-ar", "values-in")
    /** Locales that may skip the legal_* block, which ships in values/ and values-ar/. */
    private val partial = listOf("values-zh-rCN")
    private val others = complete + partial

    private fun expectedKeys(dir: String) =
        if (dir in complete) base.keys else base.keys.filterNot { it.startsWith("legal_") }.toSet()

    @Test fun everyKeyTranslated() {
        others.forEach { dir ->
            assertTrue("$dir/ missing", File(res, dir).isDirectory)
            val keys = load(dir).keys
            assertEquals("$dir missing keys", emptySet<String>(), expectedKeys(dir) - keys)
            assertEquals("$dir extra keys", emptySet<String>(), keys - expectedKeys(dir))
        }
    }

    @Test fun arabicIsCompleteSoNoEnglishLeaksThrough() {
        // The reason this fork exists: every string the app shows in Arabic must exist in values-ar.
        assertEquals(emptySet<String>(), base.keys - load("values-ar").keys)
    }

    @Test fun placeholdersMatchAcrossLocales() {
        others.forEach { dir ->
            val loc = load(dir)
            loc.forEach { (k, p) -> assertEquals("$dir:$k", base[k], p) }
        }
    }

    @Test fun noUnnumberedPlaceholders() {
        val bad = Regex("%(?![0-9]+\\$|%|n)[-#+ 0,(]*\\d*(?:\\.\\d+)?[sdfx]")
        (listOf("values") + others).forEach { dir ->
            File(res, dir).listFiles { f -> f.name.startsWith("strings") }.orEmpty().forEach { f ->
                assertTrue("${f.path} has unnumbered placeholder", bad.find(f.readText()) == null)
            }
        }
    }
}
