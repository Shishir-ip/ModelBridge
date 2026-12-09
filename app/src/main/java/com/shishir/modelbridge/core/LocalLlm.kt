package com.shishir.modelbridge.core

import android.content.Context
import com.google.mediapipe.tasks.genai.llminference.LlmInference
import com.google.mediapipe.tasks.genai.llminference.ProgressListener
import kotlinx.serialization.json.*
import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody.Companion.toResponseBody
import org.json.JSONObject
import okio.Buffer
import okio.Source
import okio.Timeout
import okio.buffer
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/**
 * On-device inference via MediaPipe LLM Inference (LiteRT). One model stays loaded
 * at a time; switching models closes the previous one. CPU backend is used for
 * maximum device compatibility (GPU delegate varies wildly between SoCs).
 */
object LocalLlm {
    @Volatile private var inference: LlmInference? = null
    @Volatile private var loadedId: String? = null
    @Volatile private var loadedCtx: Int = 0
    @Volatile private var cancelled = false
    /** Native generation still running after an early stop — never overlap sessions. */
    @Volatile private var nativeBusy = false
    private val lock = Any()

    fun isLoaded(id: String) = loadedId == id && inference != null

    fun ensureLoaded(context: Context, spec: LocalModelSpec, totalCtx: Int) {
        synchronized(lock) {
            if (loadedId == spec.id && inference != null && loadedCtx == totalCtx) return
            closeLocked()
            val file = LocalModelCatalog.fileFor(context.filesDir, spec)
            if (!file.exists() || file.length() < 1_000_000) throw IOException("Model file missing — download it first")
            val opts = LlmInference.LlmInferenceOptions.builder()
                .setModelPath(file.absolutePath)
                .setMaxTokens(totalCtx.coerceIn(512, 4096))
                .setPreferredBackend(LlmInference.Backend.CPU)
                .build()
            inference = LlmInference.createFromOptions(context.applicationContext, opts)
            loadedId = spec.id
            loadedCtx = totalCtx
        }
    }

    /** Blocking generation with a per-token callback. Returns the full text.
     *  [promptReserveTokens] is the prompt share of the total context window;
     *  agent turns need a much larger share than chat. */
    fun generate(
        context: Context, spec: LocalModelSpec, prompt: String, maxTokens: Int,
        promptReserveTokens: Int = 1024, onToken: (String) -> Unit
    ): String {
        // MediaPipe setMaxTokens is the TOTAL context (prompt + generation). Reserve
        // room for the answer so a long history can't starve generation to zero tokens.
        val genReserve = maxTokens.coerceIn(64, 1536)
        val totalCtx = (genReserve + promptReserveTokens).coerceIn(512, 4096)
        ensureLoaded(context, spec, totalCtx)
        // A previous early-stopped generation may still be running natively.
        val waitStart = System.currentTimeMillis()
        while (nativeBusy) {
            if (System.currentTimeMillis() - waitStart > 180_000) throw IOException("On-device model is busy — try again")
            Thread.sleep(60)
        }
        val inf = inference ?: throw IOException("Model not loaded")
        cancelled = false
        val sb = StringBuilder()
        val latch = CountDownLatch(1)
        var error: String? = null
        // Small models often ramble past the answer and emit fake chat-template
        // turns; cut output at the family's stop marker and return early.
        val stopMarkers = if (spec.family == "gemma") listOf("<end_of_turn>") else listOf("<|im_end|>", "<|im_start|>")
        var stopped = false
        val listener = ProgressListener<String> { partial, done ->
            if (done) { nativeBusy = false; latch.countDown() }
            if (cancelled) { stopped = true; latch.countDown(); return@ProgressListener }
            if (stopped || partial.isEmpty()) return@ProgressListener
            var piece = partial
            for (marker in stopMarkers) {
                val idx = piece.indexOf(marker)
                if (idx >= 0) { piece = piece.substring(0, idx); stopped = true }
            }
            if (piece.isNotEmpty()) {
                sb.append(piece)
                runCatching { onToken(piece) }
            }
            if (stopped) latch.countDown()
        }
        try {
            nativeBusy = true
            inf.generateResponseAsync(prompt, listener)
            if (!latch.await((maxTokens / 4 + 60).toLong(), TimeUnit.SECONDS)) {
                throw IOException("On-device generation timed out")
            }
        } catch (e: Exception) {
            error = e.message ?: e.javaClass.simpleName
            // A failed native session can poison the instance — drop it so the next
            // attempt reloads cleanly instead of crashing.
            synchronized(lock) { closeLocked() }
        }
        if (cancelled) throw IOException("Stopped")
        if (error != null) throw IOException("On-device model error: $error")
        return sb.toString().trim()
    }

