package com.shishir.modelbridge.core

import kotlinx.serialization.json.*
import java.util.UUID

// ---------- helpers ----------
internal fun JsonObject.s(k: String): String? = (this[k] as? JsonPrimitive)?.contentOrNull
internal fun JsonObject.o(k: String): JsonObject? = this[k] as? JsonObject
internal fun JsonObject.a(k: String): JsonArray? = this[k] as? JsonArray
internal fun JsonObject.i(k: String): Int? = (this[k] as? JsonPrimitive)?.intOrNull
internal fun JsonObject.d(k: String): Double? = (this[k] as? JsonPrimitive)?.doubleOrNull
internal fun JsonObject.b(k: String): Boolean? = (this[k] as? JsonPrimitive)?.booleanOrNull
internal fun JsonElement?.obj(): JsonObject? = this as? JsonObject

/** Flatten OpenAI message content (string or parts array) to plain text. */
internal fun contentToText(el: JsonElement?): String = when {
    el == null || el is JsonNull -> ""
    el is JsonPrimitive -> el.content
    el is JsonArray -> el.mapNotNull { p -> p.obj()?.s("text") }.joinToString("")
    else -> ""
}

internal fun newId() = "chatcmpl-" + UUID.randomUUID().toString().replace("-", "").take(24)
internal fun nowSec() = System.currentTimeMillis() / 1000

/**
 * Protocol translation. Canonical internal format = OpenAI chat completions.
 * Every client protocol is converted to OpenAI, sent to any upstream protocol,
 * and the answer is converted back to the client's protocol.
 */
object Translate {

    // ================= OpenAI -> Gemini =================
    fun openAiReqToGemini(req: JsonObject): JsonObject = buildJsonObject {
        val toolNameById = mutableMapOf<String, String>()
        putJsonArray("contents") {
            for (m in req.a("messages") ?: JsonArray(emptyList())) {
                val msg = m.obj() ?: continue
                when (msg.s("role")) {
                    "system", "developer" -> {} // handled below
                    "assistant" -> addJsonObject {
                        put("role", "model")
                        putJsonArray("parts") {
                            val text = contentToText(msg["content"])
                            if (text.isNotEmpty()) addJsonObject { put("text", text) }
                            for (tc in msg.a("tool_calls") ?: JsonArray(emptyList())) {
                                val t = tc.obj() ?: continue
                                val fn = t.o("function") ?: continue
                                val name = fn.s("name") ?: continue
                                t.s("id")?.let { toolNameById[it] = name }
                                addJsonObject {
                                    putJsonObject("functionCall") {
                                        put("name", name)
                                        put("args", runCatching {
                                            Json.parseToJsonElement(fn.s("arguments") ?: "{}").obj() ?: JsonObject(emptyMap())
                                        }.getOrDefault(JsonObject(emptyMap())))
                                    }
                                }
                            }
                        }
                    }
                    "tool" -> addJsonObject {
                        put("role", "user")
                        putJsonArray("parts") {
                            addJsonObject {
                                putJsonObject("functionResponse") {
                                    put("name", toolNameById[msg.s("tool_call_id")] ?: (msg.s("name") ?: "tool"))
                                    putJsonObject("response") { put("result", contentToText(msg["content"])) }
                                }
                            }
                        }
                    }
                    else -> addJsonObject {
                        put("role", "user")
                        putJsonArray("parts") { addContentParts(msg["content"]) }
                    }
                }
            }
        }
        val sysText = (req.a("messages") ?: JsonArray(emptyList()))
            .mapNotNull { it.obj() }
            .filter { it.s("role") == "system" || it.s("role") == "developer" }
            .joinToString("\n") { contentToText(it["content"]) }
        if (sysText.isNotEmpty()) putJsonObject("systemInstruction") {
            putJsonArray("parts") { addJsonObject { put("text", sysText) } }
        }
        putJsonObject("generationConfig") {
            req.d("temperature")?.let { put("temperature", it) }
            req.d("top_p")?.let { put("topP", it) }
            (req.i("max_tokens") ?: req.i("max_completion_tokens"))?.let { put("maxOutputTokens", it) }
            when (val stop = req["stop"]) {
                is JsonPrimitive -> putJsonArray("stopSequences") { add(stop.content) }
                is JsonArray -> put("stopSequences", stop)
                else -> {}
            }
            if (req.o("response_format")?.s("type") == "json_object") put("responseMimeType", "application/json")
        }
        val tools = req.a("tools")?.mapNotNull { t ->
            val fn = t.obj()?.o("function") ?: return@mapNotNull null
            buildJsonObject {
                put("name", fn.s("name") ?: "")
                fn.s("description")?.let { put("description", it) }
                put("parameters", cleanSchema(fn.o("parameters") ?: buildJsonObject { put("type", "object") }))
            }
        }
        if (!tools.isNullOrEmpty()) putJsonArray("tools") {
            addJsonObject { putJsonArray("functionDeclarations") { tools.forEach { add(it) } } }
        }
        when (val tc = req["tool_choice"]) {
            is JsonPrimitive -> putJsonObject("toolConfig") {
                putJsonObject("functionCallingConfig") {
                    put("mode", when (tc.content) { "none" -> "NONE"; "required" -> "ANY"; else -> "AUTO" })
                }
            }
            is JsonObject -> putJsonObject("toolConfig") {
                putJsonObject("functionCallingConfig") {
                    put("mode", "ANY")
                    putJsonArray("allowedFunctionNames") { add(tc.o("function")?.s("name") ?: "") }
                }
            }
            else -> {}
        }
    }

