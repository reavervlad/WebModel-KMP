package com.webmodel.bridge.browser

import com.microsoft.playwright.BrowserContext
import com.microsoft.playwright.BrowserType
import com.microsoft.playwright.Locator
import com.microsoft.playwright.Page
import com.microsoft.playwright.Playwright
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.File

/** Lifecycle state of the desktop browser engine (drives the capture UI + MCP). */
sealed interface BrowserEngineState {
    data object Idle : BrowserEngineState
    data class Downloading(val message: String) : BrowserEngineState
    data class Starting(val message: String) : BrowserEngineState
    data class Ready(val url: String) : BrowserEngineState
    data class Failed(val message: String) : BrowserEngineState
}

/** UA matching the bundled Chromium build (used in headless mode). */
private const val CHROME_USER_AGENT =
    "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/143.0.7499.4 Safari/537.36"

/**
 * Desktop browser engine: a persistent Chromium managed by Playwright
 * (Chrome-for-Testing). The profile lives in ~/.webmodel/browser-profile so
 * logins survive app restarts, and the browser binaries live in
 * ~/.webmodel/playwright (downloaded once on first use).
 *
 * Implements [BrowserAutomation] for the MCP tools and [CaptureProbes] for
 * the login-capture polling loop. Both the human (login capture UI) and
 * agents (MCP) drive the same browser.
 */
object PlaywrightEngine : BrowserAutomation {

    override val engineLabel: String = "Playwright 1.57 · Chromium (persistent profile)"

    private val mutex = Mutex()
    private var playwright: Playwright? = null
    private var context: BrowserContext? = null

    /** Last opened page (OAuth popups) — automation targets this one. */
    @Volatile
    private var activePage: Page? = null

    private val homeDir = File(System.getProperty("user.home"), ".webmodel")
    private val profileDir = File(homeDir, "browser-profile")
    private val browsersDir = File(homeDir, "playwright")

    private val _state = MutableStateFlow<BrowserEngineState>(BrowserEngineState.Idle)
    val state: StateFlow<BrowserEngineState> = _state.asStateFlow()

    private val headless: Boolean get() = System.getProperty("webmodel.browser.headless") == "1"

    // ── Lifecycle ─────────────────────────────────────────────────────────────

    /** Ensure the browser is running, optionally navigating to [url]. */
    override suspend fun open(url: String?): String = mutex.withLock {
        val ctx = ensureContextLocked()
        val page = pageLocked(ctx)
        if (url != null && page.url() != url) {
            withIO { page.navigate(url) }
        }
        _state.value = BrowserEngineState.Ready(page.url())
        describe(page)
    }

    override suspend fun navigate(url: String): String = mutex.withLock {
        val ctx = context ?: throw IllegalStateException("browser not open — call browser_open first")
        val page = pageLocked(ctx)
        withIO { page.navigate(url) }
        _state.value = BrowserEngineState.Ready(page.url())
        describe(page)
    }

    override suspend fun close(): String = mutex.withLock {
        withContext(Dispatchers.IO) {
            runCatching { context?.close() }
            runCatching { playwright?.close() }
        }
        context = null
        activePage = null
        playwright = null
        _state.value = BrowserEngineState.Idle
        "browser closed (profile kept at ${profileDir.absolutePath})"
    }

    /** Launch once; reuse the persistent context afterwards. */
    private suspend fun ensureContextLocked(): BrowserContext {
        context?.let { return it }
        val firstRun = browsersDir.list()?.none { it.startsWith("chromium") } ?: true
        try {
            withContext(Dispatchers.IO) {
                if (firstRun) {
                    _state.value = BrowserEngineState.Downloading(
                        "Downloading browser runtime (Chromium, first run only)…",
                    )
                } else {
                    _state.value = BrowserEngineState.Starting("Starting browser…")
                }
                // Playwright.create() installs the browser binaries into
                // PLAYWRIGHT_BROWSERS_PATH on first use.
                val pw = Playwright.create(
                    Playwright.CreateOptions().setEnv(
                        mapOf("PLAYWRIGHT_BROWSERS_PATH" to browsersDir.absolutePath),
                    ),
                )
                _state.value = BrowserEngineState.Starting("Starting browser…")
                val launchOptions = BrowserType.LaunchPersistentContextOptions()
                    .setHeadless(headless)
                    .setLocale("en-US")
                if (headless) {
                    // Headless Chromium reports "HeadlessChrome/…" in its UA,
                    // which some sites (CloudFront rules) reject outright. The
                    // engine is the same Chrome build, so present the standard
                    // UA and a desktop viewport.
                    launchOptions
                        .setUserAgent(CHROME_USER_AGENT)
                        .setViewportSize(1280, 800)
                }
                val ctx = pw.chromium().launchPersistentContext(profileDir.toPath(), launchOptions)
                // OAuth logins (Google SSO etc.) open popups in new tabs; follow
                // the most recently opened page so automation lands on the
                // login screen, not the original tab.
                ctx.onPage { p -> activePage = p }
                playwright = pw
                context = ctx
                activePage = ctx.pages().lastOrNull() ?: ctx.newPage()
            }
            return context!!
        } catch (err: Throwable) {
            // Playwright wraps root causes ("Failed to create driver"); unwind
            // the chain so the MCP tool / capture UI show the real problem.
            val root = generateSequence(err) { it.cause }.last()
            val message = root.message?.takeIf { it.isNotBlank() } ?: root::class.simpleName ?: "browser error"
            _state.value = BrowserEngineState.Failed(message)
            throw IllegalStateException(message, err)
        }
    }