    fun cancel() {
        cancelled = true
    }

    fun close() = synchronized(lock) { closeLocked() }

    private fun closeLocked() {
        runCatching { inference?.close() }
        inference = null
        loadedId = null
        nativeBusy = false
    }

    /**
     * Keep the conversation within a small model's context budget. Preserves the
     * system turn and the most recent turns; truncates over-long individual messages
     * (keeping their tail) so a single runaway reply can't overflow the window.
     */
    fun trimMessages(messages: List<Pair<String, String>>, budgetChars: Int): List<Pair<String, String>> {
        if (messages.isEmpty()) return messages
        val perMsgCap = 1200
        val capped = messages.map { (role, content) ->
            role to if (content.length > perMsgCap) "…" + content.takeLast(perMsgCap) else content
        }
        val system = capped.filter { it.first == "system" }
        val rest = capped.filter { it.first != "system" }
        val sysCost = system.sumOf { it.second.length + 16 }
        var remaining = (budgetChars - sysCost).coerceAtLeast(256)
        val kept = ArrayDeque<Pair<String, String>>()
        for (m in rest.asReversed()) {
            val cost = m.second.length + 24
            if (kept.isNotEmpty() && cost > remaining) break
            kept.addFirst(m)
            remaining -= cost
        }
        return system + kept.toList()
    }

    /** Render OpenAI-style messages into the model family's chat template. */
    fun buildPrompt(spec: LocalModelSpec, messages: List<Pair<String, String>>): String {
        val sb = StringBuilder()
        when (spec.family) {
            "gemma" -> {
                // Gemma has no system turn — fold system into the first user message.
                val system = messages.filter { it.first == "system" }.joinToString("\n") { it.second }
                var firstUser = true
                for ((role, content) in messages) {
                    if (role == "system") continue
                    val text = if (role == "user" && firstUser && system.isNotBlank()) {
                        firstUser = false; "$system\n\n$content"
                    } else { if (role == "user") firstUser = false; content }
                    val turn = if (role == "assistant") "model" else "user"
                    sb.append("<start_of_turn>").append(turn).append('\n').append(text).append("<end_of_turn>\n")
                }
                sb.append("<start_of_turn>model\n")
            }
            else -> { // qwen / deepseek-distill (ChatML)
                for ((role, content) in messages) {
                    sb.append("<|im_start|>").append(role).append('\n').append(content).append("<|im_end|>\n")
                }
                sb.append("<|im_start|>assistant\n")
            }
        }
        return sb.toString()
    }
}

/**
 * Bridges a local model into the OkHttp-based engine: returns a synthetic Call whose
 * Response is byte-identical to an OpenAI upstream (JSON or SSE). Everything downstream
 * — the LAN server, Chat, Agent, the Test button — works without modification.
 */
object LocalBridge {
    fun call(context: Context, key: ApiKeyEntry, req: JsonObject, stream: Boolean, timeoutSec: Int): Call =
        LocalCall(context, key, req, stream, timeoutSec)

