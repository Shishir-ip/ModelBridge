package com.shishir.modelbridge.core

import kotlinx.serialization.json.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.TimeUnit

sealed class ImageOutcome {
    data class Success(val base64: String, val mimeType: String, val text: String, val key: ApiKeyEntry, val switches: Int) : ImageOutcome()
    data class Failure(val message: String) : ImageOutcome()
}

/**
 * On-device image generation through the user's existing keys:
 * Gemini (gemini-2.5-flash-image, free tier), OpenAI (gpt-image-1 / DALL·E)
 * and OpenRouter (image-capable models). Same failover rules as chat:
 * a failing key goes on cooldown and the next image-capable key takes over.
 */
object ImageGen {
    private val json = Json { ignoreUnknownKeys = true }
    private val client = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(180, TimeUnit.SECONDS)
        .writeTimeout(60, TimeUnit.SECONDS)
        .build()
    private val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()

    /** Can this key generate images at all? */
    fun capable(key: ApiKeyEntry): Boolean =
        key.protocol() == Protocol.GEMINI || key.providerId == "openai" || key.providerId == "openrouter"

    /** The model actually used for image generation with this key. */
    fun modelFor(key: ApiKeyEntry): String {
        val m = key.effectiveModel()
        if (Regex("image|dall-e|flux", RegexOption.IGNORE_CASE).containsMatchIn(m)) return m
        return when {
            key.protocol() == Protocol.GEMINI -> "gemini-2.5-flash-image"
            key.providerId == "openrouter" -> "google/gemini-2.5-flash-image"
            else -> "gpt-image-1"
        }
    }

    /** True when the pinned model is explicitly an image model. */
    fun isImageModel(key: ApiKeyEntry): Boolean =
        capable(key) && Regex("image|dall-e|flux", RegexOption.IGNORE_CASE).containsMatchIn(key.effectiveModel())

    /** Conservative intent detection for auto mode: "generate/create/draw … an image/picture/…". */
    fun isImageRequest(text: String): Boolean {
        val t = text.trim()
        if (t.isEmpty() || t.length > 400) return false
        return Regex(
            "(?i)^\\s*(please\\s+)?(generate|create|draw|make|design|paint|render)\\s+(me\\s+)?" +
            "(an?\\s+|some\\s+|\\d+\\s+)?[\\w\\s,'\"()-]{0,80}?" +
            "\\b(image|picture|photo|illustration|logo|poster|artwork|painting|drawing|wallpaper|banner|portrait|sketch)\\b"
        ).containsMatchIn(t)
    }

    // ---------------- request builders (pure, unit-tested) ----------------

    fun geminiRequest(prompt: String, editB64: String?, editMime: String?): JsonObject = buildJsonObject {
        putJsonArray("contents") {
            addJsonObject {
                put("role", "user")
                putJsonArray("parts") {
                    addJsonObject { put("text", prompt) }
                    if (!editB64.isNullOrEmpty()) addJsonObject {
                        putJsonObject("inlineData") { put("mimeType", editMime ?: "image/png"); put("data", editB64) }
                    }
                }
            }
        }
        putJsonObject("generationConfig") {
            putJsonArray("responseModalities") { add("TEXT"); add("IMAGE") }
        }
    }

    fun openAiRequest(model: String, prompt: String): JsonObject = buildJsonObject {
        put("model", model); put("prompt", prompt); put("n", 1); put("size", "1024x1024")
        if (model.startsWith("dall-e")) put("response_format", "b64_json")
    }

    fun openRouterRequest(model: String, prompt: String, editB64: String?, editMime: String?): JsonObject = buildJsonObject {
        put("model", model)
        putJsonArray("modalities") { add("image"); add("text") }
        putJsonArray("messages") {
            addJsonObject {
                put("role", "user")
                if (editB64.isNullOrEmpty()) put("content", prompt)
                else putJsonArray("content") {
                    addJsonObject { put("type", "text"); put("text", prompt) }
                    addJsonObject {
                        put("type", "image_url")
                        putJsonObject("image_url") { put("url", "data:${editMime ?: "image/png"};base64,$editB64") }
                    }
                }
            }
        }
    }

