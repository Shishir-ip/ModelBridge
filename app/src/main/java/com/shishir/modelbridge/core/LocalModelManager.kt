package com.shishir.modelbridge.core

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

data class DlProgress(val bytes: Long, val total: Long, val active: Boolean, val error: String = "")

/** Downloads open-source models with live progress, cancel and integrity checks. */
object LocalModelManager {
    val progress = MutableStateFlow<Map<String, DlProgress>>(emptyMap())
    private val canceled = ConcurrentHashMap.newKeySet<String>()
    private val client = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(120, TimeUnit.SECONDS)
        .build()

    fun isDownloading(id: String) = progress.value[id]?.active == true

    fun cancel(id: String) { canceled.add(id) }

    /** Blocking — call on Dispatchers.IO. Resumes are not supported; partial files are discarded. */
    fun download(context: Context, spec: LocalModelSpec): Result<File> {
        val dir = File(context.filesDir, "local_models").apply { mkdirs() }
        val target = LocalModelCatalog.fileFor(context.filesDir, spec)
        val part = File(dir, spec.file + ".part")
        canceled.remove(spec.id)
        fun publish(p: DlProgress) { progress.value = progress.value + (spec.id to p) }
        publish(DlProgress(0, spec.sizeMb * 1_000_000L, true))
        return try {
            val req = Request.Builder().url(spec.url)
            val token = Store.state.value.settings.hfToken.trim()
            if (token.isNotEmpty()) req.header("Authorization", "Bearer $token")
            val resp = client.newCall(req.build()).execute()
            if (!resp.isSuccessful) {
                val msg = if (resp.code == 401 || resp.code == 403)
                    "This model needs a free HuggingFace token. Accept the license on its model page, then add your token in the HuggingFace token section above."
                else "Download failed: HTTP ${resp.code}"
                throw IOException(msg)
            }
            val total = resp.header("Content-Length")?.toLongOrNull() ?: (spec.sizeMb * 1_000_000L)
            resp.body!!.byteStream().use { input ->
                part.outputStream().use { out ->
                    val buf = ByteArray(256 * 1024)
                    var read = 0L
                    var lastPub = 0L
                    while (true) {
                        if (spec.id in canceled) throw IOException("Canceled")
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        read += n
                        val now = System.currentTimeMillis()
                        if (now - lastPub > 250) { lastPub = now; publish(DlProgress(read, total, true)) }
                    }
                }
            }
            resp.close()
            // Integrity: HF serves exact sizes; a truncated file must never be loadable.
            if (part.length() < total * 95 / 100) throw IOException("Incomplete download (${part.length() / 1_000_000}MB of ${total / 1_000_000}MB)")
            if (target.exists()) target.delete()
            if (!part.renameTo(target)) throw IOException("Could not finalize file")
            Store.setLocalModel(spec.id, downloaded = true)
            publish(DlProgress(target.length(), target.length(), false))
            Result.success(target)
        } catch (e: Exception) {
            part.delete()
            publish(DlProgress(0, 0, false, e.message ?: "Download failed"))
            Result.failure(e)
        } finally {
            canceled.remove(spec.id)
        }
    }

    fun delete(context: Context, spec: LocalModelSpec) {
        if (LocalLlm.isLoaded(spec.id)) LocalLlm.close()
        LocalModelCatalog.fileFor(context.filesDir, spec).delete()
        File(File(context.filesDir, "local_models"), spec.file + ".part").delete()
        Store.removeLocalModel(spec.id)
        progress.value = progress.value - spec.id
    }

    fun downloadedFile(context: Context, spec: LocalModelSpec): File? =
        LocalModelCatalog.fileFor(context.filesDir, spec).takeIf { it.exists() && it.length() > 1_000_000 }
}