    private class LocalCall(
        val context: Context, val key: ApiKeyEntry, val req: JsonObject,
        val stream: Boolean, val timeoutSec: Int
    ) : Call {
        private var executed = false
        @Volatile private var canceled = false
        private val dummyReq = Request.Builder().url("http://on-device.local/v1/chat/completions").build()

        override fun request(): Request = dummyReq
        override fun execute(): Response {
            executed = true
            val spec = LocalModelCatalog.byId(key.modelCode)
                ?: throw IOException("Unknown on-device model: ${key.modelCode}")
            // Agent turns carry a tools array — route them through the JSON
            // tool-call shim so on-device models can drive the same tool loop.
            if (req.containsKey("tools")) return executeAgent(spec)
            val messages = extractMessages(req)
            if (messages.isEmpty()) throw IOException("Empty prompt")
            // ~1024-token prompt reserve (≈3 chars/token) to fit the total context.
            val prompt = LocalLlm.buildPrompt(spec, LocalLlm.trimMessages(messages, 3000))
            val maxTokens = (req["max_tokens"]?.jsonPrimitive?.intOrNull ?: 1024).coerceIn(64, 2048)
            val id = "chatcmpl-local-" + System.currentTimeMillis()
            val model = spec.id
            return if (!stream) {
                val text = LocalLlm.generate(context, spec, prompt, maxTokens) {}
                val body = buildJsonObject {
                    put("id", id); put("object", "chat.completion"); put("created", System.currentTimeMillis() / 1000)
                    put("model", model)
                    putJsonArray("choices") {
                        addJsonObject {
                            put("index", 0)
                            putJsonObject("message") { put("role", "assistant"); put("content", text) }
                            put("finish_reason", "stop")
                        }
                    }
                    putJsonObject("usage") {
                        put("prompt_tokens", prompt.length / 4); put("completion_tokens", text.length / 4)
                        put("total_tokens", (prompt.length + text.length) / 4)
                    }
                }.toString()
                response(body.toResponseBody("application/json; charset=utf-8".toMediaType()), "application/json")
            } else {
                // True token streaming: inference callbacks feed a queue-backed Source.
                val queue = LinkedBlockingQueue<ByteArray>()
                val done = ByteArray(0)
                fun chunk(delta: JsonObject, finish: String? = null): ByteArray {
                    val j = buildJsonObject {
                        put("id", id); put("object", "chat.completion.chunk"); put("created", System.currentTimeMillis() / 1000)
                        put("model", model)
                        putJsonArray("choices") {
                            addJsonObject {
                                put("index", 0); put("delta", delta)
                                if (finish != null) put("finish_reason", finish) else put("finish_reason", JsonNull)
                            }
                        }
                    }
                    return ("data: $j\n\n").toByteArray()
                }
                queue.add(chunk(buildJsonObject { put("role", "assistant") }))
                val worker = Thread {
                    try {
                        LocalLlm.generate(context, spec, prompt, maxTokens) { tok ->
                            queue.add(chunk(buildJsonObject { put("content", tok) }))
                        }
                        queue.add(chunk(buildJsonObject {}, finish = "stop"))
                        queue.add("data: [DONE]\n\n".toByteArray())
                    } catch (e: Exception) {
                        queue.add("data: {\"error\":{\"message\":${JSONObject.quote(e.message ?: "local error")}}}\n\n".toByteArray())
                        queue.add("data: [DONE]\n\n".toByteArray())
                    } finally {
                        queue.add(done)
                    }
                }
                worker.isDaemon = true
                worker.start()
                val source = object : Source {
                    override fun read(sink: Buffer, byteCount: Long): Long {
                        val b = queue.poll(timeoutSec.toLong() + 60, TimeUnit.SECONDS) ?: return -1
                        if (b === done || b.isEmpty()) return -1
                        val n = minOf(byteCount, b.size.toLong())
                        sink.write(b, 0, n.toInt())
                        if (n < b.size) queue.add(b.copyOfRange(n.toInt(), b.size))
                        return n
                    }
                    override fun timeout(): Timeout = Timeout.NONE
                    override fun close() { queue.clear(); queue.add(done) }
                }
                response(source.asResponseBody(), "text/event-stream")
            }
        }

        /**
         * Local agent turn: compact protocol prompt + converted history, generate,
         * parse the JSON action with up to 2 correction retries, then synthesize a
         * standard OpenAI response (tool_calls or content) so AgentEngine runs unchanged.
         */
        private fun executeAgent(spec: LocalModelSpec): Response {
            val requested = req["tools"]?.jsonArray?.mapNotNull {
                it.jsonObject["function"]?.jsonObject?.get("name")?.jsonPrimitive?.contentOrNull
            }?.toSet() ?: emptySet()
            val online = LocalAgent.isOnline(context)
            var allowed = LocalAgent.allowedTools(requested, online)
            if (allowed.isEmpty()) throw IOException("No compatible tools for the on-device model")
            val raw = req["messages"]?.jsonArray?.map { it.jsonObject } ?: emptyList()
            var history = LocalAgent.convertHistory(raw)
            // Loop guard: correct repeated identical failures (3×), hard-block the tool (5×).
            val loop = LocalAgent.loopInfo(raw)
            if (loop != null && loop.count >= 3) {
                history = history + ("user" to LocalAgent.loopCorrection(loop))
                if (loop.count >= 5) allowed = allowed - loop.name
                if (allowed.isEmpty()) throw IOException("On-device model kept failing — stop the task and try a simpler prompt or a larger model")
            }
            val system = LocalAgent.systemPrompt(allowed, online, LocalAgent.memoryFrom(raw))
            val hadTools = LocalAgent.hasToolResults(raw)
            val maxTokens = 1536
            var lastText = ""
            var action: LocalAgent.Action? = null
            var pushbacks = 0
            var generations = 0
            // Up to 5 generations: malformed-JSON correction retries + up to two
            // "you claimed Done without doing any work" pushbacks (concrete example).
            while (generations < 5 && action == null) {
                generations++
                val msgs = listOf("system" to system) + history
                // ~2300 tokens of history fits the 2560-token prompt share (4096 - 1536).
                val prompt = LocalLlm.buildPrompt(spec, LocalLlm.trimMessages(msgs, 7000))
                val text = LocalLlm.generate(context, spec, prompt, maxTokens, promptReserveTokens = 3072) {}
                lastText = text
                val parsed = LocalAgent.parseAction(text, allowed)
                when {
                    parsed is LocalAgent.Action.Tool -> action = parsed
                    parsed is LocalAgent.Action.Reply && !hadTools && pushbacks < 2 -> {
                        // Premature "Done" with zero tool calls — make it actually work.
                        pushbacks++
                        history = history + ("assistant" to text.take(600)) + ("user" to LocalAgent.PUSHBACK_PROMPT)
                    }
                    parsed != null -> action = parsed
                    else -> {
                        if (text.isNotBlank()) history = history + ("assistant" to text.take(600))
                        history = history + ("user" to LocalAgent.RETRY_PROMPT)
                    }
                }
            }
            val final = action
                ?: if (lastText.isNotBlank()) LocalAgent.Action.Reply(lastText.take(2000))
                else throw IOException("On-device model returned no usable output")
            val id = "chatcmpl-local-" + System.currentTimeMillis()
            val body = buildJsonObject {
                put("id", id); put("object", "chat.completion"); put("created", System.currentTimeMillis() / 1000)
                put("model", spec.id)
                putJsonArray("choices") {
                    addJsonObject {
                        put("index", 0)
                        putJsonObject("message") {
                            put("role", "assistant")
                            when (final) {
                                is LocalAgent.Action.Tool -> {
                                    put("content", JsonNull)
                                    putJsonArray("tool_calls") {
                                        addJsonObject {
                                            put("id", "call_local_" + System.currentTimeMillis())
                                            put("type", "function")
                                            putJsonObject("function") {
                                                put("name", final.name)
                                                put("arguments", final.args.toString())
                                            }
                                        }
                                    }
                                }
                                is LocalAgent.Action.Reply -> put("content", final.text)
                            }
                        }
                        put("finish_reason", if (final is LocalAgent.Action.Tool) "tool_calls" else "stop")
                    }
                }
                putJsonObject("usage") {
                    put("prompt_tokens", 0); put("completion_tokens", lastText.length / 4)
                    put("total_tokens", lastText.length / 4)
                }
            }.toString()
            return response(body.toResponseBody("application/json; charset=utf-8".toMediaType()), "application/json")
        }

        private fun response(body: ResponseBody, mime: String): Response =
            Response.Builder()
                .request(dummyReq).protocol(okhttp3.Protocol.HTTP_1_1).code(200).message("OK")
                .header("Content-Type", mime)
                .body(body)
                .build()

        override fun enqueue(responseCallback: Callback) {
            Thread {
                try { responseCallback.onResponse(this, execute()) }
                catch (e: IOException) { responseCallback.onFailure(this, e) }
            }.start()
        }
        override fun cancel() { canceled = true; LocalLlm.cancel() }
        override fun isExecuted(): Boolean = executed
        override fun isCanceled(): Boolean = canceled
        override fun timeout(): okio.Timeout = okio.Timeout.NONE
        override fun clone(): Call = LocalCall(context, key, req, stream, timeoutSec)
    }

    /** Flatten OpenAI content (string or multimodal parts) to plain text. */
    fun extractMessages(req: JsonObject): List<Pair<String, String>> {
        val arr = req["messages"]?.jsonArray ?: return emptyList()
        return arr.mapNotNull { m ->
            val o = m.jsonObject
            val role = o["role"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
            val content = when (val c = o["content"]) {
                is JsonPrimitive -> c.contentOrNull ?: ""
                is JsonArray -> c.mapNotNull { part ->
                    val po = part.jsonObject
                    if (po["type"]?.jsonPrimitive?.contentOrNull == "text")
                        po["text"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } else null
                }.joinToString("\n")
                else -> ""
            }
            if (content.isBlank()) null else role to content
        }
    }
}

private fun Source.asResponseBody(): ResponseBody =
    object : ResponseBody() {
        override fun contentType() = "text/event-stream".toMediaType()
        override fun contentLength() = -1L
        override fun source(): okio.BufferedSource = this@asResponseBody.buffer()
    }