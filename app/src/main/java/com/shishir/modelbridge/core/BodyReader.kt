package com.shishir.modelbridge.core

import java.io.ByteArrayOutputStream
import java.io.InputStream

/**
 * Correct HTTP request-body reading for NanoHTTPD.
 *
 * NanoHTTPD 2.3.1 hands serve() the raw socket stream — reading it "until EOF"
 * blocks forever on keep-alive connections (the client sends nothing more),
 * which caused "Server: Read timed out" for every IDE POST request.
 * Bodies must be read by Content-Length, or decoded as chunked.
 */
object BodyReader {

    /** Read exactly [length] bytes (or until EOF). */
    fun readExact(input: InputStream, length: Long): String {
        if (length <= 0) return ""
        val total = length.coerceAtMost(32L * 1024 * 1024).toInt()
        val buf = ByteArray(total)
        var off = 0
        while (off < total) {
            val n = input.read(buf, off, total - off)
            if (n < 0) break
            off += n
        }
        return buf.decodeToString(0, off)
    }

    /** Decode a Transfer-Encoding: chunked body. */
    fun readChunked(input: InputStream): String {
        val out = ByteArrayOutputStream()
        var guard = 0
        while (guard++ < 1_000_000) {
            val sizeLine = readAsciiLine(input) ?: break
            val size = sizeLine.substringBefore(';').trim().toLongOrNull(16) ?: break
            if (size == 0L) {
                // trailers until blank line
                while (true) {
                    val l = readAsciiLine(input) ?: break
                    if (l.isEmpty()) break
                }
                break
            }
            var remaining = size
            val buf = ByteArray(8192)
            while (remaining > 0) {
                val n = input.read(buf, 0, minOf(remaining, buf.size.toLong()).toInt())
                if (n < 0) return out.toString(Charsets.UTF_8)
                out.write(buf, 0, n)
                remaining -= n
            }
            readAsciiLine(input) // CRLF after chunk
        }
        return out.toString(Charsets.UTF_8)
    }

    /** Read one CRLF-terminated ASCII line (without the terminator). */
    private fun readAsciiLine(input: InputStream): String? {
        val sb = StringBuilder()
        var guard = 0
        while (guard++ < 1024) {
            val c = input.read()
            if (c < 0) return if (sb.isEmpty()) null else sb.toString()
            if (c == '\n'.code) return sb.toString().trimEnd('\r')
            sb.append(c.toChar())
        }
        return sb.toString()
    }

    /** Pick the right strategy from request headers. */
    fun read(input: InputStream, headers: Map<String, String>): String {
        val cl = headers["content-length"]?.toLongOrNull()
        if (cl != null) return readExact(input, cl)
        val te = headers["transfer-encoding"] ?: ""
        if (te.contains("chunked", ignoreCase = true)) return readChunked(input)
        return ""
    }
}