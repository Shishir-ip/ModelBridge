package com.shishir.modelbridge.core

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import com.shishir.modelbridge.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.util.concurrent.TimeUnit

data class UpdateInfo(
    val version: String,
    val changelog: String,
    val releaseUrl: String,
    val apkUrl: String,
    val apkSize: Long
)

/** Distinguishes "no update" from "check failed" — a failed check must never
 *  be reported as "you're up to date". */
sealed class CheckResult {
    data class Available(val info: UpdateInfo) : CheckResult()
    object UpToDate : CheckResult()
    data class Error(val message: String) : CheckResult()
}

object Updater {
    const val REPO = "Shishir-ip/ModelBridge"
    const val REPO_URL = "https://github.com/$REPO"
    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS).readTimeout(30, TimeUnit.SECONDS).build()
    private val json = Json { ignoreUnknownKeys = true }

    val downloadProgress = MutableStateFlow(-1f)   // -1 idle, 0..1 downloading, 2 done
    var downloadedFile: File? = null

    /**
     * Two independent paths so a rate-limited/blocked API can't fake "up to date":
     * 1) api.github.com releases/latest (authenticated when a token is stored, no-cache)
     * 2) github.com releases.atom + expanded_assets HTML — NOT API-rate-limited.
     */
    suspend fun check(): CheckResult = withContext(Dispatchers.IO) {
        val api = runCatching { checkApi() }.getOrNull()
        if (api != null) return@withContext api
        val atom = runCatching { checkAtom() }.getOrNull()
        if (atom != null) return@withContext atom
        CheckResult.Error("Couldn't reach GitHub. Check your connection and try again.")
    }

    private fun checkApi(): CheckResult? {
        val token = runCatching { Store.state.value.settings.githubToken }.getOrDefault("")
        val b = Request.Builder()
            .url("https://api.github.com/repos/$REPO/releases/latest")
            .header("Accept", "application/vnd.github+json")
            .header("User-Agent", "ModelBridge-Android")
            .header("Cache-Control", "no-cache")
            .header("Pragma", "no-cache")
        if (token.isNotBlank()) b.header("Authorization", "Bearer $token")
        val resp = client.newCall(b.build()).execute()
        val body = resp.body?.string() ?: ""
        val ok = resp.isSuccessful
        resp.close()
        if (!ok) return null
        val o = runCatching { json.parseToJsonElement(body).jsonObject }.getOrNull() ?: return null
        val tag = o["tag_name"]?.jsonPrimitive?.content ?: return null
        val version = tag.removePrefix("v")
        if (!isNewer(version, BuildConfig.VERSION_NAME)) return CheckResult.UpToDate
        val assets = o["assets"]?.jsonArray ?: return null
        val apk = assets.firstOrNull {
            it.jsonObject["name"]?.jsonPrimitive?.content?.endsWith(".apk") == true
        }?.jsonObject ?: return null
        return CheckResult.Available(
            UpdateInfo(
                version = version,
                changelog = o["body"]?.jsonPrimitive?.content ?: "",
                releaseUrl = o["html_url"]?.jsonPrimitive?.content ?: "$REPO_URL/releases",
                apkUrl = apk["browser_download_url"]?.jsonPrimitive?.content ?: "",
                apkSize = apk["size"]?.jsonPrimitive?.content?.toLongOrNull() ?: 0L
            )
        )
    }

    private fun checkAtom(): CheckResult? {
        val resp = client.newCall(
            Request.Builder().url("$REPO_URL/releases.atom")
                .header("User-Agent", "ModelBridge-Android")
                .header("Cache-Control", "no-cache").build()
        ).execute()
        val xml = resp.body?.string() ?: ""
        val ok = resp.isSuccessful
        resp.close()
        if (!ok) return null
        val rel = parseAtom(xml) ?: return null
        val version = rel.tag.removePrefix("v")
        if (!isNewer(version, BuildConfig.VERSION_NAME)) return CheckResult.UpToDate
        // Asset list HTML is served from github.com (no API rate limit).
        var apkUrl = ""
        runCatching {
            val r2 = client.newCall(
                Request.Builder().url("$REPO_URL/releases/expanded_assets/${rel.tag}")
                    .header("User-Agent", "ModelBridge-Android").build()
            ).execute()
            val html = r2.body?.string() ?: ""
            val ok2 = r2.isSuccessful
            r2.close()
            if (ok2) apkUrl = parseAssetHtml(html) ?: ""
        }
        if (apkUrl.isBlank()) apkUrl = "$REPO_URL/releases/download/${rel.tag}/ModelBridge-v$version.apk"
        return CheckResult.Available(
            UpdateInfo(
                version = version,
                changelog = stripHtml(rel.changelogHtml),
                releaseUrl = rel.url.ifBlank { "$REPO_URL/releases/tag/${rel.tag}" },
                apkUrl = apkUrl,
                apkSize = 0L
            )
        )
    }

    data class AtomRelease(val tag: String, val url: String, val changelogHtml: String)

    /** First <entry> of a GitHub releases.atom feed = newest published release.
     *  NOTE: the entry <title> is the release NAME (arbitrary text) — the actual
     *  tag must be taken from the link URL (.../releases/tag/<tag>). */
    fun parseAtom(xml: String): AtomRelease? {
        val entry = Regex("<entry>(.*?)</entry>", RegexOption.DOT_MATCHES_ALL).find(xml)?.groupValues?.get(1) ?: return null
        val url = Regex("<link[^>]*href=\"([^\"]+)\"").find(entry)?.groupValues?.get(1)?.let { xmlUnescape(it) } ?: ""
        val tag = url.substringAfter("/releases/tag/", "").substringBefore('?').trim()
        if (tag.isBlank()) return null
        val content = Regex("<content[^>]*>(.*?)</content>", RegexOption.DOT_MATCHES_ALL).find(entry)?.groupValues?.get(1) ?: ""
        return AtomRelease(tag, url, xmlUnescape(content))
    }

    /** First .apk download link from a release's expanded_assets HTML fragment. */
    fun parseAssetHtml(html: String): String? =
        Regex("href=\"([^\"]+\\.apk)\"").find(html)?.groupValues?.get(1)?.let { xmlUnescape(it) }

    fun stripHtml(html: String): String =
        html.replace(Regex("<br\\s*/?>"), "\n")
            .replace(Regex("</(p|li|h[1-6]|div)>"), "\n")
            .replace(Regex("<[^>]+>"), "")
            .replace(Regex("\n{3,}"), "\n\n")
            .trim()
            .let { xmlUnescape(it) }   // atom content is HTML-escaped once more

    fun xmlUnescape(s: String): String =
        s.replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"")
            .replace("&#39;", "'").replace("&apos;", "'").replace("&amp;", "&")

    fun isNewer(remote: String, local: String): Boolean {
        val r = remote.split(".").map { it.toIntOrNull() ?: 0 }
        val l = local.split(".").map { it.toIntOrNull() ?: 0 }
        for (i in 0 until maxOf(r.size, l.size)) {
            val a = r.getOrElse(i) { 0 }; val b = l.getOrElse(i) { 0 }
            if (a != b) return a > b
        }
        return false
    }

    suspend fun download(context: Context, info: UpdateInfo): File? = withContext(Dispatchers.IO) {
        runCatching {
            downloadProgress.value = 0f
            val dir = File(context.cacheDir, "updates").apply { mkdirs() }
            val file = File(dir, "ModelBridge-${info.version}.apk")
            val req = Request.Builder().url(info.apkUrl).header("User-Agent", "ModelBridge-Android").build()
            val resp = client.newCall(req).execute()
            if (!resp.isSuccessful) { downloadProgress.value = -1f; return@runCatching null }
            val total = info.apkSize.takeIf { it > 0 } ?: (resp.body?.contentLength() ?: 0L)
            resp.body?.byteStream()?.use { input ->
                file.outputStream().use { out ->
                    val buf = ByteArray(64 * 1024)
                    var readTotal = 0L
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        readTotal += n
                        if (total > 0) downloadProgress.value = (readTotal.toFloat() / total).coerceIn(0f, 1f)
                    }
                }
            }
            downloadedFile = file
            downloadProgress.value = 2f
            file
        }.getOrElse { downloadProgress.value = -1f; null }
    }

    fun install(context: Context, file: File) {
        if (Build.VERSION.SDK_INT >= 26 && !context.packageManager.canRequestPackageInstalls()) {
            val i = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}"))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(i)
            return
        }
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        val i = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(i)
    }
}