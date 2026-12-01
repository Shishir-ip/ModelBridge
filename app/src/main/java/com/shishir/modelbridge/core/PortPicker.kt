package com.shishir.modelbridge.core

/**
 * Pure port-selection logic (JVM-testable).
 * When the desired port is busy, walk upward so the server always finds a free port.
 */
object PortPicker {
    const val MIN = 1024
    const val MAX = 65535
    const val MAX_TRIES = 40

    /** Ordered list of ports to try: desired first, then desired+1 … wrapping at MAX back to MIN. */
    fun candidates(desired: Int, tries: Int = MAX_TRIES): List<Int> {
        val start = desired.coerceIn(MIN, MAX)
        val out = LinkedHashSet<Int>()
        var p = start
        repeat(tries) {
            out.add(p)
            p = if (p >= MAX) MIN else p + 1
        }
        return out.toList()
    }

    fun isAddressInUse(e: Throwable): Boolean {
        var t: Throwable? = e
        while (t != null) {
            if (t is java.net.BindException) return true
            val m = t.message ?: ""
            if (m.contains("EADDRINUSE", true) || m.contains("Address already in use", true)) return true
            t = t.cause
        }
        return false
    }
}