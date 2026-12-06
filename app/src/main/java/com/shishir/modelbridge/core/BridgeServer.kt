package com.shishir.modelbridge.core

import fi.iki.elonen.NanoHTTPD
import kotlinx.serialization.json.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.PipedInputStream
import java.io.PipedOutputStream
import kotlin.concurrent.thread

/**
 * Local LAN API hub. Speaks OpenAI, Anthropic and Gemini client protocols,
 * forwards to any provider with automatic failover.
 */
class BridgeServer(port: Int) : NanoHTTPD(port) {

    companion object {
        @Volatile var lastRequestAt: Long = System.currentTimeMillis()
        @Volatile var thermalPaused: Boolean = false
    }

    private val engine = BridgeEngine()
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    override fun serve(session: IHTTPSession): Response {
        val uri = session.uri.trimEnd('/')
        val method = session.method
        try {
            if (method == Method.OPTIONS) return cors(newFixedLengthResponse(Response.Status.OK, MIME_PLAINTEXT, ""))
            if (uri == "" || uri == "/" || uri == "/health") {
                return jsonResp(Response.Status.OK, buildJsonObject {
                    put("name", "ModelBridge"); put("status", "ok")
                    put("version", com.shishir.modelbridge.BuildConfig.VERSION_NAME)
                })
            }
            lastRequestAt = System.currentTimeMillis()
            val settings = Store.state.value.settings
            if (!Routing.allowed(session.remoteIpAddress ?: "", settings.allowlist)) {
                Store.log(LogEntry(type = LogType.ERROR, message = "Blocked client ${session.remoteIpAddress} (allowlist)"))
                return errorResp(ClientProtocol.OPENAI, Response.Status.FORBIDDEN,
                    "This device is not in the ModelBridge client allowlist.")
            }
            if (thermalPaused) return errorResp(ClientProtocol.OPENAI, Response.Status.SERVICE_UNAVAILABLE,
                "ModelBridge is pausing requests while the phone is hot. Try again shortly.")
            if (!authorized(session)) return errorResp(ClientProtocol.OPENAI, Response.Status.UNAUTHORIZED,
                "Invalid local API key. Copy the key from the ModelBridge app.")
            val scope = scopeFor(session)

            if (method == Method.GET && (uri == "/v1/models" || uri == "/models")) return listModels()

            if (method == Method.POST) {
                val bodyStr = BodyReader.read(session.inputStream, session.headers)
                val body = runCatching { json.parseToJsonElement(bodyStr).obj() }.getOrNull()
                    ?: return errorResp(ClientProtocol.OPENAI, Response.Status.BAD_REQUEST, "Body must be a JSON object")
                when {
                    uri == "/v1/chat/completions" || uri == "/chat/completions" ->
                        return handleChat(body, ClientProtocol.OPENAI, scope = scope)
                    uri == "/v1/completions" || uri == "/completions" ->
                        return handleLegacyCompletions(body)
                    uri == "/v1/messages" ->
                        return handleChat(Translate.anthropicReqToOpenAi(body), ClientProtocol.ANTHROPIC, scope = scope)
                    uri == "/v1/embeddings" ->
                        return handleEmbeddings(bodyStr)
                    uri.startsWith("/v1beta/models/") || uri.startsWith("/v1/models/") -> {
                        val m = Regex("^/v1(?:beta)?/models/([^:]+):(generateContent|streamGenerateContent)$").find(uri)
                        if (m != null) {
                            val model = m.groupValues[1]
                            val stream = m.groupValues[2] == "streamGenerateContent"
                            val canonical = Translate.geminiReqToOpenAi(body, model)
                            val withStream = buildJsonObject {
                                for ((k, v) in canonical) put(k, v)
                                put("stream", stream)
                            }
                            return handleChat(withStream, ClientProtocol.GEMINI,
                                geminiSse = session.parameters["alt"]?.contains("sse") == true, scope = scope)
                        }
                    }
                }
            }
            return errorResp(ClientProtocol.OPENAI, Response.Status.NOT_FOUND, "Unknown endpoint: $uri")
        } catch (e: Exception) {
            Store.log(LogEntry(type = LogType.ERROR,
                message = "Server ${method} ${uri}: ${e.message ?: e.javaClass.simpleName}"))
            return errorResp(ClientProtocol.OPENAI, Response.Status.INTERNAL_ERROR, "ModelBridge error: ${e.message}")
        }
    }

    enum class ClientProtocol { OPENAI, ANTHROPIC, GEMINI }

