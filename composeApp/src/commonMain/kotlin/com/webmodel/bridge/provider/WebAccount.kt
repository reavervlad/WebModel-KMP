package com.webmodel.bridge.provider

import kotlinx.serialization.Serializable
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi

/**
 * One captured login of a web platform: the cookies/localStorage entries
 * that authenticate requests to that provider, plus the user agent the
 * session was created with (many platforms bind sessions to the UA).
 *
 * Inspired by the Account model of Chat2API-WXS
 * (`src/main/store/types.ts`): status, usage counters and timestamps drive
 * the load balancer; `credentials` are raw values captured by the embedded
 * browser.
 */
@Serializable
data class WebAccount(
    val id: String,
    val label: String = "",
    /** e.g. "Work" or the account email, shown in the UI. */
    val email: String = "",
    /**
     * Raw credential values keyed by extraction-plan key
     * ("token", "sessionToken", "serviceToken", ...).
     */
    val credentials: Map<String, String> = emptyMap(),
    /**
     * All cookies of the target domains at capture time (name -> value),
     * including HttpOnly ones. Sent as the Cookie header on upstream calls.
     */
    val cookies: Map<String, String> = emptyMap(),
    /** User agent captured with the session; replayed on upstream calls. */
    val userAgent: String = "",
    val status: AccountStatus = AccountStatus.ACTIVE,
    val createdAt: Long = 0L,
    val lastUsed: Long = 0L,
    val requestCount: Long = 0L,
    /** Soft daily request limit; the scheduler skips accounts past it. */
    val dailyLimit: Long = 0L,
    val errorMessage: String = "",
) {
    /** The primary bearer token (first non-empty credential), if any. */
    val bearerToken: String? get() = credentials.values.firstOrNull { it.isNotBlank() }

    /** Cookie header value for upstream calls. */
    val cookieHeader: String
        get() = cookies.entries.joinToString("; ") { "${it.key}=${it.value}" }

    val isActive: Boolean get() = status == AccountStatus.ACTIVE
}

@Serializable
enum class AccountStatus {
    ACTIVE,
    DISABLED,
    EXPIRED,
    ERROR,
}

/** Per-provider account selection strategies (Chat2API-WXS loadbalancer + extras). */
@Serializable
enum class AccountStrategy {
    /** Rotate through accounts in order. */
    ROUND_ROBIN,
    /** Always pick the account with the fewest requests (Chat2API "fill-first"). */
    LEAST_USED,
    /** Uniform random choice. */
    RANDOM,
    /** Stick to the first healthy account; skip accounts in failure state. */
    FAILOVER,
}

/** Where a login credential lives inside the provider's web app. */
@Serializable
enum class TokenSourceKind { COOKIE, LOCAL_STORAGE }

@Serializable
data class TokenSource(
    val kind: TokenSourceKind,
    /** Cookie name or localStorage key. */
    val key: String,
)

/**
 * Per-provider capture plan: where to point the embedded browser and which
 * cookie/localStorage keys signal a logged-in session.
 *
 * Plans for DeepSeek, GLM, Kimi, Qwen, Perplexity and MiMo are ported from
 * Chat2API-WXS `src/main/oauth/tokenExtractionConfig.ts` (marked
 * [verified]); the remaining platforms are best-effort and marked so the
 * UI can tell the user to double-check before relying on them.
 */
@Serializable
data class LoginCapturePlan(
    val providerId: String,
    val loginUrl: String,
    val sources: List<TokenSource>,
    /** Domains whose cookies should be collected into the account. */
    val targetDomains: List<String>,
    val verified: Boolean = false,
)

object TokenValidator {

    /**
     * Cheap plausibility check for a captured credential, ported from
     * Chat2API-WXS `isValidToken`: JWTs (3 dot-parts with a decodable
     * payload), JWEs (5 parts) and reasonably long opaque tokens pass;
     * pre-login placeholders ("undefined", "null", guest accounts) don't.
     */
    fun plausible(value: String?): Boolean {
        if (value.isNullOrBlank() || value.length < 5) return false
        if (value.equals("undefined", true) || value.equals("null", true)) return false
        if (value.startsWith("guest", true)) return false

        if (value.startsWith("eyJ") && value.count { it == '.' } in intArrayOf(2, 4)) {
            val parts = value.split(".")
            // JWE (5 parts) is opaque: accept by length.
            if (parts.size == 5) return value.length >= 100
            // JWT: decode the payload and reject guest accounts (like the original).
            val payload = runCatching {
                decodeBase64Url(parts[1]).decodeToString()
            }.getOrNull() ?: return false
            if (payload.contains("@guest.com")) return false
            return payload.contains("sub") || payload.contains("exp") ||
                payload.contains("id") || payload.contains("email")
        }

        // Opaque session tokens: long, no whitespace.
        return value.length >= 20 && !value.contains(' ')
    }

    @OptIn(ExperimentalEncodingApi::class)
    private fun decodeBase64Url(s: String): ByteArray {
        val normalized = s.replace('-', '+').replace('_', '/')
        val padded = normalized + "=".repeat((4 - normalized.length % 4) % 4)
        return Base64.Default.decode(padded)
    }
}

