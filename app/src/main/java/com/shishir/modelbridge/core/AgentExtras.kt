package com.shishir.modelbridge.core

import android.os.Handler
import android.os.Looper
import android.webkit.ConsoleMessage
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import kotlinx.serialization.json.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Extra agent capabilities: user webhooks, MCP servers, workspace RAG, memory file, JS execution. */
object AgentExtras {

    private val http = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .build()
    private val json = Json { ignoreUnknownKeys = true }

    // ---------------- custom webhook tools ----------------
    fun callWebhook(name: String, args: JsonObject): String {
        val hook = Store.state.value.settings.webhooks.firstOrNull {
            it.name == name || it.name.replace(Regex("[^A-Za-z0-9_]"), "_") == name
        }
            ?: return "Error: unknown webhook tool '$name'"
        if (hook.url.isBlank()) return "Error: webhook '$name' has no URL configured"
        return runCatching {
            val headers = runCatching { json.parseToJsonElement(hook.headersJson).jsonObject }.getOrDefault(buildJsonObject {})
            val builder = Request.Builder().url(hook.url)
            for ((k, v) in headers) builder.header(k, v.jsonPrimitive.content)
            if (hook.method.equals("GET", true)) {
                val url = hook.url + (if (hook.url.contains("?")) "&" else "?") +
                    args.entries.joinToString("&") { (k, v) ->
                        java.net.URLEncoder.encode(k, "UTF-8") + "=" +
                            java.net.URLEncoder.encode(v.jsonPrimitive.contentOrNull ?: v.toString(), "UTF-8")
                    }
                builder.url(url).get()
            } else {
                builder.method(hook.method.uppercase(), args.toString().toRequestBody("application/json".toMediaType()))
            }
            http.newCall(builder.build()).execute().use { r ->
                val body = r.body?.string()?.take(4000) ?: ""
                if (r.isSuccessful) "HTTP ${r.code}\n$body" else "Error: webhook HTTP ${r.code}\n$body"
            }
        }.getOrElse { "Error: webhook call failed: ${it.message}" }
    }

    // ---------------- MCP client (streamable HTTP) ----------------
    private fun rpc(url: String, token: String, method: String, params: JsonObject?, id: Int?, sessionId: String?): Pair<String, String?> {
        val body = buildJsonObject {
            put("jsonrpc", "2.0")
            if (id != null) put("id", id)
            put("method", method)
            if (params != null) put("params", params)
        }
        val b = Request.Builder().url(url)
            .header("Content-Type", "application/json")
            .header("Accept", "application/json, text/event-stream")
        if (token.isNotBlank()) b.header("Authorization", "Bearer $token")
        if (sessionId != null) b.header("Mcp-Session-Id", sessionId)
        b.post(body.toString().toRequestBody("application/json".toMediaType()))
        http.newCall(b.build()).execute().use { r ->
            val text = r.body?.string() ?: ""
            val sid = r.header("Mcp-Session-Id") ?: sessionId
            if (!r.isSuccessful) throw IllegalStateException("MCP HTTP ${r.code}: ${text.take(200)}")
            // streamable HTTP may answer as SSE — take the last data: line
            val payload = if (text.trimStart().startsWith("{")) text
            else text.lineSequence().filter { it.startsWith("data:") }.map { it.removePrefix("data:").trim() }
                .lastOrNull { it.startsWith("{") } ?: text
            return payload to sid
        }
    }

    /** Discover tools from every configured MCP server; returns (toolName, serverId, description, schema). */
    data class McpTool(val name: String, val serverId: String, val serverName: String, val description: String, val schema: JsonObject)

    fun discoverMcp(): List<McpTool> {
        val out = mutableListOf<McpTool>()
        for (srv in Store.state.value.settings.mcpServers) {
            if (srv.url.isBlank()) continue
            runCatching {
                val (init, sid) = rpc(srv.url, srv.token, "initialize", buildJsonObject {
                    put("protocolVersion", "2025-03-26")
                    putJsonObject("capabilities") {}
                    putJsonObject("clientInfo") { put("name", "ModelBridge"); put("version", "1.6.0") }
                }, 1, null)
                rpc(srv.url, srv.token, "notifications/initialized", null, null, sid)
                val (listed, _) = rpc(srv.url, srv.token, "tools/list", buildJsonObject {}, 2, sid)
                val arr = json.parseToJsonElement(listed).jsonObject["result"]?.jsonObject?.get("tools")?.jsonArray ?: JsonArray(emptyList())
                for (t in arr) {
                    val o = t.jsonObject
                    val rawName = o["name"]?.jsonPrimitive?.content ?: continue
                    out.add(
                        McpTool(
                            name = "mcp_${srv.name.ifBlank { "server" }}_$rawName".replace(Regex("[^A-Za-z0-9_]"), "_"),
                            serverId = srv.id, serverName = srv.name,
                            description = "[MCP ${srv.name}] " + (o["description"]?.jsonPrimitive?.contentOrNull ?: ""),
                            schema = o["inputSchema"]?.jsonObject ?: buildJsonObject { put("type", "object") }
                        )
                    )
                }
            }
        }
        return out
    }

