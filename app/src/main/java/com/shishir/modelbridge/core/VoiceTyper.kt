package com.shishir.modelbridge.core

import android.content.Context
import android.media.MediaRecorder
import android.os.Build
import android.os.Handler
import android.os.Looper
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.Call
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.asRequestBody
import java.io.File
import java.util.UUID
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Voice typing — Android port of the OmniScribe mechanism
 * (https://github.com/Shishir-ip/OmniScribe):
 *
 *   record mic audio with a live amplitude visualizer → on stop, upload the
 *   audio to ChatGPT's public transcribe endpoint using an anonymous session
 *   (no login, no API key, any language) → insert the returned text.
 *
 * Flow details mirrored from OmniScribe's Transcriber:
 *   1. GET https://chatgpt.com/ to collect anonymous cookies (oai-did).
 *   2. POST multipart audio to https://chatgpt.com/backend-api/transcribe
 *      with oai-device-id / oai-language / origin / referer headers.
 *   3. Read {"text": ...}; on failure retry once with a fresh session.
 *
 * Because that endpoint is unofficial and may rate-limit or change, an
 * optional fallback transcribes through the user's own Whisper-capable API
 * keys (Groq / OpenAI / Mistral / custom OpenAI-compatible) with failover.
 * Engine choice lives in Settings → Voice typing ("auto" = ChatGPT first).
 */
class VoiceTyper(private val context: Context) {

    private val main = Handler(Looper.getMainLooper())
    private var recorder: MediaRecorder? = null
    private var outFile: File? = null
    private var startedAt = 0L
    private val cancelled = AtomicBoolean(false)
    @Volatile private var uploadCall: Call? = null
    @Volatile private var onFinalCb: ((String) -> Unit)? = null
    @Volatile private var onErrorCb: ((String) -> Unit)? = null

    @Volatile var listening = false
        private set

    /** Recording is always possible; transcription happens over the network. */
    fun available(): Boolean = true

    /** Must be called on the main thread. */
    fun start(
        onRms: (Float) -> Unit,
        onPartial: (String) -> Unit,
        onFinal: (String) -> Unit,
        onError: (String) -> Unit
    ): Boolean {
        cancel()
        cancelled.set(false)
        onFinalCb = onFinal
        onErrorCb = onError
        val dir = File(context.cacheDir, "voice").apply { mkdirs() }
        val f = File(dir, "voice-${System.currentTimeMillis()}.m4a")
        @Suppress("DEPRECATION")
        val r = if (Build.VERSION.SDK_INT >= 31) MediaRecorder(context) else MediaRecorder()
        try {
            r.setAudioSource(MediaRecorder.AudioSource.MIC)
            r.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            r.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            r.setAudioSamplingRate(48000)
            r.setAudioChannels(1)
            r.setAudioEncodingBitRate(64000)
            r.setOutputFile(f.absolutePath)
            r.prepare()
            r.start()
        } catch (e: Exception) {
            runCatching { r.release() }
            onError("Could not start microphone: ${e.message ?: "recorder error"}")
            return false
        }
        recorder = r
        outFile = f
        startedAt = System.currentTimeMillis()
        listening = true
        // Live visualizer: real peak amplitude from the recorder, dB-scaled.
        val poll = object : Runnable {
            override fun run() {
                val rec = recorder ?: return
                val amp = runCatching { rec.maxAmplitude }.getOrDefault(0)
                onRms(levelFromAmplitude(amp))
                main.postDelayed(this, 40)
            }
        }
        main.postDelayed(poll, 40)
        pollRunnable = poll
        return true
    }

    private var pollRunnable: Runnable? = null

    /** Stop recording and transcribe. Result arrives via onFinal / onError. */
    fun stop() {
        val r = recorder ?: return
        stopPolling()
        val elapsed = System.currentTimeMillis() - startedAt
        val f = outFile
        runCatching { r.stop() }
        runCatching { r.release() }
        recorder = null
        listening = false
        if (f == null || elapsed < 400 || !f.exists() || f.length() < 1000) {
            runCatching { f?.delete() }
            main.post { onErrorCb?.invoke("Too short — try again") }
            return
        }
        Thread { transcribe(f) }.start()
    }

    /** Discard the recording and any in-flight upload. */
    fun cancel() {
        cancelled.set(true)
        stopPolling()
        runCatching { recorder?.stop() }
        runCatching { recorder?.release() }
        recorder = null
        listening = false
        runCatching { uploadCall?.cancel() }
        uploadCall = null
        runCatching { outFile?.delete() }
        outFile = null
    }

    private fun stopPolling() {
        pollRunnable?.let { main.removeCallbacks(it) }
        pollRunnable = null
    }

    // ---------------- transcription ----------------

    private fun transcribe(f: File) {
        val engine = Store.state.value.settings.voiceEngine
        var text: String? = null
        var lastErr = "Transcription failed"
        if (engine != "keys") {
            try {
                text = chatGptTranscribe(f)
                Store.log(LogEntry(type = LogType.INFO, message = "Voice transcribed via ChatGPT endpoint"))
            } catch (e: Exception) {
                lastErr = "ChatGPT transcribe: ${e.message ?: "failed"}"
            }
        }
        if (text == null && engine != "chatgpt" && !cancelled.get()) {
            val candidates = whisperKeys()
            if (candidates.isEmpty() && engine == "keys") {
                lastErr = "No Whisper-capable keys. Add a Groq, OpenAI or Mistral key."
            }
            for (key in candidates) {
                if (cancelled.get()) break
                try {
                    text = whisperTranscribe(key, f)
                    Store.log(LogEntry(type = LogType.INFO, keyLabel = key.displayLabel(),
                        provider = key.preset().displayName, message = "Voice transcribed via ${key.displayLabel()}"))
                    break
                } catch (e: Exception) {
                    lastErr = "${key.displayLabel()}: ${e.message ?: "failed"}"
                }
            }
        }
        val result = text
        val err = lastErr
        main.post {
            runCatching { f.delete() }
            if (cancelled.get()) return@post
            if (result != null) onFinalCb?.invoke(result.trim())
            else onErrorCb?.invoke(err)
        }
    }

    /** OmniScribe's anonymous ChatGPT session flow, retried once on failure. */
    private fun chatGptTranscribe(f: File): String {
        var lastErr = "unknown error"
        repeat(2) {
            if (cancelled.get()) throw RuntimeException("Cancelled")
            val jar = SimpleCookieJar()
            val client = OkHttpClient.Builder()
                .cookieJar(jar)
                .connectTimeout(20, TimeUnit.SECONDS)
                .readTimeout(90, TimeUnit.SECONDS)
                .writeTimeout(60, TimeUnit.SECONDS)
                .build()
            try {
                // Warm-up: collect anonymous cookies (oai-did), like OmniScribe's _new_session.
                runCatching {
                    client.newCall(
                        Request.Builder().url("https://chatgpt.com/")
                            .header("User-Agent", CHROME_UA)
                            .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
                            .header("Accept-Language", "en-US,en;q=0.9")
                            .build()
                    ).execute().use { /* cookies captured by the jar */ }
                }
                val did = jar.cookie("oai-did") ?: UUID.randomUUID().toString()
                val body = MultipartBody.Builder().setType(MultipartBody.FORM)
                    .addFormDataPart("file", "audio.mp4", f.asRequestBody("audio/mp4".toMediaType()))
                    .build()
                val call = client.newCall(
                    Request.Builder().url("https://chatgpt.com/backend-api/transcribe")
                        .header("User-Agent", CHROME_UA)
                        .header("oai-device-id", did)
                        .header("oai-language", "en-US")
                        .header("origin", "https://chatgpt.com")
                        .header("referer", "https://chatgpt.com/")
                        .header("accept", "*/*")
                        .post(body)
                        .build()
                )
                uploadCall = call
                call.execute().use { resp ->
                    if (resp.isSuccessful) {
                        val raw = resp.body?.string() ?: ""
                        return parseText(raw)
                    }
                    lastErr = "HTTP ${resp.code}"
                }
            } catch (e: Exception) {
                if (cancelled.get()) throw RuntimeException("Cancelled")
                lastErr = (e.message ?: "network error").take(80)
            } finally {
                uploadCall = null
            }
        }
        throw RuntimeException(lastErr)
    }

    /** Fallback: OpenAI-compatible /audio/transcriptions with the user's keys. */
    private fun whisperTranscribe(key: ApiKeyEntry, f: File): String {
        val client = OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(90, TimeUnit.SECONDS)
            .writeTimeout(60, TimeUnit.SECONDS)
            .build()
        val body = MultipartBody.Builder().setType(MultipartBody.FORM)
            .addFormDataPart("file", "audio.mp4", f.asRequestBody("audio/mp4".toMediaType()))
            .addFormDataPart("model", whisperModelFor(key.providerId))
            .build()
        val call = client.newCall(
            Request.Builder().url(key.effectiveBaseUrl().trimEnd('/') + "/audio/transcriptions")
                .header("Authorization", "Bearer ${key.apiKey}")
                .post(body)
                .build()
        )
        uploadCall = call
        try {
            call.execute().use { resp ->
                val raw = resp.body?.string() ?: ""
                if (!resp.isSuccessful) throw RuntimeException("HTTP ${resp.code}: ${raw.take(120)}")
                return parseText(raw)
            }
        } finally {
            uploadCall = null
        }
    }

    private fun parseText(raw: String): String =
        Json.parseToJsonElement(raw).jsonObject["text"]?.jsonPrimitive?.contentOrNull ?: ""

    private fun whisperKeys(): List<ApiKeyEntry> =
        Store.state.value.keys.filter {
            it.enabled && it.apiKey.isNotBlank() && it.protocol() == Protocol.OPENAI &&
                it.providerId in WHISPER_PROVIDERS
        }

    private class SimpleCookieJar : CookieJar {
        private val cookies = mutableListOf<Cookie>()
        override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
            this.cookies.removeAll { old -> cookies.any { it.name == old.name } }
            this.cookies.addAll(cookies)
        }
        override fun loadForRequest(url: HttpUrl): List<Cookie> =
            cookies.filter { it.matches(url) }
        fun cookie(name: String): String? = cookies.firstOrNull { it.name == name }?.value
    }

    companion object {
        private const val CHROME_UA =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"

        val WHISPER_PROVIDERS = setOf("groq", "openai", "mistral", "custom")

        /** Best transcription model per provider (any language). */
        fun whisperModelFor(providerId: String): String = when (providerId) {
            "groq" -> "whisper-large-v3-turbo"
            "mistral" -> "voxtral-mini-latest"
            else -> "whisper-1"
        }

        /**
         * Perceptual (dB-scale) level from the recorder's peak amplitude.
         * Linear scaling saturates at normal speech volume and freezes the
         * visualizer; mapping -50 dB…0 dB to 0…1 keeps bars moving with the voice.
         */
        fun levelFromAmplitude(amp: Int): Float {
            if (amp <= 0) return 0f
            val db = 20f * kotlin.math.log10(amp / 32768f)
            return ((db + 50f) / 50f).coerceIn(0f, 1f)
        }
    }
}