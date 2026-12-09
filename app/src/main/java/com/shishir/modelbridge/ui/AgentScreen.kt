package com.shishir.modelbridge.ui

import android.content.Intent
import android.graphics.BitmapFactory
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Base64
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
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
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
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import org.json.JSONObject
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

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
    "pptx" -> "application/vnd.openxmlformats-officedocument.presentationml.presentation"
    "txt", "md", "kt", "java", "py", "js", "json", "xml", "csv", "yml", "yaml", "css", "svg", "ts", "sql", "sh" -> "text/plain"
    "html", "htm" -> "text/html"
    "apk" -> "application/vnd.android.package-archive"
    "png" -> "image/png"
    "jpg", "jpeg" -> "image/jpeg"
    "webp" -> "image/webp"
    "zip" -> "application/zip"
    else -> "*/*"
}

@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
fun AgentScreen(onOpenKeys: () -> Unit, onOpenSettings: () -> Unit) {
    val state by Store.state.collectAsState()
    var openId by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) {
        UiNav.newAgentTask.collect { n ->
            if (n > UiNav.consumedAgentTask) {
                UiNav.consumedAgentTask = n
                val sess = AgentSession()
                Store.upsertAgentSession(sess)
                openId = sess.id
            }
        }
    }
    LaunchedEffect(Unit) {
        UiNav.openAgentSession.collect { id ->
            if (id != null) { openId = id; UiNav.openAgentSession.value = null }
        }
    }
    val session = state.agentSessions.firstOrNull { it.id == openId }
    val haptic = mbHaptic()
    // Predictive back (#10): the task view scales/shifts with the gesture, returning to the
    // Agent list on release (never Home) and snapping back if the gesture is cancelled.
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
                    AgentListView(onOpen = { openId = it }, onOpenKeys = onOpenKeys)
                }
                VerticalDivider()
                Box(Modifier.weight(0.64f).fillMaxHeight()) {
                    AgentSessionView(session, onBack = { openId = null }, onOpenKeys = onOpenKeys, onOpenSettings = onOpenSettings)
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
                    label = "agentNav"
                ) { open ->
                    if (open && session != null) {
                        AgentSessionView(session, onBack = { openId = null }, onOpenKeys = onOpenKeys, onOpenSettings = onOpenSettings,
                            backProgress = backProgress, sharedTitleKey = "agent-title-${session.id}",
                            sharedTransitionScope = sts, sharedScope = this@AnimatedContent)
                    } else {
                        AgentListView(onOpen = { openId = it }, onOpenKeys = onOpenKeys,
                            sharedTransitionScope = sts, sharedScope = this@AnimatedContent)
                    }
                }
            }
        }
    }
}

// ---------------- session list ----------------