    fun callMcp(tool: McpTool, args: JsonObject): String {
        val srv = Store.state.value.settings.mcpServers.firstOrNull { it.id == tool.serverId }
            ?: return "Error: MCP server no longer configured"
        val rawName = tool.name.removePrefix("mcp_${srv.name.ifBlank { "server" }}_".replace(Regex("[^A-Za-z0-9_]"), "_"))
        return runCatching {
            val (_, sid) = rpc(srv.url, srv.token, "initialize", buildJsonObject {
                put("protocolVersion", "2025-03-26")
                putJsonObject("capabilities") {}
                putJsonObject("clientInfo") { put("name", "ModelBridge"); put("version", "1.6.0") }
            }, 1, null)
            val (resp, _) = rpc(srv.url, srv.token, "tools/call", buildJsonObject {
                put("name", rawName); put("arguments", args)
            }, 2, sid)
            val result = json.parseToJsonElement(resp).jsonObject["result"]?.jsonObject
            val content = result?.get("content")?.jsonArray
            val text = content?.joinToString("\n") { it.jsonObject["text"]?.jsonPrimitive?.contentOrNull ?: "" } ?: resp
            if (result?.get("isError")?.jsonPrimitive?.booleanOrNull == true) "Error: $text" else text.take(6000)
        }.getOrElse { "Error: MCP call failed: ${it.message}" }
    }

    // ---------------- workspace RAG (keyword search) ----------------
    fun searchWorkspace(root: File, query: String): String {
        val terms = query.lowercase().split(Regex("\\s+")).filter { it.length > 2 }
        if (terms.isEmpty()) return "Error: empty query"
        data class Hit(val path: String, val line: Int, val text: String, val score: Int)
        val hits = mutableListOf<Hit>()
        root.walkTopDown()
            .filter { it.isFile && !it.path.contains(".mb-checkpoints") && it.length() < 400_000 }
            .filter { it.extension.lowercase() in setOf("txt", "md", "kt", "java", "js", "ts", "py", "html", "css", "json", "xml", "yaml", "yml", "csv", "sql", "sh", "gradle", "kts", "c", "cpp", "h", "rs", "go", "rb") }
            .take(200)
            .forEach { f ->
                f.readText().lineSequence().forEachIndexed { i, line ->
                    val low = line.lowercase()
                    val score = terms.count { low.contains(it) }
                    if (score > 0) hits.add(Hit(f.relativeTo(root).path.replace('\\', '/'), i + 1, line.trim().take(200), score))
                }
            }
        if (hits.isEmpty()) return "No matches for '$query' in the workspace."
        return hits.sortedByDescending { it.score }.take(25)
            .joinToString("\n") { "${it.path}:${it.line}: ${it.text}" }
    }

    // ---------------- per-project memory ----------------
    fun memoryFile(root: File): File = File(root, "AGENTS.md")

    fun readMemory(root: File): String =
        runCatching { memoryFile(root).readText().take(4000) }.getOrDefault("")

    fun writeMemory(root: File, content: String): String {
        memoryFile(root).writeText(content.take(8000))
        return "Saved project memory to AGENTS.md (${content.length} chars). It is read at the start of every future run in this workspace."
    }

    // ---------------- on-device JavaScript execution ----------------
    fun runJs(code: String, timeoutMs: Long = 8000): String {
        val ctx = BridgeEngine.appContext ?: return "Error: app context unavailable"
        val latch = CountDownLatch(1)
        val sb = StringBuilder()
        val holder = arrayOfNulls<WebView>(1)
        Handler(Looper.getMainLooper()).post {
            val wv = WebView(ctx)
            holder[0] = wv
            wv.settings.javaScriptEnabled = true
            wv.settings.allowFileAccess = false
            wv.settings.allowContentAccess = false
            wv.webChromeClient = object : WebChromeClient() {
                override fun onConsoleMessage(m: ConsoleMessage): Boolean {
                    sb.appendLine("[${m.messageLevel()}] ${m.message()}")
                    return true
                }
            }
            wv.webViewClient = object : WebViewClient() {
                override fun onPageFinished(view: WebView, url: String) {
                    val wrapped = "(function(){try{var r=(function(){" + code +
                        "\n})();return (typeof r==='undefined')?'(no return value)':String(r);}catch(e){return 'Error: '+e.message;}})()"
                    view.evaluateJavascript(wrapped) { v ->
                        sb.appendLine("=> " + (v ?: "null"))
                        runCatching { view.destroy() }
                        latch.countDown()
                    }
                }
            }
            wv.loadData("<html><head><meta charset=\"utf-8\"></head><body></body></html>", "text/html", "utf-8")
        }
        val finished = latch.await(timeoutMs, TimeUnit.MILLISECONDS)
        if (!finished) {
            Handler(Looper.getMainLooper()).post { runCatching { holder[0]?.destroy() } }
            sb.appendLine("…[timed out after ${timeoutMs}ms]")
        }
        return sb.toString().ifBlank { "(no output)" }.take(6000)
    }
}