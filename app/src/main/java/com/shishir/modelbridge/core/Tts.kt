package com.shishir.modelbridge.core

import android.content.Context
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import java.util.Locale

/** Read-aloud for replies; lifecycle owned by the app process. */
object Tts {
    private var engine: TextToSpeech? = null
    private var ready = false
    var speakingId: String? = null
        private set
    var onState: ((String?) -> Unit)? = null

    fun init(context: Context) {
        if (engine != null) return
        engine = TextToSpeech(context.applicationContext) { status ->
            ready = status == TextToSpeech.SUCCESS
            engine?.language = Locale.getDefault()
        }
        engine?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) {}
            override fun onDone(utteranceId: String?) { speakingId = null; onState?.invoke(null) }
            @Deprecated("deprecated")
            override fun onError(utteranceId: String?) { speakingId = null; onState?.invoke(null) }
        })
    }

    fun speak(messageId: String, text: String) {
        val e = engine ?: return
        if (!ready) return
        stop()
        speakingId = messageId
        onState?.invoke(messageId)
        val clean = text
            .replace(Regex("```[\\s\\S]*?```"), " code block ")
            .replace(Regex("[#*_`>|\\[\\]()]"), " ")
            .take(6000)
        e.speak(clean, TextToSpeech.QUEUE_FLUSH, null, messageId)
    }

    fun stop() {
        engine?.stop()
        speakingId = null
        onState?.invoke(null)
    }

    fun shutdown() {
        engine?.shutdown()
        engine = null
        ready = false
    }
}