    /**
     * The page automation drives: the most recently opened tab (OAuth popups
     * register via onPage), falling back to the first tab.
     */
    private fun pageLocked(ctx: BrowserContext): Page {
        val pages = ctx.pages()
        val tracked = activePage
        if (tracked != null && tracked.isClosed()) activePage = null
        return when {
            activePage != null && pages.contains(activePage) -> activePage!!
            pages.isNotEmpty() -> pages.last().also { activePage = it }
            else -> ctx.newPage().also { activePage = it }
        }
    }

    private fun describe(page: Page): String =
        "browser ready — ${page.title()} (${page.url()})"

    private suspend fun <T> withIO(block: () -> T): T = withContext(Dispatchers.IO) { block() }

    // ── Automation (MCP surface) ──────────────────────────────────────────────

    override suspend fun status(): Map<String, String?> = mutex.withLock {
        val ctx = context
        if (ctx == null) {
            return mapOf(
                "state" to "idle",
                "engine" to engineLabel,
                "profile" to profileDir.absolutePath,
                "headless" to headless.toString(),
            )
        }
        val page = pageLocked(ctx)
        val ua = runCatching { withIO { page.evaluate("navigator.userAgent")?.toString() } }.getOrNull()
        mapOf(
            "state" to "ready",
            "engine" to engineLabel,
            "url" to page.url(),
            "title" to withIO { page.title() },
            "pages" to ctx.pages().size.toString(),
            "userAgent" to ua,
            "headless" to headless.toString(),
            "profile" to profileDir.absolutePath,
        )
    }

    override suspend fun snapshot(): String = withPage { page ->
        withIO { page.evaluate(SNAPSHOT_JS)?.toString() ?: "(empty page)" }
    }

    override suspend fun click(ref: String): String = withPage { page ->
        withIO {
            val locator = locatorFor(page, ref)
            locator.click()
            "clicked $ref — now: ${page.title()} (${page.url()})"
        }
    }

    override suspend fun type(ref: String, text: String, submit: Boolean): String = withPage { page ->
        withIO {
            val locator = locatorFor(page, ref)
            locator.fill(text)
            if (submit) locator.press("Enter")
            "typed into $ref${if (submit) " + Enter" else ""} — now: ${page.url()}"
        }
    }

    override suspend fun cookies(): Map<String, String> = mutex.withLock {
        val ctx = context ?: throw IllegalStateException("browser not open — call browser_open first")
        withIO { ctx.cookies().associate { it.name to (it.value ?: "") } }
    }

    override suspend fun localStorage(): Map<String, String> = withPage { page ->
        withIO {
            val raw = page.evaluate(LOCAL_STORAGE_JS)?.toString() ?: "{}"
            runCatching { Json.parseToJsonElement(raw) }.getOrNull()
                ?.let { el ->
                    buildMap {
                        (el as? JsonObject)?.forEach { (k, v) ->
                            put(k, (v as? JsonPrimitive)?.content ?: v.toString())
                        }
                    }
                } ?: emptyMap()
        }
    }

    override suspend fun executeJs(code: String): String = withPage { page ->
        withIO {
            val quoted = Json.encodeToString(String.serializer(), code)
            page.evaluate("(function(){ try { var r = eval($quoted); return (r === undefined) ? 'undefined' : ((r && typeof r === 'object') ? JSON.stringify(r) : String(r)); } catch (e) { return 'Error: ' + e.message; } })()")
                ?.toString() ?: "null"
        }
    }

    override suspend fun screenshotPng(): ByteArray = withPage { page ->
        withIO { page.screenshot() }
    }

    private suspend fun <T> withPage(block: suspend (Page) -> T): T = mutex.withLock {
        val ctx = context ?: throw IllegalStateException("browser not open — call browser_open first")
        block(pageLocked(ctx))
    }