    private fun JsonArrayBuilder.addContentParts(content: JsonElement?) {
        when {
            content == null || content is JsonNull -> {}
            content is JsonPrimitive -> addJsonObject { put("text", content.content) }
            content is JsonArray -> for (p in content) {
                val part = p.obj() ?: continue
                when (part.s("type")) {
                    "text" -> addJsonObject { put("text", part.s("text") ?: "") }
                    "image_url" -> {
                        val url = part.o("image_url")?.s("url") ?: ""
                        if (url.startsWith("data:")) {
                            val mime = url.substringAfter("data:").substringBefore(";")
                            val data = url.substringAfter("base64,", "")
                            if (data.isNotEmpty()) addJsonObject {
                                putJsonObject("inlineData") { put("mimeType", mime); put("data", data) }
                            }
                        }
                    }
                }
            }
            else -> addJsonObject { put("text", "") }
        }
    }

    private fun cleanSchema(schema: JsonObject): JsonObject = buildJsonObject {
        for ((k, v) in schema) {
            if (k in setOf("additionalProperties", "\$schema", "strict", "exclusiveMinimum", "exclusiveMaximum")) continue
            when (v) {
                is JsonObject -> put(k, cleanSchema(v))
                is JsonArray -> putJsonArray(k) {
                    v.forEach { if (it is JsonObject) add(cleanSchema(it)) else add(it) }
                }
                else -> put(k, v)
            }
        }
    }

    // ================= Gemini -> OpenAI =================
    fun geminiRespToOpenAi(resp: JsonObject, model: String): JsonObject {
        val cand = resp.a("candidates")?.firstOrNull().obj()
        val parts = cand?.o("content")?.a("parts") ?: JsonArray(emptyList())
        val text = StringBuilder()
        val toolCalls = mutableListOf<JsonObject>()
        for (p in parts) {
            val part = p.obj() ?: continue
            part.s("text")?.let { text.append(it) }
            part.o("functionCall")?.let { fc ->
                toolCalls.add(buildJsonObject {
                    put("id", "call_" + UUID.randomUUID().toString().replace("-", "").take(20))
                    put("type", "function")
                    putJsonObject("function") {
                        put("name", fc.s("name") ?: "")
                        put("arguments", (fc["args"] ?: JsonObject(emptyMap())).toString())
                    }
                })
            }
        }
        val finish = when (cand?.s("finishReason")) {
            "MAX_TOKENS" -> "length"
            "SAFETY", "RECITATION", "BLOCKLIST", "PROHIBITED_CONTENT", "SPII" -> "content_filter"
            else -> if (toolCalls.isNotEmpty()) "tool_calls" else "stop"
        }
        return buildJsonObject {
            put("id", newId()); put("object", "chat.completion"); put("created", nowSec()); put("model", model)
            putJsonArray("choices") {
                addJsonObject {
                    put("index", 0)
                    putJsonObject("message") {
                        put("role", "assistant")
                        put("content", if (text.isEmpty() && toolCalls.isNotEmpty()) JsonNull else JsonPrimitive(text.toString()))
                        if (toolCalls.isNotEmpty()) putJsonArray("tool_calls") { toolCalls.forEach { add(it) } }
                    }
                    put("finish_reason", finish)
                }
            }
            putUsage(resp.o("usageMetadata")?.i("promptTokenCount"), resp.o("usageMetadata")?.i("candidatesTokenCount"))
        }
    }

