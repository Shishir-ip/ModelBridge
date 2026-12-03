package com.shishir.modelbridge.core

import kotlinx.serialization.Serializable
import java.util.UUID

/** Wire protocol spoken by the upstream provider. */
enum class Protocol { OPENAI, GEMINI, ANTHROPIC }

data class ProviderPreset(
    val id: String,
    val displayName: String,
    val protocol: Protocol,
    val baseUrl: String,
    val defaultModel: String,
    val keyHint: String,
    val consoleUrl: String
)

object Providers {
    val presets = listOf(
        ProviderPreset("gemini", "Google Gemini (AI Studio)", Protocol.GEMINI,
            "https://generativelanguage.googleapis.com", "gemini-2.0-flash",
            "AIza…", "https://aistudio.google.com/apikey"),
        ProviderPreset("groq", "Groq", Protocol.OPENAI,
            "https://api.groq.com/openai/v1", "llama-3.3-70b-versatile",
            "gsk_…", "https://console.groq.com/keys"),
        ProviderPreset("openrouter", "OpenRouter", Protocol.OPENAI,
            "https://openrouter.ai/api/v1", "deepseek/deepseek-chat",
            "sk-or-…", "https://openrouter.ai/keys"),
        ProviderPreset("openai", "OpenAI", Protocol.OPENAI,
            "https://api.openai.com/v1", "gpt-4o-mini",
            "sk-…", "https://platform.openai.com/api-keys"),
        ProviderPreset("anthropic", "Anthropic (Claude)", Protocol.ANTHROPIC,
            "https://api.anthropic.com", "claude-3-5-haiku-latest",
            "sk-ant-…", "https://console.anthropic.com/settings/keys"),
        ProviderPreset("mistral", "Mistral AI", Protocol.OPENAI,
            "https://api.mistral.ai/v1", "mistral-small-latest",
            "…", "https://console.mistral.ai/api-keys"),
        ProviderPreset("deepseek", "DeepSeek", Protocol.OPENAI,
            "https://api.deepseek.com/v1", "deepseek-chat",
            "sk-…", "https://platform.deepseek.com/api_keys"),
        ProviderPreset("together", "Together AI", Protocol.OPENAI,
            "https://api.together.xyz/v1", "meta-llama/Llama-3.3-70B-Instruct-Turbo",
            "…", "https://api.together.xyz/settings/api-keys"),
        ProviderPreset("cerebras", "Cerebras", Protocol.OPENAI,
            "https://api.cerebras.ai/v1", "llama-3.3-70b",
            "csk-…", "https://cloud.cerebras.ai"),
        ProviderPreset("xai", "xAI (Grok)", Protocol.OPENAI,
            "https://api.x.ai/v1", "grok-2-latest",
            "xai-…", "https://console.x.ai"),
        ProviderPreset("fireworks", "Fireworks AI", Protocol.OPENAI,
            "https://api.fireworks.ai/inference/v1", "accounts/fireworks/models/llama-v3p3-70b-instruct",
            "fw_…", "https://fireworks.ai/account/api-keys"),
        ProviderPreset("sambanova", "SambaNova", Protocol.OPENAI,
            "https://api.sambanova.ai/v1", "Meta-Llama-3.3-70B-Instruct",
            "…", "https://cloud.sambanova.ai/apis"),
        ProviderPreset("perplexity", "Perplexity", Protocol.OPENAI,
            "https://api.perplexity.ai", "sonar",
            "pplx-…", "https://www.perplexity.ai/settings/api"),
        ProviderPreset("github", "GitHub Models", Protocol.OPENAI,
            "https://models.inference.ai.azure.com", "gpt-4o-mini",
            "ghp_…", "https://github.com/settings/tokens"),
        ProviderPreset("custom", "Custom (OpenAI-compatible)", Protocol.OPENAI,
            "", "",
            "Any key", "")
    )
    fun byId(id: String) = presets.find { it.id == id } ?: presets.last()
}

@Serializable
data class ApiKeyEntry(
    val id: String = UUID.randomUUID().toString(),
    val label: String = "",
    val providerId: String = "gemini",
    val apiKey: String = "",
    val modelCode: String = "",
    val customBaseUrl: String = "",
    val customProtocol: Protocol = Protocol.OPENAI,
    val enabled: Boolean = true,
    // runtime stats (persisted)
    val successCount: Long = 0,
    val failCount: Long = 0,
    val lastUsed: Long = 0,
    val cooldownUntil: Long = 0,
    val cooldownReason: String = ""
) {
    fun preset() = Providers.byId(providerId)
    fun effectiveBaseUrl(): String =
        if (providerId == "custom") customBaseUrl.trimEnd('/') else preset().baseUrl
    fun protocol(): Protocol =
        if (providerId == "custom") customProtocol else preset().protocol
    fun effectiveModel(): String = modelCode.ifBlank { preset().defaultModel }
    fun displayLabel(): String = label.ifBlank { preset().displayName }
    fun maskedKey(): String = when {
        apiKey.length <= 8 -> "••••"
        else -> apiKey.take(4) + "••••" + apiKey.takeLast(4)
    }
}

