package com.shishir.modelbridge.core

/**
 * Live web grounding for Chat: the app itself searches (keyless DuckDuckGo) and
 * reads the top pages, then hands the model a compact, dated source block.
 * Works with ANY cloud provider in auto mode — no native grounding API needed.
 */
object ChatWeb {

    /** Turn the user's latest message into a search query (trimmed, length-capped). */
    fun queryFor(text: String): String {
        val t = text.trim().replace(Regex("\\s+"), " ")
        // strip attachment boilerplate so the query stays about the question
        val cut = t.substringBefore("[Attached file:").trim()
        return when {
            cut.isEmpty() -> ""
            cut.length <= 220 -> cut
            else -> cut.take(220).trimEnd()
        }
    }

    /**
     * Search + read the top pages. Blocking — run on Dispatchers.IO.
     * Returns a context block for the system prompt, or "" when nothing usable
     * was found (the chat then proceeds normally without grounding).
     */
    fun gather(query: String, onStatus: (String) -> Unit = {}): String {
        if (query.isBlank()) return ""
        val deadline = System.currentTimeMillis() + 30_000
        onStatus("Searching the web…")
        val results = runCatching { WebTools.search(query, max = 6) }.getOrDefault(emptyList())
        if (results.isEmpty()) return ""
        val pages = mutableListOf<Pair<WebTools.SearchResult, String>>()
        var budget = 15_000
        for (r in results.take(4)) {
            if (System.currentTimeMillis() > deadline || budget <= 500) break
            onStatus("Reading ${r.title.take(48)}…")
            val text = runCatching { WebTools.fetch(r.url, maxChars = minOf(6000, budget)) }.getOrDefault("")
            if (text.isNotBlank() && !text.startsWith("Error:")) {
                pages.add(r to text)
                budget -= text.length
            }
        }
        return buildContext(results, pages)
    }

    /** Pure formatter — the dated source block injected into the system prompt. */
    fun buildContext(results: List<WebTools.SearchResult>, pages: List<Pair<WebTools.SearchResult, String>>): String {
        if (results.isEmpty()) return ""
        val date = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(java.util.Date())
        return buildString {
            append("LIVE WEB CONTEXT (searched on ").append(date).append("):\n")
            append("The user enabled web search. Answer using the sources below for anything ")
            append("current or factual; cite source URLs inline. If the sources do not contain ")
            append("the answer, say so plainly instead of guessing.\n\n")
            append("Search results:\n").append(WebTools.formatResults(results.take(6))).append("\n\n")
            if (pages.isNotEmpty()) {
                append("Page excerpts:\n")
                for ((r, text) in pages) {
                    append("--- ").append(r.title).append(" (").append(r.url).append(") ---\n")
                    append(text).append("\n\n")
                }
            }
        }.trim()
    }
}