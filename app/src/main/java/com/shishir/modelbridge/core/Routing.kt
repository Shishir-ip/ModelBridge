package com.shishir.modelbridge.core

import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Semaphore

/** What a request needs from a key, and what a key can actually do. */
enum class Need { CHAT, VISION, IMAGE, EMBED }

object Routing {
    /** Auto-detect capabilities from provider + model code; explicit override wins. */
    fun capabilities(k: ApiKeyEntry): Set<Need> {
        if (k.caps.isNotBlank()) {
            return k.caps.split(",").mapNotNull { runCatching { Need.valueOf(it.trim().uppercase()) }.getOrNull() }.toSet()
        }
        val m = k.effectiveModel().lowercase()
        val p = k.providerId
        // On-device models are text-only chat (no vision/image/embeddings).
        if (p == "local") return setOf(Need.CHAT)
        val out = mutableSetOf(Need.CHAT)
        val vision = when {
            p == "gemini" -> true
            p == "anthropic" -> true
            p == "openai" || p == "github" -> m.contains("gpt-4o") || m.contains("gpt-4.1") || m.contains("gpt-5") || m.contains("o3") || m.contains("o4")
            p == "openrouter" -> !m.contains("deepseek-r1") && (m.contains("gemini") || m.contains("claude") || m.contains("gpt-4o") || m.contains("llama-3.2") || m.contains("qwen") || m.contains("mistral-small"))
            p == "groq" -> m.contains("vision") || m.contains("llama-3.2") || m.contains("scout") || m.contains("maverick")
            p == "mistral" -> m.contains("pixtral") || m.contains("small")
            p == "xai" -> m.contains("vision") || m.contains("grok-2") || m.contains("grok-4")
            p == "together" || p == "fireworks" -> m.contains("vision") || m.contains("llama-3.2") || m.contains("qwen")
            else -> false
        }
        if (vision) out.add(Need.VISION)
        val image = when {
            p == "gemini" -> m.contains("image") || m.contains("banana")
            p == "openai" || p == "github" -> m.contains("gpt-image") || m.contains("dall-e")
            p == "openrouter" -> m.contains("image") || m.contains("banana") || m.contains("flux")
            p == "together" || p == "fireworks" -> m.contains("flux") || m.contains("stable-diffusion") || m.contains("sdxl")
            else -> false
        }
        if (image) out.add(Need.IMAGE)
        val embed = m.contains("embed") || m.contains("embedding") ||
            (p == "gemini" && m.contains("embedding")) || (p == "openai" && m.contains("embedding"))
        if (embed) { out.add(Need.EMBED); out.remove(Need.CHAT) }
        return out
    }

    fun can(k: ApiKeyEntry, need: Need): Boolean = need in capabilities(k)

    /** Parse rate-limit / quota headers so routing can avoid a key *before* it 429s. */
    fun quotaFromHeaders(headers: Map<String, String>): Pair<Long, Long>? {
        fun h(name: String): String? = headers.entries.firstOrNull { it.key.equals(name, true) }?.value
        val remaining = h("x-ratelimit-remaining-requests") ?: h("x-ratelimit-remaining") ?: h("ratelimit-remaining")
        val reset = h("x-ratelimit-reset-requests") ?: h("x-ratelimit-reset") ?: h("ratelimit-reset")
        val rem = remaining?.toLongOrNull() ?: return null
        val resetAt = parseReset(reset) ?: (System.currentTimeMillis() + 60_000)
        return rem to resetAt
    }

    /** Reset values arrive as epoch seconds, epoch millis, or durations like "1s"/"250ms"/"1m20s". */
    fun parseReset(v: String?): Long? {
        if (v.isNullOrBlank()) return null
        v.toLongOrNull()?.let { n ->
            return if (n > 10_000_000_000L) n else if (n > 1_000_000_000L) n * 1000 else System.currentTimeMillis() + n * 1000
        }
        val re = Regex("(\\d+(?:\\.\\d+)?)(ms|s|m|h)")
        var ms = 0.0
        var matched = false
        for (m in re.findAll(v)) {
            matched = true
            val n = m.groupValues[1].toDouble()
            ms += when (m.groupValues[2]) { "ms" -> n; "s" -> n * 1000; "m" -> n * 60_000; else -> n * 3_600_000 }
        }
        return if (matched) System.currentTimeMillis() + ms.toLong() else null
    }

    /** True when a key's known quota is exhausted until its reset time. */
    fun quotaExhausted(k: ApiKeyEntry, now: Long = System.currentTimeMillis()): Boolean =
        k.quotaRemaining == 0L && k.quotaResetAt > now

    // ---- per-key concurrency guard ----
    private val gates = ConcurrentHashMap<String, Semaphore>()
    fun gate(keyId: String, permits: Int): Semaphore =
        gates.computeIfAbsent(keyId) { Semaphore(permits.coerceIn(1, 8), true) }

    fun <T> withPermit(keyId: String, permits: Int, block: () -> T): T {
        val s = gate(keyId, permits)
        s.acquire()
        try { return block() } finally { s.release() }
    }

    // ---- client allowlist (exact IP or CIDR) ----
    fun allowed(clientIp: String, allowlist: String): Boolean {
        val rules = allowlist.split(",").map { it.trim() }.filter { it.isNotEmpty() }
        if (rules.isEmpty()) return true
        if (clientIp.isBlank()) return false
        return rules.any { rule ->
            if (rule.contains("/")) cidrMatch(clientIp, rule) else rule == clientIp
        }
    }

    fun cidrMatch(ip: String, cidr: String): Boolean = runCatching {
        val (net, bitsStr) = cidr.split("/")
        val bits = bitsStr.toInt()
        val a = ipToLong(ip); val b = ipToLong(net)
        if (bits == 0) true else (a ushr (32 - bits)) == (b ushr (32 - bits))
    }.getOrDefault(false)

    private fun ipToLong(ip: String): Long {
        val p = ip.split(".").map { it.toInt() }
        require(p.size == 4)
        return ((p[0].toLong() shl 24) or (p[1].toLong() shl 16) or (p[2].toLong() shl 8) or p[3].toLong())
    }

    /** Resolve a presented local token: master key, or a scoped secondary key. */
    fun resolveToken(token: String, settings: AppSettings): ScopedKey? =
        settings.scopedKeys.firstOrNull { it.token == token }
}