    private fun JsonObjectBuilder.putUsage(prompt: Int?, completion: Int?) {
        putJsonObject("usage") {
            put("prompt_tokens", prompt ?: 0)
            put("completion_tokens", completion ?: 0)
            put("total_tokens", (prompt ?: 0) + (completion ?: 0))
        }
    }

    // ================= OpenAI -> Anthropic =================
    fun openAiReqToAnthropic(req: JsonObject): JsonObject = buildJsonObject {
        put("model", req.s("model") ?: "")
        put("max_tokens", req.i("max_tokens") ?: req.i("max_completion_tokens") ?: 4096)
        req.d("temperature")?.let { put("temperature", it) }
        req.d("top_p")?.let { put("top_p", it) }
        req.b("stream")?.let { put("stream", it) }
        when (val stop = req["stop"]) {
            is JsonPrimitive -> putJsonArray("stop_sequences") { add(stop.content) }
            is JsonArray -> put("stop_sequences", stop)
            else -> {}
        }
        val sys = (req.a("messages") ?: JsonArray(emptyList())).mapNotNull { it.obj() }
            .filter { it.s("role") == "system" || it.s("role") == "developer" }
            .joinToString("\n") { contentToText(it["content"]) }
        if (sys.isNotEmpty()) put("system", sys)

        // build messages, merging consecutive same-role entries
        data class Msg(val role: String, val blocks: MutableList<JsonObject>)
        val out = mutableListOf<Msg>()
        fun push(role: String, block: JsonObject) {
            if (out.lastOrNull()?.role == role) out.last().blocks.add(block)
            else out.add(Msg(role, mutableListOf(block)))
        }
        for (m in req.a("messages") ?: JsonArray(emptyList())) {
            val msg = m.obj() ?: continue
            when (msg.s("role")) {
                "system", "developer" -> {}
                "assistant" -> {
                    val text = contentToText(msg["content"])
                    if (text.isNotEmpty()) push("assistant", buildJsonObject { put("type", "text"); put("text", text) })
                    for (tc in msg.a("tool_calls") ?: JsonArray(emptyList())) {
                        val t = tc.obj() ?: continue
                        val fn = t.o("function") ?: continue
                        push("assistant", buildJsonObject {
                            put("type", "tool_use")
                            put("id", t.s("id") ?: ("toolu_" + UUID.randomUUID().toString().take(12)))
                            put("name", fn.s("name") ?: "")
                            put("input", runCatching {
                                Json.parseToJsonElement(fn.s("arguments") ?: "{}").obj() ?: JsonObject(emptyMap())
                            }.getOrDefault(JsonObject(emptyMap())))
                        })
                    }
                }
                "tool" -> push("user", buildJsonObject {
                    put("type", "tool_result")
                    put("tool_use_id", msg.s("tool_call_id") ?: "")
                    put("content", contentToText(msg["content"]))
                })
                else -> {
                    val content = msg["content"]
                    if (content is JsonArray) {
                        for (p in content) {
                            val part = p.obj() ?: continue
                            when (part.s("type")) {
                                "text" -> push("user", buildJsonObject { put("type", "text"); put("text", part.s("text") ?: "") })
                                "image_url" -> {
                                    val url = part.o("image_url")?.s("url") ?: ""
                                    if (url.startsWith("data:")) push("user", buildJsonObject {
                                        put("type", "image")
                                        putJsonObject("source") {
                                            put("type", "base64")
                                            put("media_type", url.substringAfter("data:").substringBefore(";"))
                                            put("data", url.substringAfter("base64,", ""))
                                        }
                                    })
                                }
                            }
                        }
                    } else push("user", buildJsonObject { put("type", "text"); put("text", contentToText(content)) })
                }
            }
        }
        putJsonArray("messages") {
            for (m in out) addJsonObject { put("role", m.role); putJsonArray("content") { m.blocks.forEach { add(it) } } }
        }
        val tools = req.a("tools")?.mapNotNull { t ->
            val fn = t.obj()?.o("function") ?: return@mapNotNull null
            buildJsonObject {
                put("name", fn.s("name") ?: "")
                fn.s("description")?.let { put("description", it) }
                put("input_schema", fn.o("parameters") ?: buildJsonObject { put("type", "object") })
            }
        }
        if (!tools.isNullOrEmpty()) putJsonArray("tools") { tools.forEach { add(it) } }
        when (val tc = req["tool_choice"]) {
            is JsonPrimitive -> putJsonObject("tool_choice") {
                put("type", when (tc.content) { "required" -> "any"; "none" -> "none"; else -> "auto" })
            }
            is JsonObject -> putJsonObject("tool_choice") {
                put("type", "tool"); put("name", tc.o("function")?.s("name") ?: "")
            }
            else -> {}
        }
    }

