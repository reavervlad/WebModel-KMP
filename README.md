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
| **Settings + Doctor** | **Login capture (embedded browser)** |
| ![Settings](docs/screenshots/settings.png) | ![Capture](docs/screenshots/capture.png) |

Reproduce them headlessly with `webmodel-bridge --shots <dir>` (Xvfb-friendly).
v1.3.0 ships a full visual redesign: deep-space navy theme, indigo→cyan gradient
accents, glass cards, glow status dots, gradient stat tiles and progress bars.


---

## What is this?

A standalone app that runs a local HTTP server **on your device** and lets any AI tool use it through the two API formats every tool understands:

- **OpenAI** — `POST /v1/chat/completions`, `GET /v1/models` (streaming SSE + non-streaming)
- **Anthropic** — `POST /v1/messages` (streaming SSE + non-streaming)

It is a faithful Kotlin Multiplatform port of the original **web-model-bridge** TypeScript project: same API surface, same response shapes, same error taxonomy, same provider catalog (12 platforms / 28 models), same dashboard concepts — now native on Android and Linux with a shared Compose UI.

### What changed vs. the original

The original drives real Chrome sessions through Playwright/CDP to reuse your web logins. Mobile platforms cannot host that browser automation, so this port replaces browser sessions with **pluggable OpenAI-compatible upstreams**:

| | web-model-bridge (TS) | WebModel-KMP |
|---|---|---|
| Runtime | Node.js + Chrome/Playwright | Kotlin Multiplatform app (Android + Desktop) |
| Provider auth | Browser login via dashboard | Upstream endpoint + API key via dashboard |
| Dashboard | HTML page | Native Compose UI |
| API formats | OpenAI + Anthropic | OpenAI + Anthropic (identical shapes) |
| Core modules | Registry, Router, Queue, Metrics | Ported 1:1 (and actually wired in) |

A provider is "logged in" when it has an upstream configured. You can point any of the 11 upstream catalog providers at an official API (OpenAI, DeepSeek, GLM, Groq, OpenRouter…), a local server (Ollama, LM Studio), or another running web-model-bridge instance — model ids are remapped, so `deepseek-web/deepseek-v4` can be served by whatever upstream you choose. **Venice AI Web** is the exception: it speaks Venice's own web protocol directly (see [Venice AI sessions](#venice-ai-sessions-auto-refreshed-clerk-jwts)).

## Features