    // ---------------- auth ----------------
    private fun presentedToken(session: IHTTPSession): String? {
        val bearer = session.headers["authorization"]?.removePrefix("Bearer ")?.trim()
        val xApi = session.headers["x-api-key"]
        val xGoog = session.headers["x-goog-api-key"]
        val query = session.parameters["key"]?.firstOrNull()
        return listOfNotNull(bearer, xApi, xGoog, query).firstOrNull { it.isNotBlank() }
    }

    private fun authorized(session: IHTTPSession): Boolean {
        val token = presentedToken(session) ?: return false
        val s = Store.state.value.settings
        return token == s.localApiKey || s.scopedKeys.any { it.token == token }
    }

    private fun scopeFor(session: IHTTPSession): ScopedKey? {
        val token = presentedToken(session) ?: return null
        return Routing.resolveToken(token, Store.state.value.settings)
    }

    // ---------------- handlers ----------------
    private fun handleChat(canonical: JsonObject, client: ClientProtocol, geminiSse: Boolean = true, scope: ScopedKey? = null): Response {
        val requestedModel = canonical.s("model") ?: "modelbridge"
        val stream = canonical.b("stream") == true
        var candidates = engine.resolveCandidates(requestedModel)
        if (scope != null && scope.profileIds.isNotEmpty()) {
            val allowedKeys = Store.state.value.profiles
                .filter { it.id in scope.profileIds }
                .flatMap { it.keyIds }.toSet()
            candidates = candidates.filter { it.id in allowedKeys }
        }
        val start = System.currentTimeMillis()
        return when (val outcome = engine.execute(canonical, candidates, stream)) {
            is EngineOutcome.Failure -> {
                Store.log(LogEntry(type = LogType.ERROR, message = "All keys failed: ${outcome.errors.joinToString("; ")}"))
                errorResp(client, Response.Status.SERVICE_UNAVAILABLE,
                    "All API keys failed or are cooling down. ${outcome.errors.joinToString("; ")}")
            }
            is EngineOutcome.Success -> {
                val key = outcome.key
                if (outcome.attempts > 1) Store.recordFailover()
                if (!stream) {
                    val raw = runCatching { outcome.response.body?.string() ?: "" }.getOrDefault("")
                    outcome.response.close()
                    val upstreamJson = runCatching { json.parseToJsonElement(raw).obj() }.getOrNull()
                    if (upstreamJson == null) {
                        Store.recordResult(key.id, false)
                        return errorResp(client, Response.Status.INTERNAL_ERROR, "Provider returned invalid JSON")
                    }
                    val canonicalResp = when (key.protocol()) {
                        Protocol.OPENAI, Protocol.LOCAL -> rewriteModel(upstreamJson, requestedModel)
                        Protocol.GEMINI -> Translate.geminiRespToOpenAi(upstreamJson, requestedModel)
                        Protocol.ANTHROPIC -> Translate.anthropicRespToOpenAi(upstreamJson, requestedModel)
                    }
                    Store.recordResult(key.id, true)
                    Store.log(LogEntry(type = LogType.SUCCESS, keyLabel = key.displayLabel(),
                        provider = key.preset().displayName, model = key.effectiveModel(),
                        message = if (outcome.attempts > 1) "OK after ${outcome.attempts - 1} failover(s)" else "OK",
                        latencyMs = System.currentTimeMillis() - start))
                    val clientJson = when (client) {
                        ClientProtocol.OPENAI -> canonicalResp
                        ClientProtocol.ANTHROPIC -> Translate.openAiRespToAnthropic(canonicalResp, requestedModel)
                        ClientProtocol.GEMINI -> Translate.openAiRespToGemini(canonicalResp, requestedModel)
                    }
                    jsonResp(Response.Status.OK, clientJson)
                } else {
                    streamResponse(outcome, requestedModel, client, geminiSse, start)
                }
            }
        }
    }

    private fun rewriteModel(o: JsonObject, model: String) = buildJsonObject {
        for ((k, v) in o) put(k, v)
        put("model", model)
    }

