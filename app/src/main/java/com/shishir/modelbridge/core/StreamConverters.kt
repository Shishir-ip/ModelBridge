package com.shishir.modelbridge.core

import kotlinx.serialization.json.*

/** Anthropic upstream SSE events -> OpenAI chunks (canonical). */
class AnthropicToOpenAiStream(private val id: String, private val model: String) {
    private val blockToolIndex = mutableMapOf<Int, Int>()
    private val blockTypes = mutableMapOf<Int, String>()
    private var nextToolIndex = 0
    private var inputTokens = 0

    private fun chunk(delta: JsonObject, finish: String? = null, usage: JsonObject? = null) = buildJsonObject {
        put("id", id); put("object", "chat.completion.chunk"); put("created", nowSec()); put("model", model)
        putJsonArray("choices") {
            addJsonObject {
                put("index", 0); put("delta", delta)
                put("finish_reason", finish?.let { JsonPrimitive(it) } ?: JsonNull)
            }
        }
        usage?.let { put("usage", it) }
    }

    fun onEvent(event: String, data: JsonObject): List<JsonObject> {
        val out = mutableListOf<JsonObject>()
        when (event) {
            "message_start" -> {
                inputTokens = data.o("message")?.o("usage")?.i("input_tokens") ?: 0
                out.add(chunk(buildJsonObject { put("role", "assistant"); put("content", "") }))
            }
            "content_block_start" -> {
                val idx = data.i("index") ?: return out
                val block = data.o("content") ?: return out
                blockTypes[idx] = block.s("type") ?: "text"
                if (block.s("type") == "tool_use") {
                    val ti = nextToolIndex++
                    blockToolIndex[idx] = ti
                    out.add(chunk(buildJsonObject {
                        putJsonArray("tool_calls") {
                            addJsonObject {
                                put("index", ti)
                                put("id", block.s("id") ?: "")
                                put("type", "function")
                                putJsonObject("function") { put("name", block.s("name") ?: ""); put("arguments", "") }
                            }
                        }
                    }))
                }
            }
            "content_block_delta" -> {
                val idx = data.i("index") ?: return out
                val d = data.o("delta") ?: return out
                when (d.s("type")) {
                    "text_delta" -> out.add(chunk(buildJsonObject { put("content", d.s("text") ?: "") }))
                    "input_json_delta" -> {
                        val ti = blockToolIndex[idx] ?: return out
                        out.add(chunk(buildJsonObject {
                            putJsonArray("tool_calls") {
                                addJsonObject {
                                    put("index", ti)
                                    putJsonObject("function") { put("arguments", d.s("partial_json") ?: "") }
                                }
                            }
                        }))
                    }
                }
            }
            "message_delta" -> {
                val stop = when (data.o("delta")?.s("stop_reason")) {
                    "tool_use" -> "tool_calls"; "max_tokens" -> "length"; else -> "stop"
                }
                val outTok = data.o("usage")?.i("output_tokens") ?: 0
                out.add(chunk(buildJsonObject {}, stop, buildJsonObject {
                    put("prompt_tokens", inputTokens); put("completion_tokens", outTok)
                    put("total_tokens", inputTokens + outTok)
                }))
            }
        }
        return out
    }
}

/** OpenAI chunks (canonical) -> Anthropic SSE events for Anthropic-protocol clients. */
class OpenAiToAnthropicStream(private val model: String) {
    private var started = false
    private var textBlockOpen = false
    private var nextBlockIndex = 0
    private var textBlockIndex = -1
    private val toolBlockIndex = mutableMapOf<Int, Int>()
    private var finishReason = "end_turn"
    private var outputTokens = 0
    private var inputTokens = 0

    data class Event(val name: String, val data: JsonObject)

    private fun ev(name: String, block: JsonObjectBuilder.() -> Unit) = Event(name, buildJsonObject(block))