    // ================= Anthropic -> OpenAI =================
    fun anthropicRespToOpenAi(resp: JsonObject, model: String): JsonObject {
        val text = StringBuilder()
        val toolCalls = mutableListOf<JsonObject>()
        for (b in resp.a("content") ?: JsonArray(emptyList())) {
            val block = b.obj() ?: continue
            when (block.s("type")) {
                "text" -> text.append(block.s("text") ?: "")
                "tool_use" -> toolCalls.add(buildJsonObject {
                    put("id", block.s("id") ?: "")
                    put("type", "function")
                    putJsonObject("function") {
                        put("name", block.s("name") ?: "")
                        put("arguments", (block["input"] ?: JsonObject(emptyMap())).toString())
                    }
                })
            }
        }
        val finish = when (resp.s("stop_reason")) {
            "tool_use" -> "tool_calls"; "max_tokens" -> "length"; else -> "stop"
        }
        return buildJsonObject {
            put("id", newId()); put("object", "chat.completion"); put("created", nowSec()); put("model", model)
            putJsonArray("choices") {
                addJsonObject {
                    put("index", 0)
                    putJsonObject("message") {
                        put("role", "assistant")
                        put("content", if (text.isEmpty() && toolCalls.isNotEmpty()) JsonNull else JsonPrimitive(text.toString()))
                        if (toolCalls.isNotEmpty()) putJsonArray("tool_calls") { toolCalls.forEach { add(it) } }
                    }
                    put("finish_reason", finish)
                }
            }
            putUsage(resp.o("usage")?.i("input_tokens"), resp.o("usage")?.i("output_tokens"))
        }
    }

    // ================= OpenAI -> Anthropic (response, for Anthropic clients) =================
    fun openAiRespToAnthropic(resp: JsonObject, model: String): JsonObject {
        val choice = resp.a("choices")?.firstOrNull().obj()
        val msg = choice?.o("message")
        return buildJsonObject {
            put("id", "msg_" + UUID.randomUUID().toString().replace("-", "").take(20))
            put("type", "message"); put("role", "assistant"); put("model", model)
            putJsonArray("content") {
                val text = contentToText(msg?.get("content"))
                if (text.isNotEmpty()) addJsonObject { put("type", "text"); put("text", text) }
                for (tc in msg?.a("tool_calls") ?: JsonArray(emptyList())) {
                    val t = tc.obj() ?: continue
                    val fn = t.o("function") ?: continue
                    addJsonObject {
                        put("type", "tool_use")
                        put("id", t.s("id") ?: "")
                        put("name", fn.s("name") ?: "")
                        put("input", runCatching {
                            Json.parseToJsonElement(fn.s("arguments") ?: "{}").obj() ?: JsonObject(emptyMap())
                        }.getOrDefault(JsonObject(emptyMap())))
                    }
                }
            }
            put("stop_reason", when (choice?.s("finish_reason")) {
                "tool_calls" -> "tool_use"; "length" -> "max_tokens"; "content_filter" -> "end_turn"; else -> "end_turn"
            })
            put("stop_sequence", JsonNull)
            putJsonObject("usage") {
                put("input_tokens", resp.o("usage")?.i("prompt_tokens") ?: 0)
                put("output_tokens", resp.o("usage")?.i("completion_tokens") ?: 0)
            }
        }
    }

