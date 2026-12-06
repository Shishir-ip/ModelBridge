package com.shishir.modelbridge.core

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File
import java.net.Inet4Address
import java.net.NetworkInterface

object Store {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private lateinit var file: File

    private val _state = MutableStateFlow(PersistedState())
    val state: StateFlow<PersistedState> = _state

    private val _recoveryNotice = MutableStateFlow<String?>(null)
    val recoveryNotice: StateFlow<String?> = _recoveryNotice

    fun init(context: Context) {
        if (::file.isInitialized) return
        val dir = context.applicationContext.filesDir
        BridgeEngine.appContext = context.applicationContext
        Notify.init(context.applicationContext)
        Tts.init(context.applicationContext)
        file = File(dir, StateFile.MAIN)
        val result = StateFile.load(dir)
        // server cannot survive process death; reset flags
        _state.value = SecretBox.openState(result.state.copy(serverRunning = false, serverStarting = false))
        if (result.notice.isNotEmpty()) _recoveryNotice.value = result.notice
        // move legacy inline base64 images out of the state file (keeps it small & decode-safe);
        // runs off the main thread so a large legacy file cannot cause an ANR
        val appContext = context.applicationContext
        scope.launch {
            val before = _state.value
            _state.update { Attachments.migrateInline(appContext, it) }
            if (_state.value !== before) persist()
        }
    }

    fun dismissRecoveryNotice() { _recoveryNotice.value = null }

    /** Full restore from an encrypted backup (replaces everything except live server flags). */
    fun restore(s: PersistedState) = mutate {
        s.copy(serverRunning = false, serverStarting = false)
    }

    private fun persist() {
        val snapshot = SecretBox.sealState(_state.value)
        scope.launch {
            runCatching { StateFile.save(file.parentFile, snapshot) }
        }
    }

    private fun mutate(block: (PersistedState) -> PersistedState) {
        _state.update(block)
        persist()
    }

    // ---- Keys ----
    fun upsertKey(entry: ApiKeyEntry) = mutate { s ->
        val keys = if (s.keys.any { it.id == entry.id }) s.keys.map { if (it.id == entry.id ) entry else it }
                   else s.keys + entry
        s.copy(keys = keys)
    }

    fun deleteKey(id: String) = mutate { s ->
        s.copy(
            keys = s.keys.filterNot { it.id == id },
            profiles = s.profiles.map { p -> p.copy(keyIds = p.keyIds.filterNot { it == id }) }
        )
    }

    fun moveKey(id: String, up: Boolean) = mutate { s ->
        val list = s.keys.toMutableList()
        val i = list.indexOfFirst { it.id == id }
        val j = if (up) i - 1 else i + 1
        if (i < 0 || j < 0 || j >= list.size) return@mutate s
        val tmp = list[i]; list[i] = list[j]; list[j] = tmp
        s.copy(keys = list)
    }

    fun toggleKey(id: String) = mutate { s ->
        s.copy(keys = s.keys.map { if (it.id == id) it.copy(enabled = !it.enabled) else it })
    }

    fun setCooldown(id: String, until: Long, reason: String) = mutate { s ->
        s.copy(keys = s.keys.map {
            if (it.id == id) it.copy(cooldownUntil = until, cooldownReason = reason) else it
        })
    }

    fun clearCooldown(id: String) = setCooldown(id, 0, "")

    fun updateQuota(id: String, remaining: Long, resetAt: Long) = mutate { s ->
        s.copy(keys = s.keys.map {
            if (it.id == id) it.copy(quotaRemaining = remaining, quotaResetAt = resetAt) else it
        })
    }

    fun recordResult(id: String, success: Boolean) = mutate { s ->
        s.copy(
            totalRequests = s.totalRequests + 1,
            keys = s.keys.map {
                if (it.id != id) it
                else if (success) it.copy(successCount = it.successCount + 1, lastUsed = System.currentTimeMillis())
                else it.copy(failCount = it.failCount + 1, lastUsed = System.currentTimeMillis())
            }
        )
    }

    fun recordFailover() = mutate { it.copy(totalFailovers = it.totalFailovers + 1) }

    // ---- Profiles ----
    fun upsertProfile(p: Profile) = mutate { s ->
        val list = if (s.profiles.any { it.id == p.id }) s.profiles.map { if (it.id == p.id) p else it }
                   else s.profiles + p
        s.copy(profiles = list)
    }

    fun deleteProfile(id: String) = mutate { s ->
        s.copy(
            profiles = s.profiles.filterNot { it.id == id },
            settings = if (s.settings.defaultProfileId == id) s.settings.copy(defaultProfileId = "") else s.settings
        )
    }

