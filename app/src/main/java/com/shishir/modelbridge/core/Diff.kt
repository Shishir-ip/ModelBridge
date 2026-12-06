package com.shishir.modelbridge.core

import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/** Workspace checkpoints (snapshot before every agent write/edit) + line diff for the review UI. */
object Checkpoints {
    private const val KEEP = 12

    fun dir(root: File): File = File(root, ".mb-checkpoints").apply { mkdirs() }

    /** Snapshot the whole workspace (excluding checkpoints themselves). Returns checkpoint id. */
    fun snapshot(root: File, label: String): String {
        val id = System.currentTimeMillis().toString() + "-" + label.take(24).replace(Regex("[^A-Za-z0-9_-]"), "_")
        val out = File(dir(root), "$id.zip")
        ZipOutputStream(out.outputStream().buffered()).use { z ->
            root.walkTopDown()
                .filter { it.isFile && !it.path.contains(".mb-checkpoints") }
                .forEach { f ->
                    z.putNextEntry(ZipEntry(f.relativeTo(root).path.replace('\\', '/')))
                    f.inputStream().use { it.copyTo(z) }
                    z.closeEntry()
                }
        }
        prune(root)
        return id
    }

    fun list(root: File): List<File> =
        dir(root).listFiles { f -> f.name.endsWith(".zip") }?.sortedByDescending { it.name } ?: emptyList()

    /** Restore a checkpoint over the workspace (files not in the snapshot are left alone). */
    fun restore(root: File, checkpoint: File) {
        ZipInputStream(checkpoint.inputStream().buffered()).use { z ->
            var e: ZipEntry? = z.nextEntry
            while (e != null) {
                val target = File(root, e.name)
                require(target.canonicalPath.startsWith(root.canonicalPath)) { "zip slip" }
                if (!e.isDirectory) {
                    target.parentFile?.mkdirs()
                    target.outputStream().use { z.copyTo(it) }
                }
                z.closeEntry()
                e = z.nextEntry
            }
        }
    }

    private fun prune(root: File) {
        val all = list(root)
        all.drop(KEEP).forEach { it.delete() }
    }

    data class FileDiff(val path: String, val lines: List<Diff.Line>, val added: Int, val removed: Int)

    /** Compare a checkpoint against the current workspace — for the review UI. */
    fun diffWithCurrent(root: File, checkpoint: File, maxFiles: Int = 12): List<FileDiff> {
        val old = mutableMapOf<String, String>()
        ZipInputStream(checkpoint.inputStream().buffered()).use { z ->
            var e: ZipEntry? = z.nextEntry
            while (e != null) {
                if (!e.isDirectory && e.size < 300_000) {
                    val text = runCatching { z.readBytes().toString(Charsets.UTF_8) }.getOrDefault("")
                    if (text.isNotEmpty() && !text.contains('\u0000')) old[e.name] = text
                }
                z.closeEntry(); e = z.nextEntry
            }
        }
        val out = mutableListOf<FileDiff>()
        for ((path, oldText) in old) {
            val cur = File(root, path)
            val newText = if (cur.exists() && cur.length() < 300_000) runCatching { cur.readText() }.getOrDefault("") else ""
            if (oldText == newText) continue
            val d = Diff.lines(oldText, newText)
            val (a, r) = Diff.summary(d)
            out.add(FileDiff(path, d, a, r))
            if (out.size >= maxFiles) break
        }
        return out
    }
}

object Diff {
    data class Line(val kind: String, val text: String)   // same | add | del

    /** Classic LCS line diff — small files only (agent edits), O(n*m) bounded by caller. */
    fun lines(old: String, new: String): List<Line> {
        val a = old.lines()
        val b = new.lines()
        if (a.size * b.size > 4_000_000) {
            return a.map { Line("del", it) } + b.map { Line("add", it) }
        }
        val dp = Array(a.size + 1) { IntArray(b.size + 1) }
        for (i in a.indices.reversed()) for (j in b.indices.reversed()) {
            dp[i][j] = if (a[i] == b[j]) dp[i + 1][j + 1] + 1 else maxOf(dp[i + 1][j], dp[i][j + 1])
        }
        val out = mutableListOf<Line>()
        var i = 0; var j = 0
        while (i < a.size && j < b.size) {
            when {
                a[i] == b[j] -> { out.add(Line("same", a[i])); i++; j++ }
                dp[i + 1][j] >= dp[i][j + 1] -> { out.add(Line("del", a[i])); i++ }
                else -> { out.add(Line("add", b[j])); j++ }
            }
        }
        while (i < a.size) { out.add(Line("del", a[i])); i++ }
        while (j < b.size) { out.add(Line("add", b[j])); j++ }
        return out
    }

    fun summary(d: List<Line>): Pair<Int, Int> =
        d.count { it.kind == "add" } to d.count { it.kind == "del" }
}