    // ================= OpenAI -> Gemini (response, for Gemini clients) =================
    fun openAiRespToGemini(resp: JsonObject, model: String): JsonObject {
        val choice = resp.a("choices")?.firstOrNull().obj()
        val msg = choice?.o("message")
        return buildJsonObject {
            putJsonArray("candidates") {
                addJsonObject {
                    putJsonObject("content") {
                        put("role", "model")
                        putJsonArray("parts") {
                            val text = contentToText(msg?.get("content"))
                            if (text.isNotEmpty()) addJsonObject { put("text", text) }
                            for (tc in msg?.a("tool_calls") ?: JsonArray(emptyList())) {
                                val t = tc.obj() ?: continue
                                val fn = t.o("function") ?: continue
                                addJsonObject {
                                    putJsonObject("functionCall") {
                                        put("name", fn.s("name") ?: "")
                                        put("args", runCatching {
                                            Json.parseToJsonElement(fn.s("arguments") ?: "{}").obj() ?: JsonObject(emptyMap())
                                        }.getOrDefault(JsonObject(emptyMap())))
                                    }
                                }
                            }
                        }
                    }
                    put("finishReason", when (choice?.s("finish_reason")) {
                        "length" -> "MAX_TOKENS"; "content_filter" -> "SAFETY"; else -> "STOP"
                    })
                    put("index", 0)
                }
            }
            putJsonObject("usageMetadata") {
                put("promptTokenCount", resp.o("usage")?.i("prompt_tokens") ?: 0)
                put("candidatesTokenCount", resp.o("usage")?.i("completion_tokens") ?: 0)
                put("totalTokenCount", resp.o("usage")?.i("total_tokens") ?: 0)
            }
            put("modelVersion", model)
        }
    }

