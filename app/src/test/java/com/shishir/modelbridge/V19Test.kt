package com.shishir.modelbridge

import com.shishir.modelbridge.core.Updater
import org.junit.Assert.*
import org.junit.Test

/**
 * v1.9.0 regression tests kept for v1.10.0: update-checker fallback parsing.
 * (The gated local-agent shim and its tolerant tool-argument aliases were
 * removed in v1.10.0 — on-device models are chat-only again.)
 */
class V19Test {

    // ---------------- update checker ----------------

    @Test fun `version comparison`() {
        assertTrue(Updater.isNewer("1.9.0", "1.8.0"))
        assertTrue(Updater.isNewer("1.10.0", "1.9.9"))
        assertTrue(Updater.isNewer("2.0", "1.9.9"))
        assertFalse(Updater.isNewer("1.8.0", "1.8.0"))
        assertFalse(Updater.isNewer("1.7.3", "1.8.0"))
    }

    @Test fun `atom feed parses newest release`() {
        val xml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <feed xmlns="http://www.w3.org/2005/Atom">
              <title>Release notes from ModelBridge</title>
              <entry>
                <id>tag:github.com,2008:Repository/123/v1.9.0</id>
                <link rel="alternate" type="text/html" href="https://github.com/Shishir-ip/ModelBridge/releases/tag/v1.9.0"/>
                <title>ModelBridge v1.9.0 — local agent mode &amp; update fix</title>
                <updated>2026-12-09T00:00:00Z</updated>
                <content type="html">&lt;p&gt;Local agent mode &amp;amp; update fix&lt;/p&gt;&lt;ul&gt;&lt;li&gt;item&lt;/li&gt;&lt;/ul&gt;</content>
              </entry>
              <entry><title>older release</title><link href="https://github.com/Shishir-ip/ModelBridge/releases/tag/v1.8.0"/><content>old</content></entry>
            </feed>
        """.trimIndent()
        val rel = Updater.parseAtom(xml)
        assertNotNull(rel)
        assertEquals("v1.9.0", rel!!.tag)
        assertEquals("https://github.com/Shishir-ip/ModelBridge/releases/tag/v1.9.0", rel.url)
        val text = Updater.stripHtml(rel.changelogHtml)
        assertTrue(text.contains("Local agent mode & update fix"))
        assertTrue(text.contains("item"))
    }

    @Test fun `asset html yields apk link`() {
        val html = """<ul><li><a href="/Shishir-ip/ModelBridge/releases/download/v1.9.0/ModelBridge-v1.9.0.apk" rel="nofollow">apk</a></li></ul>"""
        assertEquals(
            "/Shishir-ip/ModelBridge/releases/download/v1.9.0/ModelBridge-v1.9.0.apk",
            Updater.parseAssetHtml(html)
        )
        assertNull(Updater.parseAssetHtml("<ul><li>no assets</li></ul>"))
    }

    @Test fun `xml entities unescape amp last`() {
        assertEquals("a<b>&\"'", Updater.xmlUnescape("a&lt;b&gt;&amp;&quot;&#39;"))
    }
}