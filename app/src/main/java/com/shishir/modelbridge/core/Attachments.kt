package com.shishir.modelbridge.core

import android.content.Context
import android.util.Base64
import java.io.File
import java.util.UUID

/**
 * Image attachments live on disk, not inside the state JSON.
 * Keeping base64 blobs out of the state file prevents it from growing so large
 * that decoding it on startup fails (which used to wipe all saved data).
 */
object Attachments {
    private fun dir(context: Context): File = File(context.filesDir, "attachments").apply { mkdirs() }

    /** Persist a base64 image payload to disk; returns the absolute file path (null on failure). */
    fun saveBase64(context: Context, base64: String): String? = runCatching {
        val f = File(dir(context), UUID.randomUUID().toString() + ".bin")
        f.writeBytes(Base64.decode(base64, Base64.NO_WRAP))
        f.absolutePath
    }.getOrNull()

    /** Base64 payload for an attachment — reads from disk when filePath is set, else legacy inline data. */
    fun resolve(att: ChatAttachment): String =
        if (att.filePath.isEmpty()) att.data
        else runCatching { Base64.encodeToString(File(att.filePath).readBytes(), Base64.NO_WRAP) }.getOrDefault("")

    /** One-time migration: move legacy inline base64 images out of the state file onto disk. */
    fun migrateInline(context: Context, state: PersistedState): PersistedState {
        var changed = false
        val sessions = state.chatSessions.map { s ->
            val msgs = s.messages.map { m ->
                val atts = m.attachments.map { a ->
                    if (a.isImage && a.data.isNotEmpty() && a.filePath.isEmpty()) {
                        val p = saveBase64(context, a.data)
                        if (p != null) { changed = true; a.copy(data = "", filePath = p) } else a
                    } else a
                }
                if (atts == m.attachments) m else m.copy(attachments = atts)
            }
            if (msgs == s.messages) s else s.copy(messages = msgs)
        }
        return if (changed) state.copy(chatSessions = sessions) else state
    }
}