# 🌉 WebModel-KMP

**web-model-bridge — Kotlin Multiplatform port**

Use Claude, ChatGPT, DeepSeek, and 8 more AI models from your **Android phone** or **Linux desktop**, exposed through OpenAI- and Anthropic-compatible APIs — the same bridge functionality as [web-model-bridge](https://github.com/linuxhsj/WebModel), rebuilt with Kotlin + Compose Multiplatform.

```
Your AI Tool            WebModel-KMP                Upstream
(OpenClaw,    ─────▶    embedded HTTP server  ─────▶  OpenAI-compatible endpoint
 Claude Code,           http://127.0.0.1:3456          (official API, Ollama,
 Cursor, …)                                          LM Studio, another bridge…)
```

[License: MIT](LICENSE) · [Kotlin](https://kotlinlang.org/) · [Compose Multiplatform](https://www.jetbrains.com/compose-multiplatform/)

## Screenshots

Real captures of the desktop dashboard (server running against a live upstream):

| Dashboard | Providers |
|---|---|
| ![Dashboard](docs/screenshots/dashboard.png) | ![Providers](docs/screenshots/providers.png) |
| **Models** | **Metrics** |
| ![Models](docs/screenshots/models.png) | ![Metrics](docs/screenshots/metrics.png) |
| **Settings + Doctor** | |
| ![Settings](docs/screenshots/settings.png) | |

Reproduce them headlessly with `webmodel-bridge --shots <dir>` (Xvfb-friendly).


---

## What is this?

A standalone app that runs a local HTTP server **on your device** and lets any AI tool use it through the two API formats every tool understands:

- **OpenAI** — `POST /v1/chat/completions`, `GET /v1/models` (streaming SSE + non-streaming)
- **Anthropic** — `POST /v1/messages` (streaming SSE + non-streaming)

It is a faithful Kotlin Multiplatform port of the original **web-model-bridge** TypeScript project: same API surface, same response shapes, same error taxonomy, same provider catalog (11 platforms / 16 models), same dashboard concepts — now native on Android and Linux with a shared Compose UI.

### What changed vs. the original

The original drives real Chrome sessions through Playwright/CDP to reuse your web logins. Mobile platforms cannot host that browser automation, so this port replaces browser sessions with **pluggable OpenAI-compatible upstreams**:

| | web-model-bridge (TS) | WebModel-KMP |
|---|---|---|
| Runtime | Node.js + Chrome/Playwright | Kotlin Multiplatform app (Android + Desktop) |
| Provider auth | Browser login via dashboard | Upstream endpoint + API key via dashboard |
| Dashboard | HTML page | Native Compose UI |
| API formats | OpenAI + Anthropic | OpenAI + Anthropic (identical shapes) |
| Core modules | Registry, Router, Queue, Metrics | Ported 1:1 (and actually wired in) |

A provider is "logged in" when it has an upstream configured. You can point any of the 11 catalog providers at an official API (OpenAI, DeepSeek, GLM, Groq, OpenRouter…), a local server (Ollama, LM Studio), or another running web-model-bridge instance — model ids are remapped, so `deepseek-web/deepseek-v4` can be served by whatever upstream you choose.

## Features

| Feature | Description |
| --- | --- |
| 🔌 **11 catalog providers** | Claude, ChatGPT, DeepSeek, Kimi, Qwen, GLM, Grok, Gemini, Perplexity, Doubao, Xiaomimo — 16 models |
| ➕ **Custom providers** | Any OpenAI-compatible endpoint + model remapping |
| 🔄 **Dual API format** | OpenAI (`/v1/chat/completions`) + Anthropic (`/v1/messages`) |
| 🔄 **Router** | Fallbacks + exponential-backoff retries per provider |
| 🚦 **Provider queue** | One in-flight chat per provider (web models dislike parallel requests) |
| 📊 **Metrics** | Requests, success rate, latency per provider, recent-request log |
| 🖥️ **Native dashboard** | Server control, provider config, models, metrics, doctor |
| 🩺 **Doctor** | Environment checks (`--doctor` on desktop, button in Settings) |
| 🔒 **Secure by default** | Binds 127.0.0.1; optional Bearer token on all API routes |
| 💻 **Cross-platform** | Android 8.0+ (APK) and Ubuntu/Debian desktop (.deb) |

## Quick start

### Android

1. Install the APK (see [Releases](../../releases)).
2. Open the app — the bridge starts automatically on port 3456.
3. Go to **Providers**, tap a provider (e.g. DeepSeek Web) and configure an upstream:
   - Base URL: `https://api.deepseek.com/v1` (or `http://192.168.1.10:11434/v1` for Ollama)
   - API key if required, models list.
4. Point your tool at the phone: base URL `http://<phone-ip>:3456/v1` (set **Settings → Bind address** to `0.0.0.0`, and use an auth token).

### Linux desktop

```bash
sudo dpkg -i webmodel-bridge_1.1.0-1_amd64.deb
webmodel-bridge                  # opens the dashboard GUI and starts the server
webmodel-bridge --server-only    # headless mode
webmodel-bridge --doctor         # environment checks
webmodel-bridge -p 8080 --host 0.0.0.0 --auth-token mysecret
```

Config is stored in `~/.webmodel/bridge-state.json` (desktop) or app-private storage (Android).

### Connect your tools

**Claude Code:**

```bash
export ANTHROPIC_BASE_URL="http://127.0.0.1:3456"
export ANTHROPIC_API_KEY="not-needed"
claude
```

**OpenClaw** — `~/.openclaw/openclaw.json`:

```json
{
  "models": {
    "mode": "merge",
    "providers": {
      "webmodel": {
        "baseUrl": "http://127.0.0.1:3456/v1",
        "apiKey": "not-needed",
        "api": "openai-completions",
        "models": [
          { "id": "deepseek-web/deepseek-v4.1-flash", "name": "DeepSeek V4.1 Flash", "contextWindow": 128000, "maxTokens": 8192 }
        ]
      }
    }
  }
}
```

**Cursor:** Settings → Models → Override OpenAI Base URL → `http://127.0.0.1:3456/v1`

## Supported catalog models

| Model ID | Name | Context | Platform |
| --- | --- | --- | --- |
| `claude-web/claude-opus-5-6` | Claude Opus 5.6 | 400K | claude.ai |
| `claude-web/claude-sonnet-5-6` | Claude Sonnet 5.6 | 1M | claude.ai |
| `claude-web/claude-haiku-5-5` | Claude Haiku 5.5 | 200K | claude.ai |
| `chatgpt-web/gpt-5.6-sol` | GPT-5.6 Sol | 400K | chatgpt.com |
| `chatgpt-web/gpt-5.6-terra` | GPT-5.6 Terra | 400K | chatgpt.com |
| `deepseek-web/deepseek-v4.1-flash` | DeepSeek V4.1 Flash | 128K | chat.deepseek.com |
| `deepseek-web/deepseek-v4-pro` | DeepSeek V4 Pro | 128K | chat.deepseek.com |
| `deepseek-web/deepseek-v4` | DeepSeek V4 | 128K | chat.deepseek.com |
| `kimi-web/kimi-k3.2-flash` | Kimi K3.2 Flash | 1M | kimi.com |
| `kimi-web/kimi-k3` | Kimi K3 | 1M | kimi.com |
| `qwen-web/qwen4-max` | Qwen4 Max | 262K | chat.qwen.ai |
| `qwen-web/qwen4-35b-a3b` | Qwen4 35B A3B | 262K | chat.qwen.ai |
| `glm-web/glm-5.4` | GLM-5.4 | 128K | chatglm.cn |
| `glm-web/glm-5.3-flash` | GLM-5.3 Flash | 128K | chatglm.cn |
| `grok-web/grok-4.7` | Grok 4.7 | 128K | grok.com |
| `grok-web/grok-4.3` | Grok 4.3 | 128K | grok.com |
| `gemini-web/gemini-4` | Gemini 4 | 1M | gemini.google.com |
| `gemini-web/gemini-3.1-pro` | Gemini 3.1 Pro | 1M | gemini.google.com |
| `perplexity-web/sonar-pro` | Sonar Pro | 1M | perplexity.ai |
| `perplexity-web/sonar` | Sonar | 1M | perplexity.ai |
| `doubao-web/doubao-seed-2.0-pro` | Doubao Seed 2.0 Pro | 256K | doubao.com |
| `doubao-web/doubao-seed-2.0-lite` | Doubao Seed 2.0 Lite | 256K | doubao.com |
| `xiaomimo-web/mimo-v2.6-pro` | MiMo V2.6 Pro | 128K | xiaomimo.com |
| `xiaomimo-web/mimo-v2.6-flash` | MiMo V2.6 Flash | 128K | xiaomimo.com |

Lineup refreshed December 2026 (Opus/Sonnet 5.6 · GPT-5.6 Sol/Terra · DeepSeek V4.1-Flash · Kimi K3/K3.2-Flash · Qwen4 · GLM-5.4 · Grok 4.7 · Gemini 4/3.1 Pro · Sonar · Doubao Seed 2.0 · MiMo V2.6). Context windows are the published maximums; verify with each platform if precision matters.

Each catalog entry needs an upstream configured in the app before it serves requests.

## API reference

| Endpoint | Method | Description |
| --- | --- | --- |
| `/v1/chat/completions` | POST | OpenAI-compatible chat (streaming + non-streaming) |
| `/v1/messages` | POST | Anthropic-compatible chat (streaming + non-streaming) |
| `/v1/models` | GET | List available models |
| `/webmodel/health` | GET | Server health + uptime + provider map |
| `/webmodel/providers` | GET | Provider auth status |
| `/webmodel/metrics` | GET | Request summary |
| `/webmodel/logs?count=50` | GET | Recent requests |
| `/webmodel/auth/login` | POST | `{ "providerId": "…" }` — activate provider |
| `/webmodel/auth/logout` | POST | `{ "providerId": "…" }` — deactivate provider |
| `/webmodel/auth/check` | POST | `{ "providerId": "…" }` — auth status |

Example:

```bash
curl http://127.0.0.1:3456/v1/chat/completions \
  -H "Content-Type: application/json" \
  -d '{
    "model": "deepseek-web/deepseek-v4",
    "messages": [{"role": "user", "content": "Hello"}],
    "stream": true
  }'
```

When a Bearer token is configured (Settings), all `/v1/*` and `/webmodel/*` routes require `Authorization: Bearer <token>` or `x-api-key: <token>`.

## Architecture

```
┌───────────────────────────────────────────────┐
│  Compose dashboard (commonMain)               │
│  Dashboard · Providers · Models · Metrics ·    │
│  Settings/Doctor                              │
├───────────────────────────────────────────────┤
│  BridgeController (commonMain)                │
│  state flows · registry assembly · lifecycle  │
├──────────────────────┬────────────────────────┤
│  BridgeServer        │  Router + Queue        │
│  OpenAI/Anthropic/   │  fallbacks, retries,    │
│  management routes   │  per-provider queue    │
├──────────────────────┴────────────────────────┤
│  serverMain (JVM, shared Android + Desktop)   │
│  socket HTTP/1.1 engine · SSE · upstream      │
│  HTTP client (HttpURLConnection)              │
├───────────────────────────────────────────────┤
│  androidMain: MainActivity + actuals         │
│  desktopMain: Compose window + CLI + actuals  │
└───────────────────────────────────────────────┘
```

Core classes are direct ports of the original: `StreamEvent`, `BridgeError` + `errorToHttpResponse` (same status codes and JSON error shapes), `OpenAiFormatter`, `AnthropicFormatter`, `buildWebPrompt`/`stripOpenClawMeta`, `ProviderRegistry` (explicit + fuzzy model resolution), `Router` (fallbacks, exponential backoff), `ProviderQueue`, `MetricsCollector` (last 1000 requests, same summary shape).

The HTTP server and upstream client live in `serverMain`, a JVM source set compiled into both targets — one implementation, zero HTTP dependencies.

## Troubleshooting

| Problem | Solution |
| --- | --- |
| `Port 3456 in use` | The bridge auto-finds the next free port; check the header for the actual port |
| Claude Code 404 | `ANTHROPIC_BASE_URL` must NOT end with `/v1` |
| Upstream HTTP calls fail on Android | Upstream must be HTTPS, or enable cleartext in the app (already allowed: `usesCleartextTraffic`) |
| Tools on another machine can't connect | Settings → bind `0.0.0.0` + set an auth token |
| Provider returns `auth_required` | Configure the provider's upstream in the Providers tab |

## Testing

```bash
./gradlew desktopTest     # unit tests (formatters, registry, router, queue, metrics, providers)
                          # + end-to-end server integration tests over real sockets
```

## Development

```bash
git clone https://github.com/reavervlad/WebModel-KMP.git
cd WebModel-KMP
./gradlew desktopRun      # run the desktop app
./gradlew desktopTest     # run all tests
./gradlew :composeApp:assembleDebug    # Android debug APK
./gradlew :composeApp:packageReleaseDeb # Linux .deb
```

Requires JDK 17+ and an Android SDK (see `local.properties`).

## Release signing

The Android release APK is signed with the self-signed key in `composeApp/signing/` (credentials in `keystore.properties`, committed for reproducible builds — this is a personal-use key, **rotate it** for anything serious):

```bash
keytool -genkeypair -keystore composeApp/signing/release.jks -alias webmodel -keyalg RSA -validity 10000
```

## Credits & license

- Functional port of [web-model-bridge](https://github.com/linuxhsj/WebModel) (MIT).
- Built with Kotlin Multiplatform, Compose Multiplatform and kotlinx.serialization.

[MIT](LICENSE) © 2026
