package com.shishir.modelbridge.core

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import kotlinx.serialization.json.*

/**
 * Gated local-agent mode: lets a downloaded on-device model drive the SAME agent
 * tool loop as cloud keys. MediaPipe has no native function-calling protocol, so
 * this shim instructs the model to answer with one strict JSON object per turn
 * ({"tool":…,"args":…} or {"reply":…}), parses it robustly (fences, prose,
 * literal newlines, trailing commas) and synthesizes a standard OpenAI
 * tool_calls response — the rest of the engine works unchanged.
 *
 * Gating rule (user requirement): a local model is used in Agent mode ONLY when
 * the user manually selects it, or when the phone has no data connection.
 * Otherwise cloud keys are used and local models are never touched.
 */
object LocalAgent {

    data class ToolSpec(val name: String, val args: String, val desc: String)

    /** Compact one-line catalog — small models can't digest the full cloud schema. */
    val CATALOG: List<ToolSpec> = listOf(
        ToolSpec("set_plan", "items:[{\"text\":str,\"done\":bool}]", "publish/update the task checklist (3-6 items)"),
        ToolSpec("write_file", "path, content", "create/overwrite a file with its FULL content"),
        ToolSpec("edit_file", "path, old_text, new_text", "replace exact text in a file"),
        ToolSpec("read_file", "path", "read a file"),
        ToolSpec("list_files", "path (optional)", "list workspace files"),
        ToolSpec("delete_file", "path", "delete a file"),
        ToolSpec("web_search", "query", "search the web (needs internet)"),
        ToolSpec("web_fetch", "url", "read a web page as text (needs internet)"),
        ToolSpec("fetch_image", "url, path", "download a photo into the workspace (needs internet)"),
        ToolSpec("make_pdf", "path, title, content", "formatted PDF from markdown-lite (# headings, - bullets, **bold**)"),
        ToolSpec("make_docx", "path, title, content", "Word document from markdown-lite"),
        ToolSpec("make_pptx", "path, slides:[{\"title\":str,\"subtitle\":str?,\"bullets\":[str]?,\"image\":path?}]", "PowerPoint deck; first slide title+subtitle, 4-6 bullets per slide"),
        ToolSpec("make_csv", "path, rows:[[cell,…],…]", "CSV file"),
        ToolSpec("make_xlsx", "path, sheets:[{\"name\":str,\"rows\":[[cell,…],…]}]", "Excel workbook"),
        ToolSpec("run_js", "code", "execute JavaScript logic on-device and get output"),
        ToolSpec("run_python", "code", "execute Python (stdlib) on-device; print() results"),
        ToolSpec("search_workspace", "query", "keyword search across workspace files"),
        ToolSpec("remember", "content", "save project notes to AGENTS.md for future runs"),
        ToolSpec("github_build", "repo_name", "cloud-compile an Android project into a signed APK (needs internet + GitHub token)"),
        ToolSpec("github_release", "tag?, notes?, make_public?", "publish a GitHub Release with the built APK (needs internet)"),
        ToolSpec("github_pages", "repo_name, folder?", "host an HTML site on GitHub Pages (needs internet)")
    )

    /** Tools that physically require a network connection. */
    val NET_TOOLS = setOf("web_search", "web_fetch", "fetch_image", "github_build", "github_release", "github_pages")

    fun allowedTools(requested: Set<String>, online: Boolean): Set<String> {
        val names = CATALOG.map { it.name }.toSet()
        val base = requested.intersect(names)
        return if (online) base else base - NET_TOOLS
    }

    const val RETRY_PROMPT =
        "Your last reply was NOT a valid single JSON object. Reply again with ONLY ONE JSON object, " +
            "no prose and no markdown fences: either {\"tool\":\"<name>\",\"args\":{…}} to call a tool, " +
            "or {\"reply\":\"<final summary>\"} when the task is done."

    const val PUSHBACK_PROMPT =
        "You replied with plain text, but NO tool has been called yet — nothing was created, so the task is NOT done. " +
            "Your NEXT reply must be exactly ONE JSON tool call, no prose. " +
            "Example for creating a file: {\"tool\":\"write_file\",\"args\":{\"path\":\"notes.txt\",\"content\":\"Hello\"}} " +
            "Copy that exact format, using the real file name and content from the user's task. " +
            "For a document use make_pdf/make_docx/make_pptx instead. Do the work now."

