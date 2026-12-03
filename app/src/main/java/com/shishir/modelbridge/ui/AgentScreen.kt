package com.shishir.modelbridge.ui

import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.FileProvider
import androidx.webkit.WebViewAssetLoader
import com.shishir.modelbridge.core.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import org.json.JSONObject
import java.io.File

private val agentJson = Json { encodeDefaults = true }
private val mainHandler = Handler(Looper.getMainLooper())

private fun relTime(t: Long): String {
    val d = System.currentTimeMillis() - t
    return when {
        d < 60_000 -> "just now"
        d < 3_600_000 -> "${d / 60_000}m ago"
        d < 86_400_000 -> "${d / 3_600_000}h ago"
        else -> "${d / 86_400_000}d ago"
    }
}

private fun mimeFor(name: String): String = when (name.substringAfterLast('.').lowercase()) {
    "pdf" -> "application/pdf"
    "docx" -> "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
    "txt", "md", "kt", "java", "py", "js", "json", "xml", "csv", "yml", "yaml", "css" -> "text/plain"
    "html", "htm" -> "text/html"
    "apk" -> "application/vnd.android.package-archive"
    "png" -> "image/png"
    "jpg", "jpeg" -> "image/jpeg"
    "zip" -> "application/zip"
    else -> "*/*"
}

@Composable
fun AgentScreen(onOpenKeys: () -> Unit, onOpenSettings: () -> Unit) {
    val state by Store.state.collectAsState()
    var openId by remember { mutableStateOf<String?>(null) }
    val session = state.agentSessions.firstOrNull { it.id == openId }
    if (session == null) {
        AgentListView(onOpen = { openId = it }, onOpenKeys = onOpenKeys)
    } else {
        AgentSessionView(session, onBack = { openId = null }, onOpenKeys = onOpenKeys, onOpenSettings = onOpenSettings)
    }
}

// ---------------- session list ----------------