/**
 * Capture plans for the 11 catalog platforms. Values ported from
 * Chat2API-WXS where that project supports the same platform.
 */
object LoginCapturePlans {

    val plans: Map<String, LoginCapturePlan> = listOf(
        LoginCapturePlan(
            providerId = "deepseek-web",
            loginUrl = "https://chat.deepseek.com",
            sources = listOf(TokenSource(TokenSourceKind.LOCAL_STORAGE, "userToken")),
            targetDomains = listOf(".deepseek.com", "deepseek.com"),
            verified = true,
        ),
        LoginCapturePlan(
            providerId = "glm-web",
            loginUrl = "https://chatglm.cn",
            sources = listOf(TokenSource(TokenSourceKind.COOKIE, "chatglm_refresh_token")),
            targetDomains = listOf(".chatglm.cn", "chatglm.cn"),
            verified = true,
        ),
        LoginCapturePlan(
            providerId = "kimi-web",
            loginUrl = "https://www.kimi.ai",
            sources = listOf(
                TokenSource(TokenSourceKind.COOKIE, "kimi-auth"),
                // Legacy www.kimi.com sites authenticate with a bearer token.
                TokenSource(TokenSourceKind.LOCAL_STORAGE, "token"),
            ),
            targetDomains = listOf(".kimi.ai", ".kimi.com"),
            verified = true,
        ),
        LoginCapturePlan(
            providerId = "qwen-web",
            loginUrl = "https://chat.qwen.ai",
            sources = listOf(
                TokenSource(TokenSourceKind.LOCAL_STORAGE, "token"),
                TokenSource(TokenSourceKind.COOKIE, "token"),
            ),
            targetDomains = listOf(".qwen.ai", "qwen.ai"),
            verified = true,
        ),
        LoginCapturePlan(
            providerId = "perplexity-web",
            loginUrl = "https://www.perplexity.ai",
            sources = listOf(
                TokenSource(TokenSourceKind.COOKIE, "__Secure-next-auth.session-token"),
                TokenSource(TokenSourceKind.COOKIE, "next-auth.session-token"),
            ),
            targetDomains = listOf(".perplexity.ai", "perplexity.ai"),
            verified = true,
        ),
        LoginCapturePlan(
            providerId = "xiaomimo-web",
            loginUrl = "https://aistudio.xiaomimimo.com",
            sources = listOf(
                TokenSource(TokenSourceKind.COOKIE, "serviceToken"),
                TokenSource(TokenSourceKind.COOKIE, "userId"),
                TokenSource(TokenSourceKind.COOKIE, "xiaomichatbot_ph"),
            ),
            targetDomains = listOf(".xiaomimimo.com", "xiaomimimo.com"),
            verified = true,
        ),
        // Best-effort plans for platforms Chat2API-WXS does not cover.
        LoginCapturePlan(
            providerId = "claude-web",
            loginUrl = "https://claude.ai/login",
            sources = listOf(TokenSource(TokenSourceKind.COOKIE, "sessionKey")),
            targetDomains = listOf(".claude.ai", "claude.ai"),
        ),
        LoginCapturePlan(
            providerId = "chatgpt-web",
            loginUrl = "https://chatgpt.com",
            sources = listOf(
                TokenSource(TokenSourceKind.COOKIE, "__Secure-next-auth.session-token"),
            ),
            targetDomains = listOf(".chatgpt.com", "chatgpt.com", ".openai.com"),
        ),
        LoginCapturePlan(
            providerId = "grok-web",
            loginUrl = "https://grok.com",
            sources = listOf(
                TokenSource(TokenSourceKind.COOKIE, "sso"),
                TokenSource(TokenSourceKind.COOKIE, "sso-rw"),
            ),
            targetDomains = listOf(".grok.com", "grok.com"),
        ),
        LoginCapturePlan(
            providerId = "gemini-web",
            loginUrl = "https://gemini.google.com",
            sources = listOf(
                TokenSource(TokenSourceKind.COOKIE, "__Secure-1PSID"),
                TokenSource(TokenSourceKind.COOKIE, "__Secure-3PSID"),
            ),
            targetDomains = listOf(".google.com", "google.com"),
        ),
        LoginCapturePlan(
            providerId = "doubao-web",
            loginUrl = "https://www.doubao.com",
            sources = listOf(
                TokenSource(TokenSourceKind.LOCAL_STORAGE, "accessToken"),
                TokenSource(TokenSourceKind.COOKIE, "sessionid"),
            ),
            targetDomains = listOf(".doubao.com", "doubao.com"),
        ),
        // Venice: the chat JWT is a ~60 s Clerk token fetched by the site's
        // JS, not a plain cookie/localStorage key — capture the session
        // cookies, then paste the JWT manually (DevTools → Authorization).
        LoginCapturePlan(
            providerId = "venice-web",
            loginUrl = "https://venice.ai",
            sources = listOf(
                TokenSource(TokenSourceKind.COOKIE, "__Secure-next-auth.session-token"),
            ),
            targetDomains = listOf(".venice.ai", "venice.ai"),
        ),
    ).associateBy { it.providerId }

    fun forProvider(providerId: String): LoginCapturePlan? = plans[providerId]
}
