package com.shishir.modelbridge.ui

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.OpenableColumns
import android.util.Base64
import android.webkit.JavascriptInterface
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.transformable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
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
import androidx.webkit.WebViewAssetLoader
import com.shishir.modelbridge.core.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import org.json.JSONObject
import java.io.ByteArrayOutputStream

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

@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
fun ChatScreen(onOpenKeys: () -> Unit) {
    val state by Store.state.collectAsState()
    var openId by remember { mutableStateOf<String?>(null) }
    val session = state.chatSessions.find { it.id == openId }
    val haptic = mbHaptic()

    // Predictive back (#10): the conversation scales/shifts with the gesture progress,
    // committing to the list on release and snapping back if the gesture is cancelled.
    var backProgress by remember { mutableFloatStateOf(0f) }
    androidx.activity.compose.PredictiveBackHandler(openId != null) { progress ->
        try {
            progress.collect { backProgress = it.progress }
            haptic(HapticFeedbackType.TextHandleMove)
            openId = null
            backProgress = 0f
        } catch (e: kotlinx.coroutines.CancellationException) {
            backProgress = 0f
        }
    }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val wide = maxWidth >= 840.dp
        if (wide && session != null) {
            Row(Modifier.fillMaxSize()) {
                Box(Modifier.weight(0.36f).fillMaxHeight()) {
                    SessionListView(onOpen = { openId = it }, onOpenKeys = onOpenKeys)
                }
                VerticalDivider()
                Box(Modifier.weight(0.64f).fillMaxHeight()) {
                    ConversationView(session, onBack = { openId = null }, onOpenKeys = onOpenKeys)
                }
            }
        } else {
            androidx.compose.animation.SharedTransitionLayout {
                val sts = this@SharedTransitionLayout
                AnimatedContent(
                    targetState = session != null,
                    transitionSpec = {
                        (slideInHorizontally(mbSpring()) { if (targetState) it / 6 else -it / 6 } + fadeIn(mbSpring()))
                            .togetherWith(slideOutHorizontally(mbSpring()) { if (targetState) -it / 6 else it / 6 } + fadeOut(tween(140)))
                    },
                    label = "chatNav"
                ) { open ->
                    if (open && session != null) {
                        ConversationView(session, onBack = { openId = null }, onOpenKeys = onOpenKeys,
                            backProgress = backProgress, sharedTitleKey = "chat-title-${session.id}",
                            sharedTransitionScope = sts, sharedScope = this@AnimatedContent)
                    } else {
                        SessionListView(onOpen = { openId = it }, onOpenKeys = onOpenKeys,
                            sharedTransitionScope = sts, sharedScope = this@AnimatedContent)
                    }
                }
            }
        }
    }
}

// ================= Session list =================

