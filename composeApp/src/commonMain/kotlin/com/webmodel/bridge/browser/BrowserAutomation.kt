package com.webmodel.bridge.browser

/**
 * Playwright-style browser automation surface exposed to MCP agents.
 * Desktop implements it on top of the Playwright engine (persistent Chromium);
 * Android keeps its system WebView for capture and reports no automation.
 */
interface BrowserAutomation {
    /** Human-readable engine description, e.g. "Playwright 1.57 · Chromium". */
    val engineLabel: String

    /** Engine status for browser_status: state, url, title, pages… */
    suspend fun status(): Map<String, String?>

    /**
     * Ensure the browser is running. Navigates to [url] when given (a null
     * url reuses the page the browser is already on).
     */
    suspend fun open(url: String?): String

    suspend fun navigate(url: String): String

    /**
     * Accessible-tree-style snapshot of the page with `[eN]` refs on
     * interactive elements; those refs are what click/type accept.
     */
    suspend fun snapshot(): String

    suspend fun click(ref: String): String

    suspend fun type(ref: String, text: String, submit: Boolean): String

    /** Cookie jar (name -> value, HttpOnly included). */
    suspend fun cookies(): Map<String, String>

    /** localStorage of the current page (key -> value). */
    suspend fun localStorage(): Map<String, String>

    /** Evaluate a JS expression in the page, result rendered as text. */
    suspend fun executeJs(code: String): String

    /** PNG screenshot of the current page viewport. */
    suspend fun screenshotPng(): ByteArray

    /** Close the browser; the persistent profile survives. */
    suspend fun close(): String
}

/**
 * Desktop registers its engine here at startup; the MCP browser tools fail
 * with a helpful message when no engine is registered (Android / early boot).
 */
object BrowserAutomationHost {
    var automation: BrowserAutomation? = null
}
