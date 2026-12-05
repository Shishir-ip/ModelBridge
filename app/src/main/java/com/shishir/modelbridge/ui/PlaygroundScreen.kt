package com.shishir.modelbridge.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.shishir.modelbridge.core.Net
import com.shishir.modelbridge.core.Store
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.TimeUnit

/** In-app API playground: send a real request to your own hub and inspect the raw answer. */
@Composable
fun PlaygroundScreen(onBack: () -> Unit) {
    val state by Store.state.collectAsState()
    val haptic = mbHaptic()
    val scope = rememberCoroutineScope()
    var prompt by remember { mutableStateOf("Say hello in one sentence.") }
    var model by remember { mutableStateOf("modelbridge") }
    var result by remember { mutableStateOf("") }
    var headers by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var elapsed by remember { mutableStateOf(0L) }

    Column(Modifier.fillMaxSize().imePadding().padding(horizontal = 16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { haptic(HapticFeedbackType.TextHandleMove); onBack() }) {
                Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back")
            }
            Text("API playground", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
        }
        Text("Sends a real request to http://127.0.0.1:${state.settings.port}/v1/chat/completions on this phone.",
            fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(12.dp))
        MbField(model, { model = it }, "Model / profile name")
        Spacer(Modifier.height(8.dp))
        MbField(prompt, { prompt = it }, "Prompt", singleLine = false, modifier = Modifier.heightIn(min = 90.dp))
        Spacer(Modifier.height(12.dp))
        Button(
            onClick = {
                haptic(HapticFeedbackType.LongPress)
                busy = true; result = ""; headers = ""
                scope.launch(Dispatchers.IO) {
                    val start = System.currentTimeMillis()
                    val client = OkHttpClient.Builder()
                        .connectTimeout(10, TimeUnit.SECONDS)
                        .readTimeout(state.settings.requestTimeoutSec.toLong(), TimeUnit.SECONDS)
                        .build()
                    val body = """{"model":${kotlinx.serialization.json.JsonPrimitive(model)},"messages":[{"role":"user","content":${kotlinx.serialization.json.JsonPrimitive(prompt)}}],"stream":false}"""
                    val out = runCatching {
                        val req = Request.Builder()
                            .url("http://127.0.0.1:${state.settings.port}/v1/chat/completions")
                            .header("Authorization", "Bearer ${state.settings.localApiKey}")
                            .post(body.toRequestBody("application/json".toMediaType()))
                            .build()
                        client.newCall(req).execute().use { r ->
                            val h = r.headers.joinToString("\n") { "${it.first}: ${it.second}" }
                            val b = r.body?.string() ?: ""
                            Triple(r.code, h, b)
                        }
                    }
                    withContext(Dispatchers.Main) {
                        elapsed = System.currentTimeMillis() - start
                        out.onSuccess { (code, h, b) ->
                            headers = "HTTP $code · ${elapsed}ms\n$h"
                            result = runCatching {
                                kotlinx.serialization.json.Json.parseToJsonElement(b).toString()
                            }.getOrDefault(b)
                        }.onFailure {
                            headers = "Failed after ${elapsed}ms"
                            result = it.message ?: it.javaClass.simpleName
                        }
                        busy = false
                    }
                }
            },
            enabled = !busy && state.serverRunning,
            shape = MbShape.field, modifier = Modifier.fillMaxWidth()
        ) {
            if (busy) CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp, color = MaterialTheme.colorScheme.onPrimary)
            else Icon(Icons.Rounded.PlayArrow, null, Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text(if (busy) "Sending…" else if (state.serverRunning) "Send test request" else "Start the server first")
        }
        Spacer(Modifier.height(12.dp))
        if (headers.isNotEmpty()) {
            Text(headers, fontSize = 10.5.sp, fontFamily = FontFamily.Monospace, lineHeight = 15.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(8.dp))
        }
        if (result.isNotEmpty()) {
            Box(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState())
                .background(MaterialTheme.colorScheme.surfaceVariant, MbShape.card).padding(12.dp)) {
                Text(result, fontSize = 11.sp, fontFamily = FontFamily.Monospace, lineHeight = 16.sp)
            }
        } else if (!busy) {
            Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                Text("Response will appear here", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        Spacer(Modifier.height(12.dp))
    }
}