    private fun streamResponse(outcome: EngineOutcome.Success, requestedModel: String,
                               client: ClientProtocol, geminiSse: Boolean, start: Long): Response {
        val key = outcome.key
        val pipeIn = PipedInputStream(64 * 1024)
        val pipeOut = PipedOutputStream(pipeIn)
        val id = newId()
        val anthropicUp = if (key.protocol() == Protocol.ANTHROPIC) AnthropicToOpenAiStream(id, requestedModel) else null
        val anthropicDown = if (client == ClientProtocol.ANTHROPIC) OpenAiToAnthropicStream(requestedModel) else null
        val geminiDown = if (client == ClientProtocol.GEMINI) OpenAiToGeminiStream(requestedModel) else null

        thread(name = "mb-stream") {
            var ok = false
            var first = true
            try {
                val source = outcome.response.body?.source() ?: return@thread
                fun emit(canonicalChunk: JsonObject) {
                    val chunk = rewriteModel(canonicalChunk, requestedModel)
                    when (client) {
                        ClientProtocol.OPENAI -> pipeOut.write("data: $chunk\n\n".toByteArray())
                        ClientProtocol.ANTHROPIC -> for (e in anthropicDown!!.onChunk(chunk))
                            pipeOut.write("event: ${e.name}\ndata: ${e.data}\n\n".toByteArray())
                        ClientProtocol.GEMINI -> geminiDown!!.onChunk(chunk)?.let { g ->
                            if (geminiSse) pipeOut.write("data: $g\n\n".toByteArray())
                            else {
                                pipeOut.write((if (first) "[" else ",") .toByteArray())
                                pipeOut.write(g.toString().toByteArray())
                                first = false
                            }
                        }
                    }
                    pipeOut.flush()
                }
                var event = ""
                while (true) {
                    val line = source.readUtf8Line() ?: break
                    if (line.startsWith("event:")) { event = line.removePrefix("event:").trim(); continue }
                    if (!line.startsWith("data:")) continue
                    val data = line.removePrefix("data:").trim()
                    if (data == "[DONE]") break
                    if (data.isEmpty()) continue
                    val parsed = runCatching { json.parseToJsonElement(data).obj() }.getOrNull() ?: continue
                    when (key.protocol()) {
                        Protocol.OPENAI, Protocol.LOCAL -> emit(parsed)
                        Protocol.GEMINI -> Translate.geminiChunkToOpenAi(parsed, id, requestedModel)?.let { emit(it) }
                        Protocol.ANTHROPIC -> anthropicUp!!.onEvent(event, parsed).forEach { emit(it) }
                    }
                }
                if (client == ClientProtocol.OPENAI) pipeOut.write("data: [DONE]\n\n".toByteArray())
                if (client == ClientProtocol.ANTHROPIC) for (e in anthropicDown!!.finish())
                    pipeOut.write("event: ${e.name}\ndata: ${e.data}\n\n".toByteArray())
                if (client == ClientProtocol.GEMINI && !geminiSse) pipeOut.write("]".toByteArray())
                pipeOut.flush()
                ok = true
            } catch (_: Exception) {
                // client disconnected or upstream dropped mid-stream
            } finally {
                runCatching { outcome.response.close() }
                runCatching { pipeOut.close() }
                Store.recordResult(key.id, ok)
                Store.log(LogEntry(
                    type = if (ok) LogType.SUCCESS else LogType.ERROR,
                    keyLabel = key.displayLabel(), provider = key.preset().displayName, model = key.effectiveModel(),
                    message = if (ok) "Stream completed" else "Stream interrupted",
                    latencyMs = System.currentTimeMillis() - start
                ))
            }
        }
        val mime = when {
            client == ClientProtocol.GEMINI && !geminiSse -> "application/json"
            else -> "text/event-stream"
        }
        val resp = newChunkedResponse(Response.Status.OK, mime, pipeIn)
        resp.addHeader("Cache-Control", "no-cache")
        resp.addHeader("X-Accel-Buffering", "no")
        return cors(resp)
    }

    private fun handleLegacyCompletions(body: JsonObject): Response {
        val prompt = when (val p = body["prompt"]) {
            is JsonPrimitive -> p.content
            is JsonArray -> p.mapNotNull { (it as? JsonPrimitive)?.content }.joinToString("\n")
            else -> ""
        }
        val canonical = buildJsonObject {
            for ((k, v) in body) if (k !in setOf("prompt", "best_of", "n", "logprobs", "echo", "suffix")) put(k, v)
            putJsonArray("messages") { addJsonObject { put("role", "user"); put("content", prompt) } }
        }
        val resp = handleChat(canonical, ClientProtocol.OPENAI)
        // re-shape non-stream chat completion into text_completion
        if (canonical.b("stream") == true || resp.status != Response.Status.OK) return resp
        return runCatching {
            val text = resp.data?.readBytes()?.decodeToString() ?: ""
            val o = json.parseToJsonElement(text).obj() ?: return resp
            if (o.o("error") != null) return resp
            val choice = o.a("choices")?.firstOrNull().obj()
            val converted = buildJsonObject {
                put("id", o.s("id") ?: newId()); put("object", "text_completion")
                put("created", o.i("created") ?: nowSec()); put("model", o.s("model") ?: "")
                putJsonArray("choices") {
                    addJsonObject {
                        put("text", contentToText(choice?.o("message")?.get("content")))
                        put("index", 0)
                        put("finish_reason", choice?.s("finish_reason") ?: "stop")
                    }
                }
                o.o("usage")?.let { put("usage", it) }
            }
            jsonResp(Response.Status.OK, converted)
        }.getOrDefault(resp)
    }

