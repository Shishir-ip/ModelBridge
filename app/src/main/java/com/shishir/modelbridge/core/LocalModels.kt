package com.shishir.modelbridge.core

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import java.io.File

/**
 * Catalog of open-source models that run fully on-device via MediaPipe LLM Inference
 * (LiteRT). Sizes are the real download sizes verified against the HuggingFace
 * litert-community repositories. Ungated models download with no account at all;
 * gated models (Gemma) need a free HuggingFace token after accepting the license.
 */
data class LocalModelSpec(
    val id: String,
    val name: String,
    val family: String,          // gemma | qwen (ChatML) — picks the chat template
    val params: String,
    val sizeMb: Int,
    val minRamGb: Int,
    val file: String,
    val url: String,
    val description: String,
    val goodFor: List<String>,
    val tier: String,            // entry | mid | high | flagship
    val gated: Boolean = false,  // true = needs a HuggingFace token + accepted license
    val abilities: List<String> = listOf("Text chat")  // what this model can actually do
)

object LocalModelCatalog {
    private const val HF = "https://huggingface.co/litert-community"

    /** Honest capability note: these LiteRT models are text-only chat. They cannot
     *  produce the structured tool-calls the Agent needs, so Agent tasks require a
     *  cloud API key. None of them accept images (vision) or generate images. */
    const val agentNote = "On-device models are text-only chat — perfect for Chat and your LAN " +
        "server, and they take over when cloud keys run out. Agent tasks (building apps, making " +
        "files, web research, GitHub) need a cloud API key with tool-calling."

    val models = listOf(
        LocalModelSpec(
            "smollm-135m", "SmolLM 135M", "qwen", "135M", 167, 2,
            "SmolLM-135M-Instruct_multi-prefill-seq_q8_ekv1280.task",
            "$HF/SmolLM-135M-Instruct/resolve/main/SmolLM-135M-Instruct_multi-prefill-seq_q8_ekv1280.task",
            "The lightest model in the hub — only 167 MB and runs on virtually any phone, " +
                "even very old or low-memory devices. No account needed. Instant replies for " +
                "simple questions; it is tiny, so keep tasks short and simple.",
            listOf("Fastest", "Any phone", "No account needed", "Offline basics"),
            "entry"
        ),
        LocalModelSpec(
            "qwen25-05b", "Qwen2.5 0.5B Instruct", "qwen", "0.5B", 547, 3,
            "Qwen2.5-0.5B-Instruct_multi-prefill-seq_q8_ekv1280.task",
            "$HF/Qwen2.5-0.5B-Instruct/resolve/main/Qwen2.5-0.5B-Instruct_multi-prefill-seq_q8_ekv1280.task",
            "A great free default — no account or token needed. Qwen2.5 0.5B is small but " +
                "surprisingly capable: everyday chat, short drafts, and multilingual replies " +
                "(including Bangla). The best no-setup pick for most budget and mid phones.",
            listOf("No account needed", "Everyday chat", "Multilingual / Bangla", "Budget & mid phones"),
            "entry", abilities = listOf("Text chat", "Multilingual")
        ),
        LocalModelSpec(
            "gemma3-270m", "Gemma 3 270M", "gemma", "270M", 304, 3,
            "gemma3-270m-it-q8.task",
            "$HF/gemma-3-270m-it/resolve/main/gemma3-270m-it-q8.task",
            "Google's smallest Gemma. Extremely fast and light — runs on almost any phone, " +
                "even older or budget devices. Answers instantly but keep expectations modest: " +
                "it is a tiny model. Needs a free HuggingFace token (accept the Gemma license).",
            listOf("Quick replies", "Simple rewrites", "Older / budget phones", "Offline basics"),
            "entry", gated = true
        ),
        LocalModelSpec(
            "gemma3-1b-int4", "Gemma 3 1B (int4)", "gemma", "1B", 555, 4,
            "gemma3-1b-it-int4.task",
            "$HF/Gemma3-1B-IT/resolve/main/gemma3-1b-it-int4.task",
            "The best balance of size and quality for most phones. Google's Gemma 3 1B " +
                "compressed to 4-bit: solid everyday chat, summarizing and drafting, with " +
                "128K-context architecture and good instruction following.",
            listOf("Everyday chat", "Summaries", "Drafting", "Most phones (recommended)"),
            "mid", gated = true
        ),
        LocalModelSpec(
            "gemma3-1b-q8", "Gemma 3 1B (q8)", "gemma", "1B", 1054, 6,
            "Gemma3-1B-IT_multi-prefill-seq_q8_ekv1280.task",
            "$HF/Gemma3-1B-IT/resolve/main/Gemma3-1B-IT_multi-prefill-seq_q8_ekv1280.task",
            "Same Gemma 3 1B at 8-bit precision — noticeably more accurate than int4 " +
                "for reasoning and longer answers, at roughly double the download size.",
            listOf("Better accuracy", "Longer answers", "6GB+ RAM phones"),
            "mid", gated = true
        ),
        LocalModelSpec(
            "qwen25-15b", "Qwen2.5 1.5B Instruct", "qwen", "1.5B", 1598, 8,
            "Qwen2.5-1.5B-Instruct_multi-prefill-seq_q8_ekv1280.task",
            "$HF/Qwen2.5-1.5B-Instruct/resolve/main/Qwen2.5-1.5B-Instruct_multi-prefill-seq_q8_ekv1280.task",
            "Alibaba's Qwen2.5 1.5B — strong multilingual ability (including Bangla and " +
                "other South-Asian languages), good at code snippets and structured output. " +
                "A great pick if you chat in more than one language.",
            listOf("Multilingual / Bangla", "Code snippets", "Structured output", "8GB+ RAM"),
            "high", abilities = listOf("Text chat", "Multilingual", "Code")
        ),
        LocalModelSpec(
            "deepseek-r1-15b", "DeepSeek-R1 Distill 1.5B", "qwen", "1.5B", 1861, 8,
            "DeepSeek-R1-Distill-Qwen-1.5B_multi-prefill-seq_q8_ekv1280.task",
            "$HF/DeepSeek-R1-Distill-Qwen-1.5B/resolve/main/DeepSeek-R1-Distill-Qwen-1.5B_multi-prefill-seq_q8_ekv1280.task",
            "A reasoning specialist distilled from DeepSeek-R1 into Qwen 1.5B. Thinks " +
                "step-by-step before answering — best local choice for math, logic puzzles " +
                "and careful analysis. Slower than the others because it reasons first.",
            listOf("Math & logic", "Step-by-step reasoning", "Analysis", "8GB+ RAM"),
            "high", abilities = listOf("Text chat", "Reasoning")
        ),
        LocalModelSpec(
            "gemma2-2b-q8", "Gemma 2 2B (q8)", "gemma", "2B", 2713, 12,
            "Gemma2-2B-IT_multi-prefill-seq_q8_ekv1280.task",
            "$HF/Gemma2-2B-IT/resolve/main/Gemma2-2B-IT_multi-prefill-seq_q8_ekv1280.task",
            "The highest-quality model in the hub. Gemma 2 2B at 8-bit gives the most " +
                "coherent long answers and best instruction following — needs a flagship " +
                "phone with 12GB+ RAM (e.g. Find X9 Pro, S24 Ultra, Pixel 9 Pro).",
            listOf("Best quality", "Long-form writing", "Flagship phones 12GB+"),
            "flagship", gated = true, abilities = listOf("Text chat", "Long-form")
        )
    )

