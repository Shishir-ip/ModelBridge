package com.shishir.modelbridge.core

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.File
import java.util.concurrent.TimeUnit
import java.util.zip.ZipInputStream

/**
 * Cloud APK build orchestrated entirely from the phone:
 * push the workspace to a private GitHub repo → trigger an Actions workflow
 * that compiles + signs the APK → poll → download the artifact into the workspace.
 */
class GitHubBuild(
    private val token: String,
    private val isCancelled: () -> Boolean = { false }
) {
    private val json = Json { ignoreUnknownKeys = true }
    private val client = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(120, TimeUnit.SECONDS)
        .writeTimeout(120, TimeUnit.SECONDS)
        .build()

    private fun api(method: String, path: String, body: String? = null): Pair<Int, String> {
        val rb = Request.Builder()
            .url(if (path.startsWith("http")) path else "https://api.github.com$path")
            .header("Authorization", "Bearer $token")
            .header("Accept", "application/vnd.github+json")
            .header("User-Agent", "ModelBridge-Agent")
        when (method) {
            "GET" -> rb.get()
            "POST" -> rb.post((body ?: "{}").toRequestBody("application/json".toMediaType()))
            "PATCH" -> rb.patch((body ?: "{}").toRequestBody("application/json".toMediaType()))
            "PUT" -> rb.put((body ?: "{}").toRequestBody("application/json".toMediaType()))
        }
        val resp = client.newCall(rb.build()).execute()
        return resp.use { it.code to (it.body?.string() ?: "") }
    }

    private fun obj(s: String): JsonObject = runCatching { json.parseToJsonElement(s).jsonObject }.getOrDefault(buildJsonObject {})

    companion object {
        const val WORKFLOW_PATH = ".github/workflows/build.yml"

        val WORKFLOW_YAML = """
name: Build APK
on:
  workflow_dispatch:
jobs:
  build:
    runs-on: ubuntu-latest
    steps:
      - uses: actions/checkout@v4
      - uses: actions/setup-java@v4
        with:
          distribution: temurin
          java-version: '17'
      - uses: android-actions/setup-android@v3
      - uses: gradle/actions/setup-gradle@v4
        with:
          gradle-version: '8.13'
      - name: Generate signing key
        run: keytool -genkeypair -keystore ci.keystore -alias ci -keyalg RSA -keysize 2048 -validity 10000 -storepass android -keypass android -dname "CN=ModelBridge CI"
      - name: Build signed release APK
        run: >-
          gradle assembleRelease --no-daemon
          -Pandroid.injected.signing.store.file=${'$'}PWD/ci.keystore
          -Pandroid.injected.signing.store.password=android
          -Pandroid.injected.signing.key.alias=ci
          -Pandroid.injected.signing.key.password=android
      - uses: actions/upload-artifact@v4
        with:
          name: apk
          path: app/build/outputs/apk/release/*.apk
""".trimStart()

        fun sanitizeRepoName(name: String): String =
            name.trim().lowercase().replace(Regex("[^A-Za-z0-9._-]"), "-").trim('-').ifEmpty { "agent-app" }.take(90)
    }

    /** Blocking; run on IO. [status] receives human-readable progress lines. */
    fun run(root: File, repoName: String, commitMessage: String, status: (String) -> Unit): String {
        if (token.isBlank()) return "Error: no GitHub token configured. Ask the user to add a GitHub personal access token (repo + workflow scopes) in Settings → Agent."
        try {
            status("Connecting to GitHub…")
            val (userCode, userBody) = api("GET", "/user")
            if (userCode != 200) return "Error: GitHub token rejected (HTTP $userCode). Ask the user to check the token in Settings → Agent."
            val owner = obj(userBody)["login"]?.jsonPrimitive?.content ?: return "Error: could not read GitHub user."
            val repo = sanitizeRepoName(repoName)

            status("Preparing repository $owner/$repo…")
            val (createCode, _) = api("POST", "/user/repos",
                buildJsonObject { put("name", repo); put("private", true); put("description", "Built by ModelBridge Agent") }.toString())
            if (createCode != 201 && createCode != 422) return "Error: could not create repo (HTTP $createCode)."

            // collect project files
            val files = root.walkTopDown()
                .filter { it.isFile }
                .filter { f ->
                    val rel = f.relativeTo(root).path.replace('\\', '/')
                    !rel.startsWith(".git/") && !rel.contains("/build/") && !rel.startsWith("build/") &&
                        !rel.startsWith("build-output/") && f.length() <= 2_000_000
                }
                .take(250).toList()
            if (files.isEmpty()) return "Error: the workspace has no files to build. Write the project files first."

            val hasWorkflow = files.any { it.relativeTo(root).path.replace('\\', '/') == WORKFLOW_PATH }
            status("Uploading ${files.size} file(s)…")

            // blobs
            val treeEntries = mutableListOf<JsonObject>()
            for (f in files) {
                if (isCancelled()) return "Stopped"
                val rel = f.relativeTo(root).path.replace('\\', '/')
                val b64 = android.util.Base64.encodeToString(f.readBytes(), android.util.Base64.NO_WRAP)
                val (code, body) = api("POST", "/repos/$owner/$repo/git/blobs",
                    buildJsonObject { put("content", b64); put("encoding", "base64") }.toString())
                if (code != 201) return "Error: blob upload failed for $rel (HTTP $code)."
                val sha = obj(body)["sha"]?.jsonPrimitive?.content ?: continue
                treeEntries.add(buildJsonObject { put("path", rel); put("mode", "100644"); put("type", "blob"); put("sha", sha) })
            }
            if (!hasWorkflow) {
                val b64 = android.util.Base64.encodeToString(WORKFLOW_YAML.toByteArray(), android.util.Base64.NO_WRAP)
                val (code, body) = api("POST", "/repos/$owner/$repo/git/blobs",
                    buildJsonObject { put("content", b64); put("encoding", "base64") }.toString())
                if (code == 201) {
                    val sha = obj(body)["sha"]?.jsonPrimitive?.content
                    if (sha != null) treeEntries.add(buildJsonObject { put("path", WORKFLOW_PATH); put("mode", "100644"); put("type", "blob"); put("sha", sha) })
                }
            }

            val (_, treeBody) = api("POST", "/repos/$owner/$repo/git/trees",
                buildJsonObject { putJsonArray("tree") { treeEntries.forEach { add(it) } } }.toString())
            val treeSha = obj(treeBody)["sha"]?.jsonPrimitive?.content ?: return "Error: tree creation failed."

            // parent commit if branch exists
            val (refCode, refBody) = api("GET", "/repos/$owner/$repo/git/ref/heads/main")
            val parent = if (refCode == 200) obj(obj(refBody)["object"]?.toString() ?: "{}")["sha"]?.jsonPrimitive?.content else null

            val commitBody = buildJsonObject {
                put("message", commitMessage.ifBlank { "ModelBridge Agent build" })
                put("tree", treeSha)
                if (parent != null) putJsonArray("parents") { add(parent) }
            }.toString()
            val (commitCode, commitResp) = api("POST", "/repos/$owner/$repo/git/commits", commitBody)
            if (commitCode != 201) return "Error: commit failed (HTTP $commitCode)."
            val commitSha = obj(commitResp)["sha"]?.jsonPrimitive?.content ?: return "Error: commit sha missing."

            val refPayload = buildJsonObject { put("sha", commitSha); put("force", true) }.toString()
            val refResult = if (parent != null) api("PATCH", "/repos/$owner/$repo/git/refs/heads/main", refPayload)
            else api("POST", "/repos/$owner/$repo/git/refs", buildJsonObject { put("ref", "refs/heads/main"); put("sha", commitSha) }.toString())
            if (refResult.first !in 200..299) return "Error: branch update failed (HTTP ${refResult.first})."

            status("Triggering cloud build…")
            val dispatchAt = System.currentTimeMillis()
            val (dispCode, dispBody) = api("POST", "/repos/$owner/$repo/actions/workflows/build.yml/dispatches",
                buildJsonObject { put("ref", "main") }.toString())
            if (dispCode != 204) return "Error: could not trigger workflow (HTTP $dispCode): ${dispBody.take(200)}"

            // find the run
            var runId = 0L
            for (i in 0 until 12) {
                if (isCancelled()) return "Stopped"
                Thread.sleep(5000)
                val (_, runsBody) = api("GET", "/repos/$owner/$repo/actions/runs?event=workflow_dispatch&per_page=10")
                val runs = obj(runsBody)["workflow_runs"]?.jsonArray ?: continue
                val match = runs.map { it.jsonObject }.firstOrNull { r ->
                    val created = r["created_at"]?.jsonPrimitive?.content ?: ""
                    val ts = runCatching { java.time.Instant.parse(created).toEpochMilli() }.getOrDefault(0L)
                    ts >= dispatchAt - 60_000
                }
                if (match != null) { runId = match["id"]?.jsonPrimitive?.content?.toLongOrNull() ?: 0L; break }
            }
            if (runId == 0L) return "Error: workflow run did not appear. Check https://github.com/$owner/$repo/actions"

            status("Cloud build running (compile + sign)…")
            var conclusion = ""
            val deadline = System.currentTimeMillis() + 15 * 60_000
            var polls = 0
            while (System.currentTimeMillis() < deadline) {
                if (isCancelled()) return "Stopped"
                Thread.sleep(10_000)
                polls++
                val (_, runBody) = api("GET", "/repos/$owner/$repo/actions/runs/$runId")
                val ro = obj(runBody)
                val st = ro["status"]?.jsonPrimitive?.content ?: ""
                if (st == "completed") { conclusion = ro["conclusion"]?.jsonPrimitive?.content ?: ""; break }
                if (polls % 3 == 0) status("Cloud build still running… (${polls * 10}s)")
            }
            if (conclusion != "success") {
                val (_, jobsBody) = api("GET", "/repos/$owner/$repo/actions/runs/$runId/jobs")
                val failedStep = obj(jobsBody)["jobs"]?.jsonArray?.map { it.jsonObject }
                    ?.flatMap { it["steps"]?.jsonArray ?: kotlinx.serialization.json.JsonArray(emptyList()) }
                    ?.map { it.jsonObject }
                    ?.firstOrNull { it["conclusion"]?.jsonPrimitive?.content == "failure" }
                    ?.get("name")?.jsonPrimitive?.content ?: "unknown step"
                return "Error: cloud build ${conclusion.ifEmpty { "timed out" }} (failed step: $failedStep). Logs: https://github.com/$owner/$repo/actions/runs/$runId — read the error, fix the project files, then run github_build again."
            }

            status("Downloading APK…")
            val (_, artsBody) = api("GET", "/repos/$owner/$repo/actions/runs/$runId/artifacts")
            val art = obj(artsBody)["artifacts"]?.jsonArray?.map { it.jsonObject }?.firstOrNull()
                ?: return "Error: no artifact produced. Logs: https://github.com/$owner/$repo/actions/runs/$runId"
            val dlUrl = art["archive_download_url"]?.jsonPrimitive?.content ?: return "Error: artifact URL missing."
            val req = Request.Builder().url(dlUrl)
                .header("Authorization", "Bearer $token").header("User-Agent", "ModelBridge-Agent").build()
            val outDir = File(root, "build-output").apply { mkdirs() }
            var apkPath = ""
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return "Error: artifact download HTTP ${resp.code}"
                ZipInputStream(resp.body?.byteStream() ?: return "Error: empty artifact").use { zip ->
                    var entry = zip.nextEntry
                    while (entry != null) {
                        if (!entry.isDirectory && entry.name.endsWith(".apk")) {
                            val name = File(entry.name).name
                            val out = File(outDir, name)
                            out.outputStream().use { zip.copyTo(it) }
                            apkPath = "build-output/$name"
                        }
                        entry = zip.nextEntry
                    }
                }
            }
            if (apkPath.isEmpty()) return "Error: artifact contained no APK."
            val size = File(root, apkPath).length()
            return "Build succeeded. Signed APK saved at $apkPath (${size / 1024} KB) — shown to the user with an Install button. Repo: https://github.com/$owner/$repo"
        } catch (e: Exception) {
            return "Error: ${e.message ?: e.javaClass.simpleName}"
        }
    }
}