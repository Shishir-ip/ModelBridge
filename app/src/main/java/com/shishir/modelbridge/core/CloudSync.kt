package com.shishir.modelbridge.core

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.Base64
import java.util.concurrent.TimeUnit

/**
 * v1.7 #12 — encrypted multi-device sync through the user's own private GitHub repo.
 * The backup blob is encrypted with the user's password BEFORE upload (same
 * BackupCrypto as local backups); GitHub only ever stores ciphertext.
 */
object CloudSync {
    private const val REPO = "modelbridge-sync"
    private const val FILE = "backup.mbenc"
    private val http = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS).readTimeout(60, TimeUnit.SECONDS).build()
    private val json = Json { ignoreUnknownKeys = true }

    private fun api(method: String, path: String, body: String? = null): Pair<Int, String> {
        val token = Store.state.value.settings.githubToken
        require(token.isNotBlank()) { "Connect GitHub first (Settings → Agent)." }
        val b = Request.Builder().url("https://api.github.com$path")
            .header("Authorization", "Bearer $token")
            .header("Accept", "application/vnd.github+json")
            .header("X-GitHub-Api-Version", "2022-11-28")
        if (body != null) b.method(method, body.toRequestBody("application/json".toMediaType()))
        else if (method != "GET") b.method(method, "".toRequestBody("application/json".toMediaType()))
        http.newCall(b.build()).execute().use { r -> return r.code to (r.body?.string() ?: "") }
    }

    private fun owner(): String = Store.state.value.settings.githubUser.ifBlank {
        throw IllegalStateException("Connect GitHub first (Settings → Agent).")
    }

    /** Encrypt the whole current state and push it to the private sync repo. */
    fun push(password: String): Result<String> = runCatching {
        require(password.length >= 4) { "Choose a sync password (4+ characters)." }
        val o = owner()
        // ensure repo exists (private, initialized so the Contents API works)
        val (head, _) = api("GET", "/repos/$o/$REPO")
        if (head == 404) {
            val (c, body) = api("POST", "/user/repos",
                buildJsonObject { put("name", REPO); put("private", true); put("auto_init", true)
                    put("description", "Encrypted ModelBridge sync backup (ciphertext only)") }.toString())
            if (c !in 200..299) throw IllegalStateException("Could not create sync repo: ${GitHubBuild.apiError(body)}")
        }
        val stateJson = Json.encodeToString(PersistedState.serializer(), Store.state.value)
        val blob = BackupCrypto.encrypt(stateJson, password)
        val b64 = Base64.getEncoder().encodeToString(blob.toByteArray())
        // existing file sha is required for updates
        val (gc, gb) = api("GET", "/repos/$o/$REPO/contents/$FILE")
        val sha = if (gc == 200) runCatching {
            json.parseToJsonElement(gb).jsonObject["sha"]?.jsonPrimitive?.content
        }.getOrNull() else null
        val putBody = buildJsonObject {
            put("message", "ModelBridge sync " + java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", java.util.Locale.US).format(java.util.Date()))
            put("content", b64)
            if (sha != null) put("sha", sha)
        }.toString()
        val (pc, pb) = api("PUT", "/repos/$o/$REPO/contents/$FILE", putBody)
        if (pc !in 200..299) throw IllegalStateException("Upload failed: ${GitHubBuild.apiError(pb)}")
        "Synced to private repo $o/$REPO (encrypted)."
    }

    /** Download the cloud backup, decrypt with the password and restore it. */
    fun pull(password: String): Result<String> = runCatching {
        val o = owner()
        val (gc, gb) = api("GET", "/repos/$o/$REPO/contents/$FILE")
        if (gc == 404) throw IllegalStateException("No cloud backup yet — push one from your other device first.")
        if (gc != 200) throw IllegalStateException("Download failed: ${GitHubBuild.apiError(gb)}")
        val content = json.parseToJsonElement(gb).jsonObject["content"]?.jsonPrimitive?.content
            ?: throw IllegalStateException("Backup file is empty")
        val blob = String(Base64.getMimeDecoder().decode(content))
        val stateJson = BackupCrypto.decrypt(blob, password)
        val state = Json.decodeFromString(PersistedState.serializer(), stateJson)
        Store.restore(state)
        "Restored ${state.keys.size} keys, ${state.chatSessions.size} chats, ${state.agentSessions.size} agent tasks from the cloud."
    }
}