    private fun handleEmbeddings(rawBody: String): Response {
        // passthrough to OpenAI-compatible providers only
        val candidates = Store.state.value.keys.filter {
            it.enabled && it.apiKey.isNotBlank() && it.protocol() == Protocol.OPENAI && it.cooldownUntil <= System.currentTimeMillis()
        }
        if (candidates.isEmpty()) return errorResp(ClientProtocol.OPENAI, Response.Status.SERVICE_UNAVAILABLE,
            "Embeddings require an enabled OpenAI-compatible key (Groq/OpenRouter/OpenAI/custom).")
        val body = runCatching { json.parseToJsonElement(rawBody).obj() }.getOrNull()
        val model = body?.s("model") ?: ""
        for (key in candidates.sortedByDescending { it.modelCode == model }) {
            try {
                val req = okhttp3.Request.Builder()
                    .url(key.effectiveBaseUrl().trimEnd('/') + "/embeddings")
                    .header("Authorization", "Bearer ${key.apiKey}")
                    .post(rawBody.toRequestBody("application/json".toMediaType()))
                    .build()
                val client = okhttp3.OkHttpClient.Builder()
                    .connectTimeout(15, java.util.concurrent.TimeUnit.SECONDS)
                    .readTimeout(60, java.util.concurrent.TimeUnit.SECONDS).build()
                val resp = client.newCall(req).execute()
                val text = resp.body?.string() ?: ""
                val status = Response.Status.lookup(resp.code) ?: Response.Status.INTERNAL_ERROR
                resp.close()
                if (resp.isSuccessful) {
                    Store.recordResult(key.id, true)
                    return cors(newFixedLengthResponse(status, "application/json", text))
                }
                Store.setCooldown(key.id, System.currentTimeMillis() + 30_000, "Embeddings HTTP ${resp.code}")
            } catch (_: Exception) {
                Store.setCooldown(key.id, System.currentTimeMillis() + 30_000, "Network error")
            }
        }
        return errorResp(ClientProtocol.OPENAI, Response.Status.SERVICE_UNAVAILABLE, "All embedding-capable keys failed.")
    }

    private fun listModels(): Response {
        val s = Store.state.value
        val ids = linkedSetOf("modelbridge")
        s.profiles.filter { it.enabled }.forEach { if (it.exposedModel.isNotBlank()) ids.add(it.exposedModel) }
        s.keys.filter { it.enabled }.forEach { if (it.modelCode.isNotBlank()) ids.add(it.modelCode) }
        s.localModels.filter { it.enabled && it.downloadedAt > 0 }.forEach { ids.add(it.id) }
        val data = buildJsonObject {
            put("object", "list")
            putJsonArray("data") {
                for (id in ids) addJsonObject {
                    put("id", id); put("object", "model"); put("created", nowSec()); put("owned_by", "modelbridge")
                }
            }
        }
        return jsonResp(Response.Status.OK, data)
    }

    // ---------------- responses ----------------
    private fun jsonResp(status: Response.Status, body: JsonObject): Response =
        cors(newFixedLengthResponse(status, "application/json", body.toString()))

    private fun errorResp(client: ClientProtocol, status: Response.Status, message: String): Response {
        val body = when (client) {
            ClientProtocol.OPENAI -> buildJsonObject {
                putJsonObject("error") { put("message", message); put("type", "modelbridge_error"); put("code", status.requestStatus) }
            }
            ClientProtocol.ANTHROPIC -> buildJsonObject {
                put("type", "error")
                putJsonObject("error") { put("type", "api_error"); put("message", message) }
            }
            ClientProtocol.GEMINI -> buildJsonObject {
                putJsonObject("error") { put("code", status.requestStatus); put("message", message); put("status", "UNAVAILABLE") }
            }
        }
        return jsonResp(status, body)
    }

    private fun cors(resp: Response): Response {
        resp.addHeader("Access-Control-Allow-Origin", "*")
        resp.addHeader("Access-Control-Allow-Methods", "GET, POST, OPTIONS")
        resp.addHeader("Access-Control-Allow-Headers", "Authorization, Content-Type, x-api-key, x-goog-api-key, anthropic-version")
        return resp
    }
}