    /** True when the session history already contains executed tool results. */
    fun hasToolResults(messages: List<JsonObject>): Boolean =
        messages.any { it["role"]?.jsonPrimitive?.contentOrNull == "tool" }

    // ------------------------------------------------------------------
    // Loop guard: small models can fixate on one failing tool call.
    // Detect repeated identical failures from the history so the shim can
    // correct the model (3×) and hard-block the tool (5×).
    // ------------------------------------------------------------------

    data class LoopInfo(val name: String, val count: Int, val firstError: String)

    fun loopInfo(messages: List<JsonObject>): LoopInfo? {
        // pair assistant tool_calls with their tool results by call id
        val results = HashMap<String, String>()
        for (m in messages) {
            if (m.s("role") == "tool") {
                val id = m.s("tool_call_id") ?: continue
                results[id] = m.s("content") ?: ""
            }
        }
        val calls = mutableListOf<Triple<String, Boolean, String>>()   // name, failed?, result
        for (m in messages) {
            if (m.s("role") != "assistant") continue
            val tcs = m["tool_calls"]?.jsonArray ?: continue
            for (tc in tcs) {
                val o = tc.jsonObject
                val name = o["function"]?.jsonObject?.s("name") ?: continue
                val id = o.s("id") ?: continue
                val res = results[id] ?: continue
                calls.add(Triple(name, res.startsWith("Error"), res))
            }
        }
        if (calls.size < 3) return null
        val last = calls.takeLast(3)
        val name = last[0].first
        if (last.all { it.first == name && it.second }) {
            val count = calls.takeLastWhile { it.first == name && it.second }.size
            return LoopInfo(name, count, last[0].third.take(160))
        }
        return null
    }

    fun loopCorrection(loop: LoopInfo): String =
        "STOP. You have called ${loop.name} ${loop.count} times and it failed every time (${loop.firstError}). " +
            "Do NOT call ${loop.name} again. Re-read the user's task and pick the correct tool: " +
            "to create a file use write_file with path and content; for documents use make_pdf/make_docx/make_pptx."

    fun systemPrompt(allowed: Set<String>, online: Boolean, memory: String): String {
        val tools = CATALOG.filter { it.name in allowed && (online || it.name !in NET_TOOLS) }
            .joinToString("\n") { "- ${it.name}(${it.args}) — ${it.desc}" }
        val net = if (online)
            "Internet is available: web_search, web_fetch, fetch_image and github_* work normally."
        else
            "YOU ARE OFFLINE (no internet). Do NOT call web_search, web_fetch, fetch_image or github_* — they will fail. " +
                "Work with local files, run_js/run_python and your own knowledge only."
        val mem = if (memory.isNotBlank()) "\n\nPROJECT MEMORY (follow these conventions):\n${memory.take(500)}" else ""
        return """
You are ModelBridge Agent running ON-DEVICE on the user's Android phone. You complete tasks end-to-end by calling tools. Files you create are saved on the phone and shown to the user.

RESPONSE FORMAT — CRITICAL:
Reply with ONLY ONE JSON object. No prose, no markdown fences, no explanation before or after.
- To call a tool: {"tool":"<name>","args":{<arguments>}}
- When the task is fully done: {"reply":"<short summary of what you made and where>"}
One tool per reply. You receive the tool result, then decide the next step.

TOOLS (name(arguments)):
$tools

RULES:
- Match the tool to the task: create/write a file → write_file; a document → make_pdf/make_docx; slides → make_pptx; a spreadsheet → make_xlsx/make_csv. Use github_build/github_release/github_pages ONLY when the user explicitly asks to build an Android app or deploy a website — NEVER for plain file or document tasks.
- All paths are RELATIVE to the workspace (e.g. "index.html", "docs/paper.pdf"). Never absolute paths or "..".
- Start multi-step tasks with set_plan; update it (done=true) as you finish each item.
- For "create/write/make" tasks your FIRST reply must be a tool call (write_file, make_pdf, …) — never plain text.
- write_file needs the COMPLETE file content — no placeholders. In JSON strings write newlines as \n.
- NEVER say "Done" until the deliverable actually exists: verify with list_files or read_file before {"reply":…}.
- Verify your work before finishing. If a tool result starts with "Error", fix the inputs and retry.
- Work autonomously until the task is complete, then send {"reply":…}. Never ask the user to do work you can do.
- $net$mem
""".trim()
    }

