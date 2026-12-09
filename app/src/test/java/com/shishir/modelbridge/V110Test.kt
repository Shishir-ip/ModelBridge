package com.shishir.modelbridge

import com.shishir.modelbridge.core.ChatWeb
import com.shishir.modelbridge.core.WebTools
import org.junit.Assert.*
import org.junit.Test

/** v1.10.0 regression tests: chat web grounding (query extraction + source block). */
class V110Test {

    @Test fun `query is trimmed and whitespace-collapsed`() {
        assertEquals("latest news on Bangladesh rivers", ChatWeb.queryFor("  latest   news on\nBangladesh rivers  "))
    }

    @Test fun `query strips attachment boilerplate`() {
        val q = ChatWeb.queryFor("summarize this\n\n[Attached file: a.txt]\n```\nhello\n```")
        assertEquals("summarize this", q)
    }

    @Test fun `long query is capped`() {
        val q = ChatWeb.queryFor("x".repeat(500))
        assertTrue(q.length <= 220)
    }

    @Test fun `empty query stays empty`() {
        assertEquals("", ChatWeb.queryFor("   "))
    }

    @Test fun `context block contains date, sources and instruction`() {
        val results = listOf(WebTools.SearchResult("Padma - Wikipedia", "https://en.wikipedia.org/wiki/Padma_River", "The Padma is a major river."))
        val pages = listOf(results[0] to "The Padma River flows through Bangladesh.")
        val ctx = ChatWeb.buildContext(results, pages)
        assertTrue(ctx.contains("LIVE WEB CONTEXT"))
        assertTrue(ctx.contains("https://en.wikipedia.org/wiki/Padma_River"))
        assertTrue(ctx.contains("flows through Bangladesh"))
        assertTrue(ctx.contains("cite source URLs"))
        assertTrue(Regex("\\d{4}-\\d{2}-\\d{2}").containsMatchIn(ctx))
    }

    @Test fun `no results yields empty context`() {
        assertEquals("", ChatWeb.buildContext(emptyList(), emptyList()))
    }

    @Test fun `results without fetched pages still produce a usable block`() {
        val results = listOf(WebTools.SearchResult("Title", "https://example.com", "snippet"))
        val ctx = ChatWeb.buildContext(results, emptyList())
        assertTrue(ctx.contains("Search results:"))
        assertTrue(ctx.contains("snippet"))
        assertFalse(ctx.contains("Page excerpts:"))
    }
}