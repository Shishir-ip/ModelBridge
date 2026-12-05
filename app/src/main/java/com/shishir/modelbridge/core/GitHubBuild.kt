package com.shishir.modelbridge.core

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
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
            "DELETE" -> rb.delete()
        }
        val resp = client.newCall(rb.build()).execute()
        return resp.use { it.code to (it.body?.string() ?: "") }
    }

    private fun obj(s: String): JsonObject = runCatching { json.parseToJsonElement(s).jsonObject }.getOrDefault(buildJsonObject {})

    companion object {
        const val WORKFLOW_PATH = ".github/workflows/build.yml"

        /** Extract GitHub's human-readable error message from an API error body. */
        fun apiError(body: String): String {
            val msg = runCatching {
                Json { ignoreUnknownKeys = true }.parseToJsonElement(body).jsonObject["message"]?.jsonPrimitive?.content
            }.getOrNull()
            return if (msg.isNullOrBlank()) body.take(160) else msg
        }

        /**
         * Validate a token and return (account, error, scope header).
         * Blocking — run on IO. The scope header is empty for fine-grained tokens.
         */
        fun verifyToken(token: String): Triple<JsonObject?, String, String> {
            if (token.isBlank()) return Triple(null, "Token is empty.", "")
            return try {
                val c = OkHttpClient.Builder().connectTimeout(15, TimeUnit.SECONDS).readTimeout(30, TimeUnit.SECONDS).build()
                val req = Request.Builder().url("https://api.github.com/user")
                    .header("Authorization", "Bearer $token")
                    .header("Accept", "application/vnd.github+json")
                    .header("User-Agent", "ModelBridge-Agent").build()
                c.newCall(req).execute().use { resp ->
                    val body = resp.body?.string() ?: ""
                    if (resp.code == 200) {
                        val o = Json { ignoreUnknownKeys = true }.parseToJsonElement(body).jsonObject
                        Triple(o, "", resp.header("X-OAuth-Scopes") ?: "")
                    } else Triple(null, "GitHub rejected the token (HTTP ${resp.code}): ${apiError(body)}", "")
                }
            } catch (e: Exception) {
                Triple(null, "Network error: ${e.message ?: e.javaClass.simpleName}", "")
            }
        }

        /** Build scopes missing from a classic token's X-OAuth-Scopes header.
         *  Blank header (fine-grained token) → nothing reported. */
        fun missingBuildScopes(scopesHeader: String): List<String> {
            if (scopesHeader.isBlank()) return emptyList()
            val granted = scopesHeader.split(',').map { it.trim() }
            return listOf("repo", "workflow").filter { it !in granted }
        }

        /**
         * Managed CI pipeline. Deliberately does NOT use android-actions/setup-android:
         * that action installs the deprecated 'tools' SDK package which Google removed,
         * so it fails on every run. ubuntu-latest runners ship a full Android SDK; we
         * only accept licenses so AGP can auto-download any missing platform/build-tools.
         */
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
      - name: Accept Android SDK licenses
        run: |
          SDKMANAGER="${'$'}ANDROID_HOME/cmdline-tools/latest/bin/sdkmanager"
          if [ ! -x "${'$'}SDKMANAGER" ]; then
            SDKMANAGER="${'$'}(find "${'$'}ANDROID_HOME/cmdline-tools" -name sdkmanager -type f 2>/dev/null | head -n 1)"
          fi
          if [ -n "${'$'}SDKMANAGER" ]; then
            yes | "${'$'}SDKMANAGER" --licenses > /dev/null 2>&1 || true
          fi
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

        /** Accept "owner/repo", a github.com URL, or a .git-suffixed URL; return canonical owner/repo or null. */
        fun parseOwnerRepo(s: String): String? {
            val t = s.trim().removePrefix("https://").removePrefix("http://").removePrefix("www.")
                .removePrefix("github.com/").removeSuffix(".git").trim('/')
            val parts = t.split('/')
            return if (parts.size == 2 && parts.all { it.isNotBlank() && !it.contains(' ') }) t else null
        }
    }

    /**
     * Guarantee the repo has at least one commit on [branch]; returns an error string or null.
     * Handles the auto_init race (first commit lands asynchronously) and pre-existing READMEs
     * (Contents API requires the current file sha on update, else 422).
     */
    private fun ensureInitialized(owner: String, repo: String, branch: String): String? {
        var last = ""
        for (attempt in 0 until 8) {
            if (isCancelled()) return "Stopped"
            val (refCode, _) = api("GET", "/repos/$owner/$repo/git/ref/heads/$branch")
            if (refCode == 200) return null
            val (gc, gb) = api("GET", "/repos/$owner/$repo/contents/README.md")
            val sha = if (gc == 200) obj(gb)["sha"]?.jsonPrimitive?.content else null
            val payload = buildJsonObject {
                put("message", "Initialize repository")
                put("content", android.util.Base64.encodeToString("# $repo\n".toByteArray(), android.util.Base64.NO_WRAP))
                if (sha != null) put("sha", sha)
            }.toString()
            val (ic, ib) = api("PUT", "/repos/$owner/$repo/contents/README.md", payload)
            if (ic == 200 || ic == 201) {
                val (rc2, _) = api("GET", "/repos/$owner/$repo/git/ref/heads/$branch")
                if (rc2 == 200) return null
            }
            last = "HTTP $ic: ${apiError(ib)}"
            Thread.sleep(1500)
        }
        return "Error: repository never became ready ($last). Delete the empty repo $owner/$repo on GitHub, then run github_build again."
    }

    /** Upload a blob; on 409 (empty repo) initialize once and retry. */
    private fun postBlob(owner: String, repo: String, branch: String, b64: String): Pair<Int, String> {
        val payload = buildJsonObject { put("content", b64); put("encoding", "base64") }.toString()
        val first = api("POST", "/repos/$owner/$repo/git/blobs", payload)
        if (first.first == 409 && ensureInitialized(owner, repo, branch) == null)
            return api("POST", "/repos/$owner/$repo/git/blobs", payload)
        return first
    }

    /**
     * Publish a GitHub Release and attach the APK as a downloadable asset; optionally make the
     * repo public so the download link works without a GitHub login. Blocking; run on IO.
     * Reuses an existing release for the same tag (replacing a same-named asset).
     */
    fun release(ownerRepo: String, tag: String, title: String, notes: String, asset: File?,
                makePublic: Boolean, status: (String) -> Unit): String {
        if (token.isBlank()) return "Error: no GitHub token configured. Ask the user to connect GitHub in Settings → Agent."
        val repo = parseOwnerRepo(ownerRepo) ?: return "Error: invalid repository '$ownerRepo' (expected owner/name)."
        try {
            if (makePublic) {
                status("Making repository public…")
                val (pc, pb) = api("PATCH", "/repos/$repo", buildJsonObject { put("private", false) }.toString())
                if (pc != 200) return "Error: could not make repo public (HTTP $pc): ${apiError(pb)}"
            }
            status("Creating release $tag…")
            var (code, body) = api("POST", "/repos/$repo/releases",
                buildJsonObject {
                    put("tag_name", tag); put("name", title.ifBlank { tag })
                    put("body", notes); put("draft", false); put("prerelease", false)
                }.toString())
            if (code == 422) {
                val (gc, gb) = api("GET", "/repos/$repo/releases/tags/$tag")
                if (gc != 200) return "Error: release for $tag already exists but could not be read (HTTP $gc): ${apiError(gb)}"
                code = 200; body = gb
            }
            if (code != 201 && code != 200) return "Error: could not create release (HTTP $code): ${apiError(body)}"
            val rel = obj(body)
            val relId = rel["id"]?.jsonPrimitive?.content ?: return "Error: release id missing."
            val htmlUrl = rel["html_url"]?.jsonPrimitive?.content ?: "https://github.com/$repo/releases/tag/$tag"
            var assetUrl = ""
            if (asset != null && asset.isFile) {
                status("Uploading ${asset.name} to the release…")
                val (_, ab) = api("GET", "/repos/$repo/releases/$relId/assets")
                val existing = runCatching { json.parseToJsonElement(ab).jsonArray }.getOrDefault(JsonArray(emptyList()))
                for (a in existing.map { it.jsonObject }) {
                    if (a["name"]?.jsonPrimitive?.content == asset.name) {
                        val aid = a["id"]?.jsonPrimitive?.content ?: continue
                        api("DELETE", "/repos/$repo/releases/assets/$aid")
                    }
                }
                val upload = Request.Builder()
                    .url("https://uploads.github.com/repos/$repo/releases/$relId/assets?name=" +
                        java.net.URLEncoder.encode(asset.name, "UTF-8"))
                    .header("Authorization", "Bearer $token")
                    .header("Accept", "application/vnd.github+json")
                    .header("User-Agent", "ModelBridge-Agent")
                    .post(asset.readBytes().toRequestBody("application/vnd.android.package-archive".toMediaType()))
                    .build()
                val (uc, ub) = client.newCall(upload).execute().use { it.code to (it.body?.string() ?: "") }
                if (uc != 201) return "Error: asset upload failed (HTTP $uc): ${apiError(ub)}"
                assetUrl = obj(ub)["browser_download_url"]?.jsonPrimitive?.content ?: ""
            }
            return "Release published: $htmlUrl" +
                (if (assetUrl.isNotEmpty()) " — direct APK download: $assetUrl" else "") +
                (if (makePublic) " (repo is public: the link downloads without any login)."
                 else " (repo stays private: downloading requires a GitHub login).") +
                " Give the user these links in your final message; the APK is also installable from the artifact card."
        } catch (e: Exception) {
            return "Error: ${e.message ?: e.javaClass.simpleName}"
        }
    }

    /** Blocking; run on IO. [status] receives human-readable progress lines. */
    /** Publish an HTML site from the workspace to GitHub Pages; returns the public URL. */
    fun pages(root: File, repoName: String, folder: String, status: (String) -> Unit): String {
        if (token.isBlank()) return "Error: no GitHub token configured. Ask the user to connect GitHub in Settings → Agent."
        try {
            status("Connecting to GitHub…")
            val (userCode, userBody) = api("GET", "/user")
            if (userCode != 200) return "Error: GitHub token rejected (HTTP $userCode): ${apiError(userBody)}"
            val owner = obj(userBody)["login"]?.jsonPrimitive?.content ?: return "Error: could not read GitHub user."
            val repo = sanitizeRepoName(repoName)
            status("Preparing repository $owner/$repo…")
            val (createCode, createBody) = api("POST", "/user/repos",
                buildJsonObject { put("name", repo); put("private", false); put("auto_init", true); put("description", "Published by ModelBridge Agent") }.toString())
            if (createCode != 201 && createCode != 422) return "Error: could not create repo (HTTP $createCode): ${apiError(createBody)}"
            var branch = "main"
            for (i in 0 until 5) {
                val (rc, rb) = api("GET", "/repos/$owner/$repo")
                if (rc == 200) { branch = obj(rb)["default_branch"]?.jsonPrimitive?.content ?: "main"; break }
                Thread.sleep(1000)
            }
            val initErr = ensureInitialized(owner, repo, branch)
            if (initErr != null) return initErr
            val base = if (folder.isBlank()) root else AgentTools.resolve(root, folder)
            if (!base.isDirectory) return "Error: folder '$folder' not found in the workspace."
            val files = base.walkTopDown()
                .filter { it.isFile && !it.path.contains(".mb-checkpoints") && it.length() <= 2_000_000 }
                .take(200).toList()
            if (files.none { it.name.equals("index.html", true) })
                return "Error: no index.html found${if (folder.isBlank()) "" else " in '$folder'"}. Write the site first."
            status("Uploading ${files.size} site file(s)…")
            val treeEntries = mutableListOf<JsonObject>()
            for (f in files) {
                if (isCancelled()) return "Stopped"
                val rel = f.relativeTo(base).path.replace('\\', '/')
                val b64 = android.util.Base64.encodeToString(f.readBytes(), android.util.Base64.NO_WRAP)
                val (code, body) = postBlob(owner, repo, branch, b64)
                if (code != 201) return "Error: upload failed for $rel (HTTP $code): ${apiError(body)}"
                val sha = obj(body)["sha"]?.jsonPrimitive?.content ?: continue
                treeEntries.add(buildJsonObject { put("path", rel); put("mode", "100644"); put("type", "blob"); put("sha", sha) })
            }
            val (treeCode, treeBody) = api("POST", "/repos/$owner/$repo/git/trees",
                buildJsonObject { putJsonArray("tree") { treeEntries.forEach { add(it) } } }.toString())
            val treeSha = obj(treeBody)["sha"]?.jsonPrimitive?.content
                ?: return "Error: tree creation failed (HTTP $treeCode): ${apiError(treeBody)}"
            val (refCode, refBody) = api("GET", "/repos/$owner/$repo/git/ref/heads/$branch")
            val parent = if (refCode == 200) obj(obj(refBody)["object"]?.toString() ?: "{}")["sha"]?.jsonPrimitive?.content else null
            val (commitCode, commitResp) = api("POST", "/repos/$owner/$repo/git/commits", buildJsonObject {
                put("message", "ModelBridge Agent site publish")
                put("tree", treeSha)
                if (parent != null) putJsonArray("parents") { add(parent) }
            }.toString())
            if (commitCode != 201) return "Error: commit failed (HTTP $commitCode): ${apiError(commitResp)}"
            val commitSha = obj(commitResp)["sha"]?.jsonPrimitive?.content ?: return "Error: commit sha missing."
            val refResult = if (parent != null) api("PATCH", "/repos/$owner/$repo/git/refs/heads/$branch",
                buildJsonObject { put("sha", commitSha); put("force", true) }.toString())
            else api("POST", "/repos/$owner/$repo/git/refs",
                buildJsonObject { put("ref", "refs/heads/$branch"); put("sha", commitSha) }.toString())
            if (refResult.first !in 200..299) return "Error: branch update failed (HTTP ${refResult.first}): ${apiError(refResult.second)}"
            status("Enabling GitHub Pages…")
            val (pgCode, pgBody) = api("POST", "/repos/$owner/$repo/pages",
                buildJsonObject { putJsonObject("source") { put("branch", branch); put("path", "/") } }.toString())
            if (pgCode !in 200..299 && pgCode != 409) return "Error: could not enable Pages (HTTP $pgCode): ${apiError(pgBody)}"
            var url = "https://$owner.github.io/$repo/"
            for (i in 0 until 12) {
                if (isCancelled()) return "Stopped"
                Thread.sleep(5000)
                val (gc, gb) = api("GET", "/repos/$owner/$repo/pages")
                if (gc == 200) {
                    val o = obj(gb)
                    url = o["html_url"]?.jsonPrimitive?.content ?: url
                    if (o["status"]?.jsonPrimitive?.content == "built") break
                }
            }
            return "Published site: $url (public, no login needed). Repo: https://github.com/$owner/$repo — share the URL with the user."
        } catch (e: Exception) {
            return "Error: pages publish failed: ${e.message ?: e.javaClass.simpleName}"
        }
    }

    fun run(root: File, repoName: String, commitMessage: String, status: (String) -> Unit): String {
        if (token.isBlank()) return "Error: no GitHub token configured. Ask the user to connect GitHub (classic token with repo + workflow scopes) in Settings → Agent."
        try {
            status("Connecting to GitHub…")
            val (userCode, userBody) = api("GET", "/user")
            if (userCode != 200) return "Error: GitHub token rejected (HTTP $userCode): ${apiError(userBody)}. Ask the user to reconnect in Settings → Agent."
            val owner = obj(userBody)["login"]?.jsonPrimitive?.content ?: return "Error: could not read GitHub user."
            val repo = sanitizeRepoName(repoName)

            status("Preparing repository $owner/$repo…")
            val (createCode, createBody) = api("POST", "/user/repos",
                buildJsonObject { put("name", repo); put("private", true); put("auto_init", true); put("description", "Built by ModelBridge Agent") }.toString())
            if (createCode != 201 && createCode != 422) return "Error: could not create repo (HTTP $createCode): ${apiError(createBody)}"

            // The Git Data API returns 409 "Git Repository is empty" until the repo has a commit.
            // auto_init's first commit can land asynchronously, and a pre-existing repo may use a
            // different default branch — so read the real branch, then wait for / create commit #1.
            var branch = "main"
            for (i in 0 until 5) {
                val (rc, rb) = api("GET", "/repos/$owner/$repo")
                if (rc == 200) { branch = obj(rb)["default_branch"]?.jsonPrimitive?.content ?: "main"; break }
                Thread.sleep(1000)
            }
            val initErr = ensureInitialized(owner, repo, branch)
            if (initErr != null) return initErr

            // collect project files (the CI workflow is always supplied by this tool —
            // agent-written workflows are ignored so a broken pipeline can't block builds)
            val files = root.walkTopDown()
                .filter { it.isFile }
                .filter { f ->
                    val rel = f.relativeTo(root).path.replace('\\', '/')
                    rel != WORKFLOW_PATH &&
                        !rel.startsWith(".git/") && !rel.contains("/build/") && !rel.startsWith("build/") &&
                        !rel.startsWith("build-output/") && f.length() <= 2_000_000
                }
                .take(250).toList()
            if (files.isEmpty()) return "Error: the workspace has no files to build. Write the project files first."

            status("Uploading ${files.size} file(s)…")

            // blobs
            val treeEntries = mutableListOf<JsonObject>()
            for (f in files) {
                if (isCancelled()) return "Stopped"
                val rel = f.relativeTo(root).path.replace('\\', '/')
                val b64 = android.util.Base64.encodeToString(f.readBytes(), android.util.Base64.NO_WRAP)
                val (code, body) = postBlob(owner, repo, branch, b64)
                if (code != 201) return "Error: blob upload failed for $rel (HTTP $code): ${apiError(body)}"
                val sha = obj(body)["sha"]?.jsonPrimitive?.content ?: continue
                treeEntries.add(buildJsonObject { put("path", rel); put("mode", "100644"); put("type", "blob"); put("sha", sha) })
            }
            // always upload the managed workflow (replaces any agent-written one)
            run {
                val b64 = android.util.Base64.encodeToString(WORKFLOW_YAML.toByteArray(), android.util.Base64.NO_WRAP)
                val (code, body) = postBlob(owner, repo, branch, b64)
                if (code != 201) return "Error: workflow upload failed (HTTP $code): ${apiError(body)}"
                val sha = obj(body)["sha"]?.jsonPrimitive?.content ?: return "Error: workflow blob sha missing."
                treeEntries.add(buildJsonObject { put("path", WORKFLOW_PATH); put("mode", "100644"); put("type", "blob"); put("sha", sha) })
            }

            val (treeCode, treeBody) = api("POST", "/repos/$owner/$repo/git/trees",
                buildJsonObject { putJsonArray("tree") { treeEntries.forEach { add(it) } } }.toString())
            val treeSha = obj(treeBody)["sha"]?.jsonPrimitive?.content
                ?: return "Error: tree creation failed (HTTP $treeCode): ${apiError(treeBody)}"

            // parent commit if branch exists
            val (refCode, refBody) = api("GET", "/repos/$owner/$repo/git/ref/heads/$branch")
            val parent = if (refCode == 200) obj(obj(refBody)["object"]?.toString() ?: "{}")["sha"]?.jsonPrimitive?.content else null

            val commitBody = buildJsonObject {
                put("message", commitMessage.ifBlank { "ModelBridge Agent build" })
                put("tree", treeSha)
                if (parent != null) putJsonArray("parents") { add(parent) }
            }.toString()
            val (commitCode, commitResp) = api("POST", "/repos/$owner/$repo/git/commits", commitBody)
            if (commitCode != 201) return "Error: commit failed (HTTP $commitCode): ${apiError(commitResp)}"
            val commitSha = obj(commitResp)["sha"]?.jsonPrimitive?.content ?: return "Error: commit sha missing."

            val refPayload = buildJsonObject { put("sha", commitSha); put("force", true) }.toString()
            val refResult = if (parent != null) api("PATCH", "/repos/$owner/$repo/git/refs/heads/$branch", refPayload)
            else api("POST", "/repos/$owner/$repo/git/refs", buildJsonObject { put("ref", "refs/heads/$branch"); put("sha", commitSha) }.toString())
            if (refResult.first !in 200..299) return "Error: branch update failed (HTTP ${refResult.first}): ${apiError(refResult.second)}"

            // Trigger + poll, with one automatic retry when an environment step fails
            // (checkout / JDK / Gradle / SDK setup). Compile failures are NOT retried —
            // their real error annotations are returned so the agent can fix the code.
            var runId = 0L
            var conclusion = ""
            var failedStep = ""
            var failDetails = ""
            for (attempt in 0 until 2) {
                if (isCancelled()) return "Stopped"
                status(if (attempt == 0) "Triggering cloud build…" else "Environment step failed — retrying the cloud build once…")
                val dispatchAt = System.currentTimeMillis()
                val (dispCode, dispBody) = api("POST", "/repos/$owner/$repo/actions/workflows/build.yml/dispatches",
                    buildJsonObject { put("ref", branch) }.toString())
                if (dispCode != 204) return "Error: could not trigger workflow (HTTP $dispCode): ${dispBody.take(200)}"

                runId = 0L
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
                conclusion = ""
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
                if (conclusion == "success") break

                // gather the failed step + GitHub's error annotations (the real compiler messages)
                failedStep = "unknown step"; failDetails = ""
                val (_, jobsBody) = api("GET", "/repos/$owner/$repo/actions/runs/$runId/jobs")
                val failedJob = obj(jobsBody)["jobs"]?.jsonArray?.map { it.jsonObject }
                    ?.firstOrNull { it["conclusion"]?.jsonPrimitive?.content == "failure" }
                if (failedJob != null) {
                    failedStep = failedJob["steps"]?.jsonArray?.map { it.jsonObject }
                        ?.firstOrNull { it["conclusion"]?.jsonPrimitive?.content == "failure" }
                        ?.get("name")?.jsonPrimitive?.content ?: "unknown step"
                    val checkRunId = failedJob["check_run_url"]?.jsonPrimitive?.content
                        ?.substringAfterLast('/')?.toLongOrNull()
                    if (checkRunId != null) {
                        val (_, annBody) = api("GET", "/repos/$owner/$repo/check-runs/$checkRunId/annotations")
                        failDetails = runCatching {
                            json.parseToJsonElement(annBody).jsonArray.mapNotNull { it.jsonObject["message"]?.jsonPrimitive?.content }
                                .filter { it.isNotBlank() }.take(4).joinToString("\n").take(1800)
                        }.getOrDefault("")
                    }
                }
                val envFailure = listOf("checkout", "setup-java", "setup-gradle", "Accept Android SDK", "Set up job")
                    .any { failedStep.contains(it, ignoreCase = true) }
                if (!envFailure || attempt == 1) break
                Thread.sleep(15_000)
            }
            if (conclusion != "success") {
                return "Error: cloud build ${conclusion.ifEmpty { "timed out" }} (failed step: $failedStep)." +
                    (if (failDetails.isNotEmpty()) "\nError details:\n$failDetails\n" else " ") +
                    "Logs: https://github.com/$owner/$repo/actions/runs/$runId — read the error details, fix the project files, then run github_build again. Never ask the user to build manually."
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