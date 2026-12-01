package com.shishir.modelbridge

import com.shishir.modelbridge.core.*
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class TranslateTest {
    private fun obj(s: String) = Json.parseToJsonElement(s).jsonObject

    private val chatReq = obj("""
        {"model":"mb-coder","stream":false,"temperature":0.2,"max_tokens":1024,
         "messages":[
           {"role":"system","content":"You are helpful."},
           {"role":"user","content":"Hello"}
         ]}
    """)

    @Test
    fun openAiToGemini_basic() {
        val g = Translate.openAiReqToGemini(chatReq)
        assertEquals("You are helpful.", g.o("systemInstruction")!!.a("parts")!![0].jsonObject.s("text"))
        val contents = g.a("contents")!!
        assertEquals(1, contents.size)
        assertEquals("user", contents[0].jsonObject.s("role"))
        assertEquals("Hello", contents[0].jsonObject.a("parts")!![0].jsonObject.s("text"))
        assertEquals(0.2, g.o("generationConfig")!!.d("temperature")!!, 0.0001)
        assertEquals(1024, g.o("generationConfig")!!.i("maxOutputTokens"))
    }

    @Test
    fun openAiToGemini_toolRoundTrip() {
        val req = obj("""
            {"messages":[
              {"role":"user","content":"weather?"},
              {"role":"assistant","content":null,"tool_calls":[
                {"id":"call_1","type":"function","function":{"name":"get_weather","arguments":"{\"city\":\"Dhaka\"}"}}
              ]},
              {"role":"tool","tool_call_id":"call_1","content":"sunny"}
            ],
            "tools":[{"type":"function","function":{"name":"get_weather","description":"w",
              "parameters":{"type":"object","properties":{"city":{"type":"string"}}}}}]}
        """)
        val g = Translate.openAiReqToGemini(req)
        val contents = g.a("contents")!!
        val modelMsg = contents[1].jsonObject
        assertEquals("model", modelMsg.s("role"))
        val fc = modelMsg.a("parts")!![0].jsonObject.o("functionCall")!!
        assertEquals("get_weather", fc.s("name"))
        assertEquals("Dhaka", fc.o("args")!!.s("city"))
        val toolMsg = contents[2].jsonObject
        val fr = toolMsg.a("parts")!![0].jsonObject.o("functionResponse")!!
        assertEquals("get_weather", fr.s("name")) // mapped from tool_call_id
        assertEquals("sunny", fr.o("response")!!.s("result"))
        val decls = g.a("tools")!![0].jsonObject.a("functionDeclarations")!!
        assertEquals("get_weather", decls[0].jsonObject.s("name"))
    }

    @Test
    fun geminiRespToOpenAi_textAndTools() {
        val resp = obj("""
            {"candidates":[{"content":{"role":"model","parts":[
               {"text":"Hi "},
               {"functionCall":{"name":"f","args":{"x":1}}}
             ]},"finishReason":"STOP"}],
             "usageMetadata":{"promptTokenCount":10,"candidatesTokenCount":5,"totalTokenCount":15}}
        """)
        val o = Translate.geminiRespToOpenAi(resp, "mb-coder")
        val msg = o.a("choices")!![0].jsonObject.o("message")!!
        assertEquals("Hi ", msg.s("content"))
        val tc = msg.a("tool_calls")!![0].jsonObject
        assertEquals("f", tc.o("function")!!.s("name"))
        assertEquals(1, Json.parseToJsonElement(tc.o("function")!!.s("arguments")!!).jsonObject.i("x"))
        assertEquals("tool_calls", o.a("choices")!![0].jsonObject.s("finish_reason"))
        assertEquals(15, o.o("usage")!!.i("total_tokens"))
    }

    @Test
    fun openAiToAnthropic_mergesAndDefaults() {
        val req = obj("""
            {"model":"m","messages":[
              {"role":"system","content":"sys"},
              {"role":"user","content":"a"},
              {"role":"user","content":"b"},
              {"role":"assistant","content":null,"tool_calls":[
                 {"id":"t1","type":"function","function":{"name":"fn","arguments":"{}"}}]},
              {"role":"tool","tool_call_id":"t1","content":"r1"},
              {"role":"tool","tool_call_id":"t1","content":"r2"}
            ]}
        """)
        val a = Translate.openAiReqToAnthropic(req)
        assertEquals("sys", a.s("system"))
        assertEquals(4096, a.i("max_tokens"))
        val msgs = a.a("messages")!!
        assertEquals(3, msgs.size) // user(a+b merged), assistant(tool_use), user(2 tool_results merged)
        assertEquals(2, msgs[0].jsonObject.a("content")!!.size)
        assertEquals("tool_use", msgs[1].jsonObject.a("content")!![0].jsonObject.s("type"))
        assertEquals(2, msgs[2].jsonObject.a("content")!!.size)
        assertEquals("tool_result", msgs[2].jsonObject.a("content")!![0].jsonObject.s("type"))
    }

    @Test
    fun anthropicRespToOpenAi_toolUse() {
        val resp = obj("""
            {"content":[{"type":"text","text":"ok"},{"type":"tool_use","id":"tu1","name":"fn","input":{"a":2}}],
             "stop_reason":"tool_use","usage":{"input_tokens":7,"output_tokens":3}}
        """)
        val o = Translate.anthropicRespToOpenAi(resp, "m")
        val choice = o.a("choices")!![0].jsonObject
        assertEquals("tool_calls", choice.s("finish_reason"))
        assertEquals("ok", choice.o("message")!!.s("content"))
        assertEquals("tu1", choice.o("message")!!.a("tool_calls")!![0].jsonObject.s("id"))
        assertEquals(10, o.o("usage")!!.i("total_tokens"))
    }

    @Test
    fun openAiRespToAnthropic_andBack() {
        val openAi = obj("""
            {"id":"x","choices":[{"message":{"role":"assistant","content":"hello",
              "tool_calls":[{"id":"c1","type":"function","function":{"name":"f","arguments":"{\"q\":1}"}}]},
              "finish_reason":"tool_calls"}],"usage":{"prompt_tokens":4,"completion_tokens":6,"total_tokens":10}}
        """)
        val anth = Translate.openAiRespToAnthropic(openAi, "m")
        assertEquals("tool_use", anth.s("stop_reason"))
        assertEquals(2, anth.a("content")!!.size)
        val back = Translate.anthropicReqToOpenAi(buildJsonObject {
            put("model", "m"); put("max_tokens", 100)
            put("system", "s")
            put("messages", anth.a("messages") ?: JsonArray(emptyList()))
        })
        assertEquals("s", back.a("messages")!![0].jsonObject.s("content"))
    }

    @Test
    fun openAiRespToGemini_shape() {
        val openAi = obj("""
            {"choices":[{"message":{"role":"assistant","content":"hey"},"finish_reason":"stop"}],
             "usage":{"prompt_tokens":1,"completion_tokens":2,"total_tokens":3}}
        """)
        val g = Translate.openAiRespToGemini(openAi, "m")
        val cand = g.a("candidates")!![0].jsonObject
        assertEquals("STOP", cand.s("finishReason"))
        assertEquals("hey", cand.o("content")!!.a("parts")!![0].jsonObject.s("text"))
        assertEquals(3, g.o("usageMetadata")!!.i("totalTokenCount"))
    }

    @Test
    fun geminiReqToOpenAi_functionResponseMapping() {
        val req = obj("""
            {"systemInstruction":{"parts":[{"text":"sys"}]},
             "contents":[
               {"role":"user","parts":[{"text":"q"}]},
               {"role":"model","parts":[{"functionCall":{"name":"fn","args":{}}}]},
               {"role":"user","parts":[{"functionResponse":{"name":"fn","response":{"result":"42"}}}]}
             ],
             "generationConfig":{"temperature":0.5,"maxOutputTokens":50}}
        """)
        val o = Translate.geminiReqToOpenAi(req, "m")
        val msgs = o.a("messages")!!
        assertEquals("system", msgs[0].jsonObject.s("role"))
        val assistant = msgs[2].jsonObject
        val callId = assistant.a("tool_calls")!![0].jsonObject.s("id")
        val toolMsg = msgs[3].jsonObject
        assertEquals("tool", toolMsg.s("role"))
        assertEquals(callId, toolMsg.s("tool_call_id"))
        assertEquals(50, o.i("max_tokens"))
    }

    @Test
    fun anthropicReqToOpenAi_toolResult() {
        val req = obj("""
            {"model":"m","max_tokens":10,"system":"s",
             "messages":[{"role":"user","content":[
                {"type":"tool_result","tool_use_id":"tu1","content":"res"},
                {"type":"text","text":"thanks"}]}],
             "tools":[{"name":"fn","description":"d","input_schema":{"type":"object"}}]}
        """)
        val o = Translate.anthropicReqToOpenAi(req)
        val msgs = o.a("messages")!!
        assertEquals("system", msgs[0].jsonObject.s("role"))
        assertEquals("tool", msgs[1].jsonObject.s("role"))
        assertEquals("tu1", msgs[1].jsonObject.s("tool_call_id"))
        assertEquals("user", msgs[2].jsonObject.s("role"))
        assertEquals("function", o.a("tools")!![0].jsonObject.s("type"))
    }

    @Test
    fun geminiChunkToOpenAi_text() {
        val chunk = obj("""{"candidates":[{"content":{"parts":[{"text":"tok"}]}}]}""")
        val o = Translate.geminiChunkToOpenAi(chunk, "id1", "m")!!
        assertEquals("tok", o.a("choices")!![0].jsonObject.o("delta")!!.s("content"))
        val fin = obj("""{"candidates":[{"content":{"parts":[]},"finishReason":"STOP"}]}""")
        val f = Translate.geminiChunkToOpenAi(fin, "id1", "m")!!
        assertEquals("stop", f.a("choices")!![0].jsonObject.s("finish_reason"))
    }

    @Test
    fun anthropicStreamToOpenAi_fullSequence() {
        val conv = AnthropicToOpenAiStream("id1", "m")
        val start = conv.onEvent("message_start", obj("""{"message":{"usage":{"input_tokens":5}}}"""))
        assertEquals("assistant", start[0].a("choices")!![0].jsonObject.o("delta")!!.s("role"))
        conv.onEvent("content_block_start", obj("""{"index":0,"content":{"type":"text"}}"""))
        val delta = conv.onEvent("content_block_delta", obj("""{"index":0,"delta":{"type":"text_delta","text":"hi"}}"""))
        assertEquals("hi", delta[0].a("choices")!![0].jsonObject.o("delta")!!.s("content"))
        val toolStart = conv.onEvent("content_block_start", obj("""{"index":1,"content":{"type":"tool_use","id":"t1","name":"fn"}}"""))
        assertEquals("fn", toolStart[0].a("choices")!![0].jsonObject.o("delta")!!.a("tool_calls")!![0].jsonObject.o("function")!!.s("name"))
        val args = conv.onEvent("content_block_delta", obj("""{"index":1,"delta":{"type":"input_json_delta","partial_json":"{\"a\":1}"}}"""))
        assertEquals("{\"a\":1}", args[0].a("choices")!![0].jsonObject.o("delta")!!.a("tool_calls")!![0].jsonObject.o("function")!!.s("arguments"))
        val end = conv.onEvent("message_delta", obj("""{"delta":{"stop_reason":"tool_use"},"usage":{"output_tokens":9}}"""))
        assertEquals("tool_calls", end[0].a("choices")!![0].jsonObject.s("finish_reason"))
        assertEquals(14, end[0].o("usage")!!.i("total_tokens"))
    }

    @Test
    fun openAiStreamToAnthropic_events() {
        val conv = OpenAiToAnthropicStream("m")
        val c1 = obj("""{"choices":[{"delta":{"role":"assistant","content":"he"},"finish_reason":null}]}""")
        val e1 = conv.onChunk(c1)
        assertEquals("message_start", e1[0].name)
        assertEquals("content_block_start", e1[1].name)
        assertEquals("content_block_delta", e1[2].name)
        val c2 = obj("""{"choices":[{"delta":{"content":"llo"},"finish_reason":"stop"}]}""")
        conv.onChunk(c2)
        val fin = conv.finish()
        assertEquals("content_block_stop", fin[0].name)
        assertEquals("message_delta", fin[1].name)
        assertEquals("end_turn", fin[1].data.o("delta")!!.s("stop_reason"))
        assertEquals("message_stop", fin[2].name)
    }

    @Test
    fun openAiStreamToGemini_accumulatesToolArgs() {
        val conv = OpenAiToGeminiStream("m")
        conv.onChunk(obj("""{"choices":[{"delta":{"tool_calls":[{"index":0,"id":"c1","function":{"name":"fn","arguments":"{\"a\":"}}]}}]}"""))
        val last = conv.onChunk(obj("""{"choices":[{"delta":{"tool_calls":[{"index":0,"function":{"arguments":"1}"}}]},"finish_reason":"tool_calls"}]}"""))!!
        val parts = last.a("candidates")!![0].jsonObject.o("content")!!.a("parts")!!
        val fc = parts.last().jsonObject.o("functionCall")!!
        assertEquals("fn", fc.s("name"))
        assertEquals(1, fc.o("args")!!.i("a"))
        assertEquals("STOP", last.a("candidates")!![0].jsonObject.s("finishReason"))
    }
}