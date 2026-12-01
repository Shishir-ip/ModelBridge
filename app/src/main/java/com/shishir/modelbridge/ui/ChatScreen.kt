package com.shishir.modelbridge.ui

import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.webkit.JavascriptInterface
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.shishir.modelbridge.core.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import org.json.JSONObject

private val chatJson = Json { ignoreUnknownKeys = true; encodeDefaults = true }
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

@Composable
fun ChatScreen(onOpenKeys: () -> Unit) {
    val state by Store.state.collectAsState()
    var openId by remember { mutableStateOf<String?>(null) }
    val session = state.chatSessions.find { it.id == openId }
    val haptic = mbHaptic()

    BackHandler(openId != null) {
        haptic(HapticFeedbackType.TextHandleMove)
        openId = null
    }

    AnimatedContent(
        targetState = session != null,
        transitionSpec = {
            (slideInHorizontally(tween(260)) { if (targetState) it / 6 else -it / 6 } + fadeIn(tween(260)))
                .togetherWith(slideOutHorizontally(tween(260)) { if (targetState) -it / 6 else it / 6 } + fadeOut(tween(200)))
        },
        label = "chatNav"
    ) { open ->
        if (open && session != null) {
            ConversationView(session, onBack = { openId = null }, onOpenKeys = onOpenKeys)
        } else {
            SessionListView(onOpen = { openId = it }, onOpenKeys = onOpenKeys)
        }
    }
}

