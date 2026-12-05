package com.shishir.modelbridge.core

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Calendar
import java.util.concurrent.TimeUnit

/** Scheduled agent tasks ("every morning at 8, research X and make a PDF brief"). */
class AgentWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val taskId = inputData.getString("task") ?: return@withContext Result.failure()
        val task = Store.state.value.settings.schedules.firstOrNull { it.id == taskId }
            ?: return@withContext Result.failure()
        if (!task.enabled) return@withContext Result.success()
        val session = AgentSession(title = task.name.ifBlank { "Scheduled task" })
        Store.upsertAgentSession(session.copy(steps = listOf(AgentStep(kind = "user", content = task.prompt))))
        AgentRunner.runSession(applicationContext, session.id)
        Store.updateSettings { s ->
            s.copy(schedules = s.schedules.map { if (it.id == taskId) it.copy(lastRun = System.currentTimeMillis()) else it })
        }
        Result.success()
    }
}

object Scheduler {
    fun sync(context: Context) {
        val wm = WorkManager.getInstance(context)
        val tasks = Store.state.value.settings.schedules
        wm.cancelAllWorkByTag("mb-schedule")
        for (t in tasks) {
            if (!t.enabled) continue
            val data = workDataOf("task" to t.id)
            if (t.kind == "interval") {
                val req = PeriodicWorkRequestBuilder<AgentWorker>(t.intervalHours.coerceIn(1, 24).toLong(), TimeUnit.HOURS)
                    .setInputData(data).addTag("mb-schedule").build()
                wm.enqueueUniquePeriodicWork("mb-${t.id}", ExistingPeriodicWorkPolicy.UPDATE, req)
            } else {
                // daily at HH:MM — initial delay to the next occurrence, then periodic 24h
                val now = Calendar.getInstance()
                val next = Calendar.getInstance().apply {
                    set(Calendar.HOUR_OF_DAY, t.hour.coerceIn(0, 23))
                    set(Calendar.MINUTE, t.minute.coerceIn(0, 59))
                    set(Calendar.SECOND, 0)
                    if (timeInMillis <= now.timeInMillis) add(Calendar.DAY_OF_YEAR, 1)
                }
                val delay = next.timeInMillis - now.timeInMillis
                val req = PeriodicWorkRequestBuilder<AgentWorker>(24, TimeUnit.HOURS)
                    .setInitialDelay(delay, TimeUnit.MILLISECONDS)
                    .setInputData(data).addTag("mb-schedule").build()
                wm.enqueueUniquePeriodicWork("mb-${t.id}", ExistingPeriodicWorkPolicy.UPDATE, req)
            }
        }
    }

    fun runNow(context: Context, taskId: String) {
        val req = OneTimeWorkRequestBuilder<AgentWorker>()
            .setInputData(workDataOf("task" to taskId)).addTag("mb-schedule").build()
        WorkManager.getInstance(context).enqueue(req)
    }
}