    // ================= Anthropic request -> OpenAI =================
    fun anthropicReqToOpenAi(req: JsonObject): JsonObject = buildJsonObject {
        put("model", req.s("model") ?: "")
        req.i("max_tokens")?.let { put("max_tokens", it) }
        req.d("temperature")?.let { put("temperature", it) }
        req.d("top_p")?.let { put("top_p", it) }
        req.b("stream")?.let { put("stream", it) }
        req.a("stop_sequences")?.let { put("stop", it) }
        putJsonArray("messages") {
            req.s("system")?.let { sys -> addJsonObject { put("role", "system"); put("content", sys) } }
            (req["system"] as? JsonArray)?.let { sysArr ->
                addJsonObject { put("role", "system"); put("content", sysArr.mapNotNull { it.obj()?.s("text") }.joinToString("\n")) }
            }
            for (m in req.a("messages") ?: JsonArray(emptyList())) {
                val msg = m.obj() ?: continue
                val role = msg.s("role") ?: "user"
                val blocks = msg.a("content")
                if (blocks == null) {
                    addJsonObject { put("role", role); put("content", contentToText(msg["content"])) }
                    continue
                }
                if (role == "assistant") {
                    addJsonObject {
                        put("role", "assistant")
                        val text = blocks.mapNotNull { b -> b.obj()?.takeIf { it.s("type") == "text" }?.s("text") }.joinToString("")
                        put("content", text)
                        val tcs = blocks.mapNotNull { b -> b.obj()?.takeIf { it.s("type") == "tool_use" } }
                        if (tcs.isNotEmpty()) putJsonArray("tool_calls") {
                            for (t in tcs) addJsonObject {
                                put("id", t.s("id") ?: ""); put("type", "function")
                                putJsonObject("function") {
                                    put("name", t.s("name") ?: "")
                                    put("arguments", (t["input"] ?: JsonObject(emptyMap())).toString())
                                }
                            }
                        }
                    }
                } else {
                    // user: split tool_result blocks into tool messages, keep text/images as user msg
                    val textParts = mutableListOf<JsonObject>()
                    for (b in blocks) {
                        val block = b.obj() ?: continue
                        when (block.s("type")) {
                            "tool_result" -> addJsonObject {
                                put("role", "tool")
                                put("tool_call_id", block.s("tool_use_id") ?: "")
                                put("content", contentToText(block["content"]))
                            }
                            "text" -> textParts.add(buildJsonObject { put("type", "text"); put("text", block.s("text") ?: "") })
                            "image" -> {
                                val src = block.o("source")
                                if (src?.s("type") == "base64") textParts.add(buildJsonObject {
                                    put("type", "image_url")
                                    putJsonObject("image_url") {
                                        put("url", "data:${src.s("media_type")};base64,${src.s("data")}")
                                    }
                                })
                            }
                        }
                    }
                    if (textParts.isNotEmpty()) addJsonObject {
                        put("role", "user")
                        putJsonArray("content") { textParts.forEach { add(it) } }
                    }
                }
            }
        }
        val tools = req.a("tools")?.mapNotNull { t ->
            val tool = t.obj() ?: return@mapNotNull null
            buildJsonObject {
                put("type", "function")
                putJsonObject("function") {
                    put("name", tool.s("name") ?: "")
                    tool.s("description")?.let { put("description", it) }
                    put("parameters", tool.o("input_schema") ?: buildJsonObject { put("type", "object") })
                }
            }
        }
        if (!tools.isNullOrEmpty()) putJsonArray("tools") { tools.forEach { add(it) } }
        req.o("tool_choice")?.let { tc ->
            when (tc.s("type")) {
                "auto" -> put("tool_choice", "auto")
                "any" -> put("tool_choice", "required")
                "tool" -> putJsonObject("tool_choice") {
                    put("type", "function")
                    putJsonObject("function") { put("name", tc.s("name") ?: "") }
                }
                else -> {}
            }
        }
    }

    // ================= Gemini request -> OpenAI =================
    fun geminiReqToOpenAi(req: JsonObject, model: String): JsonObject = buildJsonObject {
        put("model", model)
        val gc = req.o("generationConfig")
        gc?.d("temperature")?.let { put("temperature", it) }
        gc?.d("topP")?.let { put("top_p", it) }
        gc?.i("maxOutputTokens")?.let { put("max_tokens", it) }
        gc?.a("stopSequences")?.let { put("stop", it) }
        val idByName = mutableMapOf<String, String>()
        putJsonArray("messages") {
            req.o("systemInstruction")?.a("parts")?.let { parts ->
                val sys = parts.mapNotNull { it.obj()?.s("text") }.joinToString("\n")
                if (sys.isNotEmpty()) addJsonObject { put("role", "system"); put("content", sys) }
            }
            for (c in req.a("contents") ?: JsonArray(emptyList())) {
                val content = c.obj() ?: continue
                val role = if (content.s("role") == "model") "assistant" else "user"
                val parts = content.a("parts") ?: JsonArray(emptyList())
                val text = StringBuilder()
                val toolCalls = mutableListOf<JsonObject>()
                val toolResults = mutableListOf<JsonObject>()
                for (p in parts) {
                    val part = p.obj() ?: continue
                    part.s("text")?.let { text.append(it) }
                    part.o("functionCall")?.let { fc ->
                        val name = fc.s("name") ?: ""
                        val id = "call_" + UUID.randomUUID().toString().replace("-", "").take(20)
                        idByName[name] = id
                        toolCalls.add(buildJsonObject {
                            put("id", id); put("type", "function")
                            putJsonObject("function") {
                                put("name", name)
                                put("arguments", (fc["args"] ?: JsonObject(emptyMap())).toString())
                            }
                        })
                    }
                    part.o("functionResponse")?.let { fr ->
                        val name = fr.s("name") ?: ""
                        toolResults.add(buildJsonObject {
                            put("role", "tool")
                            put("tool_call_id", idByName[name] ?: name)
                            put("content", (fr["response"] ?: JsonObject(emptyMap())).toString())
                        })
                    }
                }
                if (role == "assistant") {
                    addJsonObject {
                        put("role", "assistant"); put("content", text.toString())
                        if (toolCalls.isNotEmpty()) putJsonArray("tool_calls") { toolCalls.forEach { add(it) } }
                    }
                } else {
                    if (text.isNotEmpty() || toolResults.isEmpty()) addJsonObject { put("role", "user"); put("content", text.toString()) }
                    toolResults.forEach { add(it) }
                }
            }
        }
        val decls = req.a("tools")?.flatMap { t -> t.obj()?.a("functionDeclarations") ?: JsonArray(emptyList()) }
        if (!decls.isNullOrEmpty()) putJsonArray("tools") {
            for (d in decls) {
                val fn = d.obj() ?: continue
                addJsonObject {
                    put("type", "function")
                    putJsonObject("function") {
                        put("name", fn.s("name") ?: "")
                        fn.s("description")?.let { put("description", it) }
                        put("parameters", fn.o("parameters") ?: buildJsonObject { put("type", "object") })
                    }
                }
            }
        }
    }

