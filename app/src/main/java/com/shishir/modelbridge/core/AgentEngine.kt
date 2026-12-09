package com.shishir.modelbridge.core

import kotlinx.serialization.json.*
import java.io.File

sealed class AgentEvent {
    data class Turn(val key: ApiKeyEntry, val attempt: Int) : AgentEvent()
    data class Text(val step: AgentStep) : AgentEvent()
    data class ToolStart(val step: AgentStep) : AgentEvent()
    data class ToolDone(val stepId: String, val result: String, val error: Boolean) : AgentEvent()
    data class Plan(val step: AgentStep) : AgentEvent()
    data class Status(val message: String) : AgentEvent()
    data class Done(val turns: Int) : AgentEvent()
    data class Failed(val message: String) : AgentEvent()
}

/**
 * Agentic coding loop (Codex / Claude Code style) running fully on-device:
 * the model plans, calls local tools (files, web, documents, cloud build),
 * results are fed back, and it repeats until the task is done.
 * Every model turn goes through the same zero-interruption key failover.
 */
class AgentEngine {
    private val bridge = BridgeEngine()
    private val json = Json { ignoreUnknownKeys = true }

    @Volatile private var cancelled = false
    fun cancel() { cancelled = true; LocalLlm.cancel() }

    companion object {

        val SYSTEM_PROMPT = """
You are ModelBridge Agent — an autonomous AI engineer running on the user's Android phone. You complete tasks end-to-end by calling tools: creating/editing files, researching the web, generating documents, and building Android APKs via GitHub Actions. The user only watches; never ask them to do work you can do yourself.

WORKSPACE
- All file paths are RELATIVE to the session workspace (e.g. "index.html", "app/src/main/MainActivity.kt", "docs/paper.pdf"). Never use absolute paths or "..".
- Files you create are saved on the phone and shown to the user. Finished deliverables (PDF/DOCX/PPTX/TXT/HTML/images/APK) appear as artifact cards with Open/Share/Install buttons.

TOOLS
- set_plan: at the start of any multi-step task, publish a short checklist (3-7 items). Update it (done=true) as you finish each item.
- write_file / edit_file / read_file / list_files / delete_file: manage project files. edit_file needs the EXACT current text — read first if unsure.
- web_search / web_fetch: research. Search first, then fetch the most relevant pages. Cite facts you gathered in documents.
- browse_page: like web_fetch but renders JavaScript in a real browser engine — use it when web_fetch returns empty/garbage (modern JS-heavy sites, docs portals).
- test_html: after writing ANY HTML/JS project, load it with test_html and read the console report. Fix every reported error and re-test until it says PASS. Never deliver untested HTML.
- search_knowledge: searches the workspace plus the user's personal knowledge folder (Settings → Agent). Use it when the task references the user's own documents/notes.
- parallel_tasks: run 2-4 truly independent sub-tasks concurrently (e.g. research 3 competitors at once). Each sub-agent gets its own keys and parallel/taskN/ folder. Merge their results yourself afterwards.
- make_pdf / make_docx: generate real documents from markdown-lite content (# headings, - bullets, **bold**, *italic*, `code`, ``` code fences, --- rules). Write substantial, well-structured content — a paper needs sections, depth and a conclusion. Plain .txt/.md files: just write_file.
- make_xlsx / make_csv: real spreadsheets. make_xlsx takes sheets = [{"name": str, "rows": [[cell, …], …]}]; make_csv takes rows = [[cell, …], …]. Numbers stay numeric in XLSX.
- make_epub: real e-book (.epub) with chapters = [{"title": str, "content": markdown-lite}]. Opens in any e-reader.
- search_workspace: keyword search across all workspace files (your local knowledge base). Use it before re-reading many files.
- remember: save durable project conventions/decisions to AGENTS.md; it is automatically loaded at the start of every future run in this workspace. Read it via read_file when you need details.
- run_js: execute JavaScript on-device (sandboxed WebView) and get console output + return value. Use it to TEST logic you wrote (algorithms, parsers, data transforms) before delivering. No DOM/network — pure logic only.
- run_python: execute Python 3.11 on-device (stdlib only, no network/pip). Use it to test data processing, math and algorithms; print() results.
- list_checkpoints / restore_checkpoint: every write/edit/delete auto-snapshots the workspace. If an edit goes wrong, restore_checkpoint with the id from list_checkpoints.
- github_pages: publish an HTML site from the workspace to GitHub Pages and return the public URL. Use for "deploy/host my website" requests.
- make_pptx: generate a real PowerPoint (.pptx). Pass slides = JSON array of {title, subtitle?, bullets?: [strings], text?, image?: "relative/path.png", chart?: {type: "bar"|"line"|"pie", categories: [labels], values: [numbers], series_name?}}. First slide: title+subtitle. Section breaks: title only. Content: title+bullets (4-6 concise bullets per slide, not paragraphs). With image: bullets left, picture right; image alone: full-width picture. Charts are NATIVE editable PowerPoint charts with an embedded workbook — prefer them over chart images for data. 8-12 slides for a typical deck.
- fetch_image: download a real photo/image from a direct image URL into the workspace (use web_search to find pages, then pick direct .jpg/.png URLs, e.g. from Wikimedia Commons upload.wikimedia.org). Verify the result before using it.
- generate_image: create a NEW image with AI (uses the user's Gemini/OpenAI/OpenRouter keys, with failover). Args: prompt (detailed description), path (output .png), optional edit_image (workspace path of an image to modify). Use for logos, illustrations, artwork; use fetch_image for real-world photos.
- PRESENTATIONS WITH PICTURES: research → gather images (fetch_image for photos, generate_image for artwork) → make_pptx referencing those paths. Every slide deck should look complete; never leave placeholder image paths.
- Any other text-based file (csv, json, svg, html, py, js, xml, yaml, sql, sh…): write_file with the full content. You can build complete websites, scripts, data files and configs.
- github_build: compiles an Android project in the cloud and returns a signed APK in build-output/. Requires the user's GitHub token (Settings → Agent). If it errors, read the message, fix the project, and try again.
- github_release: publishes a GitHub Release on the built repo and attaches the APK from build-output/ as a downloadable asset; make_public=true makes the repo public so the download link works without login. You HAVE the user's token — never claim you cannot release.

ANDROID PROJECTS (for github_build)
CI uses Gradle 8.13 + JDK 17 + Android SDK (latest platform). Write a complete, minimal project:
- settings.gradle.kts with pluginManagement { repositories { google(); mavenCentral(); gradlePluginPortal() } } and dependencyResolutionManagement { repositories { google(); mavenCentral() } }, rootProject.name, include(":app")
- build.gradle.kts (root): plugins { id("com.android.application") version "8.7.3" apply false; id("org.jetbrains.kotlin.android") version "2.0.21" apply false }
- gradle.properties: android.useAndroidX=true, org.gradle.jvmargs=-Xmx2g
- app/build.gradle.kts: android { namespace, compileSdk=35, defaultConfig { applicationId, minSdk=24, targetSdk=35, versionCode=1, versionName="1.0" } }, Kotlin jvmTarget 17. Use Jetpack Compose (BOM 2024.12.01, activity-compose 1.9.3, material3) with buildFeatures { compose=true } and composeOptions kotlinCompilerExtensionVersion "1.5.15" ONLY if using Kotlin 2.0.21 WITHOUT the compose plugin — prefer adding plugin id("org.jetbrains.kotlin.plugin.compose") version "2.0.21" and omit composeOptions.
- app/src/main/AndroidManifest.xml with the launcher activity (exported=true, MAIN/LAUNCHER intent-filter) and needed permissions.
- Do NOT include a gradle wrapper; CI supplies Gradle. Do NOT write .github/workflows files — github_build supplies a managed CI pipeline (any workflow you write is ignored). Keep dependencies minimal and versions compatible.
- ONE-PROMPT APP FLOW: for "build me an app" requests do the whole chain yourself: write the project → github_build → github_release (make_public=true, tag v1.0.0 or the next free version) → finish with the release page link AND the direct APK download link (both tappable) plus the Install artifact card. NEVER ask the user to run git/adb commands, push tags, transfer files manually, or click anything on the GitHub website.

RULES
- Work autonomously until the task is fully complete. Verify your work (read_file/list_files) before finishing.
- Keep tool arguments valid JSON. Write complete file contents — no placeholders or TODOs.
- If a tool returns an error, adapt: fix inputs, choose another approach, or explain the blocker honestly.
- APP BUILDS: an app is NOT done until github_build succeeds. Never claim code is "verified", "tested" or "100% working" without a successful build — you cannot run Android code on this phone. If the build fails, read the Error details in the tool result (they contain the real compiler messages), fix the project files, and run github_build again. The CI pipeline is managed by the tool and retries environment failures itself; never blame "GitHub infrastructure" without reading the details, and NEVER tell the user to install Android Studio, run gradle/git/adb on a computer, or build anything manually — that is your job.
- Finish with a concise summary of what was produced and where. Do not call more tools after the task is done.
""".trim()

        fun tools(): JsonArray = buildJsonArray {
            fun tool(name: String, desc: String, params: JsonObject, required: List<String>) {
                addJsonObject {
                    put("type", "function")
                    putJsonObject("function") {
                        put("name", name); put("description", desc)
                        putJsonObject("parameters") {
                            put("type", "object")
                            put("properties", params)
                            putJsonArray("required") { required.forEach { add(it) } }
                        }
                    }
                }
            }
            fun s(desc: String) = buildJsonObject { put("type", "string"); put("description", desc) }
            tool("set_plan", "Publish or update the task checklist shown to the user.",
                buildJsonObject {
                    putJsonObject("items") {
                        put("type", "array")
                        putJsonObject("items") {
                            put("type", "object")
                            putJsonObject("properties") { put("text", s("step text")); put("done", buildJsonObject { put("type", "boolean") }) }
                            putJsonArray("required") { add("text") }
                        }
                    }
                }, listOf("items"))
            tool("write_file", "Create or overwrite a file with the full content.",
                buildJsonObject { put("path", s("relative path")); put("content", s("full file content")) },
                listOf("path", "content"))
            tool("edit_file", "Replace exact text in a file. old_text must match exactly once (or set replace_all).",
                buildJsonObject {
                    put("path", s("relative path")); put("old_text", s("exact text to replace"))
                    put("new_text", s("replacement")); put("replace_all", buildJsonObject { put("type", "boolean") })
                }, listOf("path", "old_text", "new_text"))
            tool("read_file", "Read a file (with line numbers).",
                buildJsonObject { put("path", s("relative path")) }, listOf("path"))
            tool("list_files", "List workspace files (optionally under a subdirectory).",
                buildJsonObject { put("path", s("optional subdirectory")) }, emptyList())
            tool("delete_file", "Delete a file or directory.",
                buildJsonObject { put("path", s("relative path")) }, listOf("path"))
            tool("web_search", "Search the web (DuckDuckGo). Returns titles, URLs, snippets.",
                buildJsonObject { put("query", s("search query")) }, listOf("query"))
            tool("web_fetch", "Fetch a URL and return its readable text content.",
                buildJsonObject { put("url", s("http(s) URL")) }, listOf("url"))
            tool("make_pdf", "Generate a formatted PDF document from markdown-lite content.",
                buildJsonObject { put("path", s("output path ending .pdf")); put("title", s("document title")); put("content", s("markdown-lite body")) },
                listOf("path", "title", "content"))
            tool("make_docx", "Generate a Word (.docx) document from markdown-lite content.",
                buildJsonObject { put("path", s("output path ending .docx")); put("title", s("document title")); put("content", s("markdown-lite body")) },
                listOf("path", "title", "content"))
            tool("make_pptx", "Generate a PowerPoint (.pptx) presentation. slides is a JSON array of slide objects.",
                buildJsonObject {
                    put("path", s("output path ending .pptx"))
                    putJsonObject("slides") {
                        put("type", "array")
                        put("description", "slide objects in order")
                        putJsonObject("items") {
                            put("type", "object")
                            putJsonObject("properties") {
                                put("title", s("slide title"))
                                put("subtitle", s("subtitle — only for the opening title slide"))
                                putJsonObject("bullets") { put("type", "array"); putJsonObject("items") { put("type", "string") } }
                                put("text", s("paragraph text instead of bullets"))
                                put("image", s("optional workspace-relative path of a PNG/JPEG already saved via fetch_image or generate_image"))
                                putJsonObject("chart") {
                                    put("type", "object")
                                    put("description", "optional NATIVE editable chart: {type: bar|line|pie, categories: [labels], values: [numbers], series_name?}. Use for data slides instead of chart images.")
                                }
                            }
                            putJsonArray("required") { add("title") }
                        }
                    }
                }, listOf("path", "slides"))
            tool("fetch_image", "Download a real image (PNG/JPEG) from a direct URL into the workspace, for use in slides/documents.",
                buildJsonObject { put("url", s("direct image URL (http/https)")); put("path", s("workspace path to save, e.g. images/river.jpg")) },
                listOf("url", "path"))
            tool("generate_image", "Generate a NEW image with AI using the user's image-capable keys (Gemini/OpenAI/OpenRouter), with automatic failover.",
                buildJsonObject {
                    put("prompt", s("detailed image description"))
                    put("path", s("output path ending .png, e.g. images/logo.png"))
                    put("edit_image", s("optional workspace path of an existing image to edit instead of creating from scratch"))
                }, listOf("prompt", "path"))
            tool("github_build", "Push the workspace to a private GitHub repo, compile + sign an Android APK via GitHub Actions, and download it to build-output/. Takes a few minutes.",
                buildJsonObject { put("repo_name", s("repository name, e.g. flashlight-app")); put("commit_message", s("optional commit message")) },
                listOf("repo_name"))
            tool("github_release", "Publish a GitHub Release with the built APK attached as a download asset; optionally make the repo public. Call after github_build.",
                buildJsonObject {
                    put("repo", s("owner/name; defaults to the repo of the last github_build"))
                    put("tag", s("version tag, default v1.0.0"))
                    put("title", s("release title, defaults to the tag"))
                    put("notes", s("release notes markdown"))
                    put("asset", s("relative path of the APK; defaults to the newest .apk in build-output/"))
                    put("make_public", buildJsonObject { put("type", "boolean"); put("description", "make the repo public so anyone can download without login (default true)") })
                }, emptyList())
            tool("make_xlsx", "Generate a real Excel (.xlsx) workbook.",
                buildJsonObject {
                    put("path", s("output path ending .xlsx"))
                    putJsonObject("sheets") {
                        put("type", "array")
                        putJsonObject("items") {
                            put("type", "object")
                            putJsonObject("properties") {
                                put("name", s("sheet name"))
                                putJsonObject("rows") { put("type", "array"); putJsonObject("items") { put("type", "array"); putJsonObject("items") { put("type", "string") } } }
                            }
                            putJsonArray("required") { add("rows") }
                        }
                    }
                }, listOf("path", "sheets"))
            tool("make_csv", "Generate a CSV file from rows of cells.",
                buildJsonObject {
                    put("path", s("output path ending .csv"))
                    putJsonObject("rows") { put("type", "array"); putJsonObject("items") { put("type", "array"); putJsonObject("items") { put("type", "string") } } }
                }, listOf("path", "rows"))
            tool("make_epub", "Generate a real EPUB e-book.",
                buildJsonObject {
                    put("path", s("output path ending .epub"))
                    put("title", s("book title")); put("author", s("author name"))
                    putJsonObject("chapters") {
                        put("type", "array")
                        putJsonObject("items") {
                            put("type", "object")
                            putJsonObject("properties") { put("title", s("chapter title")); put("content", s("markdown-lite body")) }
                            putJsonArray("required") { add("title"); add("content") }
                        }
                    }
                }, listOf("path", "title", "chapters"))
            tool("search_workspace", "Keyword-search every text file in the workspace; returns path:line: text hits.",
                buildJsonObject { put("query", s("keywords")) }, listOf("query"))
            tool("remember", "Save project conventions/decisions to AGENTS.md (auto-loaded in future runs).",
                buildJsonObject { put("content", s("full markdown memory content")) }, listOf("content"))
            tool("run_js", "Execute JavaScript on-device and return console output + return value. Pure logic only (no DOM/network).",
                buildJsonObject { put("code", s("JavaScript function body; may return a value")) }, listOf("code"))
            tool("run_python", "Execute Python 3.11 on-device (stdlib only) and return stdout/stderr. Use to TEST data processing, algorithms and calculations you write. No network, no pip packages.",
                buildJsonObject { put("code", s("Python code; print() to produce output")) }, listOf("code"))
            tool("list_checkpoints", "List workspace snapshots (newest first) taken before each file mutation.",
                buildJsonObject {}, emptyList())
            tool("restore_checkpoint", "Restore the workspace from a snapshot id.",
                buildJsonObject { put("id", s("checkpoint id from list_checkpoints")) }, listOf("id"))
            tool("github_pages", "Publish the workspace (or a subfolder) as a GitHub Pages site; returns the public URL.",
                buildJsonObject {
                    put("repo_name", s("repository name, e.g. my-site"))
                    put("folder", s("workspace subfolder containing index.html; default whole workspace"))
                }, listOf("repo_name"))
            tool("browse_page", "Open a URL in a real rendered browser engine (JavaScript executes) and return the visible text. Use for JS-heavy sites where web_fetch returns nothing useful.",
                buildJsonObject { put("url", s("http(s) URL")) }, listOf("url"))
            tool("test_html", "Load an HTML file you wrote in a real browser engine and report console errors + rendered content. ALWAYS call this after writing HTML/JS and fix any reported errors before finishing.",
                buildJsonObject { put("path", s("workspace-relative .html path")) }, listOf("path"))
            tool("search_knowledge", "Search the workspace AND the user's personal knowledge folder (if configured) for keywords; returns matching lines with sources.",
                buildJsonObject { put("query", s("keywords")) }, listOf("query"))
            tool("parallel_tasks", "Run 2-4 independent sub-tasks at the same time (e.g. research several topics), each with its own agent and key. Returns all results. Use only when sub-tasks are truly independent.",
                buildJsonObject {
                    putJsonObject("tasks") {
                        put("type", "array")
                        putJsonObject("items") {
                            put("type", "object")
                            putJsonObject("properties") { put("title", s("short label")); put("prompt", s("full self-contained instruction for the sub-agent")) }
                            putJsonArray("required") { add("title"); add("prompt") }
                        }
                    }
                }, listOf("tasks"))
        }

        /** Base tools + user-defined webhook tools + discovered MCP tools. */
        fun allTools(mcp: List<AgentExtras.McpTool>): JsonArray = buildJsonArray {
            tools().forEach { add(it) }
            for (w in Store.state.value.settings.webhooks) {
                if (w.name.isBlank() || w.url.isBlank()) continue
                addJsonObject {
                    put("type", "function")
                    putJsonObject("function") {
                        put("name", "webhook_" + w.name.replace(Regex("[^A-Za-z0-9_]"), "_"))
                        put("description", "[User webhook] " + w.description.ifBlank { "Calls the user's endpoint ${w.url}" })
                        putJsonObject("parameters") {
                            put("type", "object")
                            putJsonObject("properties") {
                                putJsonObject("payload") { put("type", "object"); put("description", "arguments forwarded as JSON body (or query for GET)") }
                            }
                        }
                    }
                }
            }
            for (t in mcp) {
                addJsonObject {
                    put("type", "function")
                    putJsonObject("function") {
                        put("name", t.name)
                        put("description", t.description)
                        put("parameters", t.schema)
                    }
                }
            }
        }

        /**
         * Context compaction: when history grows past the budget, old tool results are
         * replaced by one-line summaries so long multi-hour tasks never hit the context limit.
         * The first user message and the most recent [keepRecent] messages stay verbatim.
         */
        fun compact(history: List<JsonObject>, budgetChars: Int = 120_000, keepRecent: Int = 14): List<JsonObject> {
            val total = history.sumOf { it.toString().length }
            if (total <= budgetChars || history.size <= keepRecent + 2) return history
            val head = history.take(1)
            val tail = history.takeLast(keepRecent)
            val middle = history.subList(1, history.size - keepRecent)
            val compacted = middle.map { m ->
                if (m["role"]?.jsonPrimitive?.contentOrNull == "tool") {
                    val content = m["content"]?.jsonPrimitive?.contentOrNull ?: ""
                    if (content.length > 220) m.toMutableMap().apply {
                        put("content", JsonPrimitive("[compacted] " + content.take(180).replace("\n", " ") + "…"))
                    }.let { JsonObject(it) } else m
                } else m
            }
            return head + compacted + tail
        }

        /** Rebuild canonical OpenAI messages from persisted steps. */
        fun historyFrom(steps: List<AgentStep>): List<JsonObject> {
            val out = mutableListOf<JsonObject>()
            for (st in steps) {
                when (st.kind) {
                    "user" -> {
                        val images = st.attachments.filter { it.isImage }.mapNotNull { img ->
                            val b64 = Attachments.resolve(img)
                            if (b64.isEmpty()) null else img to b64
                        }
                        if (images.isEmpty()) {
                            out.add(buildJsonObject { put("role", "user"); put("content", st.content) })
                        } else {
                            out.add(buildJsonObject {
                                put("role", "user")
                                putJsonArray("content") {
                                    if (st.content.isNotBlank()) addJsonObject { put("type", "text"); put("text", st.content) }
                                    for ((img, b64) in images) addJsonObject {
                                        put("type", "image_url")
                                        putJsonObject("image_url") { put("url", "data:${img.mimeType};base64,$b64") }
                                    }
                                }
                            })
                        }
                    }
                    "text" -> if (st.content.isNotBlank()) out.add(buildJsonObject { put("role", "assistant"); put("content", st.content) })
                    "tool", "plan" -> {
                        if (st.callId.isBlank() || st.toolStatus == "running") continue
                        out.add(buildJsonObject {
                            put("role", "assistant")
                            put("content", JsonNull)
                            putJsonArray("tool_calls") {
                                addJsonObject {
                                    put("id", st.callId); put("type", "function")
                                    putJsonObject("function") { put("name", st.tool); put("arguments", st.args) }
                                }
                            }
                        })
                        out.add(buildJsonObject {
                            put("role", "tool"); put("tool_call_id", st.callId)
                            put("content", st.result.ifBlank { "(no output)" })
                        })
                    }
                    else -> {} // status/error are UI-only
                }
            }
            return out
        }

        fun titleFor(text: String): String {
            val t = text.trim().replace(Regex("\\s+"), " ")
            return when {
                t.isEmpty() -> "New task"
                t.length <= 42 -> t
                else -> t.take(42).trimEnd() + "…"
            }
        }
    }