@OptIn(ExperimentalFoundationApi::class, ExperimentalSharedTransitionApi::class)
@Composable
private fun SessionListView(
    onOpen: (String) -> Unit,
    onOpenKeys: () -> Unit,
    sharedTransitionScope: androidx.compose.animation.SharedTransitionScope? = null,
    sharedScope: androidx.compose.animation.AnimatedVisibilityScope? = null
) {
    val state by Store.state.collectAsState()
    val haptic = mbHaptic()
    var filterProject by remember { mutableStateOf<String?>(null) }
    var showNewProject by remember { mutableStateOf(false) }
    var manageProject by remember { mutableStateOf<ChatProject?>(null) }
    var renameSession by remember { mutableStateOf<ChatSession?>(null) }
    var moveSession by remember { mutableStateOf<ChatSession?>(null) }
    var deleteSession by remember { mutableStateOf<ChatSession?>(null) }
    var query by remember { mutableStateOf("") }
    val listState = androidx.compose.foundation.lazy.rememberLazyListState()
    val collapsed by remember { derivedStateOf { listState.firstVisibleItemIndex > 0 || listState.firstVisibleItemScrollOffset > 8 } }

    val sessions = state.chatSessions
        .filter { filterProject == null || it.projectId == filterProject }
        .filter { q ->
            query.isBlank() || q.title.contains(query, true) ||
                q.messages.any { it.content.contains(query, true) }
        }
        .sortedByDescending { it.updatedAt }

    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        Spacer(Modifier.height(12.dp))
        MbCollapsingHeader("Chat", "Your conversations", collapsed, actions = {
            Row(verticalAlignment = Alignment.CenterVertically) {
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
        })
        Spacer(Modifier.height(8.dp))
        MbField(query, { query = it }, "Search chats", placeholder = "Title or message text…",
            trailing = if (query.isNotEmpty()) ({
                IconButton(onClick = { query = "" }) { Icon(Icons.Rounded.Close, "Clear", Modifier.size(16.dp)) }
            }) else null)
        Spacer(Modifier.height(8.dp))

        if (!Store.hasUsableKey(state)) {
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
            LazyColumn(state = listState, verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxSize()) {
                items(sessions, key = { it.id }) { s ->
                    var menu by remember { mutableStateOf(false) }
                    val project = state.chatProjects.find { it.id == s.projectId }
                    val snippet = s.messages.lastOrNull { it.content.isNotBlank() }?.content
                        ?.replace(Regex("[#*`>\\[\\]]"), "")?.replace(Regex("\\s+"), " ")?.trim() ?: "No messages yet"
                    MbCard(Modifier
                        .animateItem(fadeInSpec = tween(240), fadeOutSpec = tween(180), placementSpec = mbSpring())
                        .mbPress(haptic, onClick = { onOpen(s.id) }, onLongClick = { menu = true })
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(s.title, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = if (sharedTransitionScope != null && sharedScope != null)
                                        with(sharedTransitionScope) { Modifier.sharedElement(rememberSharedContentState(key = "chat-title-${s.id}"), sharedScope) }
                                    else Modifier)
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
                item { Spacer(Modifier.height(20.dp)) }
            }
        }
    }

    if (showNewProject) {
        var name by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showNewProject = false },
            modifier = Modifier.imePadding(),
            properties = DialogProperties(decorFitsSystemWindows = false),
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
            modifier = Modifier.imePadding(),
            properties = DialogProperties(decorFitsSystemWindows = false),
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
            modifier = Modifier.imePadding(),
            properties = DialogProperties(decorFitsSystemWindows = false),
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

@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
private fun ConversationView(
    session: ChatSession,
    onBack: () -> Unit,
    onOpenKeys: () -> Unit,
    backProgress: Float = 0f,
    sharedTitleKey: String? = null,
    sharedTransitionScope: androidx.compose.animation.SharedTransitionScope? = null,
    sharedScope: androidx.compose.animation.AnimatedVisibilityScope? = null
) {
    val context = LocalContext.current
    val haptic = mbHaptic()
    val mbHaptics = rememberMbHaptics()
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
        mutableStateOf(session.messages.filterNot { it.role == "assistant" && it.content.isBlank() && !it.error && it.attachments.isEmpty() })
    }
    var input by remember(session.id) { mutableStateOf("") }
    var streaming by remember(session.id) { mutableStateOf(false) }
    var pending by remember(session.id) { mutableStateOf(false) }
    var activeKey by remember(session.id) { mutableStateOf("") }
    var webNote by remember(session.id) { mutableStateOf("") }
    var engine by remember(session.id) { mutableStateOf<ChatEngine?>(null) }
    var htmlPreview by remember { mutableStateOf<String?>(null) }
    var showSystem by remember { mutableStateOf(false) }
    var showRename by remember { mutableStateOf(false) }
    var showMove by remember { mutableStateOf(false) }
    var showDelete by remember { mutableStateOf(false) }
    var modeMenu by remember { mutableStateOf(false) }
    var overflow by remember { mutableStateOf(false) }
    var pendingAtt by remember(session.id) { mutableStateOf<List<PendingAtt>>(emptyList()) }
    var imageMode by remember(session.id) { mutableStateOf(false) }
    var editingId by remember(session.id) { mutableStateOf<String?>(null) }
    var lightbox by remember { mutableStateOf<String?>(null) }
    var showBranches by remember { mutableStateOf(false) }
    var exportFile by remember { mutableStateOf<java.io.File?>(null) }

    // share-sheet intake: text becomes the prompt, images become attachments
    LaunchedEffect(Unit) {
        UiNav.sharedText.value?.let { t -> input = t; UiNav.sharedText.value = null }
        val imgs = UiNav.sharedImages.value
        if (imgs.isNotEmpty()) {
            UiNav.sharedImages.value = emptyList()
            pendingAtt = (pendingAtt + imgs.mapNotNull { p ->
                val f = java.io.File(p)
                if (!f.isFile) null else runCatching {
                    PendingAtt(f.name, "image/jpeg", true, Base64.encodeToString(f.readBytes(), Base64.NO_WRAP))
                }.getOrNull()
            }).takeLast(4)
        }
    }

    val exportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/markdown")) { uri ->
        val f = exportFile
        if (uri != null && f != null) {
            runCatching {
                context.contentResolver.openOutputStream(uri)?.use { out -> f.inputStream().use { it.copyTo(out) } }
                Toast.makeText(context, "Saved", Toast.LENGTH_SHORT).show()
            }.onFailure { Toast.makeText(context, "Save failed", Toast.LENGTH_SHORT).show() }
        }
        exportFile = null
    }

    fun exportMarkdown() {
        val sb = StringBuilder("# $title\n\n")
        for (m in messages) {
            sb.append(if (m.role == "user") "## You\n\n" else "## ModelBridge (${m.keyLabel.ifBlank { "assistant" }})\n\n")
            sb.append(m.content).append("\n\n")
        }
        val out = java.io.File(context.cacheDir, "chat-${session.id.take(8)}.md")
        runCatching { out.writeText(sb.toString()) }
            .onSuccess { exportFile = out; exportLauncher.launch("$title.md") }
            .onFailure { Toast.makeText(context, "Export failed", Toast.LENGTH_SHORT).show() }
    }

    fun editMessage(id: String) {
        val m = messages.firstOrNull { it.id == id && it.role == "user" } ?: return
        editingId = id
        input = m.content
        Toast.makeText(context, "Editing — send to create a new branch", Toast.LENGTH_SHORT).show()
    }

    fun speak(id: String, text: String) {
        if (Tts.speakingId == id) Tts.stop() else Tts.speak(id, text)
    }

    // ---- voice ----
    var voiceMode by remember(session.id) { mutableIntStateOf(0) }   // 0 idle · 1 listening · 2 transcribing
    var voicePartial by remember(session.id) { mutableStateOf("") }
    var voiceSendAfter by remember(session.id) { mutableStateOf(false) }
    var rmsHistory by remember(session.id) { mutableStateOf(List(30) { 0f }) }
    val typer = remember { VoiceTyper(context) }

    val webViewRef = remember { mutableStateOf<WebView?>(null) }
    var webReady by remember { mutableStateOf(false) }
    val lastRender = remember { mutableLongStateOf(0L) }
    val lastSave = remember { mutableLongStateOf(0L) }
    val attCache = remember(session.id) { HashMap<String, String>() }
    val assetLoader = remember {
        WebViewAssetLoader.Builder()
            .addPathHandler("/assets/", WebViewAssetLoader.AssetsPathHandler(context))
            .build()
    }

    fun render(force: Boolean = false, final: Boolean = false) {
        val wv = webViewRef.value ?: return
        val now = SystemClock.elapsedRealtime()
        if (!force && now - lastRender.longValue < 200) return
        lastRender.longValue = now
        // resolve disk-backed images for display (cached per file path)
        val display = messages.map { m ->
            if (m.attachments.none { it.isImage && it.filePath.isNotEmpty() }) m
            else m.copy(attachments = m.attachments.map { a ->
                if (a.isImage && a.filePath.isNotEmpty()) a.copy(data = attCache.getOrPut(a.filePath) { Attachments.resolve(a) })
                else a
            })
        }
        val json = chatJson.encodeToString(ListSerializer(ChatMessage.serializer()), display)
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
        streaming = false; pending = false; engine = null; activeKey = ""; webNote = ""
        // haptic choreography (#17): error buzz, double-tap on a key switch, light tick otherwise
        when {
            error -> mbHaptics.error()
            switches > 0 -> mbHaptics.doubleTap()
            text.isNotEmpty() -> mbHaptics.tick()
        }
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
            eng.stream(history, session.systemPrompt, candidates, webSearch = session.webSearch) { ev ->
                when (ev) {
                    is ChatEvent.Delta -> synchronized(acc) { acc.append(ev.text) }
                    is ChatEvent.Restart -> synchronized(acc) { acc.setLength(0) }
                    else -> {}
                }
                scope.launch(Dispatchers.Main) {
                    when (ev) {
                        is ChatEvent.KeyUsed -> activeKey = ev.key.displayLabel()
                        is ChatEvent.WebStatus -> webNote = ev.text
                        is ChatEvent.Delta -> {
                            pending = false
                            webNote = ""
                            val t = synchronized(acc) { acc.toString() }
                            updateLast(t)
                            webViewRef.value?.evaluateJavascript("streamUpdate(${JSONObject.quote(t)})", null)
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

    /** Image generation with failover; messages must already end with an empty assistant placeholder. */
    fun runImage(prompt: String, edit: Pair<String, String>?) {
        streaming = true; pending = true
        saveSession()
        render(force = true)
        val candidates = if (session.mode == "key") state.keys.filter { it.id == session.keyId }
        else BridgeEngine().resolveCandidates("auto")
        scope.launch(Dispatchers.IO) {
            val outcome = ImageGen.generate(prompt, candidates, edit) { s ->
                scope.launch(Dispatchers.Main) { updateLast(s); render() }
            }
            scope.launch(Dispatchers.Main) {
                when (outcome) {
                    is ImageOutcome.Success -> {
                        val path = Attachments.saveBase64(context, outcome.base64)
                        val last = messages.lastOrNull()
                        if (last != null && last.role == "assistant") {
                            val att = ChatAttachment("generated-image", outcome.mimeType,
                                if (path != null) "" else outcome.base64, true, path ?: "")
                            messages = messages.dropLast(1) + last.copy(
                                content = outcome.text.ifBlank { "Here's your image." },
                                attachments = listOf(att),
                                keyLabel = outcome.key.displayLabel(), provider = outcome.key.preset().displayName,
                                model = ImageGen.modelFor(outcome.key), switches = outcome.switches,
                                imagePrompt = prompt)
                        }
                        streaming = false; pending = false; activeKey = ""
                        saveSession(); render(force = true, final = true)
                    }
                    is ImageOutcome.Failure ->
                        if (outcome.message == "Stopped") finalize("", null, 0, error = false)
                        else finalize(outcome.message, null, 0, error = true)
                }
            }
        }
    }

    fun send(overrideText: String? = null) {
        val text = (overrideText ?: input).trim()
        if ((text.isEmpty() && pendingAtt.isEmpty()) || streaming) return
        haptic(HapticFeedbackType.LongPress)
        // route to image generation: explicit image mode, a pinned image model, or a clear image request in auto mode
        val pinned = if (session.mode == "key") state.keys.find { it.id == session.keyId } else null
        val useImage = text.isNotEmpty() && (imageMode ||
            (pinned != null && ImageGen.isImageModel(pinned)) ||
            (pinned == null && ImageGen.isImageRequest(text)))
        if (useImage) {
            val atts = mutableListOf<ChatAttachment>()
            var edit: Pair<String, String>? = null
            for (p in pendingAtt) if (p.isImage) {
                val path = Attachments.saveBase64(context, p.payload)
                atts.add(ChatAttachment(p.name, p.mimeType, if (path != null) "" else p.payload, true, path ?: ""))
                if (edit == null) edit = p.payload to p.mimeType
            }
            val history = messages + ChatMessage(role = "user", content = text, attachments = atts)
            if (title == "New chat") title = ChatEngine.titleFor(text)
            messages = history + ChatMessage(role = "assistant")
            input = ""; pendingAtt = emptyList(); imageMode = false
            runImage(text, edit)
            return
        }
        var content = text
        val atts = mutableListOf<ChatAttachment>()
        for (p in pendingAtt) {
            if (p.isImage) {
                // store the image on disk, not inside the state JSON (keeps the state file small)
                val path = Attachments.saveBase64(context, p.payload)
                atts.add(ChatAttachment(p.name, p.mimeType, if (path != null) "" else p.payload, true, path ?: ""))
            }
            else {
                content += "\n\n[Attached file: ${p.name}]\n```\n${p.payload}\n```"
                atts.add(ChatAttachment(p.name, p.mimeType, "", false))
            }
        }
        val userMsg = ChatMessage(role = "user", content = content, attachments = atts)
        // editing a sent message: keep the old tail as a switchable branch, then truncate
        val editIdx = editingId?.let { id -> messages.indexOfFirst { it.id == id } } ?: -1
        var base = messages
        if (editIdx >= 0) {
            val snap = BranchSnap(
                label = "Edit " + java.text.SimpleDateFormat("HH:mm", java.util.Locale.US).format(java.util.Date()),
                fromIndex = editIdx, messages = messages.drop(editIdx)
            )
            Store.upsertSession(session.copy(branches = (session.branches + snap).takeLast(6)))
            base = messages.take(editIdx)
            editingId = null
        }
        val history = base + userMsg
        if (title == "New chat") title = ChatEngine.titleFor(text.ifEmpty { pendingAtt.first().name })
        messages = history + ChatMessage(role = "assistant")
        input = ""
        pendingAtt = emptyList()
        startStream(history)
    }

    fun regenerate() {
        if (streaming) return
        val last = messages.lastOrNull() ?: return
        if (last.role != "assistant") return
        haptic(HapticFeedbackType.LongPress)
        if (last.imagePrompt.isNotEmpty()) {
            messages = messages.dropLast(1) + ChatMessage(role = "assistant")
            runImage(last.imagePrompt, null)
            return
        }
        val history = messages.dropLast(1)
        messages = history + ChatMessage(role = "assistant")
        startStream(history)
    }

    // ---- voice control ----
    fun startVoice(sendAfter: Boolean) {
        voiceSendAfter = sendAfter
        voicePartial = ""
        rmsHistory = List(30) { 0f }
        voiceMode = 1
        val ok = typer.start(
            onRms = { v -> rmsHistory = rmsHistory.drop(1) + v },
            onPartial = { voicePartial = it },
            onFinal = { text ->
                voiceMode = 0
                if (text.isNotBlank()) {
                    if (voiceSendAfter) send(text)
                    else input = if (input.isBlank()) text else "$input $text"
                } else if (voiceSendAfter) {
                    Toast.makeText(context, "Nothing transcribed", Toast.LENGTH_SHORT).show()
                }
            },
            onError = { msg ->
                voiceMode = 0
                Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
            }
        )
        if (!ok) voiceMode = 0
    }

    val micPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) startVoice(false)
        else Toast.makeText(context, "Microphone permission is needed for voice typing", Toast.LENGTH_LONG).show()
    }

    fun onMicTap() {
        haptic(HapticFeedbackType.LongPress)
        if (!typer.available()) {
            Toast.makeText(context, "Speech recognition is not available on this device", Toast.LENGTH_LONG).show()
            return
        }
        if (androidx.core.content.ContextCompat.checkSelfPermission(context, android.Manifest.permission.RECORD_AUDIO)
            == android.content.pm.PackageManager.PERMISSION_GRANTED) startVoice(false)
        else micPermission.launch(android.Manifest.permission.RECORD_AUDIO)
    }

    // smooth decay of the visualizer bars between real amplitude samples
    LaunchedEffect(voiceMode) {
        while (voiceMode == 1) {
            delay(70)
            rmsHistory = rmsHistory.map { it * 0.88f }
        }
    }

    // ---- attachment pickers ----
    fun addAttachment(uri: Uri?) {
        if (uri == null) return
        scope.launch(Dispatchers.IO) {
            val att = loadPendingAtt(context, uri)
            withContext(Dispatchers.Main) {
                if (att == null) Toast.makeText(context, "Unsupported file — use images or text-based files", Toast.LENGTH_SHORT).show()
                else if (pendingAtt.size >= 4) Toast.makeText(context, "Maximum 4 attachments per message", Toast.LENGTH_SHORT).show()
                else pendingAtt = pendingAtt + att
            }
        }
    }

    val pickImage = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { addAttachment(it) }
    val pickFile = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { addAttachment(it) }

    DisposableEffect(session.id) {
        onDispose {
            engine?.cancel()
            typer.cancel()
            webViewRef.value?.destroy()
        }
    }

    LaunchedEffect(dark) {
        webViewRef.value?.setBackgroundColor(if (dark) 0xFF09090B.toInt() else 0xFFFAFAFA.toInt())
        render(force = true, final = !streaming)
    }

    Column(Modifier.fillMaxSize().imePadding().graphicsLayer {
        // predictive-back peek (#10): shrink + shift right with gesture progress
        val p = backProgress
        scaleX = 1f - 0.05f * p
        scaleY = 1f - 0.05f * p
        translationX = p * size.width * 0.10f
        alpha = 1f - 0.12f * p
    }) {
        // ---- top bar ----
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { haptic(HapticFeedbackType.TextHandleMove); onBack() }) {
                Icon(Icons.Rounded.ArrowBack, "Back")
            }
            Column(Modifier.weight(1f).clickable { showRename = true }) {
                Text(title, fontWeight = FontWeight.SemiBold, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = if (sharedTitleKey != null && sharedTransitionScope != null && sharedScope != null)
                        with(sharedTransitionScope) { Modifier.sharedElement(rememberSharedContentState(key = sharedTitleKey), sharedScope) }
                    else Modifier)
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
                    DropdownMenuItem(text = { Text("Export as Markdown", fontSize = 13.sp) },
                        leadingIcon = { Icon(Icons.Rounded.IosShare, null, Modifier.size(16.dp)) },
                        onClick = { overflow = false; exportMarkdown() })
                    if (session.branches.isNotEmpty()) {
                        DropdownMenuItem(text = { Text("Branches (${session.branches.size})", fontSize = 13.sp) },
                            leadingIcon = { Icon(Icons.Rounded.AccountTree, null, Modifier.size(16.dp)) },
                            onClick = { overflow = false; showBranches = true })
                    }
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
            Spacer(Modifier.width(8.dp))
            FilterChip(
                selected = session.webSearch,
                onClick = {
                    if (!streaming) {
                        haptic(HapticFeedbackType.TextHandleMove)
                        Store.upsertSession(session.copy(webSearch = !session.webSearch, messages = messages, title = title))
                    }
                },
                label = { Text("Web", fontSize = 12.sp) },
                leadingIcon = { Icon(Icons.Rounded.Public, null, Modifier.size(14.dp)) }
            )
            Spacer(Modifier.width(10.dp))
            AnimatedVisibility(visible = streaming) {
                Text(
                    if (pending && webNote.isNotBlank()) webNote
                    else if (pending) "Waiting for $activeKey…"
                    else "Streaming · $activeKey",
                    fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1,
                    overflow = TextOverflow.Ellipsis)
            }
        }
        Spacer(Modifier.height(6.dp))

        // ---- messages ----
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
                            @JavascriptInterface
                            fun regenerate() {
                                mainHandler.post { regenerate() }
                            }
                            @JavascriptInterface
                            fun onScroll(down: Boolean) { /* bottom navigation stays constant — never hide on scroll */ }
                            @JavascriptInterface
                            fun speak(id: String, text: String) { mainHandler.post { speak(id, text) } }
                            @JavascriptInterface
                            fun editMessage(id: String) { mainHandler.post { editMessage(id) } }
                            @JavascriptInterface
                            fun openImage(src: String) { mainHandler.post { lightbox = src } }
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
                                render(force = true, final = true)
                                webReady = true
                                mainHandler.postDelayed({ render(force = true, final = !streaming) }, 600)
                            }
                        }
                        loadUrl("https://appassets.androidplatform.net/assets/chat/renderer.html?theme=${if (dark) "dark" else "light"}")
                        webViewRef.value = this
                    }
                },
                modifier = Modifier.fillMaxSize().alpha(if (webReady) 1f else 0f)
            )
            // native empty state — no blank/white screen on a fresh chat
            if (messages.isEmpty() && !streaming) {
                Column(
                    Modifier.fillMaxSize().padding(horizontal = 32.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    BridgeLogo(Modifier.size(44.dp))
                    Spacer(Modifier.height(14.dp))
                    Text("How can I help today?", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(6.dp))
                    Text("Auto mode uses all your keys and keeps working through rate limits.",
                        fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                    Spacer(Modifier.height(18.dp))
                    listOf("Explain a concept", "Write some code", "Summarize a text").forEach { s ->
                        OutlinedButton(
                            onClick = { haptic(HapticFeedbackType.TextHandleMove); input = s + ": " },
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp)
                        ) { Text(s, fontSize = 13.sp) }
                    }
                }
            }
        }

        // ---- input / voice panel (shared with Agent; regenerate lives under replies) ----
        MbInputArea(
            input = input, onInput = { input = it },
            pendingAtt = pendingAtt, onRemoveAtt = { pendingAtt = pendingAtt - it },
            onPickImage = { pickImage.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
            onPickFile = { pickFile.launch(arrayOf("*/*")) },
            busy = streaming, onSend = { send() }, onStop = { engine?.cancel() }, onMic = { onMicTap() },
            placeholder = "Ask anything",
            voiceMode = voiceMode, voicePartial = voicePartial, rmsHistory = rmsHistory,
            onVoiceCancel = { typer.cancel(); voiceMode = 0 },
            onVoiceStop = { voiceMode = 2; typer.stop() },
            onVoiceSend = { voiceSendAfter = true; voiceMode = 2; typer.stop() },
            onTranscribeCancel = { typer.cancel(); voiceMode = 0 },
            imageMode = imageMode, onImageMode = { imageMode = it }, showImageOption = true
        )
    }

    // ---- dialogs ----
    if (showSystem) {
        var prompt by remember(session.id) { mutableStateOf(session.systemPrompt) }
        AlertDialog(
            onDismissRequest = { showSystem = false },
            modifier = Modifier.imePadding(),
            properties = DialogProperties(decorFitsSystemWindows = false),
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
            modifier = Modifier.imePadding(),
            properties = DialogProperties(decorFitsSystemWindows = false),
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
        Dialog(onDismissRequest = { htmlPreview = null }, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
            Surface(Modifier.fillMaxSize().systemBarsPadding(), color = MaterialTheme.colorScheme.background) {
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

    // ---- image lightbox with pinch zoom (shared premium component) ----
    lightbox?.let { src -> MbImageLightbox(src) { lightbox = null } }

    // ---- conversation branches ----
    if (showBranches) {
        AlertDialog(
            onDismissRequest = { showBranches = false },
            title = { Text("Branches") },
            text = {
                Column(Modifier.heightIn(max = 320.dp).verticalScroll(rememberScrollState())) {
                    Text("Saved alternate continuations from edited messages.", fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.height(8.dp))
                    session.branches.forEach { b ->
                        Row(Modifier.fillMaxWidth().padding(vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(b.label, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                                Text("${b.messages.size} message(s) from #${b.fromIndex + 1}", fontSize = 11.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            TextButton(onClick = {
                                val current = BranchSnap(label = "Current", fromIndex = b.fromIndex,
                                    messages = messages.drop(b.fromIndex))
                                Store.upsertSession(session.copy(
                                    messages = messages.take(b.fromIndex) + b.messages,
                                    branches = session.branches.filterNot { it.id == b.id } + current
                                ))
                                messages = messages.take(b.fromIndex) + b.messages
                                showBranches = false
                                render(force = true, final = true)
                            }) { Text("Switch", fontSize = 12.sp) }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showBranches = false }) { Text("Close") } }
        )
    }
}