    /** [eN] refs from the snapshot, or a raw Playwright selector (css=/text=). */
    private fun locatorFor(page: Page, ref: String): Locator = when {
        ref.startsWith("css=") || ref.startsWith("text=") || ref.startsWith("role=") -> page.locator(ref)
        ref.matches(Regex("e\\d+")) -> page.locator("[data-wm-ref=\"$ref\"]")
        else -> throw IllegalArgumentException(
            "unknown ref \"$ref\" — use an [eN] ref from browser_snapshot or a css=/text= selector",
        )
    }

    // ── Capture probes (login-capture polling) ────────────────────────────────

    fun probes(): CaptureProbes = object : CaptureProbes {
        override suspend fun cookies(domains: List<String>): Map<String, String> = mutex.withLock {
            val ctx = context ?: return emptyMap()
            withIO {
                val urls = domains.map { "https://" + it.removePrefix(".") }
                ctx.cookies(urls).associate { it.name to (it.value ?: "") }
            }
        }

        override suspend fun localStorage(key: String): String? = withPage { page ->
            withIO {
                val quoted = Json.encodeToString(String.serializer(), key)
                page.evaluate("(function(){ try { return localStorage.getItem($quoted); } catch (e) { return null; } })()")
                    ?.toString()?.takeIf { it != "null" && it != "undefined" }
            }
        }

        override suspend fun userAgent(): String? = withPage { page ->
            runCatching { withIO { page.evaluate("navigator.userAgent")?.toString() } }.getOrNull()
        }
    }

    /** Kotlin-side JSON renderer for evaluate results (kept for MCP executeJs). */
    internal fun toJsonElement(v: Any?): JsonElement = when (v) {
        null -> JsonNull
        is Boolean -> JsonPrimitive(v)
        is Number -> JsonPrimitive(v)
        is String -> JsonPrimitive(v)
        is Map<*, *> -> buildJsonObject { v.forEach { (k, x) -> put(k.toString(), toJsonElement(x)) } }
        is List<*> -> buildJsonArray { v.forEach { add(toJsonElement(it)) } }
        else -> JsonPrimitive(v.toString())
    }


        /**
         * Accessible-tree walker: emits one line per visible element with the
         * role, a trimmed label and [eN] refs on interactive elements. Refs
         * are stored as data-wm-ref attributes and consumed by click/type.
         */
        private const val SNAPSHOT_JS = """(function(){
  var out = [];
  var n = 0;
  document.querySelectorAll('[data-wm-ref]').forEach(function(el){ el.removeAttribute('data-wm-ref'); });
  function visible(el){
    // CSS-based only: SPA wrappers can legitimately have a 0-height box while
    // their position:fixed children are fully visible, so we must not prune
    // on rect size.
    var s = window.getComputedStyle(el);
    return s.display !== 'none' && s.visibility !== 'hidden';
  }
  function labelOf(el){
    var v = el.getAttribute('aria-label') || el.getAttribute('placeholder') || el.getAttribute('title') || '';
    if (!v && el.tagName === 'INPUT') { v = (el.getAttribute('type') || '') + ' input'; }
    if (!v) { v = (el.innerText || el.value || '').replace(/\s+/g, ' ').trim().slice(0, 80); }
    return v;
  }
  var INTERACTIVE = 'a,button,input,select,textarea,summary,[role=button],[role=link],[role=tab],[role=menuitem],[role=option],[role=checkbox],[role=radio],[contenteditable=true],[onclick]';
  function walk(el, depth){
    if (out.length > 500) return;
    if (!visible(el)) return;
    var tag = el.tagName.toLowerCase();
    if (tag === 'script' || tag === 'style' || tag === 'noscript' || tag === 'svg' || tag === 'link' || tag === 'meta') return;
    var interactive = el.matches(INTERACTIVE);
    var ref = null;
    if (interactive) { n++; ref = 'e' + n; el.setAttribute('data-wm-ref', ref); }
    var role = el.getAttribute('role') || tag;
    var txt = labelOf(el);
    var line = new Array(depth + 1).join('  ') + '- ' + role;
    if (txt) { line += ' ' + JSON.stringify(txt.length > 80 ? txt.slice(0, 80) : txt); }
    if (ref) { line += ' [' + ref + ']'; }
    out.push(line);
    // Descend into light DOM children and shadow roots alike.
    var kids = el.shadowRoot ? el.shadowRoot.children : el.children;
    for (var i = 0; i < kids.length; i++) { walk(kids[i], depth + 1); }
  }
  if (document.body) { walk(document.body, 0); }
  var head = '- page ' + JSON.stringify(document.title) + ' ' + JSON.stringify(location.href);
  var body = out.length ? '\n' + out.join('\n') : '\n  (no visible elements)';
  return head + body;
})()"""

        private const val LOCAL_STORAGE_JS = """(function(){
  var o = {};
  try {
    for (var i = 0; i < localStorage.length; i++) {
      var k = localStorage.key(i);
      o[k] = localStorage.getItem(k);
    }
  } catch (e) {}
  return JSON.stringify(o);
})()"""
    }