    // ------------------------------------------------------------------
    // History conversion: OpenAI messages -> plain chat turns a small
    // model understands. Tool calls/results become text in the same JSON
    // protocol; huge file contents are summarized to protect the context.
    // ------------------------------------------------------------------

    fun memoryFrom(messages: List<JsonObject>): String {
        val sys = messages.filter { it.s("role") == "system" }.joinToString("\n") { it.s("content") ?: "" }
        val idx = sys.indexOf("PROJECT MEMORY")
        return if (idx >= 0) sys.substring(idx).substringAfter(":\n").take(500) else ""
    }

    fun convertHistory(messages: List<JsonObject>): List<Pair<String, String>> {
        val out = mutableListOf<Pair<String, String>>()
        for (m in messages) {
            when (m.s("role")) {
                "system" -> {} // replaced by the compact local system prompt
                "user" -> {
                    val text = flattenContent(m["content"])
                    if (text.isNotBlank()) out.add("user" to text)
                }
                "assistant" -> {
                    val calls = m["tool_calls"]?.jsonArray
                    if (calls != null && calls.isNotEmpty()) {
                        val rendered = calls.mapNotNull { tc ->
                            val fn = tc.jsonObject["function"]?.jsonObject ?: return@mapNotNull null
                            val name = fn.s("name") ?: return@mapNotNull null
                            val args = runCatching { Json.parseToJsonElement(fn.s("arguments") ?: "{}").jsonObject }
                                .getOrDefault(buildJsonObject {})
                            // render in the SAME protocol the model must reply with
                            """{"tool":"$name","args":${summarizeArgs(name, args)}}"""
                        }.joinToString("\n")
                        if (rendered.isNotBlank()) out.add("assistant" to rendered)
                    } else {
                        val text = flattenContent(m["content"])
                        if (text.isNotBlank()) out.add("assistant" to text)
                    }
                }
                "tool" -> {
                    val content = m.s("content") ?: ""
                    val capped = if (content.length > 450) content.take(450) + "…[truncated]" else content
                    out.add("user" to "[TOOL RESULT] $capped")
                }
            }
        }
        return out
    }

    /** Keep the model's own past actions readable but tiny: file bodies become summaries. */
    private fun summarizeArgs(name: String, args: JsonObject): JsonObject {
        val big = setOf("content", "old_text", "new_text", "code", "notes")
        return JsonObject(args.mapValues { (k, v) ->
            if (k in big && v is JsonPrimitive && v.isString && v.content.length > 260)
                JsonPrimitive("(${v.content.length} chars — already applied; use read_file to see it)")
            else v
        })
    }

    private fun flattenContent(c: JsonElement?): String = when (c) {
        is JsonPrimitive -> c.contentOrNull ?: ""
        is JsonArray -> c.mapNotNull { part ->
            val o = part.jsonObject
            if (o.s("type") == "text") o.s("text") else null
        }.joinToString("\n")
        else -> ""
    }

    private fun JsonObject.s(key: String): String? =
        this[key]?.jsonPrimitive?.contentOrNull

    // ------------------------------------------------------------------
    // Robust action parsing
    // ------------------------------------------------------------------

    sealed class Action {
        data class Tool(val name: String, val args: JsonObject) : Action()
        data class Reply(val text: String) : Action()
    }

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    fun parseAction(text: String, allowed: Set<String>): Action? {
        val obj = extractJsonObject(text) ?: return null
        // {"reply": "..."} — final answer
        (obj["reply"] as? JsonPrimitive)?.takeIf { it.isString }?.let {
            return Action.Reply(it.content)
        }
        // {"tool": "...", "args": {...}} — canonical protocol
        val name = (obj["tool"] as? JsonPrimitive)?.takeIf { it.isString }?.content
            // tolerate the OpenAI-style {"name": "...", "arguments": {...}} variant
            ?: (obj["name"] as? JsonPrimitive)?.takeIf { it.isString }?.content
        if (name != null && name in allowed) {
            val argsEl = obj["args"] ?: obj["arguments"]
            val args = when (argsEl) {
                is JsonObject -> argsEl
                is JsonPrimitive ->
                    if (argsEl.isString) runCatching { json.parseToJsonElement(argsEl.content).jsonObject }.getOrDefault(buildJsonObject {})
                    else buildJsonObject {}
                else -> buildJsonObject {}
            }
            return Action.Tool(name, args)
        }
        return null
    }