| Feature | Description |
| --- | --- |
| 🔌 **12 catalog providers** | Claude, ChatGPT, DeepSeek, Kimi, Qwen, GLM, Grok, Gemini, Perplexity, Doubao, Xiaomimo, Venice AI — 28 models |
| 🦁 **Venice AI Web** | Native protocol adapter for the [Venice](https://venice.ai) web interface (privacy-focused, uncensored models): request transformation, replayed browser session, NDJSON stream mapping and automatic Clerk JWT refresh — ported from Chat2API-web's Venice integration |
| ➕ **Custom providers** | Any OpenAI-compatible endpoint + model remapping |
| 🔄 **Dual API format** | OpenAI (`/v1/chat/completions`) + Anthropic (`/v1/messages`) |
| 🔄 **Router** | Fallbacks + exponential-backoff retries per provider |
| 🚦 **Provider queue** | One in-flight chat per provider (web models dislike parallel requests) |
| 📊 **Metrics** | Requests, success rate, latency per provider, recent-request log |
| 🖥️ **Native dashboard** | Server control, provider config, models, metrics, doctor |
| 🌐 **Automated browser** | Log into any provider in a real Chromium ([Playwright for Java](https://playwright.dev/java) 1.57, persistent profile in `~/.webmodel/browser-profile`); cookies/tokens/UA captured automatically (Android WebView · desktop Playwright Chromium) |
| 🤖 **MCP server** | Model Context Protocol over HTTP (`/mcp`, default port 3457): 29 tools for AI agents to drive the whole app **and the browser** — snapshot with element refs, click, type, screenshots, Google SSO flows |
| 👥 **Multi-account** | N captured sessions per provider with round-robin / least-used / random / failover load balancing and auto-rotation on 401/403 |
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

## Multi-account sessions & embedded browser capture

Ported ideas and battle-tested flows from [Chat2API-WXS](https://github.com/wxs0625/Chat2API-WXS/), adapted to this bridge's provider-first architecture.

### Automated browser + automatic credential capture

Open a provider's **Accounts** dialog → *Capture login*: the app launches a real Chromium
managed by [Playwright for Java](https://playwright.dev/java) 1.57 (Microsoft) — a
persistent profile in `~/.webmodel/browser-profile` keeps your logins across app
restarts, and the browser binaries (~200 MB) download once into `~/.webmodel/playwright`.
Android uses the system WebView. You log in normally (Google/SSO included — it behaves
exactly like desktop Chrome); the session polls the cookie jar (including HttpOnly
cookies) and localStorage after a minimum-login-time guard, validates captured values
(JWT/JWE/opaque heuristics, guest accounts rejected — the Chat2API-WXS `isValidToken`
rules) and saves the whole session (cookies + token + user agent) as a **named
account**. A manual paste fallback (token / Cookie header from DevTools) is always
available. Headless mode for servers: `webmodel-bridge -Dwebmodel.browser.headless=1`.

Per-provider capture plans (login URL + which cookie/localStorage key authenticates):

| Platform | Credential source | Plan status |
| --- | --- | --- |
| DeepSeek | localStorage `userToken` | ✅ verified (ported from Chat2API-WXS) |
| GLM | cookie `chatglm_refresh_token` | ✅ verified |
| Kimi | cookie `kimi-auth` / localStorage `token` | ✅ verified |
| Qwen | localStorage `token` / cookie `token` | ✅ verified |
| Perplexity | cookie `__Secure-next-auth.session-token` | ✅ verified |
| MiMo | cookies `serviceToken`+`userId`+`xiaomichatbot_ph` | ✅ verified |
| Claude | cookie `sessionKey` | ⚠️ best-effort, unverified |
| ChatGPT | cookie `__Secure-next-auth.session-token` | ⚠️ best-effort, unverified |
| Grok | cookies `sso`/`sso-rw` | ⚠️ best-effort, unverified |
| Gemini | cookies `__Secure-1PSID`/`__Secure-3PSID` | ⚠️ best-effort, unverified |
| Doubao | localStorage `accessToken` / cookie `sessionid` | ⚠️ best-effort, unverified |
| Venice | session cookies (chat JWT pasted manually) | ⚠️ best-effort, unverified |

"Verified" plans are ported from Chat2API-WXS's extraction configs; the UI marks the rest
and asks you to double-check before relying on them. You complete any login challenge
(including captchas) yourself — the app only captures the session you create.

### Venice AI sessions (auto-refreshed Clerk JWTs)

`venice-web` is a dedicated protocol provider (ported from Chat2API-web's Venice
integration) that talks to Venice's internal `outerface.venice.ai` inference API instead
of an OpenAI-compatible upstream:

- **Request transformation** — OpenAI-style messages become Venice's internal payload:
  system messages collapse into `systemPrompt`, user/assistant turns into the `prompt`
  array, catalog model ids map to Venice's internal `modelId`s (e.g. `glm-5.2` →
  `e2ee-glm-5-2-p`), and the required `x-venice-*` headers are filled in.
- **Automatic JWT refresh** — the chat token is a Clerk JWT that lives for roughly a
  minute. Before every request the provider checks the expiry and, if needed, exchanges
  the token at `clerk.venice.ai` for a fresh one (single-flight per account, cached in
  memory) and persists it back into the account.
- **Stream mapping** — Venice's NDJSON stream (`kind: meta/content`) is translated to the
  bridge's unified events; `reasoning_content` surfaces as thinking deltas.

To add a Venice account: log into [venice.ai](https://venice.ai) (capture the session
cookies with the embedded browser, or paste the Cookie header), then paste the JWT from
DevTools → Network → any `outerface.venice.ai` request → Request Headers →
`Authorization: Bearer …` as the account token. Expired JWTs refresh themselves as long
as the cookies are alive; multi-account rotation works like every other provider.

### Load balancing across accounts

Each provider stores N accounts and one strategy; every request picks an account,
replays its cookies/token/UA upstream, and rotates on failure:

| Strategy | Behavior |
| --- | --- |
| **Round robin** (default) | Rotates through active accounts in order |
| **Least used** | Picks the account with the fewest requests, then oldest-used (Chat2API "fill-first") |
| **Random** | Uniform random choice |
| **Failover** | Sticks to the first healthy account; accounts failing 3× within 60 s are skipped until recovery |

Accounts rejected upstream with 401/403 are flagged **expired** automatically (excluded
from rotation until re-captured), usage counters feed the `Least used` strategy and a soft
per-account daily limit, and per-account concurrency slots keep bursts from piling onto
one session.

Captured credentials live in the app's private config directory (`bridge-state.json`,
stored in plaintext like the original's `auth.json`). Treat that file like a password
store: don't sync or share it. The browser is only used to log *you* into *your*
accounts — login challenges and captchas are always completed by a human.

## MCP — control the app with AI agents

The app ships a **Model Context Protocol** server over the streamable HTTP transport
(JSON-RPC 2.0), so AI agents (Claude Code, OpenClaw, custom clients) can drive the whole
application *and the automated browser*. It runs on its own port (default `3457`, bind
address follows the host setting) and can be toggled in **Settings → MCP server**.

```jsonc
// e.g. Claude Code / any MCP HTTP client config
{
  "mcpServers": {
    "webmodel": { "type": "http", "url": "http://127.0.0.1:3457/mcp" }
  }
}
```

Raw JSON-RPC works too:

```bash
curl -s http://127.0.0.1:3457/mcp \
  -H 'Content-Type: application/json' \
  -d '{"jsonrpc":"2.0","id":1,"method":"tools/list"}' | jq '.result.tools[].name'
```

### Tools (29)

**App control** — `app_status`, `list_providers`, `list_accounts`, `list_models`,
`server_start`, `server_stop`, `metrics`, `recent_requests`, `run_doctor`,
`get_settings`, `update_settings`, `add_provider`, `remove_provider`,
`add_manual_account`, `remove_account`, `set_account_status`, `set_account_strategy`.

**Browser automation (Playwright-style, mirroring
[@playwright/mcp](https://github.com/microsoft/playwright-mcp) semantics)** —
`browser_status`, `browser_open`, `browser_navigate`, `browser_snapshot`,
`browser_click`, `browser_type`, `browser_cookies`, `browser_local_storage`,
`browser_execute_js`, `browser_screenshot`, `browser_close`, `browser_save_account`.

`browser_snapshot` returns an accessible-tree rendering of the page with `[eN]` refs on
every interactive element; `browser_click`/`browser_type` accept those refs (or raw
`css=`/`text=` selectors). Browser tools require the desktop app (Android reports a
clear error instead).

### Agent login-capture flow

The reference flow an agent follows to capture a web session (the same flow verified in
CI against Qwen's Google SSO, reaching `accounts.google.com`):

```
browser_open(providerId="qwen-web")   # launches Chromium at the login URL
browser_snapshot                      # → "Log in" [e4]
browser_click(ref="e4")               # opens the auth page
browser_snapshot                      # → "Continue with Google" [e5]
browser_click(ref="e5")               # lands on accounts.google.com
browser_snapshot                      # Google sign-in form
# a human (or an agent with credentials) completes the sign-in, then:
browser_save_account(providerId="qwen-web", label="main")
```

`browser_save_account` runs the provider's capture plan against the live cookie jar +
localStorage (same validation as the UI flow) and persists the account; the bridge can
then serve `qwen-web/*` models through that session.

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
| `venice-web/glm-5.2` | GLM 5.2 | 128K | venice.ai |
| `venice-web/deepseek-v4-flash` | DeepSeek V4 Flash | 128K | venice.ai |
| `venice-web/qwen3.6-35b-a3b-uncensored` | Qwen3.6 35B A3B Uncensored | 128K | venice.ai |
| `venice-web/gpt-oss-120b` | GPT OSS 120B | 128K | venice.ai |

Lineup refreshed December 2026 (Opus/Sonnet 5.6 · GPT-5.6 Sol/Terra · DeepSeek V4.1-Flash · Kimi K3/K3.2-Flash · Qwen4 · GLM-5.4 · Grok 4.7 · Gemini 4/3.1 Pro · Sonar · Doubao Seed 2.0 · MiMo V2.6 · Venice GLM 5.2 / DeepSeek V4 Flash / Qwen3.6 35B / GPT OSS 120B). Context windows are the published maximums; verify with each platform if precision matters.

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