// ================= Session list =================

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun SessionListView(onOpen: (String) -> Unit, onOpenKeys: () -> Unit) {
    val state by Store.state.collectAsState()
    val haptic = mbHaptic()
    var filterProject by remember { mutableStateOf<String?>(null) } // null = all
    var showNewProject by remember { mutableStateOf(false) }
    var manageProject by remember { mutableStateOf<ChatProject?>(null) }
    var renameSession by remember { mutableStateOf<ChatSession?>(null) }
    var moveSession by remember { mutableStateOf<ChatSession?>(null) }
    var deleteSession by remember { mutableStateOf<ChatSession?>(null) }

    val sessions = state.chatSessions
        .filter { filterProject == null || it.projectId == filterProject }
        .sortedByDescending { it.updatedAt }

    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        Spacer(Modifier.height(12.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Chat", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold,
                modifier = Modifier.weight(1f))
            IconButton(onClick = { haptic(HapticFeedbackType.TextHandleMove); showNewProject = true }) {
                Icon(Icons.Rounded.CreateNewFolder, "New project", tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Button(onClick = {
                haptic(HapticFeedbackType.LongPress)
                val s = ChatSession(projectId = filterProject ?: "")
                Store.upsertSession(s)
                onOpen(s.id)
            }, shape = RoundedCornerShape(12.dp), contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp)) {
                Icon(Icons.Rounded.Add, null, Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text("New chat", fontSize = 13.sp)
            }
        }
        Spacer(Modifier.height(8.dp))

        if (state.keys.none { it.enabled && it.apiKey.isNotBlank() }) {
            MbCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.Key, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text("Add an API key to chat", fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                        Text("Auto mode fails over between all your keys", fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    TextButton(onClick = onOpenKeys) { Text("Add", fontSize = 12.sp) }
                }
            }
            Spacer(Modifier.height(8.dp))
        }

        if (state.chatProjects.isNotEmpty()) {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                item {
                    FilterChip(selected = filterProject == null, onClick = {
                        haptic(HapticFeedbackType.TextHandleMove); filterProject = null
                    }, label = { Text("All", fontSize = 12.sp) })
                }
                items(state.chatProjects, key = { it.id }) { p ->
                    FilterChip(
                        selected = filterProject == p.id,
                        onClick = { haptic(HapticFeedbackType.TextHandleMove); filterProject = p.id },
                        label = { Text(p.name, fontSize = 12.sp, maxLines = 1) },
                        modifier = Modifier.combinedClickable(
                            onClick = { haptic(HapticFeedbackType.TextHandleMove); filterProject = p.id },
                            onLongClick = { haptic(HapticFeedbackType.LongPress); manageProject = p }
                        )
                    )
                }
            }
            Spacer(Modifier.height(8.dp))
        }

        if (sessions.isEmpty()) {
            EmptyState(Icons.Rounded.Chat, "No chats yet",
                "Start a conversation with your API keys. Auto mode keeps working even when a key hits its limit.")
        } else {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxSize()) {
                items(sessions, key = { it.id }) { s ->
                    var menu by remember { mutableStateOf(false) }
                    val project = state.chatProjects.find { it.id == s.projectId }
                    val snippet = s.messages.lastOrNull { it.content.isNotBlank() }?.content
                        ?.replace(Regex("[#*`>\\[\\]]"), "")?.replace(Regex("\\s+"), " ")?.trim() ?: "No messages yet"
                    Box {
                        MbCard(Modifier.combinedClickable(
                            onClick = { haptic(HapticFeedbackType.TextHandleMove); onOpen(s.id) },
                            onLongClick = { haptic(HapticFeedbackType.LongPress); menu = true }
                        )) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text(s.title, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, maxLines = 1,
                                        overflow = TextOverflow.Ellipsis)
                                    Spacer(Modifier.height(2.dp))
                                    Text(snippet, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Spacer(Modifier.height(6.dp))
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Text(relTime(s.updatedAt), fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        Text(" · ${s.messages.size} messages", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        if (project != null) {
                                            Spacer(Modifier.width(8.dp))
                                            Text(project.name, fontSize = 10.sp, fontWeight = FontWeight.SemiBold,
                                                color = MaterialTheme.colorScheme.onSecondaryContainer,
                                                modifier = Modifier
                                                    .background(MaterialTheme.colorScheme.secondaryContainer, RoundedCornerShape(50))
                                                    .padding(horizontal = 8.dp, vertical = 2.dp), maxLines = 1)
                                        }
                                        if (s.mode == "key") {
                                            val k = state.keys.find { it.id == s.keyId }
                                            if (k != null) {
                                                Spacer(Modifier.width(8.dp))
                                                Text(k.displayLabel(), fontSize = 10.sp, color = Accent.blue, maxLines = 1)
                                            }
                                        }
                                    }
                                }
                                Box {
                                    IconButton(onClick = { menu = true }) {
                                        Icon(Icons.Rounded.MoreVert, "More", Modifier.size(18.dp),
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                                        DropdownMenuItem(text = { Text("Rename", fontSize = 13.sp) },
                                            leadingIcon = { Icon(Icons.Rounded.Edit, null, Modifier.size(16.dp)) },
                                            onClick = { menu = false; renameSession = s })
                                        DropdownMenuItem(text = { Text("Move to project", fontSize = 13.sp) },
                                            leadingIcon = { Icon(Icons.Rounded.DriveFileMove, null, Modifier.size(16.dp)) },
                                            onClick = { menu = false; moveSession = s })
                                        DropdownMenuItem(text = { Text("Delete", fontSize = 13.sp, color = MaterialTheme.colorScheme.error) },
                                            leadingIcon = { Icon(Icons.Rounded.Delete, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.error) },
                                            onClick = { menu = false; deleteSession = s })
                                    }
                                }
                            }
                        }
                    }
                }
                item { Spacer(Modifier.height(20.dp)) }
            }
        }
    }

    if (showNewProject) {
        var name by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showNewProject = false },
            title = { Text("New project") },
            text = { MbField(name, { name = it }, "Project name", placeholder = "e.g. Website redesign") },
            confirmButton = {
                TextButton(enabled = name.isNotBlank(), onClick = {
                    val p = ChatProject(name = name.trim())
                    Store.upsertProject(p)
                    filterProject = p.id
                    showNewProject = false
                }) { Text("Create") }
            },
            dismissButton = { TextButton(onClick = { showNewProject = false }) { Text("Cancel") } }
        )
    }

    manageProject?.let { p ->
        var name by remember(p.id) { mutableStateOf(p.name) }
        AlertDialog(
            onDismissRequest = { manageProject = null },
            title = { Text("Project") },
            text = { MbField(name, { name = it }, "Project name") },
            confirmButton = {
                TextButton(enabled = name.isNotBlank(), onClick = {
                    Store.upsertProject(p.copy(name = name.trim()))
                    manageProject = null
                }) { Text("Save") }
            },
            dismissButton = {
                Row {
                    TextButton(onClick = {
                        Store.deleteProject(p.id)
                        if (filterProject == p.id) filterProject = null
                        manageProject = null
                    }) { Text("Delete", color = MaterialTheme.colorScheme.error) }
                    TextButton(onClick = { manageProject = null }) { Text("Cancel") }
                }
            }
        )
    }

    renameSession?.let { s ->
        var name by remember(s.id) { mutableStateOf(s.title) }
        AlertDialog(
            onDismissRequest = { renameSession = null },
            title = { Text("Rename chat") },
            text = { MbField(name, { name = it }, "Title") },
            confirmButton = {
                TextButton(enabled = name.isNotBlank(), onClick = {
                    Store.upsertSession(s.copy(title = name.trim()))
                    renameSession = null
                }) { Text("Save") }
            },
            dismissButton = { TextButton(onClick = { renameSession = null }) { Text("Cancel") } }
        )
    }

    moveSession?.let { s ->
        val projects = state.chatProjects
        AlertDialog(
            onDismissRequest = { moveSession = null },
            title = { Text("Move to project") },
            text = {
                Column {
                    TextButton(onClick = {
                        Store.upsertSession(s.copy(projectId = "")); moveSession = null
                    }) { Text("No project", fontSize = 13.sp) }
                    projects.forEach { p ->
                        TextButton(onClick = {
                            Store.upsertSession(s.copy(projectId = p.id)); moveSession = null
                        }) { Text(p.name, fontSize = 13.sp) }
                    }
                    if (projects.isEmpty()) Text("No projects yet — create one from the Chat header.",
                        fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            },
            confirmButton = { TextButton(onClick = { moveSession = null }) { Text("Close") } }
        )
    }

    deleteSession?.let { s ->
        AlertDialog(
            onDismissRequest = { deleteSession = null },
            title = { Text("Delete chat?") },
            text = { Text("\"${s.title}\" and its messages will be removed.") },
            confirmButton = {
                TextButton(onClick = { Store.deleteSession(s.id); deleteSession = null }) {
                    Text("Delete", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = { TextButton(onClick = { deleteSession = null }) { Text("Cancel") } }
        )
    }
}

// ================= Conversation =================

@Composable
private fun ConversationView(session: ChatSession, onBack: () -> Unit, onOpenKeys: () -> Unit) {
    val context = LocalContext.current
    val haptic = mbHaptic()
    val scope = rememberCoroutineScope()
    val clip = LocalClipboardManager.current
    val state by Store.state.collectAsState()
    val dark = when (state.settings.theme) {
        "dark" -> true
        "light" -> false
        else -> androidx.compose.foundation.isSystemInDarkTheme()
    }

    var title by remember(session.id) { mutableStateOf(session.title) }
    var messages by remember(session.id) {
        mutableStateOf(session.messages.filterNot { it.role == "assistant" && it.content.isBlank() && !it.error })
    }
    var input by remember(session.id) { mutableStateOf("") }
    var streaming by remember(session.id) { mutableStateOf(false) }
    var pending by remember(session.id) { mutableStateOf(false) }
    var activeKey by remember(session.id) { mutableStateOf("") }
    var engine by remember(session.id) { mutableStateOf<ChatEngine?>(null) }
    var htmlPreview by remember { mutableStateOf<String?>(null) }
    var showSystem by remember { mutableStateOf(false) }
    var showRename by remember { mutableStateOf(false) }
    var showMove by remember { mutableStateOf(false) }
    var showDelete by remember { mutableStateOf(false) }
    var modeMenu by remember { mutableStateOf(false) }
    var overflow by remember { mutableStateOf(false) }
    val webViewRef = remember { mutableStateOf<WebView?>(null) }
    val lastRender = remember { mutableLongStateOf(0L) }
    val lastSave = remember { mutableLongStateOf(0L) }
    val rendererHtml = remember {
        runCatching {
            val a = context.assets
            fun read(n: String) = a.open("chat/$n").bufferedReader().use { it.readText() }
            read("renderer.html")
                .replace("__MARKDOWN_IT__", read("markdown-it.min.js"))
                .replace("__HIGHLIGHT__", read("highlight.min.js"))
                .replace("__MATHJAX__", read("tex-svg.js"))
        }.getOrDefault("<html><body>Renderer failed to load</body></html>")
    }

    fun render(force: Boolean = false, final: Boolean = false) {
        val wv = webViewRef.value ?: return
        val now = SystemClock.elapsedRealtime()
        if (!force && now - lastRender.longValue < 200) return
        lastRender.longValue = now
        val json = chatJson.encodeToString(ListSerializer(ChatMessage.serializer()), messages)
        val opts = "{\"dark\":$dark,\"streaming\":${streaming && !final},\"pending\":$pending,\"force\":$force}"
        wv.evaluateJavascript("renderChat(${JSONObject.quote(json)}, $opts)", null)
    }

    fun saveSession() {
        Store.upsertSession(session.copy(title = title, messages = messages, updatedAt = System.currentTimeMillis()))
    }

    fun updateLast(content: String) {
        val last = messages.lastOrNull() ?: return
        if (last.role != "assistant") return
        messages = messages.dropLast(1) + last.copy(content = content)
    }

    fun finalize(text: String, key: ApiKeyEntry?, switches: Int, error: Boolean) {
        val last = messages.lastOrNull()
        if (last != null && last.role == "assistant") {
            messages = if (text.isEmpty() && !error) messages.dropLast(1)
            else messages.dropLast(1) + last.copy(
                content = text, keyLabel = key?.displayLabel() ?: "",
                provider = key?.preset()?.displayName ?: "", model = key?.effectiveModel() ?: "",
                switches = switches, error = error
            )
        }
        streaming = false; pending = false; engine = null; activeKey = ""
        saveSession()
        render(force = true, final = true)
    }

    fun startStream(history: List<ChatMessage>) {
        streaming = true; pending = true
        saveSession()
        render(force = true)
        val candidates = if (session.mode == "key") state.keys.filter { it.id == session.keyId }
        else BridgeEngine().resolveCandidates("auto")
        val eng = ChatEngine()
        engine = eng
        val acc = StringBuilder()
        scope.launch(Dispatchers.IO) {
            eng.stream(history, session.systemPrompt, candidates) { ev ->
                when (ev) {
                    is ChatEvent.Delta -> synchronized(acc) { acc.append(ev.text) }
                    is ChatEvent.Restart -> synchronized(acc) { acc.setLength(0) }
                    else -> {}
                }
                scope.launch(Dispatchers.Main) {
                    when (ev) {
                        is ChatEvent.KeyUsed -> activeKey = ev.key.displayLabel()
                        is ChatEvent.Delta -> {
                            pending = false
                            updateLast(synchronized(acc) { acc.toString() })
                            render()
                            val now = System.currentTimeMillis()
                            if (now - lastSave.longValue > 2500) {
                                lastSave.longValue = now
                                saveSession()
                            }
                        }
                        is ChatEvent.Restart -> {
                            pending = true
                            updateLast("")
                            render(force = true)
                        }
                        is ChatEvent.Done -> finalize(ev.text, ev.key, ev.switches, error = false)
                        is ChatEvent.Failed ->
                            if (ev.message == "Stopped") finalize("", null, 0, error = false)
                            else finalize(ev.message, null, 0, error = true)
                    }
                }
            }
        }
    }

    fun send() {
        val text = input.trim()
        if (text.isEmpty() || streaming) return
        haptic(HapticFeedbackType.LongPress)
        val userMsg = ChatMessage(role = "user", content = text)
        val history = messages + userMsg
        if (title == "New chat") title = ChatEngine.titleFor(text)
        messages = history + ChatMessage(role = "assistant")
        input = ""
        startStream(history)
    }

    fun regenerate() {
        if (streaming) return
        val last = messages.lastOrNull() ?: return
        if (last.role != "assistant") return
        haptic(HapticFeedbackType.LongPress)
        val history = messages.dropLast(1)
        messages = history + ChatMessage(role = "assistant")
        startStream(history)
    }

    DisposableEffect(session.id) {
        onDispose {
            engine?.cancel()
            webViewRef.value?.destroy()
        }
    }

    LaunchedEffect(dark) { render(force = true, final = !streaming) }

    Column(Modifier.fillMaxSize()) {
        // ---- top bar ----
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { haptic(HapticFeedbackType.TextHandleMove); onBack() }) {
                Icon(Icons.Rounded.ArrowBack, "Back")
            }
            Column(Modifier.weight(1f).clickable { showRename = true }) {
                Text(title, fontWeight = FontWeight.SemiBold, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                val proj = state.chatProjects.find { it.id == session.projectId }
                Text(
                    buildString {
                        append("${messages.size} messages")
                        if (proj != null) append(" · ${proj.name}")
                    },
                    fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1
                )
            }
            Box {
                IconButton(onClick = { overflow = true }) { Icon(Icons.Rounded.MoreVert, "More") }
                DropdownMenu(expanded = overflow, onDismissRequest = { overflow = false }) {
                    DropdownMenuItem(text = { Text("System prompt", fontSize = 13.sp) },
                        leadingIcon = { Icon(Icons.Rounded.Psychology, null, Modifier.size(16.dp)) },
                        onClick = { overflow = false; showSystem = true })
                    DropdownMenuItem(text = { Text("Rename", fontSize = 13.sp) },
                        leadingIcon = { Icon(Icons.Rounded.Edit, null, Modifier.size(16.dp)) },
                        onClick = { overflow = false; showRename = true })
                    DropdownMenuItem(text = { Text("Move to project", fontSize = 13.sp) },
                        leadingIcon = { Icon(Icons.Rounded.DriveFileMove, null, Modifier.size(16.dp)) },
                        onClick = { overflow = false; showMove = true })
                    DropdownMenuItem(text = { Text("Delete chat", fontSize = 13.sp, color = MaterialTheme.colorScheme.error) },
                        leadingIcon = { Icon(Icons.Rounded.Delete, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.error) },
                        onClick = { overflow = false; showDelete = true })
                }
            }
        }

        // ---- mode selector ----
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            Box {
                AssistChip(
                    onClick = { if (!streaming) { haptic(HapticFeedbackType.TextHandleMove); modeMenu = true } },
                    label = {
                        Text(
                            if (session.mode == "key") state.keys.find { it.id == session.keyId }?.displayLabel() ?: "Pick a key"
                            else "Auto · failover",
                            fontSize = 12.sp
                        )
                    },
                    leadingIcon = {
                        Icon(if (session.mode == "key") Icons.Rounded.Key else Icons.Rounded.AutoAwesome, null, Modifier.size(14.dp))
                    }
                )
                DropdownMenu(expanded = modeMenu, onDismissRequest = { modeMenu = false }) {
                    DropdownMenuItem(text = { Text("Auto — use all keys with failover", fontSize = 13.sp) },
                        onClick = {
                            modeMenu = false
                            Store.upsertSession(session.copy(mode = "auto", keyId = "", messages = messages, title = title))
                        })
                    val enabledKeys = state.keys.filter { it.enabled && it.apiKey.isNotBlank() }
                    if (enabledKeys.isNotEmpty()) HorizontalDivider()
                    enabledKeys.forEach { k ->
                        DropdownMenuItem(text = {
                            Column {
                                Text(k.displayLabel(), fontSize = 13.sp)
                                Text("${k.preset().displayName} · ${k.effectiveModel()}", fontSize = 10.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }, onClick = {
                            modeMenu = false
                            Store.upsertSession(session.copy(mode = "key", keyId = k.id, messages = messages, title = title))
                        })
                    }
                }
            }
            Spacer(Modifier.width(10.dp))
            AnimatedVisibility(visible = streaming) {
                Text(if (pending) "Waiting for $activeKey…" else "Streaming · $activeKey",
                    fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1,
                    overflow = TextOverflow.Ellipsis)
            }
        }
        Spacer(Modifier.height(6.dp))

        // ---- messages ----
        AndroidView(
            factory = { ctx ->
                WebView(ctx).apply {
                    settings.javaScriptEnabled = true
                    settings.domStorageEnabled = true
                    settings.allowFileAccess = false
                    settings.allowContentAccess = false
                    settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                    settings.setSupportZoom(false)
                    setBackgroundColor(android.graphics.Color.TRANSPARENT)
                    addJavascriptInterface(object {
                        @JavascriptInterface
                        fun copy(text: String) {
                            mainHandler.post {
                                clip.setText(AnnotatedString(text))
                                Toast.makeText(context, "Copied", Toast.LENGTH_SHORT).show()
                            }
                        }
                        @JavascriptInterface
                        fun runHtml(code: String) {
                            mainHandler.post { htmlPreview = code }
                        }
                    }, "MB")
                    webViewClient = object : WebViewClient() {
                        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                            runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, request.url)) }
                            return true
                        }
                        override fun onPageFinished(view: WebView, url: String?) {
                            render(force = true, final = true)
                        }
                    }
                    loadDataWithBaseURL(null, rendererHtml, "text/html", "utf-8", null)
                    webViewRef.value = this
                }
            },
            modifier = Modifier.weight(1f).fillMaxWidth()
        )

        // ---- regenerate ----
        AnimatedVisibility(visible = !streaming && messages.lastOrNull()?.role == "assistant") {
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), horizontalArrangement = Arrangement.Center) {
                TextButton(onClick = { regenerate() }, contentPadding = PaddingValues(horizontal = 12.dp, vertical = 2.dp)) {
                    Icon(Icons.Rounded.Refresh, null, Modifier.size(14.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Regenerate", fontSize = 12.sp)
                }
            }
        }

        // ---- input ----
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.Bottom
        ) {
            OutlinedTextField(
                value = input, onValueChange = { input = it },
                placeholder = { Text("Message…", fontSize = 14.sp) },
                maxLines = 5, shape = FieldShape,
                textStyle = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.weight(1f)
            )
            Spacer(Modifier.width(8.dp))
            FilledIconButton(
                onClick = {
                    if (streaming) { haptic(HapticFeedbackType.LongPress); engine?.cancel() }
                    else send()
                },
                enabled = streaming || input.isNotBlank(),
                modifier = Modifier.size(48.dp), shape = RoundedCornerShape(14.dp)
            ) {
                Icon(if (streaming) Icons.Rounded.Stop else Icons.Rounded.Send,
                    if (streaming) "Stop" else "Send", Modifier.size(20.dp))
            }
        }
    }

    // ---- dialogs ----
    if (showSystem) {
        var prompt by remember(session.id) { mutableStateOf(session.systemPrompt) }
        AlertDialog(
            onDismissRequest = { showSystem = false },
            title = { Text("System prompt") },
            text = {
                Column {
                    Text("Sets the assistant's behavior for this chat.", fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.height(8.dp))
                    MbField(prompt, { prompt = it }, "System prompt", singleLine = false,
                        placeholder = "You are a helpful coding assistant…")
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    Store.upsertSession(session.copy(systemPrompt = prompt, messages = messages, title = title))
                    showSystem = false
                }) { Text("Save") }
            },
            dismissButton = { TextButton(onClick = { showSystem = false }) { Text("Cancel") } }
        )
    }

    if (showRename) {
        var name by remember(session.id) { mutableStateOf(title) }
        AlertDialog(
            onDismissRequest = { showRename = false },
            title = { Text("Rename chat") },
            text = { MbField(name, { name = it }, "Title") },
            confirmButton = {
                TextButton(enabled = name.isNotBlank(), onClick = {
                    title = name.trim(); saveSession(); showRename = false
                }) { Text("Save") }
            },
            dismissButton = { TextButton(onClick = { showRename = false }) { Text("Cancel") } }
        )
    }

    if (showMove) {
        AlertDialog(
            onDismissRequest = { showMove = false },
            title = { Text("Move to project") },
            text = {
                Column {
                    TextButton(onClick = {
                        Store.upsertSession(session.copy(projectId = "", messages = messages, title = title)); showMove = false
                    }) { Text("No project", fontSize = 13.sp) }
                    state.chatProjects.forEach { p ->
                        TextButton(onClick = {
                            Store.upsertSession(session.copy(projectId = p.id, messages = messages, title = title)); showMove = false
                        }) { Text(p.name, fontSize = 13.sp) }
                    }
                    if (state.chatProjects.isEmpty()) Text("No projects yet — create one from the Chat header.",
                        fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            },
            confirmButton = { TextButton(onClick = { showMove = false }) { Text("Close") } }
        )
    }

    if (showDelete) {
        AlertDialog(
            onDismissRequest = { showDelete = false },
            title = { Text("Delete chat?") },
            text = { Text("\"$title\" and its messages will be removed.") },
            confirmButton = {
                TextButton(onClick = {
                    engine?.cancel()
                    Store.deleteSession(session.id)
                    showDelete = false
                    onBack()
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
                        Text("HTML preview", fontWeight = FontWeight.SemiBold, fontSize = 14.sp, modifier = Modifier.weight(1f))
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