@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
private fun AgentListView(
    onOpen: (String) -> Unit,
    onOpenKeys: () -> Unit,
    sharedTransitionScope: androidx.compose.animation.SharedTransitionScope? = null,
    sharedScope: androidx.compose.animation.AnimatedVisibilityScope? = null
) {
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
            Text("Autonomous tasks — files, documents, slides, images, web research, APK builds",
                fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(12.dp))
            if (state.agentSessions.isEmpty()) {
                EmptyState(Icons.Rounded.SmartToy, "No tasks yet",
                    "Describe what you want — the agent plans, writes files, researches the web and builds it, rotating keys automatically.")
                listOf(
                    "Make a paper on Bangladesh rivers in PDF",
                    "Make a 10-slide presentation on Bangladesh rivers with photos",
                    "Build a flashlight Android app and give me the APK"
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
                        MbCard(
                            Modifier.animateItem(fadeInSpec = tween(240), fadeOutSpec = tween(180), placementSpec = mbSpring())
                                .mbPress(haptic, { onOpen(s.id) })
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text(s.title, fontWeight = FontWeight.SemiBold, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                        modifier = if (sharedTransitionScope != null && sharedScope != null)
                                            with(sharedTransitionScope) { Modifier.sharedElement(rememberSharedContentState(key = "agent-title-${s.id}"), sharedScope) }
                                        else Modifier)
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
                if (!Store.hasAgentKey(state)) {
                    Toast.makeText(context, "Add an API key or download an on-device model to run tasks", Toast.LENGTH_LONG).show()
                    onOpenKeys()
                } else {
                    val sess = AgentSession()
                    Store.upsertAgentSession(sess)
                    onOpen(sess.id)
                }
            },
            modifier = Modifier.align(Alignment.BottomEnd).padding(20.dp),
            shape = RoundedCornerShape(18.dp),
            containerColor = MbAccent,
            contentColor = Color.White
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

@OptIn(ExperimentalMaterial3Api::class, ExperimentalSharedTransitionApi::class)
@Composable
private fun AgentSessionView(
    session: AgentSession,
    onBack: () -> Unit,
    onOpenKeys: () -> Unit,
    onOpenSettings: () -> Unit,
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
        "dark" -> true; "light" -> false
        else -> androidx.compose.foundation.isSystemInDarkTheme()
    }
    val root = remember(session.id) { AgentTools.workspaceRoot(context.filesDir, session.id) }

    var title by remember(session.id) { mutableStateOf(session.title) }
    val liveSteps = state.agentSessions.firstOrNull { it.id == session.id }?.steps ?: session.steps
    var steps by remember(session.id) { mutableStateOf(liveSteps.filterNot { it.kind == "status" }) }
    var input by remember(session.id) { mutableStateOf("") }
    val runningId by AgentRunner.runningId.collectAsState()
    val running = runningId == session.id
    val activeKey by AgentRunner.activeKey.collectAsState()
    var overflow by remember { mutableStateOf(false) }
    var modeMenu by remember { mutableStateOf(false) }
    var showRename by remember { mutableStateOf(false) }
    var showDelete by remember { mutableStateOf(false) }
    var showFiles by remember { mutableStateOf(false) }
    var showCheckpoints by remember { mutableStateOf(false) }
    var showMemory by remember { mutableStateOf(false) }
    var viewFile by remember { mutableStateOf<File?>(null) }
    var htmlPreview by remember { mutableStateOf<String?>(null) }
    var lightbox by remember { mutableStateOf<String?>(null) }
    var exportFile by remember { mutableStateOf<File?>(null) }
    var pendingAtt by remember(session.id) { mutableStateOf<List<PendingAtt>>(emptyList()) }

    // ---- voice (same engine + flow as Chat) ----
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
            .addPathHandler("/workspaces/", WebViewAssetLoader.InternalStoragePathHandler(context, File(context.filesDir, "agent_workspaces")))
            .build()
    }

    fun render(force: Boolean = false) {
        val wv = webViewRef.value ?: return
        val now = SystemClock.elapsedRealtime()
        if (!force && now - lastRender.longValue < 200) return
        lastRender.longValue = now
        // resolve image attachments for display (cached per file path)
        val display = steps.map { st ->
            if (st.attachments.none { it.isImage && it.filePath.isNotEmpty() }) st
            else st.copy(attachments = st.attachments.map { a ->
                if (a.isImage && a.filePath.isNotEmpty()) a.copy(data = attCache.getOrPut(a.filePath) { Attachments.resolve(a) })
                else a
            })
        }
        val json = agentJson.encodeToString(ListSerializer(AgentStep.serializer()), display)
        val opts = "{\"dark\":$dark,\"running\":$running,\"pending\":$running,\"force\":$force,\"workspace\":\"${session.id}\"}"
        wv.evaluateJavascript("renderAgent(${JSONObject.quote(json)}, $opts)", null)
    }

    fun save() {
        val latest = Store.state.value.agentSessions.firstOrNull { it.id == session.id } ?: session
        Store.upsertAgentSession(latest.copy(title = title, updatedAt = System.currentTimeMillis()))
    }

    // the background runner is the single writer of steps; mirror them into the view
    LaunchedEffect(liveSteps) {
        steps = liveSteps.filterNot { it.kind == "status" }
        render(force = true)
    }
    // When a run finishes, runningId clears AFTER the last steps persist. Without
    // this effect the WebView keeps its last pending=true render and the typing
    // dots animate forever. Re-render on every running-state change.
    var wasRunning by remember(session.id) { mutableStateOf(false) }
    var showBurst by remember(session.id) { mutableStateOf(false) }
    LaunchedEffect(running) {
        if (wasRunning && !running) {
            val last = liveSteps.lastOrNull { it.kind != "status" }
            if (last != null && last.kind != "error") {
                mbHaptics.success()
                showBurst = true
            }
        }
        wasRunning = running
        render(force = true)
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

    /** Run the agent for a user step already persisted to the Store session. */
    fun runUser() {
        save()
        AgentService.start(context, session.id)
    }

    fun send(overrideText: String? = null) {
        val text = (overrideText ?: input).trim()
        if ((text.isEmpty() && pendingAtt.isEmpty()) || running) return
        haptic(HapticFeedbackType.LongPress)
        if (!Store.hasAgentKey(state)) {
            Toast.makeText(context, "Add an API key or download an on-device model to run tasks", Toast.LENGTH_LONG).show(); onOpenKeys(); return
        }
        // attachments: images go into the workspace AND the vision message; text files are
        // copied into the workspace so the agent can read/edit them with its tools.
        val atts = mutableListOf<ChatAttachment>()
        var content = text
        if (pendingAtt.isNotEmpty()) {
            val attDir = File(root, "attachments").apply { mkdirs() }
            for (p in pendingAtt) {
                val safe = p.name.replace(Regex("[^\\w.\\-]"), "_")
                val out = File(attDir, "${System.currentTimeMillis()}-$safe")
                if (p.isImage) {
                    runCatching { out.writeBytes(Base64.decode(p.payload, Base64.NO_WRAP)) }
                    atts.add(ChatAttachment(p.name, p.mimeType, "", true, out.absolutePath))
                } else {
                    runCatching { out.writeText(p.payload) }
                    content += "\n\n[Attached file saved to attachments/${out.name} — read it with read_file]"
                }
            }
        }
        val userStep = AgentStep(kind = "user", content = content, attachments = atts)
        val latest = Store.state.value.agentSessions.firstOrNull { it.id == session.id } ?: session
        Store.upsertAgentSession(latest.copy(steps = latest.steps + userStep))
        if (title == "New task") title = AgentEngine.titleFor(text.ifEmpty { pendingAtt.first().name })
        input = ""
        pendingAtt = emptyList()
        runUser()
    }

    /** Redo the last task: drop everything from the last user step and run it again. */
    fun regenerateAgent() {
        if (running) return
        val latest = Store.state.value.agentSessions.firstOrNull { it.id == session.id } ?: session
        val idx = latest.steps.indexOfLast { it.kind == "user" }
        if (idx < 0) return
        haptic(HapticFeedbackType.LongPress)
        Store.upsertAgentSession(latest.copy(steps = latest.steps.take(idx + 1)))
        runUser()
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
            Toast.makeText(context, "Voice typing is not available — check Settings → Voice typing", Toast.LENGTH_LONG).show()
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
    fun addAttachment(uri: android.net.Uri?) {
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
            if (!Store.state.value.settings.agentBackground && AgentRunner.isRunning(session.id)) AgentRunner.cancelCurrent()
            typer.cancel()
            webViewRef.value?.destroy()
        }
    }

    LaunchedEffect(dark) {
        webViewRef.value?.setBackgroundColor(if (dark) 0xFF09090B.toInt() else 0xFFFAFAFA.toInt())
        render(force = true)
    }

    Box(Modifier.fillMaxSize()) {
    Column(Modifier.fillMaxSize().imePadding().graphicsLayer {
        // predictive-back peek (#10): shrink + shift right with gesture progress
        val p = backProgress
        scaleX = 1f - 0.05f * p
        scaleY = 1f - 0.05f * p
        translationX = p * size.width * 0.10f
        alpha = 1f - 0.12f * p
    }) {
        // ---- top bar ----
        Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { haptic(HapticFeedbackType.TextHandleMove); onBack() }) {
                Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back")
            }
            Text(title, fontWeight = FontWeight.SemiBold, fontSize = 15.sp, maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f).then(
                    if (sharedTitleKey != null && sharedTransitionScope != null && sharedScope != null)
                        with(sharedTransitionScope) { Modifier.sharedElement(rememberSharedContentState(key = sharedTitleKey), sharedScope) }
                    else Modifier
                ))
            Box {
                IconButton(onClick = { overflow = true }) { Icon(Icons.Rounded.MoreVert, "More") }
                DropdownMenu(expanded = overflow, onDismissRequest = { overflow = false }) {
                    DropdownMenuItem(text = { Text("Workspace files", fontSize = 13.sp) },
                        leadingIcon = { Icon(Icons.Rounded.FolderOpen, null, Modifier.size(16.dp)) },
                        onClick = { overflow = false; showFiles = true })
                    DropdownMenuItem(text = { Text("Checkpoints / undo", fontSize = 13.sp) },
                        leadingIcon = { Icon(Icons.Rounded.History, null, Modifier.size(16.dp)) },
                        onClick = { overflow = false; showCheckpoints = true })
                    DropdownMenuItem(text = { Text("Project memory (AGENTS.md)", fontSize = 13.sp) },
                        leadingIcon = { Icon(Icons.Rounded.Psychology, null, Modifier.size(16.dp)) },
                        onClick = { overflow = false; showMemory = true })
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
                            if (session.mode == "key" && session.keyId.startsWith("local-"))
                                LocalModelCatalog.byId(session.keyId.removePrefix("local-"))?.name ?: "On-device"
                            else if (session.mode == "key") state.keys.find { it.id == session.keyId }?.displayLabel() ?: "Key"
                            else "Auto · failover",
                            fontSize = 12.sp
                        )
                    },
                    leadingIcon = {
                        Icon(
                            if (session.mode == "key" && session.keyId.startsWith("local-")) Icons.Rounded.Memory
                            else if (session.mode == "key") Icons.Rounded.Key
                            else Icons.Rounded.AutoAwesome,
                            null, Modifier.size(14.dp)
                        )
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
                    val localSpecs = state.localModels.filter { it.enabled && it.downloadedAt > 0 }
                        .mapNotNull { LocalModelCatalog.byId(it.id) }
                    if (localSpecs.isNotEmpty()) HorizontalDivider()
                    localSpecs.forEach { spec ->
                        DropdownMenuItem(text = {
                            Column {
                                Text("${spec.name} (on-device)", fontSize = 13.sp)
                                Text("Runs locally · best for simple tasks · auto-used when offline", fontSize = 10.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }, onClick = { modeMenu = false; Store.upsertAgentSession(session.copy(mode = "key", keyId = "local-" + spec.id, steps = steps, title = title)) })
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
                            fun openImage(src: String) { mainHandler.post { lightbox = src } }
                            @android.webkit.JavascriptInterface
                            fun openArtifact(path: String) { mainHandler.post { openArtifact(path) } }
                            @android.webkit.JavascriptInterface
                            fun installApk(path: String) { mainHandler.post { openArtifact(path) } }
                            @android.webkit.JavascriptInterface
                            fun regenerateAgent() { mainHandler.post { regenerateAgent() } }
                            @android.webkit.JavascriptInterface
                            fun onScroll(down: Boolean) { /* bottom navigation stays constant — never hide on scroll */ }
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
            // completion celebration (#12) — checkmark draw-on + particle burst
            if (showBurst) {
                CompletionBurst(Modifier.fillMaxSize()) { showBurst = false }
            }
            if (steps.isEmpty() && !running) {
                Column(Modifier.fillMaxSize().padding(horizontal = 32.dp),
                    horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                    Icon(Icons.Rounded.SmartToy, null, Modifier.size(44.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.height(14.dp))
                    Text("What should I build?", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(6.dp))
                    Text("I plan, write files, research the web, generate PDF/DOCX/PPTX and images, and build APKs — switching keys automatically when limits hit.",
                        fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                    Spacer(Modifier.height(18.dp))
                    listOf("Make a paper on Bangladesh rivers in PDF", "Make a slide deck with photos", "Build a flashlight Android app").forEach { s ->
                        OutlinedButton(
                            onClick = { haptic(HapticFeedbackType.TextHandleMove); input = s },
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp)
                        ) { Text(s, fontSize = 13.sp) }
                    }
                }
            }
        }

        // ---- composer (identical to Chat: + attachments, mic, visualizer) ----
        MbInputArea(
            input = input, onInput = { input = it },
            pendingAtt = pendingAtt, onRemoveAtt = { pendingAtt = pendingAtt - it },
            onPickImage = { pickImage.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
            onPickFile = { pickFile.launch(arrayOf("*/*")) },
            busy = running, onSend = { send() }, onStop = { AgentRunner.cancelCurrent() }, onMic = { onMicTap() },
            placeholder = "Describe a task…",
            voiceMode = voiceMode, voicePartial = voicePartial, rmsHistory = rmsHistory,
            onVoiceCancel = { typer.cancel(); voiceMode = 0 },
            onVoiceStop = { voiceMode = 2; typer.stop() },
            onVoiceSend = { voiceSendAfter = true; voiceMode = 2; typer.stop() },
            onTranscribeCancel = { typer.cancel(); voiceMode = 0 }
        )
    }

    // ---- workspace files sheet ----
    if (showFiles) {
        val files = remember(showFiles, steps.size) {
            root.walkTopDown().filter { it.isFile }.map { it.relativeTo(root).path.replace('\\', '/') to it.length() }.toList().sortedBy { it.first }
        }
        ModalBottomSheet(onDismissRequest = { showFiles = false }, containerColor = MaterialTheme.colorScheme.surface) {
            Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 24.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Workspace files", fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
                        Text("${files.size} file(s) · saved on this phone", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    if (files.isNotEmpty()) {
                        OutlinedButton(onClick = {
                            scope.launch(Dispatchers.IO) {
                                val zip = runCatching {
                                    val out = File(context.cacheDir, "workspace-${session.id.take(8)}.zip")
                                    ZipOutputStream(out.outputStream()).use { z ->
                                        root.walkTopDown().filter { it.isFile }.forEach { f ->
                                            z.putNextEntry(ZipEntry(f.relativeTo(root).path.replace('\\', '/')))
                                            f.inputStream().use { it.copyTo(z) }
                                            z.closeEntry()
                                        }
                                    }
                                    out
                                }.getOrNull()
                                withContext(Dispatchers.Main) {
                                    if (zip == null) Toast.makeText(context, "ZIP export failed", Toast.LENGTH_SHORT).show()
                                    else { exportFile = zip; exportLauncher.launch("workspace.zip") }
                                }
                            }
                        }, contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)) {
                            Icon(Icons.Rounded.FolderZip, null, Modifier.size(15.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Export ZIP", fontSize = 12.sp)
                        }
                    }
                }
                Spacer(Modifier.height(10.dp))
                if (files.isEmpty()) {
                    Text("No files yet — give the agent a task.", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                } else {
                    LazyColumn(Modifier.heightIn(max = 420.dp)) {
                        items(files, key = { it.first }) { (path, size) ->
                            Row(Modifier.fillMaxWidth().clickable { showFiles = false; viewFile = File(root, path) }.padding(vertical = 9.dp),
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

    // ---- file viewer (buttons always fully on-screen) ----
    viewFile?.let { f ->
        val ext = f.extension.lowercase()
        val isText = remember(f) {
            ext in setOf("txt", "md", "kt", "java", "py", "js", "json", "xml", "csv", "yml", "yaml", "html", "css", "gradle", "kts", "pro", "properties", "svg", "ts", "sql", "sh", "toml", "ini", "log")
        }
        val isImage = remember(f) { ext in setOf("png", "jpg", "jpeg", "webp") }
        val content = remember(f) { if (isText) runCatching { f.readText().take(100_000) }.getOrDefault("") else "" }
        val bitmap = remember(f) {
            if (isImage) runCatching {
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(f.absolutePath, bounds)
                var sample = 1
                while (bounds.outWidth / sample > 1600 || bounds.outHeight / sample > 1600) sample *= 2
                BitmapFactory.decodeFile(f.absolutePath, BitmapFactory.Options().apply { inSampleSize = sample })?.asImageBitmap()
            }.getOrNull() else null
        }
        MbFullScreenOverlay {
                Column(Modifier.fillMaxSize()) {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Rounded.Description, null, Modifier.size(18.dp).padding(start = 8.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(f.name, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, maxLines = 1,
                            overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                        IconButton(onClick = { viewFile = null; showFiles = true }) { Icon(Icons.Rounded.Close, "Close") }
                    }
                    HorizontalDivider()
                    when {
                        isText -> Box(Modifier.weight(1f).fillMaxWidth().background(MaterialTheme.colorScheme.surface)) {
                            androidx.compose.foundation.text.selection.SelectionContainer {
                                Text(content, fontFamily = FontFamily.Monospace, fontSize = 12.sp,
                                    modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(12.dp))
                            }
                        }
                        bitmap != null -> Box(Modifier.weight(1f).fillMaxWidth().background(MaterialTheme.colorScheme.surface),
                            contentAlignment = Alignment.Center) {
                            Image(bitmap, f.name, Modifier.fillMaxSize().padding(12.dp), contentScale = ContentScale.Fit)
                        }
                        else -> Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Icon(Icons.Rounded.InsertDriveFile, null, Modifier.size(40.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                                Spacer(Modifier.height(8.dp))
                                Text("${f.length()} bytes", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                    HorizontalDivider()
                    Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (isText) {
                            OutlinedButton(onClick = { clip.setText(AnnotatedString(content)); Toast.makeText(context, "Copied", Toast.LENGTH_SHORT).show() },
                                Modifier.weight(1f), contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp)) {
                                Text("Copy", fontSize = 12.sp, maxLines = 1)
                            }
                        }
                        OutlinedButton(onClick = { openArtifact(f.relativeTo(root).path.replace('\\', '/')) },
                            Modifier.weight(1f), contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp)) {
                            Text(if (f.name.endsWith(".apk")) "Install" else "Open", fontSize = 12.sp, maxLines = 1)
                        }
                        OutlinedButton(onClick = { exportFile = f; exportLauncher.launch(f.name) },
                            Modifier.weight(1f), contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp)) {
                            Text("Save to phone", fontSize = 12.sp, maxLines = 1)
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
                    if (AgentRunner.isRunning(session.id)) AgentRunner.cancelCurrent()
                    Store.deleteAgentSession(session.id)
                    runCatching { root.deleteRecursively() }
                    showDelete = false; onBack()
                }) { Text("Delete", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { showDelete = false }) { Text("Cancel") } }
        )
    }

    htmlPreview?.let { code ->
        MbFullScreenOverlay {
                Column(Modifier.fillMaxSize()) {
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

    // ---- image lightbox with pinch zoom (shared premium component) ----
    lightbox?.let { src -> MbImageLightbox(src) { lightbox = null } }

    // ---- checkpoints / undo with diff review ----
    if (showCheckpoints) {
        val cps = remember(showCheckpoints) { Checkpoints.list(root) }
        var expanded by remember { mutableStateOf<String?>(null) }
        var diffs by remember { mutableStateOf<List<Checkpoints.FileDiff>>(emptyList()) }
        AlertDialog(
            onDismissRequest = { showCheckpoints = false },
            title = { Text("Checkpoints") },
            text = {
                Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
                    if (cps.isEmpty()) Text(
                        "No snapshots yet — one is created automatically before every file write, edit or delete.",
                        fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    cps.forEach { cp ->
                        val id = cp.name.removeSuffix(".zip")
                        Column(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(id, fontSize = 12.sp, maxLines = 1,
                                    overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                                TextButton(onClick = {
                                    if (expanded == id) { expanded = null } else {
                                        expanded = id
                                        diffs = runCatching { Checkpoints.diffWithCurrent(root, cp) }.getOrDefault(emptyList())
                                    }
                                }) { Text(if (expanded == id) "Hide diff" else "Review", fontSize = 12.sp) }
                                TextButton(onClick = {
                                    runCatching { Checkpoints.restore(root, cp) }
                                        .onSuccess { Toast.makeText(context, "Workspace restored", Toast.LENGTH_SHORT).show() }
                                        .onFailure { Toast.makeText(context, "Restore failed", Toast.LENGTH_SHORT).show() }
                                    showCheckpoints = false
                                }) { Text("Restore", fontSize = 12.sp) }
                            }
                            if (expanded == id) {
                                if (diffs.isEmpty()) Text("No differences from the current workspace.",
                                    fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                diffs.forEach { fd ->
                                    Text("${fd.path}  +${fd.added} −${fd.removed}", fontSize = 11.sp,
                                        fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 6.dp))
                                    Column(Modifier.fillMaxWidth()
                                        .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(8.dp))
                                        .padding(8.dp)) {
                                        fd.lines.filter { it.kind != "same" }.take(40).forEach { ln ->
                                            Text((if (ln.kind == "add") "+ " else "− ") + ln.text,
                                                fontSize = 10.sp, fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
                                                color = if (ln.kind == "add") Accent.green else Accent.red,
                                                maxLines = 3, overflow = TextOverflow.Ellipsis)
                                        }
                                        if (fd.lines.count { it.kind != "same" } > 40)
                                            Text("…more lines hidden", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showCheckpoints = false }) { Text("Close") } }
        )
    }

    // ---- project memory ----
    if (showMemory) {
        var mem by remember(showMemory) { mutableStateOf(AgentExtras.readMemory(root)) }
        AlertDialog(
            onDismissRequest = { showMemory = false },
            modifier = Modifier.imePadding(),
            properties = DialogProperties(decorFitsSystemWindows = false),
            title = { Text("Project memory (AGENTS.md)") },
            text = {
                MbField(mem, { mem = it }, "Conventions, stack, decisions…", singleLine = false,
                    modifier = Modifier.heightIn(min = 140.dp))
            },
            confirmButton = {
                TextButton(onClick = { AgentExtras.writeMemory(root, mem); showMemory = false }) { Text("Save") }
            },
            dismissButton = { TextButton(onClick = { showMemory = false }) { Text("Cancel") } }
        )
    }
    }
}