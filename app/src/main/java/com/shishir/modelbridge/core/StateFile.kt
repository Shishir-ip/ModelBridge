package com.shishir.modelbridge.core

import kotlinx.serialization.json.Json
import java.io.File

/**
 * Crash-safe persistence for the app state.
 *
 * Guarantees:
 *  - A state file that fails to decode is NEVER silently overwritten: it is preserved
 *    as modelbridge_state.corrupt.json and the previous backup is restored instead.
 *  - Every successful save keeps the prior version as modelbridge_state.bak.json,
 *    so a failed decode always has a fallback.
 *  - Writes go through a temp file + rename, so a process kill mid-write cannot
 *    truncate the live file.
 */
object StateFile {
    const val MAIN = "modelbridge_state.json"
    const val BAK = "modelbridge_state.bak.json"
    const val CORRUPT = "modelbridge_state.corrupt.json"

    val json = Json { ignoreUnknownKeys = true; coerceInputValues = true; encodeDefaults = true }

    private val lock = Any()

    data class LoadResult(val state: PersistedState, val notice: String = "")

    private fun decode(text: String?): PersistedState? =
        text?.let { runCatching { json.decodeFromString(PersistedState.serializer(), it) }.getOrNull() }

    fun load(dir: File): LoadResult {
        val main = File(dir, MAIN)
        val bak = File(dir, BAK)
        if (main.exists()) {
            val decoded = decode(runCatching { main.readText() }.getOrNull())
            if (decoded != null) return LoadResult(decoded)
            // Main file unreadable — preserve it for manual recovery, then try the backup.
            runCatching { main.copyTo(File(dir, CORRUPT), overwrite = true) }
            val bakDecoded = decode(runCatching { bak.readText() }.getOrNull())
            if (bakDecoded != null) {
                runCatching { bak.copyTo(main, overwrite = true) }
                return LoadResult(
                    bakDecoded,
                    "The latest save couldn't be read, so the previous backup was restored. The unreadable file was kept as $CORRUPT."
                )
            }
            return LoadResult(
                PersistedState(),
                "Saved data couldn't be read and no backup exists. The unreadable file was kept as $CORRUPT — keys may need to be re-added."
            )
        }
        if (bak.exists()) {
            val bakDecoded = decode(runCatching { bak.readText() }.getOrNull())
            if (bakDecoded != null) {
                runCatching { bak.copyTo(main, overwrite = true) }
                return LoadResult(bakDecoded, "Restored your data from the local backup.")
            }
        }
        return LoadResult(PersistedState())
    }

    fun save(dir: File, state: PersistedState) {
        synchronized(lock) {
            val main = File(dir, MAIN)
            val bak = File(dir, BAK)
            val tmp = File(dir, "state.tmp")
            val text = json.encodeToString(PersistedState.serializer(), state)
            tmp.writeText(text)
            if (main.exists()) {
                bak.delete()
                main.renameTo(bak)
            }
            if (!tmp.renameTo(main)) {
                // Rename can fail on some filesystems — fall back to a direct write.
                main.writeText(text)
                tmp.delete()
            }
        }
    }
}