    // ---------------- response parsers (pure, unit-tested) ----------------

    /** (base64, mime, accompanying text) or null when the response has no image. */
    fun parseGemini(resp: JsonObject): Triple<String, String, String>? {
        val parts = resp.a("candidates")?.firstOrNull()?.obj()?.o("content")?.a("parts") ?: return null
        var b64 = ""; var mime = "image/png"; val text = StringBuilder()
        for (p in parts) {
            val o = p.obj() ?: continue
            o.s("text")?.let { text.append(it) }
            o.o("inlineData")?.let { d ->
                d.s("data")?.let { b64 = it }
                d.s("mimeType")?.let { mime = it }
            }
        }
        return if (b64.isEmpty()) null else Triple(b64, mime, text.toString())
    }

    /** OpenAI images endpoint. First element may be a URL instead of base64. */
    fun parseOpenAi(resp: JsonObject): Triple<String, String, String>? {
        val d = resp.a("data")?.firstOrNull()?.obj() ?: return null
        d.s("b64_json")?.let { return Triple(it, "image/png", "") }
        d.s("url")?.let { return Triple(it, "image/png", "") }   // http(s) URL — downloaded by generate()
        return null
    }

    /** OpenRouter chat response with modalities:["image","text"]. */
    fun parseOpenRouter(resp: JsonObject): Triple<String, String, String>? {
        val msg = resp.a("choices")?.firstOrNull()?.obj()?.o("message") ?: return null
        val text = msg.s("content") ?: ""
        val url = msg.a("images")?.firstOrNull()?.obj()?.o("image_url")?.s("url") ?: return null
        if (!url.startsWith("data:")) return Triple(url, "image/png", text)
        val mime = url.substringAfter("data:").substringBefore(";")
        val b64 = url.substringAfter("base64,", "")
        return if (b64.isEmpty()) null else Triple(b64, mime, text)
    }

    // ---------------- generation with failover ----------------