    // ================= Gemini SSE chunk -> OpenAI chunk =================
    fun geminiChunkToOpenAi(chunk: JsonObject, id: String, model: String): JsonObject? {
        val cand = chunk.a("candidates")?.firstOrNull().obj() ?: run {
            // usage-only final chunk
            val um = chunk.o("usageMetadata") ?: return null
            return buildJsonObject {
                put("id", id); put("object", "chat.completion.chunk"); put("created", nowSec()); put("model", model)
                putJsonArray("choices") { addJsonObject { put("index", 0); putJsonObject("delta") {}; put("finish_reason", JsonNull) } }
                putJsonObject("usage") {
                    put("prompt_tokens", um.i("promptTokenCount") ?: 0)
                    put("completion_tokens", um.i("candidatesTokenCount") ?: 0)
                    put("total_tokens", um.i("totalTokenCount") ?: 0)
                }
            }
        }
        val parts = cand.o("content")?.a("parts") ?: JsonArray(emptyList())
        val text = StringBuilder()
        val toolCalls = mutableListOf<JsonObject>()
        for (p in parts) {
            val part = p.obj() ?: continue
            part.s("text")?.let { text.append(it) }
            part.o("functionCall")?.let { fc ->
                toolCalls.add(buildJsonObject {
                    put("index", toolCalls.size)
                    put("id", "call_" + UUID.randomUUID().toString().replace("-", "").take(20))
                    put("type", "function")
                    putJsonObject("function") {
                        put("name", fc.s("name") ?: "")
                        put("arguments", (fc["args"] ?: JsonObject(emptyMap())).toString())
                    }
                })
            }
        }
        val fr = cand.s("finishReason")
        if (text.isEmpty() && toolCalls.isEmpty() && fr == null) return null
        return buildJsonObject {
            put("id", id); put("object", "chat.completion.chunk"); put("created", nowSec()); put("model", model)
            putJsonArray("choices") {
                addJsonObject {
                    put("index", 0)
                    putJsonObject("delta") {
                        if (text.isNotEmpty()) put("content", text.toString())
                        if (toolCalls.isNotEmpty()) putJsonArray("tool_calls") { toolCalls.forEach { add(it) } }
                    }
                    put("finish_reason", when (fr) {
                        null -> JsonNull
                        "MAX_TOKENS" -> JsonPrimitive("length")
                        "SAFETY", "RECITATION" -> JsonPrimitive("content_filter")
                        else -> JsonPrimitive(if (toolCalls.isNotEmpty()) "tool_calls" else "stop")
                    })
                }
            }
            chunk.o("usageMetadata")?.let { um ->
                putJsonObject("usage") {
                    put("prompt_tokens", um.i("promptTokenCount") ?: 0)
                    put("completion_tokens", um.i("candidatesTokenCount") ?: 0)
                    put("total_tokens", um.i("totalTokenCount") ?: 0)
                }
            }
        }
    }
}