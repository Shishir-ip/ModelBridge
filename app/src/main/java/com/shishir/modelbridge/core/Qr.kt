package com.shishir.modelbridge.core

import android.graphics.Bitmap
import android.graphics.Color
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel

/** QR encoding for the connect card + ready-to-paste IDE configuration snippets. */
object Qr {
    fun encode(text: String, size: Int = 512, dark: Int = Color.BLACK, light: Int = Color.WHITE): Bitmap {
        val hints = mapOf(
            EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M,
            EncodeHintType.MARGIN to 1,
            EncodeHintType.CHARACTER_SET to "UTF-8"
        )
        val matrix = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, size, size, hints)
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        for (x in 0 until size) for (y in 0 until size) {
            bmp.setPixel(x, y, if (matrix[x, y]) dark else light)
        }
        return bmp
    }

    /** Payload that carries both connection fields in one scan. */
    fun connectPayload(baseUrl: String, apiKey: String): String = "$baseUrl|$apiKey"

    data class IdeSnippet(val ide: String, val fileName: String, val json: String)

    fun snippets(baseUrl: String, apiKey: String, model: String): List<IdeSnippet> {
        val openAiBlock = """{"apiKey":"$apiKey","apiBase":"$baseUrl","model":"$model"}"""
        return listOf(
            IdeSnippet(
                "Continue (VS Code / JetBrains)", "config.json (models entry)",
                """{"models":[{"title":"ModelBridge","provider":"openai","model":"$model","apiBase":"$baseUrl","apiKey":"$apiKey"}]}"""
            ),
            IdeSnippet(
                "Cline / Roo Code (VS Code)", "API Provider settings",
                """Provider: OpenAI Compatible
Base URL: $baseUrl
API Key: $apiKey
Model ID: $model"""
            ),
            IdeSnippet(
                "Cursor", "Settings → Models → OpenAI API Key",
                """Override OpenAI Base URL: $baseUrl
OpenAI API Key: $apiKey
Model: $model"""
            ),
            IdeSnippet(
                "Claude Code", "environment",
                """ANTHROPIC_BASE_URL=$baseUrl
ANTHROPIC_AUTH_TOKEN=$apiKey
ANTHROPIC_MODEL=$model"""
            ),
            IdeSnippet(
                "OpenAI SDK / any OpenAI-compatible app", "python",
                """from openai import OpenAI
client = OpenAI(base_url="$baseUrl", api_key="$apiKey")
resp = client.chat.completions.create(model="$model", messages=[{"role":"user","content":"Hello"}])
print(resp.choices[0].message.content)"""
            ),
            IdeSnippet(
                "Generic OpenAI-compatible JSON", "config.json",
                openAiBlock
            )
        )
    }
}