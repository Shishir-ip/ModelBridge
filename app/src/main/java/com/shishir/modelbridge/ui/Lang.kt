package com.shishir.modelbridge.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import com.shishir.modelbridge.core.Store
import java.util.Locale

/**
 * v1.7 #10 — lightweight bilingual layer (English / Bangla).
 * Settings → Appearance → Language: auto (device), English, বাংলা.
 * Core navigation and the most-used surfaces are translated; technical
 * provider/model names intentionally stay in English everywhere.
 */
object Lang {
    @Composable
    fun isBn(): Boolean {
        val s by Store.state.collectAsState()
        return when (s.settings.language) {
            "bn" -> true
            "en" -> false
            else -> Locale.getDefault().language == "bn"
        }
    }
}

/** Translate a UI string: t("Home", "হোম"). */
@Composable
fun t(en: String, bn: String): String = if (Lang.isBn()) bn else en