    // ---- Settings ----
    fun updateSettings(block: (AppSettings) -> AppSettings) = mutate { it.copy(settings = block(it.settings)) }

    // ---- On-device models ----
    /** True when at least one cloud key OR one downloaded+enabled local model can answer. */
    fun hasUsableKey(s: PersistedState = state.value): Boolean =
        s.keys.any { it.enabled && it.apiKey.isNotBlank() } ||
            s.localModels.any { it.enabled && it.downloadedAt > 0 }

    /** True only when a cloud API key can drive Agent tool-calling. On-device models
     *  are text-only chat and cannot run Agent tasks, so they do not count here. */
    fun hasAgentKey(s: PersistedState = state.value): Boolean =
        s.keys.any { it.enabled && it.apiKey.isNotBlank() }

    fun setLocalModel(id: String, enabled: Boolean? = null, downloaded: Boolean? = null) = mutate { s ->
        val cur = s.localModels.firstOrNull { it.id == id } ?: LocalModelEntry(id = id)
        val next = cur.copy(
            enabled = enabled ?: cur.enabled,
            downloadedAt = when (downloaded) { true -> System.currentTimeMillis(); false -> 0; null -> cur.downloadedAt }
        )
        val list = if (s.localModels.any { it.id == id }) s.localModels.map { if (it.id == id) next else it }
                   else s.localModels + next
        s.copy(localModels = list)
    }

    fun removeLocalModel(id: String) = mutate { s -> s.copy(localModels = s.localModels.filterNot { it.id == id }) }

    fun setServerRunning(running: Boolean) = mutate { it.copy(serverRunning = running, serverStarting = false) }

    fun setServerStarting(starting: Boolean) = mutate { it.copy(serverStarting = starting) }

    // ---- Chat ----
    fun upsertSession(session: ChatSession) = mutate { s ->
        val capped = if (session.messages.size > 500) session.copy(messages = session.messages.takeLast(500)) else session
        val list = if (s.chatSessions.any { it.id == capped.id })
            s.chatSessions.map { if (it.id == capped.id) capped else it }
        else (listOf(capped) + s.chatSessions).take(200)
        s.copy(chatSessions = list)
    }

    fun deleteSession(id: String) = mutate { s -> s.copy(chatSessions = s.chatSessions.filterNot { it.id == id }) }

    fun upsertProject(p: ChatProject) = mutate { s ->
        val list = if (s.chatProjects.any { it.id == p.id }) s.chatProjects.map { if (it.id == p.id) p else it }
        else s.chatProjects + p
        s.copy(chatProjects = list)
    }

    fun deleteProject(id: String) = mutate { s ->
        s.copy(
            chatProjects = s.chatProjects.filterNot { it.id == id },
            chatSessions = s.chatSessions.map { if (it.projectId == id) it.copy(projectId = "") else it }
        )
    }

    // ---- Agent ----
    fun upsertAgentSession(session: AgentSession) = mutate { s ->
        val capped = if (session.steps.size > 400) session.copy(steps = session.steps.takeLast(400)) else session
        val list = if (s.agentSessions.any { it.id == capped.id })
            s.agentSessions.map { if (it.id == capped.id) capped else it }
        else (listOf(capped) + s.agentSessions).take(100)
        s.copy(agentSessions = list)
    }

    fun deleteAgentSession(id: String) = mutate { s -> s.copy(agentSessions = s.agentSessions.filterNot { it.id == id }) }

    // ---- Logs ----
    fun log(entry: LogEntry) = mutate { s ->
        s.copy(logs = (listOf(entry) + s.logs).take(300))
    }

    fun clearLogs() = mutate { it.copy(logs = emptyList()) }

    fun keyStatus(k: ApiKeyEntry, now: Long = System.currentTimeMillis()): String = when {
        !k.enabled -> "Disabled"
        k.cooldownUntil > now -> "Cooling Down"
        else -> "Active"
    }
}

object Net {
    /** Best-effort LAN IPv4 address (Wi-Fi preferred). */
    fun localIpv4(): String {
        return runCatching {
            val ifaces = NetworkInterface.getNetworkInterfaces().toList()
            val ordered = ifaces.sortedByDescending { it.name.startsWith("wlan") || it.name.startsWith("ap") }
            for (iface in ordered) {
                if (!iface.isUp || iface.isLoopback) continue
                for (addr in iface.inetAddresses.toList()) {
                    if (addr is Inet4Address && !addr.isLoopbackAddress && addr.isSiteLocalAddress) {
                        return addr.hostAddress ?: ""
                    }
                }
            }
            ""
        }.getOrDefault("")
    }
}