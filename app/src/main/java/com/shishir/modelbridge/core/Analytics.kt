package com.shishir.modelbridge.core

/** Pure aggregation over the activity log for the usage-analytics view. */
object Analytics {
    data class KeyStats(
        val keyId: String,
        val label: String,
        val provider: String,
        val requests: Long,
        val success: Long,
        val errors: Long,
        val switches: Long,
        val avgLatencyMs: Long,
        val tokensIn: Long,
        val tokensOut: Long,
        val successRate: Double
    )

    data class DayStats(val day: String, val requests: Long, val errors: Long, val tokens: Long)

    fun perKey(state: PersistedState): List<KeyStats> {
        val byLabel = state.logs.groupBy { it.keyLabel }
        return state.keys.map { k ->
            val logs = byLabel[k.displayLabel()].orEmpty()
            val ok = logs.count { it.type == LogType.SUCCESS }
            val err = logs.count { it.type == LogType.ERROR }
            val sw = logs.count { it.type == LogType.SWITCH }
            val lat = logs.filter { it.latencyMs > 0 }.map { it.latencyMs }
            KeyStats(
                keyId = k.id, label = k.displayLabel(), provider = k.providerId,
                requests = k.successCount + k.failCount,
                success = k.successCount, errors = k.failCount, switches = sw.toLong(),
                avgLatencyMs = if (lat.isEmpty()) 0 else lat.average().toLong(),
                tokensIn = logs.sumOf { it.tokensIn }, tokensOut = logs.sumOf { it.tokensOut },
                successRate = if (k.successCount + k.failCount == 0L) 0.0
                else k.successCount.toDouble() / (k.successCount + k.failCount)
            )
        }.sortedByDescending { it.requests }
    }

    fun perDay(state: PersistedState, days: Int = 7): List<DayStats> {
        val fmt = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US)
        val now = System.currentTimeMillis()
        return (0 until days).map { offset ->
            val dayStart = now - offset * 86_400_000L
            val label = fmt.format(java.util.Date(dayStart))
            val logs = state.logs.filter { fmt.format(java.util.Date(it.time)) == label }
            DayStats(label, logs.size.toLong(), logs.count { it.type == LogType.ERROR }.toLong(),
                logs.sumOf { it.tokensIn + it.tokensOut })
        }.reversed()
    }

    fun totals(state: PersistedState): Triple<Long, Long, Double> {
        val req = state.totalRequests
        val ok = state.keys.sumOf { it.successCount }
        return Triple(req, state.totalFailovers, if (req == 0L) 0.0 else ok.toDouble() / req)
    }
}