    /** Blocking — run on Dispatchers.IO. [edit] = optional (base64, mime) source image to edit. */
    fun generate(
        prompt: String,
        candidates: List<ApiKeyEntry>,
        edit: Pair<String, String>? = null,
        isCancelled: () -> Boolean = { false },
        status: (String) -> Unit = {}
    ): ImageOutcome {
        val settings = Store.state.value.settings
        val bridge = BridgeEngine()
        val now = System.currentTimeMillis()
        val ready = candidates.filter { it.enabled && it.apiKey.isNotBlank() && capable(it) && it.cooldownUntil <= now }
        if (ready.isEmpty()) return ImageOutcome.Failure(
            "No image-capable API key is available. Add a Google Gemini, OpenAI or OpenRouter key — Gemini's free AI Studio key works."
        )
        val errors = mutableListOf<String>()
        var switches = 0
        for (key in ready) {
            if (isCancelled()) return ImageOutcome.Failure("Stopped")
            status("Generating image · ${key.displayLabel()}…")
            val start = System.currentTimeMillis()
            try {
                val model = modelFor(key)
                val builder = when {
                    key.protocol() == Protocol.GEMINI -> Request.Builder()
                        .url("${key.effectiveBaseUrl()}/v1beta/models/$model:generateContent?key=${key.apiKey}")
                        .post(geminiRequest(prompt, edit?.first, edit?.second).toString().toRequestBody(JSON_MEDIA))
                    key.providerId == "openrouter" -> Request.Builder()
                        .url(key.effectiveBaseUrl().trimEnd('/') + "/chat/completions")
                        .header("Authorization", "Bearer ${key.apiKey}")
                        .header("HTTP-Referer", "https://github.com/Shishir-ip/ModelBridge")
                        .header("X-Title", "ModelBridge")
                        .post(openRouterRequest(model, prompt, edit?.first, edit?.second).toString().toRequestBody(JSON_MEDIA))
                    else -> Request.Builder()
                        .url(key.effectiveBaseUrl().trimEnd('/') + "/images/generations")
                        .header("Authorization", "Bearer ${key.apiKey}")
                        .post(openAiRequest(model, prompt).toString().toRequestBody(JSON_MEDIA))
                }
                val resp = client.newCall(builder.header("Content-Type", "application/json").build()).execute()
                if (!resp.isSuccessful) {
                    val code = resp.code
                    val errBody = runCatching { resp.body?.string()?.take(300) ?: "" }.getOrDefault("")
                    val (cooldownSec, reason) = bridge.classify(key, code, resp, settings, errBody)
                    resp.close()
                    Store.setCooldown(key.id, System.currentTimeMillis() + cooldownSec * 1000L, reason)
                    Store.recordResult(key.id, false)
                    errors.add("${key.displayLabel()}: HTTP $code")
                    Store.log(LogEntry(type = LogType.SWITCH, keyLabel = key.displayLabel(),
                        provider = key.preset().displayName, model = model,
                        latencyMs = System.currentTimeMillis() - start,
                        message = "Image: HTTP $code ($reason) → switching to next key"))
                    switches++
                    continue
                }
                val body = runCatching { resp.body?.string() ?: "" }.getOrDefault("")
                resp.close()
                val parsed = runCatching { json.parseToJsonElement(body).jsonObject }.getOrNull()
                val result = parsed?.let {
                    when {
                        key.protocol() == Protocol.GEMINI -> parseGemini(it)
                        key.providerId == "openrouter" -> parseOpenRouter(it)
                        else -> parseOpenAi(it)
                    }
                }
                if (result == null) {
                    val err = parsed?.o("error")?.s("message")?.take(160) ?: "no image in response"
                    Store.setCooldown(key.id, System.currentTimeMillis() + settings.serverErrorCooldownSec * 1000L, "Image: $err")
                    Store.recordResult(key.id, false)
                    errors.add("${key.displayLabel()}: $err")
                    switches++
                    continue
                }
                var (payload, mime, text) = result
                if (payload.startsWith("http://") || payload.startsWith("https://")) {
                    val dl = client.newCall(Request.Builder().url(payload).build()).execute()
                    val bytes = dl.body?.bytes()
                    dl.close()
                    if (bytes == null || bytes.isEmpty()) {
                        errors.add("${key.displayLabel()}: image download failed"); switches++; continue
                    }
                    mime = if (bytes.size > 3 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xD8.toByte()) "image/jpeg" else "image/png"
                    payload = android.util.Base64.encodeToString(bytes, android.util.Base64.NO_WRAP)
                }
                Store.recordResult(key.id, true)
                if (switches > 0) Store.recordFailover()
                Store.log(LogEntry(type = LogType.SUCCESS, keyLabel = key.displayLabel(),
                    provider = key.preset().displayName, model = model,
                    latencyMs = System.currentTimeMillis() - start,
                    message = if (switches > 0) "Image OK after $switches failover(s)" else "Image generated"))
                return ImageOutcome.Success(payload, mime, text, key, switches)
            } catch (e: Exception) {
                if (isCancelled()) return ImageOutcome.Failure("Stopped")
                Store.setCooldown(key.id, System.currentTimeMillis() + settings.serverErrorCooldownSec * 1000L, "Network error")
                Store.recordResult(key.id, false)
                errors.add("${key.displayLabel()}: ${e.message ?: "network error"}")
                Store.log(LogEntry(type = LogType.SWITCH, keyLabel = key.displayLabel(),
                    provider = key.preset().displayName, model = modelFor(key),
                    latencyMs = System.currentTimeMillis() - start,
                    message = "Image: ${e.javaClass.simpleName} → switching to next key"))
                switches++
            }
        }
        return ImageOutcome.Failure("Image generation failed on all keys: ${errors.joinToString("; ")}")
    }
}