    /**
     * Extract the first balanced JSON object from model output, repairing the
     * two most common small-model defects: literal newlines/tabs inside string
     * values, and trailing commas. Handles ```json fences and leading prose.
     */
    fun extractJsonObject(text: String): JsonObject? {
        val cleaned = text.replace(Regex("```[a-zA-Z]*"), "").trim()
        val start = cleaned.indexOf('{')
        if (start < 0) return null
        // balanced-brace scan (string-aware)
        var depth = 0; var inStr = false; var esc = false; var end = -1
        for (i in start until cleaned.length) {
            val ch = cleaned[i]
            if (esc) { esc = false; continue }
            when {
                ch == '\\' && inStr -> esc = true
                ch == '"' -> inStr = !inStr
                !inStr && ch == '{' -> depth++
                !inStr && ch == '}' -> { depth--; if (depth == 0) { end = i; break } }
            }
        }
        val candidates = buildList {
            if (end > start) add(cleaned.substring(start, end + 1))
            val last = cleaned.lastIndexOf('}')
            if (last > start) add(cleaned.substring(start, last + 1))
        }
        for (cand in candidates) {
            runCatching { json.parseToJsonElement(cand).jsonObject }.getOrNull()?.let { return it }
            runCatching { json.parseToJsonElement(repairJson(cand)).jsonObject }.getOrNull()?.let { return it }
        }
        return null
    }

    /** Escape raw control characters inside strings; drop trailing commas. */
    fun repairJson(src: String): String {
        val sb = StringBuilder(src.length + 32)
        var inStr = false; var esc = false
        var i = 0
        while (i < src.length) {
            val ch = src[i]
            if (esc) { sb.append(ch); esc = false; i++; continue }
            if (inStr) {
                when {
                    ch == '\\' -> { sb.append(ch); esc = true }
                    ch == '"' -> { sb.append(ch); inStr = false }
                    ch == '\n' -> sb.append("\\n")
                    ch == '\r' -> sb.append("\\r")
                    ch == '\t' -> sb.append("\\t")
                    else -> sb.append(ch)
                }
            } else {
                when {
                    ch == '"' -> { sb.append(ch); inStr = true }
                    ch == ',' -> {
                        // trailing comma if the next non-space char closes a scope
                        var j = i + 1
                        while (j < src.length && src[j].isWhitespace()) j++
                        if (j < src.length && (src[j] == '}' || src[j] == ']')) { /* skip */ }
                        else sb.append(ch)
                    }
                    else -> sb.append(ch)
                }
            }
            i++
        }
        return sb.toString()
    }

    // ------------------------------------------------------------------
    // Connectivity + gating
    // ------------------------------------------------------------------

    /** True when the phone has an active network with internet capability. */
    fun isOnline(context: Context): Boolean = runCatching {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val net = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(net) ?: return false
        caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }.getOrDefault(false)

    sealed class Selection {
        data class Use(val candidates: List<ApiKeyEntry>, val local: Boolean, val notice: String) : Selection()
        data class Error(val message: String) : Selection()
    }

    /**
     * The gating rule: local models are used ONLY on manual selection or when
     * offline. With a connection and cloud keys present, local is never touched.
     */
    fun choose(
        mode: String, keyId: String,
        cloud: List<ApiKeyEntry>, local: List<ApiKeyEntry>, online: Boolean
    ): Selection {
        if (mode == "key" && keyId.startsWith("local-")) {
            val k = local.firstOrNull { it.id == keyId }
                ?: return Selection.Error("The selected on-device model is not downloaded or enabled. Get it in Settings → On-device models, then run the task again.")
            return Selection.Use(listOf(k), true, "On-device model selected manually.")
        }
        if (mode == "key") {
            val k = cloud.firstOrNull { it.id == keyId }
                ?: return Selection.Error("The selected API key is disabled or missing. Pick another one in the model chip.")
            return Selection.Use(listOf(k), false, "")
        }
        // auto mode
        if (cloud.isNotEmpty()) return Selection.Use(cloud, false, "")
        if (!online && local.isNotEmpty())
            return Selection.Use(local, true, "No internet connection — automatically switched to your on-device model.")
        if (!online)
            return Selection.Error("No internet connection, and no on-device model is downloaded. Download one in Settings → On-device models (it then works fully offline), or reconnect and add a cloud API key.")
        return Selection.Error("No cloud API key is enabled. Add one in the Keys tab — or pick your on-device model in the model chip to run this task locally.")
    }
}
