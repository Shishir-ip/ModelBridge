package com.shishir.modelbridge.core

import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import java.io.File

/**
 * Headless agent runner shared by the foreground service and scheduled tasks.
 * The Store session is the single source of truth; the UI observes it.
 */
object AgentRunner {
    val runningId = MutableStateFlow<String?>(null)
    val activeKey = MutableStateFlow("")

    @Volatile private var current: AgentEngine? = null

    fun cancelCurrent() { current?.cancel() }

    fun isRunning(id: String): Boolean = runningId.value == id

    /** Blocking — call on Dispatchers.IO. Appends events to the persisted session. */
    fun runSession(context: Context, sessionId: String) {
        if (runningId.value != null) return
        val sess = Store.state.value.agentSessions.firstOrNull { it.id == sessionId } ?: return
        runningId.value = sessionId
        val root = AgentTools.workspaceRoot(context.filesDir, sessionId)
        val state = Store.state.value
        val localKeys = state.localModels.filter { it.enabled && it.downloadedAt > 0 }.mapNotNull { lm ->
            LocalModelCatalog.byId(lm.id)?.let {
                ApiKeyEntry(id = "local-" + lm.id, label = it.name, providerId = "local",
                    apiKey = "local", modelCode = lm.id, enabled = true)
            }
        }
        val cloud = if (sess.mode == "key") state.keys.filter { it.id == sess.keyId && it.enabled }
        else BridgeEngine().resolveCandidates("auto").filter { it.providerId != "local" }
        // Gated local-agent rule: on-device models drive tasks ONLY when manually
        // selected or when the phone is offline. Otherwise cloud keys are used.
        val selection = LocalAgent.choose(sess.mode, sess.keyId, cloud, localKeys, LocalAgent.isOnline(context))
        val candidates = when (selection) {
            is LocalAgent.Selection.Error -> {
                val errSteps = sess.steps.filterNot { it.kind == "status" } + AgentStep(kind = "error", content = selection.message)
                Store.upsertAgentSession(sess.copy(steps = errSteps, updatedAt = System.currentTimeMillis()))
                Notify.agentDone(context, sess.title, selection.message, sessionId)
                runningId.value = null
                return
            }
            is LocalAgent.Selection.Use -> {
                if (selection.notice.isNotBlank()) {
                    Store.log(LogEntry(type = LogType.INFO, message = selection.notice))
                    val noticeSteps = sess.steps.filterNot { it.kind == "status" } +
                        AgentStep(kind = "status", content = selection.notice)
                    Store.upsertAgentSession(sess.copy(steps = noticeSteps, updatedAt = System.currentTimeMillis()))
                }
                selection.candidates
            }
        }
        val engine = AgentEngine()
        current = engine
        var lastSave = 0L

        fun persist(steps: List<AgentStep>) {
            val latest = Store.state.value.agentSessions.firstOrNull { it.id == sessionId } ?: sess
            Store.upsertAgentSession(latest.copy(steps = steps, updatedAt = System.currentTimeMillis()))
        }

        var steps = sess.steps
        try {
            engine.run(steps, candidates, root) { ev ->
                when (ev) {
                    is AgentEvent.Turn -> activeKey.value = ev.key.displayLabel()
                    is AgentEvent.Text -> { steps = steps + ev.step; persist(steps) }
                    is AgentEvent.ToolStart -> { steps = steps + ev.step; persist(steps) }
                    is AgentEvent.ToolDone -> {
                        steps = steps.map { if (it.id == ev.stepId) it.copy(result = ev.result, toolStatus = if (ev.error) "error" else "done") else it }
                        persist(steps)
                    }
                    is AgentEvent.Plan -> {
                        steps = steps.map { if (it.id == ev.step.id) ev.step else it }
                        persist(steps)
                    }
                    is AgentEvent.Status -> {
                        steps = steps.filterNot { it.kind == "status" } + AgentStep(kind = "status", content = ev.message)
                        val now = System.currentTimeMillis()
                        if (now - lastSave > 3000) { lastSave = now; persist(steps) }
                    }
                    is AgentEvent.Done -> {
                        steps = steps.filterNot { it.kind == "status" }
                        persist(steps)
                        Notify.agentDone(context, sess.title,
                            steps.lastOrNull { it.kind == "text" }?.content ?: "Task completed.", sessionId)
                    }
                    is AgentEvent.Failed -> {
                        steps = steps.filterNot { it.kind == "status" }
                        if (ev.message != "Stopped") steps = steps + AgentStep(kind = "error", content = ev.message)
                        persist(steps)
                        if (ev.message != "Stopped") Notify.agentDone(context, sess.title, "Stopped: ${ev.message}", sessionId)
                    }
                }
            }
        } finally {
            current = null
            activeKey.value = ""
            runningId.value = null
        }
    }
}

/** Keeps long agent runs alive with the screen off (persistent notification + Stop action). */
class AgentService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val id = intent?.getStringExtra("session")
        if (id == null) { stopSelf(); return START_NOT_STICKY }
        val title = Store.state.value.agentSessions.firstOrNull { it.id == id }?.title ?: "task"
        val notification = Notify.agentRunning(this, title)
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(2001, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            startForeground(2001, notification)
        }
        scope.launch {
            AgentRunner.runSession(applicationContext, id)
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
        return START_NOT_STICKY
    }

    companion object {
        fun start(context: Context, sessionId: String) {
            val i = Intent(context, AgentService::class.java).putExtra("session", sessionId)
            if (Build.VERSION.SDK_INT >= 26) context.startForegroundService(i) else context.startService(i)
        }
    }
}