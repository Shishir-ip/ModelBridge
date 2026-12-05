package com.shishir.modelbridge.core

import android.content.Context
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.action.actionStartActivity
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.action.ActionCallback
import androidx.glance.appwidget.action.actionRunCallback
import androidx.glance.appwidget.provideContent
import androidx.glance.background
import androidx.glance.layout.Alignment
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.width
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import com.shishir.modelbridge.MainActivity

/** Home-screen widget: live server status + one-tap toggle. */
class ServerWidget : GlanceAppWidget() {
    override suspend fun provideGlance(context: Context, id: GlanceId) {
        provideContent {
            val state = Store.state.value
            val running = state.serverRunning
            val url = if (running) "http://${Net.localIpv4()}:${state.settings.port}/v1" else "Server is off"
            Column(
                GlanceModifier.fillMaxWidth().padding(14)
                    .background(ColorProvider(android.graphics.Color.parseColor("#121215")))
                    .clickable(actionStartActivity<MainActivity>())
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "ModelBridge",
                        style = TextStyle(fontWeight = FontWeight.Bold, color = ColorProvider(android.graphics.Color.WHITE))
                    )
                    Spacer(GlanceModifier.width(8))
                    Text(
                        if (running) "ACTIVE" else "OFF",
                        style = TextStyle(
                            fontWeight = FontWeight.Bold,
                            color = ColorProvider(android.graphics.Color.parseColor(if (running) "#10B981" else "#A1A1AA"))
                        )
                    )
                }
                Spacer(GlanceModifier.height(4))
                Text(url, style = TextStyle(color = ColorProvider(android.graphics.Color.parseColor("#A1A1AA"))))
                Spacer(GlanceModifier.height(10))
                Row {
                    Text(
                        if (running) "Stop server" else "Start server",
                        style = TextStyle(fontWeight = FontWeight.Medium, color = ColorProvider(android.graphics.Color.WHITE)),
                        modifier = GlanceModifier
                            .background(ColorProvider(android.graphics.Color.parseColor(if (running) "#27272A" else "#FAFAFA")))
                            .padding(horizontal = 14, vertical = 8)
                            .clickable(actionRunCallback<ToggleServerAction>())
                    )
                }
            }
        }
    }

    companion object {
        suspend fun refresh(context: Context) {
            runCatching {
                val ids = androidx.glance.appwidget.GlanceAppWidgetManager(context).getGlanceIds(ServerWidget::class.java)
                ids.forEach { ServerWidget().update(context, it) }
            }
        }
    }
}

class ToggleServerAction : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: androidx.glance.action.ActionParameters) {
        if (Store.state.value.serverRunning) ServerService.stop(context) else ServerService.start(context)
        kotlinx.coroutines.delay(1200)
        ServerWidget().update(context, glanceId)
    }
}

class ServerWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = ServerWidget()
}