package com.webmodel.bridge.core

/**
 * Unified streaming event model, ported 1:1 from web-model-bridge `src/core/stream.ts`.
 * Every provider chat is exposed as a [kotlinx.coroutines.flow.Flow] of these events.
 */
sealed interface StreamEvent {
    /** A chunk of assistant text. */
    data class TextDelta(val delta: String) : StreamEvent

    /** A chunk of reasoning/thinking text (e.g. reasoner models). */
    data class ThinkingDelta(val delta: String) : StreamEvent

    /** A tool call emitted by the model (reserved for future tool support). */
    data class ToolCall(val id: String, val name: String, val args: String) : StreamEvent

    /** Stream finished. [reason] is one of "stop" | "tool_use" | "length". */
    data class Done(val reason: String) : StreamEvent

    /** Stream failed. */
    data class Error(val message: String, val code: String? = null) : StreamEvent
}
