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

object Updater {
    const val REPO = "Shishir-ip/ModelBridge"
    const val REPO_URL = "https://github.com/$REPO"
    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS).readTimeout(30, TimeUnit.SECONDS).build()
    private val json = Json { ignoreUnknownKeys = true }

    val downloadProgress = MutableStateFlow(-1f)   // -1 idle, 0..1 downloading, 2 done
    var downloadedFile: File? = null

    suspend fun check(): UpdateInfo? = withContext(Dispatchers.IO) {
        runCatching {
            val req = Request.Builder()
                .url("https://api.github.com/repos/$REPO/releases/latest")
                .header("Accept", "application/vnd.github+json")
                .header("User-Agent", "ModelBridge-Android")
                .build()
            val resp = client.newCall(req).execute()
            val body = resp.body?.string() ?: ""
            resp.close()
            if (!resp.isSuccessful) return@runCatching null
            val o = json.parseToJsonElement(body).jsonObject
            val tag = o["tag_name"]?.jsonPrimitive?.content ?: return@runCatching null
            val version = tag.removePrefix("v")
            if (!isNewer(version, BuildConfig.VERSION_NAME)) return@runCatching null
            val assets = o["assets"]?.jsonArray ?: return@runCatching null
            val apk = assets.firstOrNull {
                it.jsonObject["name"]?.jsonPrimitive?.content?.endsWith(".apk") == true
            }?.jsonObject ?: return@runCatching null
            UpdateInfo(
                version = version,
                changelog = o["body"]?.jsonPrimitive?.content ?: "",
                releaseUrl = o["html_url"]?.jsonPrimitive?.content ?: "$REPO_URL/releases",
                apkUrl = apk["browser_download_url"]?.jsonPrimitive?.content ?: "",
                apkSize = apk["size"]?.jsonPrimitive?.content?.toLongOrNull() ?: 0L
            )
        }.getOrNull()
    }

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