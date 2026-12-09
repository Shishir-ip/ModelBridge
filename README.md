<div align="center">

<img src="docs/banner.png" alt="ModelBridge — Turn your Android phone into a local AI API hub" width="100%"/>

# ModelBridge

**Turn your Android phone into a local AI API hub for your PC.**

Store all your AI API keys on your phone, get one local Base URL + API key,
and never let a rate limit interrupt your coding flow again.

[![Release](https://img.shields.io/github/v/release/Shishir-ip/ModelBridge?style=flat-square&color=111113)](https://github.com/Shishir-ip/ModelBridge/releases/latest)
[![License](https://img.shields.io/badge/license-MIT-111113?style=flat-square)](LICENSE)
[![Platform](https://img.shields.io/badge/platform-Android%208%2B-111113?style=flat-square)](https://github.com/Shishir-ip/ModelBridge/releases/latest)
[![Downloads](https://img.shields.io/github/downloads/Shishir-ip/ModelBridge/total?style=flat-square&color=111113)](https://github.com/Shishir-ip/ModelBridge/releases)

[Download APK](https://github.com/Shishir-ip/ModelBridge/releases/latest) · [Setup](#-setup-2-minutes) · [AI Chat](#-built-in-ai-chat) · [Supported providers](#-supported-providers) · [Use in your IDE](#-use-it-in-your-ide)

</div>

---

## The problem

Free and rate-limited API keys constantly hit their limits in the middle of a coding session. Your IDE throws errors, your flow dies.

## The fix

ModelBridge keeps **all your keys from all your providers** on your phone and serves them through **one local endpoint** on your Wi-Fi:

```
Your IDE  ──►  http://192.168.x.x:8080/v1  ──►  Gemini key #1
   (one Base URL + one local key)                │ 429 rate limit? cooldown + instant switch
                                                 ▼
                                              Groq key #2  ──►  OpenRouter key #3  ──►  …
```

When a key hits a rate limit or fails, ModelBridge **puts it on a temporary cooldown and switches to the next key automatically** — even across providers. Your IDE never sees the error.

## Screenshots

| Home / Server | AI Chat | Agent | Key Vault | Profiles | Live Activity |
|:---:|:---:|:---:|:---:|:---:|:---:|
| <img src="docs/screenshots/home.png" width="160"/> | <img src="docs/screenshots/chat.png" width="160"/> | <img src="docs/screenshots/agent.png" width="160"/> | <img src="docs/screenshots/keys.png" width="160"/> | <img src="docs/screenshots/profiles.png" width="160"/> | <img src="docs/screenshots/activity.png" width="160"/> |

Clean black & white Material 3 design with the Inter type system and a restrained violet brand accent · light / dark / auto + optional Material You · tonal card depth, provider brand dots, living status badges · animated tab indicator, press-scale micro-interactions, staggered list animations, shared-element session open, predictive back, theme-switch crossfade · server-on ambient aura, scroll-aware headers, streaming edge-glow, image lightbox with pinch-zoom, agent completion celebration · choreographed haptics & reduce-motion option · tablet two-pane layout · splash screen · incremental streaming render for buttery token flow.

## Features

- **One local endpoint** — Start/Stop toggle, copy-ready Base URL + Local API Key
- **Smart port handling** — if the port is busy (`EADDRINUSE`), ModelBridge automatically binds the next free port and updates the URL; manual port change in Settings restarts the server instantly
- **Built-in AI chat** — chat with your keys right in the app: Auto mode with the same zero-interruption failover, or pick one exact key; projects, saved sessions, resume where you left off, regenerate, system prompts
- **On-device models (offline AI)** — download open-source LLMs (SmolLM, Qwen, DeepSeek, Gemma) that run **entirely on your phone** via MediaPipe/LiteRT — no internet, no API key. ModelBridge detects your RAM/chipset and recommends a compatible model, with capability chips (Text chat, Multilingual, Code, Reasoning) on each card. Downloaded models join the normal key rotation, so **Chat and the local server** keep working even when every cloud key is exhausted. A **gated Local Agent mode** also lets them create files & documents offline — used only when you pick them or there's no connection. (On-device models are text-only.)
- **Agent mode (agentic IDE)** — give it a task and it plans, searches the web, writes & edits real project files, generates PDF/DOCX/PPTX/TXT documents, creates & fetches images, previews HTML, and can compile a signed Android APK via GitHub Actions — rotating keys automatically when limits hit
- **Rich chat rendering** — full Markdown, syntax-highlighted code with copy, LaTeX math (MathJax), tables, and one-tap **Run** for HTML blocks in a live preview — all rendered offline
- **Attachments in Chat & Agent** — tap **+** to add photos (vision models) or text-based files (code, txt, md, json, csv…); agent attachments are copied into the workspace so its tools can read/edit them
- **AI image generation** — in Chat (ask *"generate an image of…"* or use **+ → Create image**) and in Agent (`generate_image`), using your Gemini / OpenAI / OpenRouter keys with the same failover
- **Voice typing** — OmniScribe-style mic with a live sound visualizer in both Chat and Agent: audio is transcribed through ChatGPT's free transcribe endpoint (any language, no key), with optional Whisper fallback via your own keys
- **Multi-key vault** — unlimited keys per provider, each with its own model code, label, enable/disable and manual order
- **15 provider presets + custom** — Gemini, Groq, OpenRouter, OpenAI, Anthropic, Mistral, DeepSeek, Together, Cerebras, xAI, Fireworks, SambaNova, Perplexity, GitHub Models, or any OpenAI-compatible host
- **Automatic real-time failover** — 429/5xx/network errors trigger cooldown + instant switch; auth errors cool down longer; configurable timers
- **API profiles** — expose a model name like `mb-coder` backed by your chosen keys in your chosen order
- **Live status** — active / cooling-down / disabled badges, per-key success & fail counts, request feed with latency, 15-minute activity chart
- **Speaks 3 client protocols** — OpenAI, Anthropic and Gemini request/response formats, with streaming (SSE) and tool/function calling translated across all of them
- **Reliable background server** — foreground service + persistent notification, wake lock & Wi-Fi lock, survives screen-off
- **Quick Settings tile** — toggle the local server straight from the notification shade, no need to open the app
- **In-app updates** — checks GitHub releases (with an atom-feed fallback if the API is rate-limited), shows what's new, downloads with progress and installs. It now distinguishes "you're up to date" from "couldn't reach GitHub", so a failed check is never silently reported as up-to-date
- **Crash-safe storage** — every save keeps a local backup; if a save ever becomes unreadable, ModelBridge restores the backup instead of wiping your data, preserves the damaged file for recovery, and re-lists orphaned agent workspaces. Chat images are stored on disk so the state file stays small
- **Encrypted secrets & backup** — API keys and the GitHub token are encrypted at rest with an Android Keystore–backed AES-GCM key; one-tap encrypted **backup & restore** of everything (keys, profiles, chats, settings) to a file you keep
- **Capability & quota-aware routing** — vision requests go only to vision-capable keys, image requests to image keys; remaining-quota headers are read so routing avoids keys that are about to hit limits
- **Usage analytics** — per-key requests, success rate, latency and token estimates in the Activity tab
- **QR + IDE setup snippets** — Home shows a QR with URL + key and ready-made config snippets for Cursor, Cline, Continue and Claude Code
- **mDNS discovery** — the server advertises itself on the LAN (`_modelbridge._tcp`) so tools can find the phone without typing an IP
- **Server hardening** — client IP allowlist, scoped secondary local keys (restricted to chosen profiles), per-key concurrency guard, optional idle auto-stop
- **API playground** — send a test request to your own server in-app and inspect the raw response
- **Android integration** — share-sheet target (share text/images/links straight into Chat or Agent), home-screen server widget, app shortcuts, actionable notifications (key exhausted / build finished), quick-capture QS tile
- **TTS** — read replies aloud with the system voice
- **Encrypted cloud sync** — optionally sync your encrypted backup to a **private repo in your own GitHub** so keys/chats/settings follow you to a new phone (Settings → Security & backup → Cloud sync); nothing is stored on any third-party server
- **Bengali + English** — full UI localization (Settings → Appearance → Language: auto / English / বাংলা)
- **Test button** — verify any key + model straight from the vault

## Setup (2 minutes)

1. **Install** — download `ModelBridge-vX.Y.Z.apk` from [Releases](https://github.com/Shishir-ip/ModelBridge/releases/latest) and open it (allow install from unknown sources if asked).
2. **Add keys** — open **Keys → Add key**, pick a provider, paste your API key, set the model code. Add as many as you like. Use **Test** to verify.
3. **Start the server** — flip the toggle on **Home**. If the port is already in use, ModelBridge picks the next free one automatically and shows the correct URL.
4. **Copy** the Base URL and Local API Key into your computer's app. Both devices must be on the **same Wi-Fi**.

> Tip: Settings → *Disable battery optimization* so Android never kills the server while your screen is off.

## Built-in AI chat

The **Chat** tab is a full AI chat client powered by the same key vault:

- **Auto mode (default)** — uses all enabled keys with real-time failover. When a key hits its limit mid-task, the request continues on the next key — even across providers — and the answer keeps streaming.
- **Exact key mode** — pin a chat to one specific key/provider from the chip under the title.
- **Projects & sessions** — group chats into projects, rename, move, delete. Every session is saved on-device; close the app and resume exactly where you left off.
- **Rich answers** — Markdown, highlighted code blocks with copy buttons, LaTeX math, tables, **Mermaid diagrams**, and a **Run** button on HTML blocks that opens a live interactive preview.
- **Per-chat system prompt**, stop mid-stream, and a live "which key is answering" indicator. Copy, **regenerate** and **read aloud (TTS)** are small icon buttons under each reply (ChatGPT-style).
- **Edit & branch** — edit a sent prompt and resend to create a new branch; switch between branches of a conversation.
- **Export & search** — export any conversation as Markdown, and search across all your sessions.
- **Image generation** — ask *"generate an image of a cat on a boat"*, pick **+ → Create image**, or pin an image model (e.g. `gemini-2.5-flash-image`). The picture is generated with your image-capable keys (Gemini free tier works), shown inline, and can be regenerated. Attach a photo first to edit it instead.
- **Attachments** — the **+** button adds images (sent to vision-capable models) or text-based files (inlined into the prompt). Up to 4 per message.
- **Voice typing** — tap the mic, speak, then **stop** to insert the text or **send** to fire it straight into the chat. Uses the same mechanism as [OmniScribe](https://github.com/Shishir-ip/OmniScribe): an anonymous ChatGPT transcribe session — any language, no API key. If that unofficial endpoint is unavailable, ModelBridge can fall back to Whisper on your Groq / OpenAI / Mistral keys (Settings → Voice typing).

## On-device models — offline AI that never runs out

**Settings → On-device models** is a model hub for open-source LLMs that run **100% on your phone** (MediaPipe / LiteRT inference) — no internet, no API key, no per-token cost.

- **Hardware-aware recommendations** — ModelBridge reads your RAM and chipset and marks each model *Recommended*, *Compatible* or *Too heavy for this device*, so you download one that will actually run well.
- **A catalog for every phone** — from **SmolLM 135M** (~167 MB, budget phones) and **Qwen2.5 0.5B** (~547 MB) up to **Qwen2.5 1.5B**, **DeepSeek-R1-Distill 1.5B** and **Gemma** variants for flagship devices. Each card lists size, RAM need, strengths, and **capability chips** (Text chat, Multilingual, Code, Reasoning, Long-form) so you know exactly what each model can do.
- **One-tap download with progress** — models download in the background with a live progress bar and can be cancelled. Ungated models (SmolLM, Qwen, DeepSeek) need **no account**; license-gated Gemma models accept an optional Hugging Face token you paste once.
- **Use them like normal keys (for Chat)** — enable a downloaded model and it joins the same failover rotation as your cloud keys. **Chat and the local server** work with it; when every cloud key is exhausted, the on-device model keeps answering. Toggle any model on/off or delete it to reclaim space.
- **Local Agent mode (gated)** — on-device models can now drive the Agent's tools too (create/edit files, make PDF/DOCX/PPTX/XLSX, run JS/Python, and — when online — web research, image collection and GitHub build/release). A JSON tool-call shim with correction retries, a "do the work" pushback and a loop guard makes small models follow the protocol. It is **strictly gated**: a local model is used in the Agent **only** when you manually pick it in the task's model chip, **or** when there's no internet / no usable cloud key. With internet + cloud keys and no manual pick, the Agent always uses your cloud keys — never the local model.
- **Honest limits** — all on-device models are **text-only** (no image understanding or generation). Local Agent mode is reliable for simple-to-medium tasks (a file, a document, a short script); long multi-step builds can still stall because small models lose the plan — the app corrects and retries, and tells you plainly when a task is beyond the model. For ambitious builds, a cloud key is still the dependable choice. Long conversations are automatically trimmed to fit the model's context window.

## Agent mode — an agentic IDE in your pocket

The **Agent** tab works like Codex / Claude Code: you give it a task in plain language and it autonomously plans, acts, and delivers — using your key vault with the same zero-interruption failover.

- **Tool loop** — the agent calls real tools step by step: `set_plan`, `web_search`, `web_fetch`, `browse_page`, `write_file`, `edit_file`, `read_file`, `list_files`, `delete_file`, `make_pdf`, `make_docx`, `make_pptx`, `make_xlsx`, `make_csv`, `make_epub`, `fetch_image`, `generate_image`, `run_js`, `run_python`, `test_html`, `search_workspace`, `search_knowledge`, `parallel_tasks`, `github_build`, `github_release`, `github_pages`, plus your own **MCP servers** and **custom webhook tools**. Every call shows as an expandable card with its arguments and result, plus a live plan checklist. Generated/downloaded images preview inline.
- **Same composer as Chat** — **+** attachments (photos go to vision models *and* into the workspace; text files are copied in for `read_file`/`edit_file`), mic with the live visualizer, and copy/regenerate icons under replies.
- **Web research** — `web_search` (DuckDuckGo, no key needed) and `web_fetch` (readable text extraction) run as background HTTP calls; no browser pops up. For JavaScript-heavy sites, `browse_page` renders the page in a real browser engine and returns the visible text.
- **Self-testing** — after writing HTML/JS the agent runs `test_html` in a real browser engine, reads the console errors, and fixes them before declaring the task done.
- **Parallel sub-agents** — `parallel_tasks` splits independent work (e.g. research several topics) into 2–4 concurrent workers, each on its own key, and merges the results — faster and spreads load across your free tiers.
- **Your knowledge base (RAG)** — point the agent at a folder of your notes/docs (Settings → Agent → Knowledge folder); `search_knowledge` searches it plus the workspace so answers can draw on *your* documents.
- **Real files on your phone** — projects are created/edited in a workspace you can browse in-app (syntax-highlighted viewer with image preview), export per-file or as a **whole-project ZIP**, or share. Any text-based type works: code, CSV, JSON, SVG, HTML, YAML, SQL, scripts…
- **Documents, fully on-device** — ask for *"a paper on Bangladesh rivers in PDF"* and it researches, writes, and generates a real formatted **PDF** (Android `PdfDocument`), **DOCX** (valid Word XML), or **TXT/Markdown** — no cloud build needed.
- **PowerPoint with pictures & charts** — *"make a 10-slide presentation on Bangladesh rivers with photos"*: the agent researches, downloads real photos (`fetch_image`) or creates artwork (`generate_image`), then builds a valid **PPTX** (`make_pptx`) with title/section/content layouts, embedded images, and **native editable bar/line/pie charts**. Opens in PowerPoint, WPS and Google Slides.
- **Live HTML preview** — generated web projects run in the built-in WebView.
- **Signed APK builds** — for *"build me an Android app"*, the agent writes the whole project, pushes it to a private GitHub repo, and triggers a **GitHub Actions** workflow that compiles and signs the APK; ModelBridge polls, downloads the artifact, and pops the installer. One-time setup: **Settings → Agent → Connect GitHub** with a classic token (`repo` + `workflow` scopes). The token is verified on connect (account + scopes) and the connection stays active until you press Disconnect.
- **Reliable cloud pipeline** — the CI workflow is fully managed by ModelBridge (agent-written workflows are ignored): it uses the runner's preinstalled Android SDK instead of the broken `setup-android` action, accepts SDK licenses so Gradle auto-fetches anything missing, retries environment failures once automatically, and returns GitHub's real compiler error annotations so the agent can fix code errors itself instead of guessing.
- **One prompt → app → release → install** — `github_release` publishes a GitHub Release on the built repo, attaches the APK as a download asset, and can make the repo public so the link works without login. The agent finishes with the release page link, a direct APK download link, and the Install card — no manual git commands or website clicks needed.
- **Key rotation mid-task** — if a key hits its rate limit while the agent is thinking or writing, it switches to the next key (even cross-provider) and keeps going. The answer badge shows which key responded and how many switches happened.
- **Spreadsheets & e-books** — `make_xlsx` / `make_csv` produce real Excel-compatible workbooks; `make_epub` produces valid EPUB 3 e-books. The office suite (PDF, DOCX, PPTX, XLSX, EPUB) is complete, all generated on-device.
- **Checkpoints & undo** — every file edit snapshots the workspace; open **⋮ → Checkpoints / undo** to review diffs and roll back any change.
- **Runs JavaScript & Python** — `run_js` executes code in a sandboxed WebView and `run_python` runs Python 3.11 (stdlib) on-device, so the agent can actually test logic, algorithms and data processing it writes — not just write it.
- **Project memory & search** — a per-workspace `AGENTS.md` memory file is read every run so the agent remembers your stack and conventions; `search_workspace` gives it keyword search across all project files.
- **MCP & webhook tools** — connect external MCP servers (Settings → Agent) and the agent discovers and calls their tools; define custom webhook tools (name + URL + schema) to orchestrate your own scripts/APIs.
- **Scheduled tasks** — "every morning at 8, research AI news and make a PDF brief": create recurring agent tasks in Settings; they run via WorkManager even when the app is closed.
- **Background execution** — long agent runs continue in a foreground service with a progress notification, surviving screen-off; context compaction keeps multi-hour tasks inside the model's context window.
- **One-tap web deploy** — `github_pages` publishes an HTML project to GitHub Pages and returns the public URL.

| Task | Needs GitHub? |
|---|---|
| Documents (PDF/DOCX/PPTX/XLSX/CSV/EPUB/TXT/MD), images, web projects, research, file editing, JS/Python execution, on-device models | No |
| Compiling a signed Android APK, releases, GitHub Pages deploy, encrypted cloud sync | Yes (one-time token) |

## Use it in your IDE

Any app that supports a custom OpenAI-compatible endpoint works. Use the **Base URL** and **Local API Key** shown in the app.

**Cursor / Windsurf / any OpenAI-compatible settings**
```
Base URL: http://192.168.x.x:8080/v1
API Key:  mb-xxxxxxxxxxxxxxxxxxxxxxxx
Model:    modelbridge        (or your profile's model name, e.g. mb-coder)
```

**Continue (config.yaml)**
```yaml
models:
  - name: ModelBridge
    provider: openai
    model: mb-coder
    apiBase: http://192.168.x.x:8080/v1
    apiKey: mb-xxxxxxxxxxxxxxxxxxxxxxxx
```

**Cline / Roo Code** → API Provider: *OpenAI Compatible* → same Base URL + key.

**Claude Code (Anthropic protocol)**
```bash
set ANTHROPIC_BASE_URL=http://192.168.x.x:8080
set ANTHROPIC_AUTH_TOKEN=mb-xxxxxxxxxxxxxxxxxxxxxxxx
claude
```

**Gemini SDKs** → point the client at `http://192.168.x.x:8080` with the local key (`x-goog-api-key` or `?key=`).

### Endpoints

| Endpoint | Protocol |
|---|---|
| `POST /v1/chat/completions` | OpenAI (stream + tools) |
| `POST /v1/completions` | OpenAI legacy |
| `GET /v1/models` | OpenAI model list |
| `POST /v1/embeddings` | OpenAI-compatible passthrough |
| `POST /v1/messages` | Anthropic (stream + tools) |
| `POST /v1beta/models/{model}:generateContent` | Gemini |
| `POST /v1beta/models/{model}:streamGenerateContent?alt=sse` | Gemini streaming |
| `GET /health` | status |

## Supported providers

| Preset | Protocol | Get a key |
|---|---|---|
| Google Gemini (AI Studio) | Gemini | [aistudio.google.com/apikey](https://aistudio.google.com/apikey) |
| Groq | OpenAI | [console.groq.com/keys](https://console.groq.com/keys) |
| OpenRouter | OpenAI | [openrouter.ai/keys](https://openrouter.ai/keys) |
| OpenAI | OpenAI | [platform.openai.com/api-keys](https://platform.openai.com/api-keys) |
| Anthropic | Anthropic | [console.anthropic.com](https://console.anthropic.com/settings/keys) |
| Mistral · DeepSeek · Together · Cerebras · xAI · Fireworks · SambaNova · Perplexity · GitHub Models | OpenAI | in-app links |
| **Custom** | OpenAI / Gemini / Anthropic | any base URL |

## How failover works

1. Request arrives → keys are tried in vault order (or profile order), skipping disabled & cooling keys.
2. `429` → cooldown (honors `Retry-After`, default 60 s) · `401/403` → 10 min · `5xx`/network → 30 s. All configurable.
3. Next key takes over instantly — the response completes normally, streaming included.
4. Everything is logged live: success, switch, error, latency.

## Privacy

Your provider keys are stored **only on your phone** and are sent only to the providers you configured. ModelBridge has no analytics, no accounts, no cloud. The server only listens on your local network and requires the local API key. Voice typing sends the recorded audio to ChatGPT's transcribe endpoint (or to your own Whisper provider, if selected); image generation sends your prompt to the image-capable provider keys you added — nothing else.

## Build from source

Requirements: JDK 17, Android SDK (platform 35).

```bash
git clone https://github.com/Shishir-ip/ModelBridge.git
cd ModelBridge
# point local.properties at your SDK:  sdk.dir=C\:\\path\\to\\Android\\SDK
./gradlew :app:assembleRelease :app:testReleaseUnitTest
```

Unit tests cover the OpenAI ↔ Gemini ↔ Anthropic translation layer (tool calling + streaming), chat request building, and the automatic port-fallback logic.

## License

[MIT](LICENSE) © Shishir