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

    // ---------------- rendered-page browser (v1.7 #2) ----------------
    /** Loads a URL in a hidden WebView (full JS rendering) and extracts readable text. */
    fun browsePage(url: String, timeoutMs: Long = 25000): String {
        val ctx = BridgeEngine.appContext ?: return "Error: app context unavailable"
        if (!url.startsWith("http")) return "Error: only http(s) URLs"
        val latch = CountDownLatch(1)
        val sb = StringBuilder()
        val holder = arrayOfNulls<WebView>(1)
        Handler(Looper.getMainLooper()).post {
            val wv = WebView(ctx)
            holder[0] = wv
            wv.settings.javaScriptEnabled = true
            wv.settings.domStorageEnabled = true
            wv.settings.allowFileAccess = false
            wv.settings.allowContentAccess = false
            wv.settings.userAgentString = wv.settings.userAgentString + " ModelBridge/1.7"
            wv.webViewClient = object : WebViewClient() {
                override fun onPageFinished(view: WebView, u: String) {
                    // give client-rendered apps a moment, then extract visible text
                    view.postDelayed({
                        view.evaluateJavascript(
                            "(function(){var b=document.body;if(!b)return '';"+
                            "b.querySelectorAll('script,style,noscript,svg').forEach(function(e){e.remove()});"+
                            "return (document.title+'\\n\\n'+b.innerText).slice(0,12000);})()"
                        ) { v ->
                            sb.append(v?.trim('"')?.replace("\\n", "\n")?.replace("\\t", "\t") ?: "")
                            runCatching { view.destroy() }
                            latch.countDown()
                        }
                    }, 1800)
                }
            }
            wv.loadUrl(url)
        }
        if (!latch.await(timeoutMs, TimeUnit.MILLISECONDS)) {
            Handler(Looper.getMainLooper()).post { runCatching { holder[0]?.destroy() } }
            return "Error: page load timed out"
        }
        val text = sb.toString().replace("\\u003C", "<").replace("\\u003E", ">").replace("\\u0026", "&").replace("\\\"", "\"")
        return text.ifBlank { "(page rendered but no readable text)" }.take(10000)
    }

    // ---------------- HTML self-test (v1.7 #8) ----------------
    /** Loads a workspace HTML file, captures console errors + rendered text so the agent can verify its own output. */
    fun testHtml(root: File, path: String, timeoutMs: Long = 15000): String {
        val ctx = BridgeEngine.appContext ?: return "Error: app context unavailable"
        val f = AgentTools.resolve(root, path)
        if (!f.exists()) return "Error: file not found: $path"
        val html = f.readText()
        val latch = CountDownLatch(1)
        val logs = StringBuilder()
        val errors = java.util.concurrent.atomic.AtomicInteger(0)
        val holder = arrayOfNulls<WebView>(1)
        Handler(Looper.getMainLooper()).post {
            val wv = WebView(ctx)
            holder[0] = wv
            wv.settings.javaScriptEnabled = true
            wv.settings.allowFileAccess = true
            wv.webChromeClient = object : WebChromeClient() {
                override fun onConsoleMessage(m: ConsoleMessage): Boolean {
                    logs.appendLine("[${m.messageLevel()}] ${m.message()}")
                    if (m.messageLevel() == ConsoleMessage.MessageLevel.ERROR) errors.incrementAndGet()
                    return true
                }
            }
            wv.webViewClient = object : WebViewClient() {
                override fun onPageFinished(view: WebView, url: String) {
                    view.postDelayed({
                        view.evaluateJavascript(
                            "(function(){var b=document.body;return JSON.stringify({text:(b?b.innerText:'').slice(0,1500),"+
                            "elements:document.querySelectorAll('*').length,scripts:document.scripts.length});})()"
                        ) { v ->
                            logs.appendLine("RENDER: " + (v ?: "null"))
                            runCatching { view.destroy() }
                            latch.countDown()
                        }
                    }, 1500)
                }
            }
            // baseUrl = workspace dir so relative assets (css/js/images) resolve
            wv.loadDataWithBaseURL("file://" + f.parentFile!!.absolutePath + "/", html, "text/html", "utf-8", null)
        }
        if (!latch.await(timeoutMs, TimeUnit.MILLISECONDS)) {
            Handler(Looper.getMainLooper()).post { runCatching { holder[0]?.destroy() } }
            logs.appendLine("…[timed out]")
        }
        val verdict = if (errors.get() == 0) "PASS: no console errors." else "FAIL: ${errors.get()} console error(s) — fix them before finishing."
        return (verdict + "\n" + logs.toString()).take(6000)
    }

    // ---------------- knowledge folder RAG (v1.7 #4) ----------------
    /** Search workspace + the user's picked knowledge folder (SAF). */
    fun searchKnowledge(root: File, query: String): String {
        val workspaceHits = searchWorkspace(root, query)
        val uriStr = Store.state.value.settings.knowledgeUri
        if (uriStr.isBlank()) return workspaceHits + "\n(No knowledge folder configured — the user can add one in Settings → Agent.)"
        val ctx = BridgeEngine.appContext ?: return workspaceHits
        val extra = runCatching {
            val tree = android.provider.DocumentsContract.buildDocumentUriUsingTree(
                android.net.Uri.parse(uriStr), android.provider.DocumentsContract.getTreeDocumentId(android.net.Uri.parse(uriStr)))
            val terms = query.lowercase().split(Regex("\\s+")).filter { it.length > 2 }
            val hits = mutableListOf<Pair<Int, String>>()
            fun walk(dirUri: android.net.Uri, depth: Int) {
                if (depth > 3 || hits.size > 20) return
                val children = android.provider.DocumentsContract.buildChildDocumentsUriUsingTree(
                    android.net.Uri.parse(uriStr), android.provider.DocumentsContract.getDocumentId(dirUri))
                ctx.contentResolver.query(children, arrayOf(
                    android.provider.DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                    android.provider.DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                    android.provider.DocumentsContract.Document.COLUMN_MIME_TYPE), null, null, null)?.use { c ->
                    val idIx = c.getColumnIndex(android.provider.DocumentsContract.Document.COLUMN_DOCUMENT_ID)
                    val nameIx = c.getColumnIndex(android.provider.DocumentsContract.Document.COLUMN_DISPLAY_NAME)
                    val mimeIx = c.getColumnIndex(android.provider.DocumentsContract.Document.COLUMN_MIME_TYPE)
                    while (c.moveToNext() && hits.size <= 20) {
                        val id = c.getString(idIx); val name = c.getString(nameIx); val mime = c.getString(mimeIx)
                        val docUri = android.provider.DocumentsContract.buildDocumentUriUsingTree(android.net.Uri.parse(uriStr), id)
                        if (mime == android.provider.DocumentsContract.Document.MIME_TYPE_DIR) { walk(docUri, depth + 1); continue }
                        if (!name.substringAfterLast('.', "").lowercase().let { it in setOf("txt", "md", "csv", "json", "html", "xml", "kt", "py", "js") }) continue
                        runCatching {
                            ctx.contentResolver.openInputStream(docUri)?.use { ins ->
                                val text = ins.readBytes().take(200_000).toByteArray().toString(Charsets.UTF_8)
                                text.lineSequence().forEachIndexed { i, line ->
                                    val low = line.lowercase()
                                    val score = terms.count { low.contains(it) }
                                    if (score > 0) hits.add(score to "knowledge/$name:${i + 1}: ${line.trim().take(180)}")
                                }
                            }
                        }
                    }
                }
            }
            walk(tree, 0)
            hits.sortedByDescending { it.first }.take(15).joinToString("\n") { it.second }
        }.getOrDefault("")
        return if (extra.isBlank()) workspaceHits else workspaceHits + "\n--- knowledge folder ---\n" + extra
    }

    // ---------------- parallel sub-agents (v1.7 #5) ----------------
    /** Runs up to 4 independent sub-tasks concurrently, each with its own key slice and sub-workspace. */
    fun parallelTasks(root: File, tasksJson: String): String {
        val tasks = runCatching { Json.parseToJsonElement(tasksJson).jsonArray }.getOrNull()
            ?: return "Error: tasks must be a JSON array of {title, prompt}"
        if (tasks.isEmpty()) return "Error: no tasks"
        val candidates = BridgeEngine().resolveCandidates("auto")
        if (candidates.isEmpty()) return "Error: no active keys"
        val subRootBase = File(root, "parallel").apply { mkdirs() }
        val results = java.util.concurrent.ConcurrentHashMap<Int, String>()
        val threads = tasks.take(4).mapIndexedNotNull { i, t ->
            val o = t.jsonObject
            val title = o["title"]?.jsonPrimitive?.contentOrNull ?: "subtask ${i + 1}"
            val prompt = o["prompt"]?.jsonPrimitive?.contentOrNull ?: return@mapIndexedNotNull null
            Thread {
                val subRoot = File(subRootBase, "task$i").apply { mkdirs() }
                // copy parent memory so sub-agents follow the same conventions
                runCatching { memoryFile(root).takeIf { it.exists() }?.copyTo(memoryFile(subRoot), overwrite = true) }
                val slice = if (candidates.size > 1) listOf(candidates[i % candidates.size]) + candidates.filterIndexed { j, _ -> j != i % candidates.size } else candidates
                val steps = listOf(AgentStep(kind = "user", content = prompt))
                val sb = StringBuilder()
                val engine = AgentEngine()
                runCatching {
                    engine.run(steps, slice, subRoot) { ev ->
                        when (ev) {
                            is AgentEvent.Text -> sb.appendLine(ev.step.content)
                            is AgentEvent.ToolDone -> sb.appendLine("[tool] ${ev.result.take(150)}")
                            is AgentEvent.Failed -> sb.appendLine("FAILED: ${ev.message}")
                            else -> {}
                        }
                    }
                }.onFailure { sb.appendLine("FAILED: ${it.message}") }
                results[i] = "### $title\n" + sb.toString().take(2500) + "\n(files in parallel/task$i/)"
            }.apply { isDaemon = true; start() }
        }
        threads.forEach { it.join(240_000) }
        return (0 until minOf(tasks.size, 4)).joinToString("\n\n") { results[it] ?: "### subtask ${it + 1}\n(timed out)" }.take(12000)
    }

    // ---------------- on-device Python execution (v1.7 #3, Chaquopy) ----------------
    fun runPython(code: String): String {
        val ctx = BridgeEngine.appContext ?: return "Error: app context unavailable"
        return runCatching {
            if (!com.chaquo.python.Python.isStarted()) {
                com.chaquo.python.Python.start(com.chaquo.python.android.AndroidPlatform(ctx))
            }
            val py = com.chaquo.python.Python.getInstance()
            val builtins = py.getModule("builtins")
            val io = py.getModule("io")
            val sys = py.getModule("sys")
            val buf = io.callAttr("StringIO")
            val oldOut = sys.get("stdout"); val oldErr = sys.get("stderr")
            sys.put("stdout", buf); sys.put("stderr", buf)
            try {
                val globals = builtins.callAttr("dict")
                builtins.callAttr("exec", code, globals)
            } catch (e: Exception) {
                buf.callAttr("write", "\nError: " + (e.message ?: e.javaClass.simpleName))
            } finally {
                sys.put("stdout", oldOut); sys.put("stderr", oldErr)
            }
            buf.callAttr("getvalue").toString().ifBlank { "(no output)" }.take(6000)
        }.getOrElse { "Error: Python runtime failed: ${it.message}" }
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