@Composable
private fun AgentListView(onOpen: (String) -> Unit, onOpenKeys: () -> Unit) {
    val state by Store.state.collectAsState()
    val haptic = mbHaptic()
    val context = LocalContext.current
    var deleteId by remember { mutableStateOf<String?>(null) }

    // Recover workspaces whose session metadata was lost (e.g. an old state-file failure):
    // the project files are still on disk — re-list them so they can be opened/exported again.
    LaunchedEffect(Unit) {
        val known = Store.state.value.agentSessions.map { it.id }.toSet()
        val orphans = runCatching {
            File(context.filesDir, "agent_workspaces").listFiles()
                ?.filter { it.isDirectory && it.name !in known } ?: emptyList()
        }.getOrDefault(emptyList())
        for (d in orphans) {
            Store.upsertAgentSession(
                AgentSession(
                    id = d.name,
                    title = "Recovered task (${d.name.take(8)})",
                    createdAt = d.lastModified(),
                    updatedAt = d.lastModified()
                )
            )
        }
    }

    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
            Spacer(Modifier.height(12.dp))
            Text("Agent", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
            Text("Autonomous tasks — files, documents, web research, APK builds",
                fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(12.dp))
            if (state.agentSessions.isEmpty()) {
                EmptyState(Icons.Rounded.SmartToy, "No tasks yet",
                    "Describe what you want — the agent plans, writes files, researches the web and builds it, rotating keys automatically.")
                listOf(
                    "Make a paper on Bangladesh rivers in PDF",
                    "Build a flashlight Android app and give me the APK",
                    "Create a personal portfolio website"
                ).forEach { s ->
                    OutlinedButton(
                        onClick = {
                            haptic(HapticFeedbackType.TextHandleMove)
                            val sess = AgentSession(title = AgentEngine.titleFor(s))
                            Store.upsertAgentSession(sess)
                            onOpen(sess.id)
                        },
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp)
                    ) { Text(s, fontSize = 13.sp) }
                }
            } else {
                LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp), contentPadding = PaddingValues(bottom = 96.dp)) {
                    items(state.agentSessions, key = { it.id }) { s ->
                        MbCard(Modifier.clickable { haptic(HapticFeedbackType.TextHandleMove); onOpen(s.id) }) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text(s.title, fontWeight = FontWeight.SemiBold, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Spacer(Modifier.height(3.dp))
                                    val tools = s.steps.count { it.kind == "tool" }
                                    Text("${relTime(s.updatedAt)} · $tools tool call(s)", fontSize = 11.sp,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                IconButton(onClick = { deleteId = s.id }) {
                                    Icon(Icons.Rounded.DeleteOutline, "Delete", Modifier.size(18.dp),
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                            if (s.githubRepo.isNotEmpty()) {
                                Spacer(Modifier.height(6.dp))
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Icon(Icons.Rounded.CloudDone, null, Modifier.size(13.dp), tint = Accent.green)
                                    Spacer(Modifier.width(5.dp))
                                    Text(s.githubRepo, fontSize = 11.sp, color = Accent.green, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }
                        }
                    }
                }
            }
        }
        FloatingActionButton(
            onClick = {
                haptic(HapticFeedbackType.LongPress)
                if (state.keys.none { it.enabled && it.apiKey.isNotBlank() }) {
                    Toast.makeText(context, "Add an API key first", Toast.LENGTH_SHORT).show()
                    onOpenKeys()
                } else {
                    val sess = AgentSession()
                    Store.upsertAgentSession(sess)
                    onOpen(sess.id)
                }
            },
            modifier = Modifier.align(Alignment.BottomEnd).padding(20.dp),
            shape = RoundedCornerShape(18.dp),
            containerColor = MaterialTheme.colorScheme.primary,
            contentColor = MaterialTheme.colorScheme.onPrimary
        ) { Icon(Icons.Rounded.Add, "New task") }
    }

    deleteId?.let { id ->
        val s = state.agentSessions.firstOrNull { it.id == id }
        AlertDialog(
            onDismissRequest = { deleteId = null },
            title = { Text("Delete task?") },
            text = { Text("\"${s?.title ?: ""}\" and its workspace files will be removed.") },
            confirmButton = {
                TextButton(onClick = {
                    Store.deleteAgentSession(id)
                    runCatching { File(context.filesDir, "agent_workspaces/$id").deleteRecursively() }
                    deleteId = null
                }) { Text("Delete", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { deleteId = null }) { Text("Cancel") } }
        )
    }
}

// ---------------- session view ----------------

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AgentSessionView(session: AgentSession, onBack: () -> Unit, onOpenKeys: () -> Unit, onOpenSettings: () -> Unit) {
    val context = LocalContext.current
    val haptic = mbHaptic()
    val scope = rememberCoroutineScope()
    val clip = LocalClipboardManager.current
    val state by Store.state.collectAsState()
    val dark = when (state.settings.theme) {
        "dark" -> true; "light" -> false
        else -> androidx.compose.foundation.isSystemInDarkTheme()
    }
    val root = remember(session.id) { AgentTools.workspaceRoot(context.filesDir, session.id) }

    var title by remember(session.id) { mutableStateOf(session.title) }
    var steps by remember(session.id) { mutableStateOf(session.steps.filterNot { it.kind == "status" }) }
    var input by remember(session.id) { mutableStateOf("") }
    var running by remember(session.id) { mutableStateOf(false) }
    var activeKey by remember(session.id) { mutableStateOf("") }
    var engine by remember(session.id) { mutableStateOf<AgentEngine?>(null) }
    var overflow by remember { mutableStateOf(false) }
    var modeMenu by remember { mutableStateOf(false) }
    var showRename by remember { mutableStateOf(false) }
    var showDelete by remember { mutableStateOf(false) }
    var showFiles by remember { mutableStateOf(false) }
    var viewFile by remember { mutableStateOf<File?>(null) }
    var htmlPreview by remember { mutableStateOf<String?>(null) }
    var exportFile by remember { mutableStateOf<File?>(null) }

    val webViewRef = remember { mutableStateOf<WebView?>(null) }
    var webReady by remember { mutableStateOf(false) }
    val lastRender = remember { mutableLongStateOf(0L) }
    val lastSave = remember { mutableLongStateOf(0L) }
    val assetLoader = remember {
        WebViewAssetLoader.Builder()
            .addPathHandler("/assets/", WebViewAssetLoader.AssetsPathHandler(context))
            .build()
    }

    fun render(force: Boolean = false) {
        val wv = webViewRef.value ?: return
        val now = SystemClock.elapsedRealtime()
        if (!force && now - lastRender.longValue < 200) return
        lastRender.longValue = now
        val json = agentJson.encodeToString(ListSerializer(AgentStep.serializer()), steps)
        val opts = "{\"dark\":$dark,\"running\":$running,\"pending\":$running,\"force\":$force}"
        wv.evaluateJavascript("renderAgent(${JSONObject.quote(json)}, $opts)", null)
    }

    fun save() {
        val latest = Store.state.value.agentSessions.firstOrNull { it.id == session.id } ?: session
        Store.upsertAgentSession(latest.copy(title = title, steps = steps, updatedAt = System.currentTimeMillis()))
    }

    fun openArtifact(rel: String) {
        val f = runCatching { AgentTools.resolve(root, rel) }.getOrNull()
        if (f == null || !f.exists()) { Toast.makeText(context, "File not found", Toast.LENGTH_SHORT).show(); return }
        when {
            f.name.endsWith(".apk") -> Updater.install(context, f)
            f.name.endsWith(".html") || f.name.endsWith(".htm") -> htmlPreview = f.readText()
            else -> {
                val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", f)
                val i = Intent(Intent.ACTION_VIEW).apply {
                    setDataAndType(uri, mimeFor(f.name))
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                runCatching { context.startActivity(i) }.onFailure {
                    val share = Intent(Intent.ACTION_SEND).apply {
                        type = mimeFor(f.name); putExtra(Intent.EXTRA_STREAM, uri)
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                    runCatching { context.startActivity(Intent.createChooser(share, "Open with")) }
                        .onFailure { Toast.makeText(context, "No app can open this file", Toast.LENGTH_SHORT).show() }
                }
            }
        }
    }

    val exportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("*/*")) { uri ->
        val f = exportFile
        if (uri != null && f != null) {
            runCatching {
                context.contentResolver.openOutputStream(uri)?.use { out -> f.inputStream().use { it.copyTo(out) } }
                Toast.makeText(context, "Saved", Toast.LENGTH_SHORT).show()
            }.onFailure { Toast.makeText(context, "Save failed", Toast.LENGTH_SHORT).show() }
        }
        exportFile = null
    }

    fun send() {
        val text = input.trim()
        if (text.isEmpty() || running) return
        haptic(HapticFeedbackType.LongPress)
        if (state.keys.none { it.enabled && it.apiKey.isNotBlank() }) {
            Toast.makeText(context, "Add an API key first", Toast.LENGTH_SHORT).show(); onOpenKeys(); return
        }
        val userStep = AgentStep(kind = "user", content = text)
        steps = steps + userStep
        if (title == "New task") title = AgentEngine.titleFor(text)
        input = ""
        running = true
        save()
        render(force = true)
        val candidates = if (session.mode == "key") state.keys.filter { it.id == session.keyId }
        else BridgeEngine().resolveCandidates("auto")
        val eng = AgentEngine()
        engine = eng
        val snapshot = steps
        scope.launch(Dispatchers.IO) {
            eng.run(snapshot, candidates, root) { ev ->
                scope.launch(Dispatchers.Main) {
                    when (ev) {
                        is AgentEvent.Turn -> activeKey = ev.key.displayLabel()
                        is AgentEvent.Text -> { steps = steps + ev.step; render(); save() }
                        is AgentEvent.ToolStart -> { steps = steps + ev.step; render(force = true) }
                        is AgentEvent.ToolDone -> {
                            steps = steps.map { if (it.id == ev.stepId) it.copy(result = ev.result, toolStatus = if (ev.error) "error" else "done") else it }
                            render(force = true); save()
                        }
                        is AgentEvent.Plan -> {
                            steps = steps.map { if (it.id == ev.step.id) ev.step else it }
                            render(force = true); save()
                        }
                        is AgentEvent.Status -> {
                            steps = steps.filterNot { it.kind == "status" } + AgentStep(kind = "status", content = ev.message)
                            render()
                            val now = System.currentTimeMillis()
                            if (now - lastSave.longValue > 3000) { lastSave.longValue = now; save() }
                        }
                        is AgentEvent.Done -> {
                            steps = steps.filterNot { it.kind == "status" }
                            running = false; engine = null; activeKey = ""
                            save(); render(force = true)
                        }
                        is AgentEvent.Failed -> {
                            steps = steps.filterNot { it.kind == "status" }
                            if (ev.message != "Stopped") steps = steps + AgentStep(kind = "error", content = ev.message)
                            running = false; engine = null; activeKey = ""
                            save(); render(force = true)
                        }
                    }
                }
            }
        }
    }

    Column(Modifier.fillMaxSize().imePadding()) {
        // ---- top bar ----
        Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { haptic(HapticFeedbackType.TextHandleMove); engine?.cancel(); onBack() }) {
                Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back")
            }
            Text(title, fontWeight = FontWeight.SemiBold, fontSize = 15.sp, maxLines = 1,
                overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            Box {
                IconButton(onClick = { overflow = true }) { Icon(Icons.Rounded.MoreVert, "More") }
                DropdownMenu(expanded = overflow, onDismissRequest = { overflow = false }) {
                    DropdownMenuItem(text = { Text("Workspace files", fontSize = 13.sp) },
                        leadingIcon = { Icon(Icons.Rounded.FolderOpen, null, Modifier.size(16.dp)) },
                        onClick = { overflow = false; showFiles = true })
                    DropdownMenuItem(text = { Text("Rename", fontSize = 13.sp) },
                        leadingIcon = { Icon(Icons.Rounded.Edit, null, Modifier.size(16.dp)) },
                        onClick = { overflow = false; showRename = true })
                    DropdownMenuItem(text = { Text("GitHub token (Settings)", fontSize = 13.sp) },
                        leadingIcon = { Icon(Icons.Rounded.VpnKey, null, Modifier.size(16.dp)) },
                        onClick = { overflow = false; onOpenSettings() })
                    if (session.githubRepo.isNotEmpty()) {
                        DropdownMenuItem(text = { Text("Open GitHub repo", fontSize = 13.sp) },
                            leadingIcon = { Icon(Icons.Rounded.CloudDone, null, Modifier.size(16.dp)) },
                            onClick = {
                                overflow = false
                                runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse("https://github.com/${session.githubRepo}"))) }
                            })
                    }
                    HorizontalDivider()
                    DropdownMenuItem(text = { Text("Delete task", fontSize = 13.sp, color = MaterialTheme.colorScheme.error) },
                        leadingIcon = { Icon(Icons.Rounded.DeleteOutline, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.error) },
                        onClick = { overflow = false; showDelete = true })
                }
            }
        }
        // ---- mode + live status ----
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            Box {
                AssistChip(
                    onClick = { modeMenu = true },
                    label = {
                        Text(
                            if (session.mode == "key") state.keys.find { it.id == session.keyId }?.displayLabel() ?: "Key"
                            else "Auto · failover",
                            fontSize = 12.sp
                        )
                    },
                    leadingIcon = {
                        Icon(if (session.mode == "key") Icons.Rounded.Key else Icons.Rounded.AutoAwesome, null, Modifier.size(14.dp))
                    }
                )
                DropdownMenu(expanded = modeMenu, onDismissRequest = { modeMenu = false }) {
                    DropdownMenuItem(text = { Text("Auto — all keys with failover", fontSize = 13.sp) },
                        onClick = { modeMenu = false; Store.upsertAgentSession(session.copy(mode = "auto", keyId = "", steps = steps, title = title)) })
                    val enabledKeys = state.keys.filter { it.enabled && it.apiKey.isNotBlank() }
                    if (enabledKeys.isNotEmpty()) HorizontalDivider()
                    enabledKeys.forEach { k ->
                        DropdownMenuItem(text = {
                            Column {
                                Text(k.displayLabel(), fontSize = 13.sp)
                                Text("${k.preset().displayName} · ${k.effectiveModel()}", fontSize = 10.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }, onClick = { modeMenu = false; Store.upsertAgentSession(session.copy(mode = "key", keyId = k.id, steps = steps, title = title)) })
                    }
                }
            }
            Spacer(Modifier.width(10.dp))
            AnimatedVisibility(visible = running) {
                Text("Working · $activeKey", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        Spacer(Modifier.height(4.dp))

        // ---- steps (WebView renderer) ----
        Box(Modifier.weight(1f).fillMaxWidth()) {
            AndroidView(
                factory = { ctx ->
                    WebView(ctx).apply {
                        settings.javaScriptEnabled = true
                        settings.domStorageEnabled = true
                        settings.allowFileAccess = false
                        settings.allowContentAccess = false
                        settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                        settings.setSupportZoom(false)
                        setBackgroundColor(if (dark) 0xFF09090B.toInt() else 0xFFFAFAFA.toInt())
                        addJavascriptInterface(object {
                            @android.webkit.JavascriptInterface
                            fun copy(text: String) {
                                mainHandler.post {
                                    clip.setText(AnnotatedString(text))
                                    Toast.makeText(context, "Copied", Toast.LENGTH_SHORT).show()
                                }
                            }
                            @android.webkit.JavascriptInterface
                            fun runHtml(code: String) { mainHandler.post { htmlPreview = code } }
                            @android.webkit.JavascriptInterface
                            fun openArtifact(path: String) { mainHandler.post { openArtifact(path) } }
                            @android.webkit.JavascriptInterface
                            fun installApk(path: String) { mainHandler.post { openArtifact(path) } }
                        }, "MB")
                        webViewClient = object : WebViewClient() {
                            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? =
                                assetLoader.shouldInterceptRequest(request.url)
                            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                                if (request.url.host == "appassets.androidplatform.net") return false
                                runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, request.url)) }
                                return true
                            }
                            override fun onPageFinished(view: WebView, url: String?) {
                                render(force = true)
                                webReady = true
                                mainHandler.postDelayed({ render(force = true) }, 600)
                            }
                        }
                        loadUrl("https://appassets.androidplatform.net/assets/chat/renderer.html?theme=${if (dark) "dark" else "light"}")
                        webViewRef.value = this
                    }
                },
                modifier = Modifier.fillMaxSize().alpha(if (webReady) 1f else 0f)
            )
            if (steps.isEmpty() && !running) {
                Column(Modifier.fillMaxSize().padding(horizontal = 32.dp),
                    horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                    Icon(Icons.Rounded.SmartToy, null, Modifier.size(44.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.height(14.dp))
                    Text("What should I build?", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(6.dp))
                    Text("I plan, write files, research the web, generate PDF/DOCX and build APKs — switching keys automatically when limits hit.",
                        fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                    Spacer(Modifier.height(18.dp))
                    listOf("Make a paper on Bangladesh rivers in PDF", "Build a flashlight Android app", "Create a portfolio website").forEach { s ->
                        OutlinedButton(
                            onClick = { haptic(HapticFeedbackType.TextHandleMove); input = s },
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp)
                        ) { Text(s, fontSize = 13.sp) }
                    }
                }
            }
        }

        // ---- composer ----
        Surface(
            shape = RoundedCornerShape(26.dp),
            color = MaterialTheme.colorScheme.surfaceVariant,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp)
        ) {
            Row(Modifier.padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                BasicTextField(
                    value = input, onValueChange = { input = it },
                    maxLines = 5,
                    textStyle = MaterialTheme.typography.bodyLarge.copy(color = MaterialTheme.colorScheme.onSurface),
                    cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                    modifier = Modifier.weight(1f),
                    decorationBox = { inner ->
                        Box {
                            if (input.isEmpty()) Text("Describe a task…", fontSize = 15.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            inner()
                        }
                    }
                )
                Spacer(Modifier.width(8.dp))
                if (running || input.isNotBlank()) {
                    FilledIconButton(
                        onClick = { if (running) { haptic(HapticFeedbackType.LongPress); engine?.cancel() } else send() },
                        modifier = Modifier.size(40.dp), shape = CircleShape,
                        colors = IconButtonDefaults.filledIconButtonColors(
                            containerColor = MaterialTheme.colorScheme.primary, contentColor = MaterialTheme.colorScheme.onPrimary)
                    ) {
                        Icon(if (running) Icons.Rounded.Stop else Icons.Rounded.ArrowUpward,
                            if (running) "Stop" else "Send", Modifier.size(20.dp))
                    }
                }
            }
        }
    }

    // ---- workspace files sheet ----
    if (showFiles) {
        val files = remember(showFiles, steps.size) {
            root.walkTopDown().filter { it.isFile }.map { it.relativeTo(root).path.replace('\\', '/') to it.length() }.toList().sortedBy { it.first }
        }
        ModalBottomSheet(onDismissRequest = { showFiles = false }, containerColor = MaterialTheme.colorScheme.surface) {
            Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 24.dp)) {
                Text("Workspace files", fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
                Text("${files.size} file(s) · saved on this phone", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(10.dp))
                if (files.isEmpty()) {
                    Text("No files yet — give the agent a task.", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                } else {
                    LazyColumn(Modifier.heightIn(max = 420.dp)) {
                        items(files) { (path, size) ->
                            Row(Modifier.fillMaxWidth().clickable { viewFile = File(root, path) }.padding(vertical = 9.dp),
                                verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Rounded.Description, null, Modifier.size(17.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                                Spacer(Modifier.width(10.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(path, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text("${size} bytes", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                IconButton(onClick = { openArtifact(path) }, modifier = Modifier.size(32.dp)) {
                                    Icon(Icons.Rounded.OpenInNew, "Open", Modifier.size(15.dp))
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    // ---- file viewer ----
    viewFile?.let { f ->
        val isText = remember(f) {
            val ext = f.extension.lowercase()
            ext in setOf("txt", "md", "kt", "java", "py", "js", "json", "xml", "csv", "yml", "yaml", "html", "css", "gradle", "kts", "pro", "properties")
        }
        val content = remember(f) { if (isText) runCatching { f.readText().take(100_000) }.getOrDefault("") else "" }
        Dialog(onDismissRequest = { viewFile = null }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
            Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                Column {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Rounded.Description, null, Modifier.size(18.dp).padding(start = 8.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(f.name, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, maxLines = 1,
                            overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                        IconButton(onClick = { viewFile = null }) { Icon(Icons.Rounded.Close, "Close") }
                    }
                    HorizontalDivider()
                    if (isText) {
                        Box(Modifier.weight(1f).fillMaxWidth().background(MaterialTheme.colorScheme.surface)) {
                            androidx.compose.foundation.text.selection.SelectionContainer {
                                Text(content, fontFamily = FontFamily.Monospace, fontSize = 12.sp,
                                    modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(12.dp))
                            }
                        }
                    } else {
                        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Icon(Icons.Rounded.InsertDriveFile, null, Modifier.size(40.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                                Spacer(Modifier.height(8.dp))
                                Text("${f.length()} bytes", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                    Row(Modifier.fillMaxWidth().padding(12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (isText) {
                            OutlinedButton(onClick = { clip.setText(AnnotatedString(content)); Toast.makeText(context, "Copied", Toast.LENGTH_SHORT).show() },
                                Modifier.weight(1f)) { Text("Copy", fontSize = 13.sp) }
                        }
                        OutlinedButton(onClick = { openArtifact(f.relativeTo(root).path.replace('\\', '/')) }, Modifier.weight(1f)) {
                            Text(if (f.name.endsWith(".apk")) "Install" else "Open", fontSize = 13.sp)
                        }
                        OutlinedButton(onClick = { exportFile = f; exportLauncher.launch(f.name) }, Modifier.weight(1f)) {
                            Text("Save to phone", fontSize = 13.sp)
                        }
                    }
                }
            }
        }
    }

    // ---- rename / delete ----
    if (showRename) {
        var name by remember(session.id) { mutableStateOf(title) }
        AlertDialog(
            onDismissRequest = { showRename = false },
            modifier = Modifier.imePadding(),
            properties = DialogProperties(decorFitsSystemWindows = false),
            title = { Text("Rename task") },
            text = { MbField(name, { name = it }, "Title") },
            confirmButton = { TextButton(enabled = name.isNotBlank(), onClick = { title = name.trim(); save(); showRename = false }) { Text("Save") } },
            dismissButton = { TextButton(onClick = { showRename = false }) { Text("Cancel") } }
        )
    }
    if (showDelete) {
        AlertDialog(
            onDismissRequest = { showDelete = false },
            title = { Text("Delete task?") },
            text = { Text("\"$title\" and its workspace files will be removed.") },
            confirmButton = {
                TextButton(onClick = {
                    engine?.cancel()
                    Store.deleteAgentSession(session.id)
                    runCatching { root.deleteRecursively() }
                    showDelete = false; onBack()
                }) { Text("Delete", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { showDelete = false }) { Text("Cancel") } }
        )
    }

    htmlPreview?.let { code ->
        Dialog(onDismissRequest = { htmlPreview = null }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
            Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                Column {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Rounded.Code, null, Modifier.size(18.dp).padding(start = 8.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Preview", fontWeight = FontWeight.SemiBold, fontSize = 14.sp, modifier = Modifier.weight(1f))
                        IconButton(onClick = { htmlPreview = null }) { Icon(Icons.Rounded.Close, "Close") }
                    }
                    HorizontalDivider()
                    AndroidView(factory = { ctx ->
                        WebView(ctx).apply {
                            settings.javaScriptEnabled = true
                            settings.allowFileAccess = false
                            settings.allowContentAccess = false
                            settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                            loadDataWithBaseURL(null, code, "text/html", "utf-8", null)
                        }
                    }, modifier = Modifier.weight(1f).fillMaxWidth())
                }
            }
        }
    }
}