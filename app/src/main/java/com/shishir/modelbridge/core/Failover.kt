package com.shishir.modelbridge.core

import kotlinx.serialization.json.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.util.concurrent.TimeUnit

sealed class EngineOutcome {
    data class Success(val key: ApiKeyEntry, val response: Response, val attempts: Int) : EngineOutcome()
    data class Failure(val errors: List<String>) : EngineOutcome()
}

/**
 * Automatic real-time failover: tries enabled keys in order, puts failing keys
 * on cooldown and immediately switches to the next one — across providers.
 */
class BridgeEngine {
    private val baseClient = OkHttpClient.Builder()
        .retryOnConnectionFailure(false)
        .build()

    private fun clientFor(timeoutSec: Int): OkHttpClient = baseClient.newBuilder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(timeoutSec.toLong(), TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .build()

    fun resolveCandidates(requestedModel: String?): List<ApiKeyEntry> {
        val s = Store.state.value
        val enabled = s.keys.filter { it.enabled && it.apiKey.isNotBlank() }
        // Downloaded + enabled on-device models act as normal keys, appended last so
        // cloud keys are preferred and local is the always-available fallback.
        val local = s.localModels.filter { it.enabled && it.downloadedAt > 0 }.mapNotNull { lm ->
            LocalModelCatalog.byId(lm.id)?.let {
                ApiKeyEntry(id = "local-" + lm.id, label = it.name, providerId = "local",
                    apiKey = "local", modelCode = lm.id, enabled = true)
            }
        }
        val model = requestedModel?.trim() ?: ""
        val profile = s.profiles.firstOrNull { it.enabled && (it.exposedModel == model || it.name == model) }
            ?: s.profiles.firstOrNull { it.enabled && it.id == s.settings.defaultProfileId && model in GENERIC_MODELS }
        if (profile != null) {
            val byId = (enabled + local).associateBy { it.id }
            return profile.keyIds.mapNotNull { byId[it] }
                .map { k -> profile.modelOverrides[k.id]?.takeIf { it.isNotBlank() }?.let { k.copy(modelCode = it) } ?: k }
        }
        val all = enabled + local
        if (model.isEmpty() || model in GENERIC_MODELS) return all
        // exact model match first (incl. local model ids), then the rest as fallback
        return all.sortedByDescending { it.modelCode == model }
    }

    fun execute(canonicalReq: JsonObject, candidates: List<ApiKeyEntry>, stream: Boolean): EngineOutcome {
        val settings = Store.state.value.settings
        val now = System.currentTimeMillis()
        val errors = mutableListOf<String>()
        var attempts = 0
        // capability-aware routing: never fail over into a key that cannot serve this request
        val need = inferNeed(canonicalReq)
        val capable = candidates.filter { Routing.can(it, need) }
        val pool = if (capable.isEmpty()) candidates else capable
        val ready = pool.filter {
            it.cooldownUntil <= now && !(settings.quotaAware && Routing.quotaExhausted(it, now))
        }
        val skipped = candidates.size - ready.size
        if (skipped > 0) Store.log(LogEntry(type = LogType.INFO, message = "$skipped key(s) skipped (cooling down / quota / capability)"))
        for (key in ready) {
            attempts++
            val start = System.currentTimeMillis()
            try {
                val resp = Routing.withPermit(key.id, settings.concurrencyPerKey) {
                    callUpstream(key, canonicalReq, stream, settings.requestTimeoutSec)
                }
                if (resp.isSuccessful) {
                    if (settings.quotaAware) {
                        Routing.quotaFromHeaders(resp.headers.toMultimap().mapValues { it.value.first() })?.let { (rem, reset) ->
                            Store.updateQuota(key.id, rem, reset)
                        }
                    }
                    return EngineOutcome.Success(key, resp, attempts)
                }
                val code = resp.code
                val errBody = runCatching { resp.body?.string()?.take(300) ?: "" }.getOrDefault("")
                val headers = resp.headers.toMultimap().mapValues { it.value.first() }
                resp.close()
                val (cooldownSec, reason) = classify(key, code, resp, settings, errBody)
                Store.setCooldown(key.id, System.currentTimeMillis() + cooldownSec * 1000L, reason)
                if (code == 429) {
                    val reset = Routing.parseReset(headers["retry-after"]) ?: (System.currentTimeMillis() + cooldownSec * 1000L)
                    Store.updateQuota(key.id, 0, reset)
                    appContext?.let { Notify.keyExhausted(it, key.displayLabel(), reason) }
                }
                Store.recordResult(key.id, false)
                errors.add("${key.displayLabel()}: HTTP $code")
                Store.log(LogEntry(
                    type = LogType.SWITCH, keyLabel = key.displayLabel(), provider = key.preset().displayName,
                    model = key.effectiveModel(), latencyMs = System.currentTimeMillis() - start,
                    message = "HTTP $code ($reason) → switching to next key"
                ))
            } catch (e: Exception) {
                Store.setCooldown(key.id, System.currentTimeMillis() + settings.serverErrorCooldownSec * 1000L, "Network error")
                Store.recordResult(key.id, false)
                errors.add("${key.displayLabel()}: ${e.message ?: "network error"}")
                Store.log(LogEntry(
                    type = LogType.SWITCH, keyLabel = key.displayLabel(), provider = key.preset().displayName,
                    model = key.effectiveModel(), latencyMs = System.currentTimeMillis() - start,
                    message = "${e.javaClass.simpleName} → switching to next key"
                ))
            }
        }
        if (errors.isEmpty()) errors.add("No active API keys available. Add or enable a key in ModelBridge.")
        return EngineOutcome.Failure(errors)
    }

    internal fun classify(key: ApiKeyEntry, code: Int, resp: Response, s: AppSettings, errBody: String): Pair<Int, String> = when {
        code == 429 -> {
            val retryAfter = resp.header("retry-after")?.toIntOrNull()
            (retryAfter ?: s.rateLimitCooldownSec) to "Rate limited"
        }
        code == 401 || code == 403 -> s.authErrorCooldownSec to "Auth error (check key)"
        code == 404 -> 300 to "Model not found"
        code == 400 -> 30 to "Bad request"
        code >= 500 -> s.serverErrorCooldownSec to "Provider error"
        else -> 30 to "HTTP $code"
    }

    internal fun callUpstream(key: ApiKeyEntry, canonicalReq: JsonObject, stream: Boolean, timeoutSec: Int): Response =
        buildCall(key, canonicalReq, stream, timeoutSec).execute()

    internal fun buildCall(key: ApiKeyEntry, canonicalReq: JsonObject, stream: Boolean, timeoutSec: Int): okhttp3.Call {
        if (key.protocol() == Protocol.LOCAL) {
            val ctx = appContext ?: throw java.io.IOException("On-device models need the app context")
            return LocalBridge.call(ctx, key, canonicalReq, stream, timeoutSec)
        }
        val model = key.effectiveModel()
        val jsonMedia = "application/json; charset=utf-8".toMediaType()
        val reqBuilder: Request.Builder
        when (key.protocol()) {
            Protocol.OPENAI -> {
                val body = buildJsonObject {
                    for ((k, v) in canonicalReq) if (k != "model") put(k, v)
                    put("model", model)
                    if (stream) put("stream", true)
                    if (stream) putJsonObject("stream_options") { put("include_usage", true) }
                }
                reqBuilder = Request.Builder()
                    .url(key.effectiveBaseUrl().trimEnd('/') + "/chat/completions")
                    .header("Authorization", "Bearer ${key.apiKey}")
                    .header("Content-Type", "application/json")
                if (key.providerId == "openrouter") {
                    reqBuilder.header("HTTP-Referer", "https://github.com/Shishir-ip/ModelBridge")
                    reqBuilder.header("X-Title", "ModelBridge")
                }
                reqBuilder.post(body.toString().toRequestBody(jsonMedia))
            }
            Protocol.GEMINI -> {
                val body = Translate.openAiReqToGemini(canonicalReq)
                val method = if (stream) "streamGenerateContent?alt=sse&key=${key.apiKey}" else "generateContent?key=${key.apiKey}"
                reqBuilder = Request.Builder()
                    .url("${key.effectiveBaseUrl()}/v1beta/models/$model:$method")
                    .header("Content-Type", "application/json")
                    .post(body.toString().toRequestBody(jsonMedia))
            }
            Protocol.ANTHROPIC -> {
                val converted = Translate.openAiReqToAnthropic(canonicalReq)
                val body = buildJsonObject {
                    for ((k, v) in converted) if (k != "model") put(k, v)
                    put("model", model)
                    if (stream) put("stream", true)
                }
                reqBuilder = Request.Builder()
                    .url(key.effectiveBaseUrl().trimEnd('/') + "/v1/messages")
                    .header("x-api-key", key.apiKey)
                    .header("anthropic-version", "2023-06-01")
                    .header("Content-Type", "application/json")
                    .post(body.toString().toRequestBody(jsonMedia))
            }
            Protocol.LOCAL -> throw java.io.IOException("Handled above") // unreachable: LOCAL returns early
        }
        return clientFor(timeoutSec).newCall(reqBuilder.build())
    }

    /** Quick connectivity/model check used by the "Test" button in the vault. */
    fun testKey(key: ApiKeyEntry): Pair<Boolean, String> {
        val req = buildJsonObject {
            putJsonArray("messages") { addJsonObject { put("role", "user"); put("content", "Reply with the single word: ok") } }
            put("max_tokens", 8)
        }
        return try {
            val resp = callUpstream(key, req, false, 20)
            val body = runCatching { resp.body?.string()?.take(400) ?: "" }.getOrDefault("")
            resp.close()
            if (resp.isSuccessful) true to "Connected · model ${key.effectiveModel()} is responding"
            else false to "HTTP ${resp.code}: ${body.take(200)}"
        } catch (e: Exception) {
            false to (e.message ?: "Connection failed")
        }
    }

    companion object {
        val GENERIC_MODELS = setOf("", "auto", "modelbridge", "default", "mb-auto")

        @Volatile var appContext: android.content.Context? = null

        /** Detect what the request needs so routing only picks capable keys. */
        fun inferNeed(req: JsonObject): Need {
            val s = req.toString()
            if (s.contains("image_url") || s.contains("inline_data")) return Need.VISION
            if (!req.containsKey("messages") && req.containsKey("input")) return Need.EMBED
            return Need.CHAT
        }
    }
}