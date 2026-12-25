package com.webmodel.bridge.core

/**
 * Prompt simplification for web-model upstreams, ported from
 * web-model-bridge `src/core/provider.ts` (buildWebPrompt + stripOpenClawMeta).
 *
 * Web chat upstreams only accept a single prompt, so framework boilerplate
 * (system prompts, agent metadata, timestamps) is stripped and only the last
 * user exchange is kept.
 */

private val TIMESTAMP_PATTERN =
    Regex("""\[(?:Mon|Tue|Wed|Thu|Fri|Sat|Sun)\s+\d{4}-\d{2}-\d{2}\s+\d{2}:\d{2}\s+\S+\]\s*""")

private val BOILERPLATE_PATTERNS = listOf(
    Regex("""^A new session was started via\b""", RegexOption.MULTILINE),
    Regex("""^Run your Session Startup sequence\b""", RegexOption.MULTILINE),
    Regex("""^Current time:""", RegexOption.MULTILINE),
    Regex("""^Sender \(untrusted metadata\):""", RegexOption.MULTILINE),
)

/**
 * Build a clean single prompt from a normalized message list.
 * Returns only the last user exchange to avoid flooding web models
 * with the whole conversation history.
 */
fun buildWebPrompt(messages: List<ChatMessage>): String {
    val parts = mutableListOf<String>()
    for (msg in messages) {
        if (msg.role == "system" || msg.role == "tool") continue
        val text = msg.content
        if (text.isEmpty()) continue
        if (msg.role == "assistant") {
            parts += text
            continue
        }
        val cleaned = stripOpenClawMeta(text)
        if (cleaned.isNotEmpty()) parts += cleaned
    }
    return if (parts.isNotEmpty()) parts.last() else ""
}

/**
 * Strip agent-framework metadata from a user message, leaving the actual
 * human-written text. Handles "[Mon 2026-04-06 21:46 GMT+8] hello" style
 * prefixes and known boilerplate lines.
 */
fun stripOpenClawMeta(text: String): String {
    val match = TIMESTAMP_PATTERN.find(text)
    if (match != null) {
        val afterTimestamp = text.substring(match.range.last + 1).trim()
        return afterTimestamp.ifEmpty { text }
    }

    val hasBoilerplate = BOILERPLATE_PATTERNS.any { it.containsMatchIn(text) }
    if (hasBoilerplate) {
        val lines = text.split('\n').map { it.trim() }.filter { it.isNotEmpty() }
        // Walk backwards to the last line that is neither metadata nor JSON junk.
        for (i in lines.indices.reversed()) {
            val line = lines[i]
            if (line.startsWith("{") || line.startsWith("}") || line.startsWith("\"") || line.startsWith("```")) continue
            if (BOILERPLATE_PATTERNS.any { it.containsMatchIn(line) }) continue
            if (line.startsWith("Current time:", ignoreCase = true)) continue
            return line
        }
    }
    return text
}