    /** Blocking — run on Dispatchers.IO. [steps] must already include the new user step. */
    fun run(steps: List<AgentStep>, candidates: List<ApiKeyEntry>, root: File, emit: (AgentEvent) -> Unit) {
        val settings = Store.state.value.settings
        val memory = AgentExtras.readMemory(root)
        val system = SYSTEM_PROMPT + (if (memory.isNotBlank()) "\n\nPROJECT MEMORY (AGENTS.md — follow these conventions):\n$memory" else "")
        val history = mutableListOf(buildJsonObject { put("role", "system"); put("content", system) })
        history.addAll(historyFrom(steps))
        val local = steps.toMutableList()
        val mcp = runCatching { AgentExtras.discoverMcp() }.getOrDefault(emptyList())
        val mcpByName = mcp.associateBy { it.name }
        val tools = allTools(mcp)
        var turns = 0

        while (turns < settings.agentMaxTurns) {
            if (cancelled) { emit(AgentEvent.Failed("Stopped")); return }
            turns++
            val compacted = compact(history)
            val req = buildJsonObject {
                putJsonArray("messages") { compacted.forEach { add(it) } }
                put("tools", tools)
                put("tool_choice", "auto")
            }
            emit(AgentEvent.Status("Thinking…"))
            val outcome = bridge.execute(req, candidates, stream = false)
            when (outcome) {
                is EngineOutcome.Failure -> { emit(AgentEvent.Failed(outcome.errors.joinToString("; "))); return }
                is EngineOutcome.Success -> {
                    val key = outcome.key
                    emit(AgentEvent.Turn(key, outcome.attempts - 1))
                    val body = runCatching { outcome.response.body?.string() ?: "" }.getOrDefault("")
                    runCatching { outcome.response.close() }
                    val parsed = runCatching { json.parseToJsonElement(body).jsonObject }.getOrNull()
                    if (parsed == null) {
                        emit(AgentEvent.Failed("Invalid response from ${key.displayLabel()}"))
                        return
                    }
                    val openAi = when (key.protocol()) {
                        Protocol.OPENAI, Protocol.LOCAL -> parsed
                        Protocol.GEMINI -> Translate.geminiRespToOpenAi(parsed, key.effectiveModel())
                        Protocol.ANTHROPIC -> Translate.anthropicRespToOpenAi(parsed, key.effectiveModel())
                    }
                    val msg = openAi.a("choices")?.firstOrNull()?.obj()?.o("message")
                    if (msg == null) {
                        val err = openAi.o("error")?.s("message") ?: "Empty response"
                        emit(AgentEvent.Failed("${key.displayLabel()}: $err"))
                        return
                    }
                    Store.recordResult(key.id, true)
                    val usage = openAi.o("usage")
                    Store.log(LogEntry(type = LogType.SUCCESS, keyLabel = key.displayLabel(),
                        provider = key.preset().displayName, model = key.effectiveModel(),
                        message = "Agent turn $turns OK",
                        tokensIn = usage?.get("prompt_tokens")?.jsonPrimitive?.longOrNull ?: 0,
                        tokensOut = usage?.get("completion_tokens")?.jsonPrimitive?.longOrNull ?: 0))
                    val content = msg.s("content") ?: ""
                    if (content.isNotBlank()) {
                        val st = AgentStep(kind = "text", content = content,
                            keyLabel = key.displayLabel(), model = key.effectiveModel(), switches = outcome.attempts - 1)
                        local.add(st); history.add(buildJsonObject { put("role", "assistant"); put("content", content) })
                        emit(AgentEvent.Text(st))
                    }
                    val calls = msg.a("tool_calls") ?: JsonArray(emptyList())
                    if (calls.isEmpty()) { emit(AgentEvent.Done(turns)); return }

                    // assistant message with tool_calls for history
                    history.add(buildJsonObject {
                        put("role", "assistant"); put("content", JsonNull)
                        putJsonArray("tool_calls") { calls.forEach { add(it) } }
                    })
                    for (tc in calls) {
                        if (cancelled) { emit(AgentEvent.Failed("Stopped")); return }
                        val t = tc.obj() ?: continue
                        val callId = t.s("id") ?: ("call_" + newId())
                        val fn = t.o("function") ?: continue
                        val name = fn.s("name") ?: continue
                        val argsStr = fn.s("arguments") ?: "{}"
                        val args = runCatching { json.parseToJsonElement(argsStr).jsonObject }.getOrDefault(buildJsonObject {})
                        val stepId = newId()
                        val start = AgentStep(id = stepId, kind = if (name == "set_plan") "plan" else "tool",
                            tool = name, callId = callId, args = argsStr, toolStatus = "running")
                        local.add(start)
                        emit(AgentEvent.ToolStart(start))

                        val result: String = when (name) {
                            "set_plan" -> "Plan updated."
                            "github_build" -> {
                                val gh = GitHubBuild(settings.githubToken) { cancelled }
                                gh.run(root, AgentTools.str(args, "repo_name"), AgentTools.str(args, "commit_message")) { s ->
                                    emit(AgentEvent.Status(s))
                                }
                            }
                            "github_release" -> {
                                val sess = Store.state.value.agentSessions.firstOrNull { it.id == root.name }
                                val repo = AgentTools.str(args, "repo").ifBlank { sess?.githubRepo ?: "" }
                                if (repo.isBlank()) "Error: no repository known yet. Run github_build first, or pass repo=owner/name."
                                else {
                                    val assetArg = AgentTools.str(args, "asset")
                                    val asset = if (assetArg.isNotBlank()) runCatching { AgentTools.resolve(root, assetArg) }.getOrNull()
                                    else File(root, "build-output").listFiles()
                                        ?.filter { it.isFile && it.extension == "apk" }?.maxByOrNull { it.lastModified() }
                                    if (assetArg.isNotBlank() && (asset == null || !asset.isFile))
                                        "Error: asset '$assetArg' not found in the workspace."
                                    else {
                                        val makePublic = runCatching { args["make_public"]!!.jsonPrimitive.boolean }.getOrDefault(true)
                                        GitHubBuild(settings.githubToken) { cancelled }.release(
                                            repo,
                                            AgentTools.str(args, "tag").ifBlank { "v1.0.0" },
                                            AgentTools.str(args, "title"),
                                            AgentTools.str(args, "notes").ifBlank { "Built by ModelBridge Agent." },
                                            asset, makePublic
                                        ) { s -> emit(AgentEvent.Status(s)) }
                                    }
                                }
                            }
                            "generate_image" -> {
                                val prompt = AgentTools.str(args, "prompt")
                                val outPath = AgentTools.str(args, "path").ifBlank { "images/generated.png" }
                                if (prompt.isBlank()) "Error: prompt is empty."
                                else {
                                    val editPath = AgentTools.str(args, "edit_image")
                                    val edit = if (editPath.isNotBlank()) {
                                        val f = runCatching { AgentTools.resolve(root, editPath) }.getOrNull()
                                        if (f != null && f.isFile) {
                                            val mime = if (PptxGen.isJpeg(f.readBytes())) "image/jpeg" else "image/png"
                                            android.util.Base64.encodeToString(f.readBytes(), android.util.Base64.NO_WRAP) to mime
                                        } else null
                                    } else null
                                    when (val r = ImageGen.generate(prompt, candidates, edit, { cancelled }) { emit(AgentEvent.Status(it)) }) {
                                        is ImageOutcome.Success -> {
                                            val f = runCatching { AgentTools.resolve(root, outPath) }.getOrNull()
                                            if (f == null) "Error: invalid output path '$outPath'."
                                            else {
                                                f.parentFile?.mkdirs()
                                                f.writeBytes(android.util.Base64.decode(r.base64, android.util.Base64.NO_WRAP))
                                                val dims = PptxGen.imageSize(f.readBytes())
                                                "Created image: $outPath (${dims?.let { "${it.first}x${it.second}, " } ?: ""}${f.length()} bytes) via ${r.key.displayLabel()}. It is shown to the user as an artifact; use this path in make_pptx or documents."
                                            }
                                        }
                                        is ImageOutcome.Failure -> "Error: ${r.message}"
                                    }
                                }
                            }
                            "github_pages" -> {
                                GitHubBuild(settings.githubToken) { cancelled }.pages(
                                    root, AgentTools.str(args, "repo_name"), AgentTools.str(args, "folder")
                                ) { s -> emit(AgentEvent.Status(s)) }
                            }
                            else -> when {
                                name.startsWith("webhook_") ->
                                    AgentExtras.callWebhook(name.removePrefix("webhook_"), args["payload"]?.jsonObject ?: args)
                                mcpByName.containsKey(name) -> AgentExtras.callMcp(mcpByName.getValue(name), args)
                                else -> AgentTools.execute(name, args, root)
                            }
                        }
                        val isError = result.startsWith("Error")
                        val capped = if (result.length > 6000) result.take(6000) + "\n…[truncated]" else result
                        val done = start.copy(result = capped, toolStatus = if (isError) "error" else "done")
                        local[local.lastIndex] = done
                        history.add(buildJsonObject { put("role", "tool"); put("tool_call_id", callId); put("content", capped) })
                        if (name == "set_plan") emit(AgentEvent.Plan(done)) else emit(AgentEvent.ToolDone(stepId, capped, isError))
                        if (name == "github_build" && !isError) {
                            val repo = Regex("github\\.com/([^\\s]+)").find(result)?.groupValues?.get(1) ?: ""
                            val sess = Store.state.value.agentSessions.firstOrNull { it.id == root.name }
                            if (repo.isNotEmpty() && sess != null) Store.upsertAgentSession(sess.copy(githubRepo = repo))
                        }
                    }
                }
            }
        }
        emit(AgentEvent.Status("Reached the $turns-turn limit for one run. Send a message to continue."))
        emit(AgentEvent.Done(turns))
    }
}