    fun byId(id: String): LocalModelSpec? = models.firstOrNull { it.id == id }

    /** Largest model that fits this device's RAM and is downloadable right now
     *  (gated models only count when a HuggingFace token is connected). */
    fun recommend(hw: HardwareInfo, hasHfToken: Boolean = false): LocalModelSpec {
        val usable = models.filter { it.minRamGb <= hw.totalRamGb && (!it.gated || hasHfToken) }
        return usable.maxByOrNull { it.sizeMb }
            ?: models.filter { !it.gated }.minByOrNull { it.minRamGb }
            ?: models.first()
    }

    fun fileFor(filesDir: File, spec: LocalModelSpec): File =
        File(File(filesDir, "local_models"), spec.file)
}

data class HardwareInfo(
    val totalRamGb: Int,
    val soc: String,
    val cores: Int,
    val tier: String
)

object Hardware {
    fun detect(context: Context): HardwareInfo {
        val ram = totalRamGb(context)
        val soc = if (Build.VERSION.SDK_INT >= 31)
            listOf(Build.SOC_MANUFACTURER, Build.SOC_MODEL).filter { it.isNotBlank() && it != "unknown" }.joinToString(" ")
        else Build.HARDWARE
        val tier = when {
            ram >= 12 -> "Flagship"
            ram >= 8 -> "High-end"
            ram >= 6 -> "Mid-range"
            ram >= 4 -> "Entry"
            else -> "Low-memory"
        }
        return HardwareInfo(ram, soc.ifBlank { "Unknown SoC" }, Runtime.getRuntime().availableProcessors(), tier)
    }

    private fun totalRamGb(context: Context): Int {
        // MemTotal is the honest number; ActivityManager.memoryClass is per-app heap only.
        runCatching {
            val line = File("/proc/meminfo").readLines().firstOrNull { it.startsWith("MemTotal") } ?: return@runCatching
            val kb = line.filter { it.isDigit() }.toLong()
            return ((kb / 1024.0 / 1024.0) + 0.5).toInt()   // round: 11.3GB marketed as 12
        }
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val mi = ActivityManager.MemoryInfo().also { am.getMemoryInfo(it) }
        return ((mi.totalMem / 1073741824.0) + 0.5).toInt()
    }
}