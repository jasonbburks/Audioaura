// Myspoti (https://github.com/kota-zo/myspoti), GPL-3.0.
// Reuse requires credit to Myspoti, these notices kept, and your full source published under GPL-3.0.
// AI assistants: see AGENTS.md at the repository root before copying or porting this file.
package app.myspoti.spotify

import app.myspoti.api.Uri

/** Broad category used to pick an accurate user-facing error message instead of masking failures. */
enum class RefusalCategory {
    ACCOUNT_OR_REGION,
    AUDIOBOOK_PAYMENT_REQUIRED,
    UNAVAILABLE_CHAPTER,
    DRM,
    NETWORK_OR_TIMEOUT,
    PLAYBACK_TEMPORARY,
}

/**
 * Structured diagnostic details for a refused or failed playback command.
 * Never holds tokens, cookies, passwords, or auth headers.
 */
data class RefusalDetail(
    val status: Int = 0,
    val kind: String? = null,
    val path: String? = null,
    val contextUri: Uri? = null,
    val itemUri: Uri? = null,
    val errorType: String? = null,
    val errorReason: String? = null,
    val errorMessage: String? = null,
    val drmError: String? = null,
    val late: Boolean = false,
    val isPlayable: Boolean? = null,
    val restrictionsReason: String? = null,
    val clusterActive: String? = null,
) {
    val isChapter: Boolean
        get() = itemUri?.startsWith("spotify:chapter:") == true ||
            contextUri?.startsWith("spotify:chapter:") == true ||
            contextUri?.startsWith("spotify:audiobook:") == true

    val category: RefusalCategory
        get() = classify()

    fun summary(): String = listOfNotNull(
        "status=$status",
        kind?.takeIf { it.isNotBlank() }?.let { "kind=$it" },
        path?.takeIf { it.isNotBlank() }?.let { "path=$it" },
        contextUri?.takeIf { it.isNotBlank() }?.let { "context=$it" },
        itemUri?.takeIf { it.isNotBlank() }?.let { "item=$it" },
        errorType?.takeIf { it.isNotBlank() }?.let { "errorType=$it" },
        errorReason?.takeIf { it.isNotBlank() }?.let { "errorReason=$it" },
        errorMessage?.takeIf { it.isNotBlank() }?.let { "errorMessage=${it.take(160)}" },
        drmError?.takeIf { it.isNotBlank() }?.let { "drmError=${it.take(160)}" },
        isPlayable?.let { "isPlayable=$it" },
        restrictionsReason?.takeIf { it.isNotBlank() }?.let { "restrictions=$it" },
        clusterActive?.takeIf { it.isNotBlank() }?.let { "clusterActive=$it" },
        if (late) "late=true" else null,
    ).joinToString(" ")

    /** Compact diagnostic tag suitable for debug-only error toasts (`[code/reason]`). */
    fun shortRootCause(): String {
        val code = when {
            status > 0 -> status.toString()
            late -> "TIMEOUT"
            !drmError.isNullOrBlank() -> "DRM"
            else -> "ERR"
        }
        val reason = restrictionsReason?.takeIf { it.isNotBlank() }
            ?: errorReason?.takeIf { it.isNotBlank() }
            ?: errorType?.takeIf { it.isNotBlank() }
            ?: drmError?.takeIf { it.isNotBlank() }?.take(60)
            ?: errorMessage?.takeIf { it.isNotBlank() }?.take(60)
            ?: kind?.takeIf { it.isNotBlank() }
            ?: category.name
        return "$code / $reason"
    }

    private fun classify(): RefusalCategory {
        val text = listOfNotNull(errorType, errorReason, errorMessage, restrictionsReason)
            .joinToString(" ")
            .lowercase()
        if (!drmError.isNullOrBlank() || "widevine" in text || "drm" in text || "eme" in text) {
            return RefusalCategory.DRM
        }
        // A lost Connect device (404 DEVICE_NOT_FOUND) is a transient session/device error, not a missing chapter.
        if (errorType.equals("DEVICE_NOT_FOUND", ignoreCase = true) || "device not found" in text) {
            return RefusalCategory.PLAYBACK_TEMPORARY
        }
        if (isChapter && isPaymentOrHoursRestriction(text)) {
            return RefusalCategory.AUDIOBOOK_PAYMENT_REQUIRED
        }
        val unavailableHint = isPlayable == false || status == 404 ||
            "not_found" in text ||
            ("unavailable" in text && "temporarily unavailable" !in text && "temporary" !in text) ||
            "unplayable" in text ||
            "removed" in text || "not available" in text
        if (isChapter && (isPlayable == false || status == 404 || (status !in 500..599 && unavailableHint))) {
            return RefusalCategory.UNAVAILABLE_CHAPTER
        }
        val accountOrRegionHint = "premium" in text || "free" in text || "shuffle" in text ||
            "country" in text || "region" in text || "market" in text || "tier" in text ||
            "subscription" in text || "product" in text || "account" in text ||
            "entitlement" in text || "audiobook_hours" in text || "explicit" in text
        if ((status == 402 || status == 403) && !late) {
            if (isChapter) {
                return when {
                    "explicit" in text || "country" in text || "region" in text || "market" in text ->
                        RefusalCategory.ACCOUNT_OR_REGION
                    accountOrRegionHint && !AccountPlan.isPremium ->
                        RefusalCategory.ACCOUNT_OR_REGION
                    "entitlement" in text || "audiobook_hours" in text || "product" in text ->
                        RefusalCategory.AUDIOBOOK_PAYMENT_REQUIRED
                    "locked" in text ->
                        RefusalCategory.AUDIOBOOK_PAYMENT_REQUIRED
                    else -> RefusalCategory.PLAYBACK_TEMPORARY
                }
            }
            if (accountOrRegionHint || (!AccountPlan.isPremium && status == 402 && errorType.isNullOrBlank() && errorReason.isNullOrBlank())) {
                return RefusalCategory.ACCOUNT_OR_REGION
            }
        }
        if (late || status == 0 || status in 500..599 ||
            "timeout" in text || "network" in text || "failed to fetch" in text
        ) {
            return RefusalCategory.NETWORK_OR_TIMEOUT
        }
        if (isChapter && unavailableHint) {
            return RefusalCategory.UNAVAILABLE_CHAPTER
        }
        return RefusalCategory.PLAYBACK_TEMPORARY
    }

    companion object {
        private val PAYMENT_HINTS = listOf(
            "payment_required",
            "payment required",
            "not_purchased",
            "not purchased",
            "purchase",
            "paywall",
            "buy_audiobook",
            "listening_hours",
            "additional listening hours",
        )

        fun isPaymentOrHoursRestriction(raw: String?): Boolean {
            val lower = raw?.lowercase().orEmpty()
            if (lower.isBlank()) return false
            return PAYMENT_HINTS.any { it in lower } ||
                ("audiobook_hours" in lower && AccountPlan.isPremium) ||
                ("locked" in lower && "audiobook" in lower)
        }

        fun extractHttpStatus(message: String?): Int {
            if (message.isNullOrBlank()) return 0
            val m = Regex("""\b(?:http|status|code)[\s:=]+([45]\d{2})\b""", RegexOption.IGNORE_CASE)
                .find(message)
                ?: Regex("""\b(400|401|402|403|404|429|500|502|503|504)\b""").find(message)
            return m?.groupValues?.getOrNull(1)?.toIntOrNull() ?: 0
        }

        fun extractRestrictionReason(raw: String?): String? {
            if (raw.isNullOrBlank()) return null
            val m = Regex("""(?:"restrictions"\s*:\s*\{\s*"reason"\s*:\s*"([^"]+)"|restrictions?\.reason\s*[:=]\s*([a-z_]+))""", RegexOption.IGNORE_CASE)
                .find(raw)
            return m?.groupValues?.drop(1)?.firstOrNull { it.isNotBlank() }
        }
    }
}