@Serializable
data class Profile(
    val id: String = UUID.randomUUID().toString(),
    val name: String = "",
    val exposedModel: String = "",
    val keyIds: List<String> = emptyList(),
    val enabled: Boolean = true
)

@Serializable
data class AppSettings(
    val theme: String = "auto",            // light | dark | auto
    val port: Int = 8080,
    val localApiKey: String = "mb-" + UUID.randomUUID().toString().replace("-", "").take(24),
    val rateLimitCooldownSec: Int = 60,
    val authErrorCooldownSec: Int = 600,
    val serverErrorCooldownSec: Int = 30,
    val requestTimeoutSec: Int = 120,
    val haptics: Boolean = true,
    val autoStartServer: Boolean = false,
    val defaultProfileId: String = "",
    val voiceEngine: String = "auto",      // auto (ChatGPT → keys) | chatgpt | keys
    val githubToken: String = "",           // PAT for agent cloud builds (repo + workflow scopes)
    val githubUser: String = "",            // connected account login (empty = not connected)
    val githubName: String = "",            // connected account display name
    val agentMaxTurns: Int = 30
)

enum class LogType { SUCCESS, SWITCH, ERROR, INFO }

@Serializable
data class LogEntry(
    val time: Long = System.currentTimeMillis(),
    val type: LogType = LogType.INFO,
    val keyLabel: String = "",
    val provider: String = "",
    val model: String = "",
    val message: String = "",
    val latencyMs: Long = 0
)

// ---------------- Chat ----------------

@Serializable
data class ChatAttachment(
    val name: String = "",
    val mimeType: String = "",
    val data: String = "",        // legacy inline base64; new images live on disk (filePath)
    val isImage: Boolean = false,
    val filePath: String = ""     // absolute path of the image file in app storage
)

@Serializable
data class ChatMessage(
    val id: String = UUID.randomUUID().toString(),
    val role: String = "user",              // user | assistant
    val content: String = "",
    val time: Long = System.currentTimeMillis(),
    val keyLabel: String = "",
    val provider: String = "",
    val model: String = "",
    val switches: Int = 0,
    val error: Boolean = false,
    val attachments: List<ChatAttachment> = emptyList(),
    val imagePrompt: String = ""            // set when this reply is a generated image (regenerate support)
)

@Serializable
data class ChatSession(
    val id: String = UUID.randomUUID().toString(),
    val title: String = "New chat",
    val projectId: String = "",             // "" = no project
    val mode: String = "auto",              // auto | key
    val keyId: String = "",                 // used when mode == "key"
    val systemPrompt: String = "",
    val messages: List<ChatMessage> = emptyList(),
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis()
)

@Serializable
data class ChatProject(
    val id: String = UUID.randomUUID().toString(),
    val name: String = "",
    val createdAt: Long = System.currentTimeMillis()
)

// ---------------- Agent ----------------

/** One visible step in an agent run: user prompt, assistant text, tool call, plan, status or error. */
@Serializable
data class AgentStep(
    val id: String = UUID.randomUUID().toString(),
    val kind: String = "text",              // user | text | tool | plan | status | error
    val content: String = "",               // user/assistant text, error message, status line
    val tool: String = "",                  // tool name for kind == tool
    val callId: String = "",                // provider tool_call id (history reconstruction)
    val args: String = "",                  // JSON arguments
    val result: String = "",                // tool output (trimmed)
    val toolStatus: String = "",            // running | done | error
    val plan: List<PlanItem> = emptyList(), // kind == plan
    val keyLabel: String = "",
    val model: String = "",
    val switches: Int = 0,
    val attachments: List<ChatAttachment> = emptyList(),  // user-step images/files
    val time: Long = System.currentTimeMillis()
)

@Serializable
data class PlanItem(val text: String = "", val done: Boolean = false)

@Serializable
data class AgentSession(
    val id: String = UUID.randomUUID().toString(),
    val title: String = "New task",
    val mode: String = "auto",              // auto | key
    val keyId: String = "",
    val steps: List<AgentStep> = emptyList(),
    val githubRepo: String = "",            // owner/name once a cloud build ran
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis()
)

@Serializable
data class PersistedState(
    val keys: List<ApiKeyEntry> = emptyList(),
    val profiles: List<Profile> = emptyList(),
    val settings: AppSettings = AppSettings(),
    val logs: List<LogEntry> = emptyList(),
    val totalRequests: Long = 0,
    val totalFailovers: Long = 0,
    val serverRunning: Boolean = false,
    val serverStarting: Boolean = false,
    val chatProjects: List<ChatProject> = emptyList(),
    val chatSessions: List<ChatSession> = emptyList(),
    val agentSessions: List<AgentSession> = emptyList()
)