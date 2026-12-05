package com.shishir.modelbridge.core

import android.content.Intent
import android.service.quicksettings.TileService
import com.shishir.modelbridge.MainActivity
import kotlinx.coroutines.flow.MutableStateFlow

/** Cross-component UI navigation signals (share sheet, capture tile, notifications). */
object UiNav {
    val openRoute = MutableStateFlow<String?>(null)
    val newAgentTask = MutableStateFlow(0)
    var consumedAgentTask = 0
    val sharedText = MutableStateFlow<String?>(null)
    val sharedImages = MutableStateFlow<List<String>>(emptyList())   // absolute copied paths
    val openAgentSession = MutableStateFlow<String?>(null)
}

/** QS tile that jumps straight into a fresh agent task input from anywhere. */
class CaptureTileService : TileService() {
    override fun onClick() {
        super.onClick()
        UiNav.newAgentTask.value = UiNav.newAgentTask.value + 1
        val i = Intent(this, MainActivity::class.java)
            .putExtra("route", "agent")
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        if (android.os.Build.VERSION.SDK_INT >= 34) {
            startActivityAndCollapse(android.app.PendingIntent.getActivity(this, 50, i,
                android.app.PendingIntent.FLAG_UPDATE_CURRENT or android.app.PendingIntent.FLAG_IMMUTABLE))
        } else {
            @Suppress("DEPRECATION")
            startActivityAndCollapse(i)
        }
    }
}