    fun onChunk(chunk: JsonObject): List<Event> {
        val out = mutableListOf<Event>()
        if (!started) {
            started = true
            out.add(ev("message_start") {
                putJsonObject("message") {
                    put("id", "msg_" + java.util.UUID.randomUUID().toString().replace("-", "").take(20))
                    put("type", "message"); put("role", "assistant"); put("model", model)
                    putJsonArray("content") {}
                    put("stop_reason", JsonNull); put("stop_sequence", JsonNull)
                    putJsonObject("usage") { put("input_tokens", 0); put("output_tokens", 0) }
                }
            })
        }
        val choice = chunk.a("choices")?.firstOrNull().obj()
        val delta = choice?.o("delta")
        delta?.s("content")?.let { text ->
            if (text.isNotEmpty()) {
                if (!textBlockOpen) {
                    textBlockOpen = true
                    textBlockIndex = nextBlockIndex++
                    out.add(ev("content_block_start") {
                        put("index", textBlockIndex)
                        putJsonObject("content") { put("type", "text"); put("text", "") }
                    })
                }
                out.add(ev("content_block_delta") {
                    put("index", textBlockIndex)
                    putJsonObject("delta") { put("type", "text_delta"); put("text", text) }
                })
            }
        }
        for (tc in delta?.a("tool_calls") ?: JsonArray(emptyList())) {
            val t = tc.obj() ?: continue
            val ti = t.i("index") ?: 0
            val fn = t.o("function")
            if (!toolBlockIndex.containsKey(ti)) {
                if (textBlockOpen) {
                    out.add(ev("content_block_stop") { put("index", textBlockIndex) })
                    textBlockOpen = false
                }
                val bi = nextBlockIndex++
                toolBlockIndex[ti] = bi
                out.add(ev("content_block_start") {
                    put("index", bi)
                    putJsonObject("content") {
                        put("type", "tool_use")
                        put("id", t.s("id") ?: ("toolu_" + java.util.UUID.randomUUID().toString().take(12)))
                        put("name", fn?.s("name") ?: "")
                        putJsonObject("input") {}
                    }
                })
            }
            fn?.s("arguments")?.let { args ->
                if (args.isNotEmpty()) out.add(ev("content_block_delta") {
                    put("index", toolBlockIndex[ti]!!)
                    putJsonObject("delta") { put("type", "input_json_delta"); put("partial_json", args) }
                })
            }
        }
        choice?.s("finish_reason")?.let { fr ->
            finishReason = when (fr) { "tool_calls" -> "tool_use"; "length" -> "max_tokens"; else -> "end_turn" }
        }
        chunk.o("usage")?.let { u ->
            inputTokens = u.i("prompt_tokens") ?: inputTokens
            outputTokens = u.i("completion_tokens") ?: outputTokens
        }
        return out
    }

    fun finish(): List<Event> {
        val out = mutableListOf<Event>()
        if (!started) return out
        if (textBlockOpen) out.add(ev("content_block_stop") { put("index", textBlockIndex) })
        for (bi in toolBlockIndex.values) out.add(ev("content_block_stop") { put("index", bi) })
        out.add(ev("message_delta") {
            putJsonObject("delta") { put("stop_reason", finishReason); put("stop_sequence", JsonNull) }
            putJsonObject("usage") { put("output_tokens", outputTokens) }
        })
        out.add(ev("message_stop") {})
        return out
    }
}

/** OpenAI chunks (canonical) -> Gemini SSE JSON chunks for Gemini-protocol clients. */
class OpenAiToGeminiStream(private val model: String) {
    fun onChunk(chunk: JsonObject): JsonObject? {
        val choice = chunk.a("choices")?.firstOrNull().obj() ?: return null
        val delta = choice.o("delta")
        val parts = mutableListOf<JsonObject>()
        delta?.s("content")?.takeIf { it.isNotEmpty() }?.let { text ->
            parts.add(buildJsonObject { put("text", text) })
        }
        for (tc in delta?.a("tool_calls") ?: JsonArray(emptyList())) {
            val t = tc.obj() ?: continue
            val fn = t.o("function") ?: continue
            val name = fn.s("name")
            val args = fn.s("arguments")
            // Gemini needs complete functionCall; accumulate upstream args until finish
            if (name != null) pendingName = name
            pendingArgs.append(args ?: "")
        }
        val fr = choice.s("finish_reason")
        if (fr != null && pendingName != null) {
            val name = pendingName!!
            parts.add(buildJsonObject {
                putJsonObject("functionCall") {
                    put("name", name)
                    put("args", runCatching {
                        Json.parseToJsonElement(pendingArgs.toString()).obj() ?: JsonObject(emptyMap())
                    }.getOrDefault(JsonObject(emptyMap())))
                }
            })
            pendingName = null; pendingArgs.setLength(0)
        }
        if (parts.isEmpty() && fr == null && chunk.o("usage") == null) return null
        return buildJsonObject {
            putJsonArray("candidates") {
                addJsonObject {
                    putJsonObject("content") { put("role", "model"); putJsonArray("parts") { parts.forEach { add(it) } } }
                    if (fr != null) put("finishReason", when (fr) {
                        "length" -> "MAX_TOKENS"; "content_filter" -> "SAFETY"; else -> "STOP"
                    })
                    put("index", 0)
                }
            }
            chunk.o("usage")?.let { u ->
                putJsonObject("usageMetadata") {
                    put("promptTokenCount", u.i("prompt_tokens") ?: 0)
                    put("candidatesTokenCount", u.i("completion_tokens") ?: 0)
                    put("totalTokenCount", u.i("total_tokens") ?: 0)
                }
            }
            put("modelVersion", model)
        }
    }
    private var pendingName: String? = null
    private val pendingArgs = StringBuilder()
}