package com.rdev.rrepodocs.data.github

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject

/**
 * A failed GitHub API request.
 *
 * [statusCode] and [apiMessage] are populated for HTTP error responses so callers can
 * map failures to actionable guidance. [rateLimitResetEpochSeconds] is set when GitHub
 * reported when the rate limit window resets.
 */
class GitHubApiException(
    message: String,
    cause: Throwable? = null,
    val statusCode: Int? = null,
    val apiMessage: String? = null,
    val rateLimitResetEpochSeconds: Long? = null,
) : Exception(message, cause) {
    companion object {
        fun fromResponse(
            statusCode: Int,
            responseBody: String,
            rateLimitResetEpochSeconds: Long? = null,
        ): GitHubApiException {
            val apiMessage = parseApiMessage(responseBody)
            return GitHubApiException(
                message = apiMessage ?: "GitHub request failed ($statusCode)",
                statusCode = statusCode,
                apiMessage = apiMessage,
                rateLimitResetEpochSeconds = rateLimitResetEpochSeconds,
            )
        }
    }
}

internal fun parseApiMessage(responseBody: String): String? {
    if (responseBody.isBlank()) return null
    return runCatching {
        val body = Json.parseToJsonElement(responseBody) as? JsonObject ?: return@runCatching null
        (body["message"] as? JsonPrimitive)?.content?.trim()?.takeIf { it.isNotEmpty() }
    }.getOrNull()
}

/**
 * Actionable UI copy for known GitHub failures, or null when the failure is not one we
 * can explain. Keeping this next to the exception makes the mapping testable without a
 * Compose tree.
 */
internal fun GitHubApiException.actionableMessage(): String? {
    return when (statusCode) {
        401 -> "GitHub authentication expired. Sign in again and retry."
        403, 429 -> {
            val reset = rateLimitResetEpochSeconds
            val isRateLimit = statusCode == 429 ||
                apiMessage?.contains("rate limit", ignoreCase = true) == true
            if (isRateLimit) {
                if (reset != null) {
                    "GitHub rate limit reached. Try again after ${formatRateLimitReset(reset)}."
                } else {
                    "GitHub rate limit reached. Wait a few minutes and try again."
                }
            } else {
                "GitHub denied this operation. Check repository permissions."
            }
        }
        404 -> "The requested repository item was not found."
        409 -> "This file changed on GitHub. Reload it before saving again; your draft is kept."
        422 -> {
            val detail = apiMessage?.takeIf { it.isNotBlank() }
            if (detail != null) {
                "GitHub rejected this change: $detail"
            } else {
                "GitHub rejected this change. Check the file path and content."
            }
        }
        else -> null
    }
}

internal fun formatRateLimitReset(epochSeconds: Long): String {
    val secondsInDay = ((epochSeconds % 86_400) + 86_400) % 86_400
    val hours = secondsInDay / 3_600
    val minutes = (secondsInDay % 3_600) / 60
    return "${hours.toString().padStart(2, '0')}:${minutes.toString().padStart(2, '0')} UTC"
}
