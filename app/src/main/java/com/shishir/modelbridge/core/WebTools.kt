package com.shishir.modelbridge.core

import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

/** Agent web access: keyless DuckDuckGo search + plain HTTP fetch with HTML→text extraction. */
object WebTools {

    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    private const val UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0 Safari/537.36"

    data class SearchResult(val title: String, val url: String, val snippet: String)

    fun search(query: String, max: Int = 8): List<SearchResult> {
        val encoded = URLEncoder.encode(query, "UTF-8")
        val endpoints = listOf(
            "https://html.duckduckgo.com/html/?q=$encoded",
            "https://lite.duckduckgo.com/lite/?q=$encoded"
        )
        for (url in endpoints) {
            val html = runCatching {
                val resp = client.newCall(Request.Builder().url(url).header("User-Agent", UA).build()).execute()
                resp.use { if (it.isSuccessful) it.body?.string() ?: "" else "" }
            }.getOrDefault("")
            if (html.isBlank()) continue
            val results = parseDdg(html, max)
            if (results.isNotEmpty()) return results
        }
        return emptyList()
    }

    /** Parse DuckDuckGo HTML/lite result pages (no JS needed). */
    fun parseDdg(html: String, max: Int): List<SearchResult> {
        val out = mutableListOf<SearchResult>()
        // html.duckduckgo.com: <a rel="nofollow" class="result__a" href="...">Title</a> ... snippet
        val linkRe = Regex("<a[^>]+class=\"result__a\"[^>]+href=\"([^\"]+)\"[^>]*>(.*?)</a>", RegexOption.DOT_MATCHES_ALL)
        val snipRe = Regex("<a[^>]+class=\"result__snippet\"[^>]*>(.*?)</a>", RegexOption.DOT_MATCHES_ALL)
        val snippets = snipRe.findAll(html).map { cleanText(it.groupValues[1]) }.toList()
        var idx = 0
        for (m in linkRe.findAll(html)) {
            val href = decodeDdgUrl(m.groupValues[1])
            val title = cleanText(m.groupValues[2])
            if (href.startsWith("http") && title.isNotBlank()) {
                out.add(SearchResult(title, href, snippets.getOrElse(idx) { "" }))
                if (out.size >= max) break
            }
            idx++
        }
        if (out.isNotEmpty()) return out
        // lite.duckduckgo.com: plain <a rel="nofollow" href="..."> in result tables
        val liteRe = Regex("<a[^>]+rel=\"nofollow\"[^>]+href=\"([^\"]+)\"[^>]*>(.*?)</a>", RegexOption.DOT_MATCHES_ALL)
        for (m in liteRe.findAll(html)) {
            val href = decodeDdgUrl(m.groupValues[1])
            val title = cleanText(m.groupValues[2])
            if (href.startsWith("http") && title.isNotBlank()) {
                out.add(SearchResult(title, href, ""))
                if (out.size >= max) break
            }
        }
        return out
    }

    private fun cleanText(html: String): String =
        decodeEntities(html.replace(Regex("<[^>]+>"), "")).replace(Regex("\\s+"), " ").trim()

    private fun decodeDdgUrl(href: String): String {
        // DDG wraps links: //duckduckgo.com/l/?uddg=<encoded>&rut=...
        val uddg = Regex("[?&]uddg=([^&]+)").find(href)?.groupValues?.get(1)
        return if (uddg != null) runCatching { java.net.URLDecoder.decode(uddg, "UTF-8") }.getOrDefault(href) else href
    }

    fun fetch(url: String, maxChars: Int = 14000): String {
        if (!url.startsWith("http://") && !url.startsWith("https://")) return "Error: only http(s) URLs are supported."
        val resp = client.newCall(
            Request.Builder().url(url).header("User-Agent", UA)
                .header("Accept", "text/html,application/xhtml+xml,text/plain;q=0.9,*/*;q=0.8").build()
        ).execute()
        resp.use {
            if (!it.isSuccessful) return "Error: HTTP ${it.code} for $url"
            val type = it.header("Content-Type") ?: ""
            val body = it.body?.string() ?: return "Error: empty response."
            if (type.contains("html") || body.trimStart().startsWith("<")) {
                val text = htmlToText(body)
                return if (text.length > maxChars) text.take(maxChars) + "\n…[truncated]" else text
            }
            return if (body.length > maxChars) body.take(maxChars) + "\n…[truncated]" else body
        }
    }

    /** Strip scripts/styles/tags, keep readable text with paragraph breaks. */
    fun htmlToText(html: String): String {
        var s = html
        s = s.replace(Regex("(?is)<(script|style|noscript|svg|head)[^>]*>.*?</\\1>"), " ")
        s = s.replace(Regex("(?is)<!--.*?-->"), " ")
        s = s.replace(Regex("(?i)<(br|/p|/div|/li|/h[1-6]|/tr|/section|/article)[^>]*>"), "\n")
        s = s.replace(Regex("(?i)<li[^>]*>"), "\n• ")
        s = s.replace(Regex("(?i)<td[^>]*>"), " | ")
        s = s.replace(Regex("<[^>]+>"), " ")
        s = decodeEntities(s)
        s = s.replace(Regex("[ \\t\\x0B\\f\\r]+"), " ")
        s = s.replace(Regex(" *\\n *"), "\n")
        s = s.replace(Regex("\\n{3,}"), "\n\n")
        return s.trim()
    }

    fun decodeEntities(s: String): String = s
        .replace("&amp;", "&").replace("&lt;", "<").replace("&gt;", ">")
        .replace("&quot;", "\"").replace("&#39;", "'").replace("&apos;", "'")
        .replace("&nbsp;", " ").replace("&mdash;", "—").replace("&ndash;", "–")
        .replace("&hellip;", "…").replace("&rsquo;", "’").replace("&lsquo;", "‘")
        .replace("&rdquo;", "”").replace("&ldquo;", "“")
        .replace(Regex("&#(\\d+);")) { m -> runCatching { Char(m.groupValues[1].toInt()).toString() }.getOrDefault(m.value) }

    fun formatResults(results: List<SearchResult>): String =
        if (results.isEmpty()) "No results found. Try different keywords."
        else results.mapIndexed { i, r -> "${i + 1}. ${r.title}\n   ${r.url}\n   ${r.snippet}" }.joinToString("\n\n")
}