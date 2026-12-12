package com.rdev.rrepodocs.data.github

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class GitHubApiExceptionTest {
    @Test
    fun parsesStatusApiMessageAndRateLimitReset() {
        val exception = GitHubApiException.fromResponse(
            statusCode = 422,
            responseBody = """{"message":"Validation Failed"}""",
            rateLimitResetEpochSeconds = 1_700_000_000,
        )

        assertEquals(422, exception.statusCode)
        assertEquals("Validation Failed", exception.apiMessage)
        assertEquals(1_700_000_000, exception.rateLimitResetEpochSeconds)
    }

    @Test
    fun fallsBackWhenResponseBodyHasNoMessage() {
        val exception = GitHubApiException.fromResponse(
            statusCode = 500,
            responseBody = "",
        )

        assertNull(exception.apiMessage)
        assertEquals("GitHub request failed (500)", exception.message)
    }

    @Test
    fun mapsAuthenticationFailure() {
        val message = GitHubApiException(
            message = "Bad credentials",
            statusCode = 401,
        ).actionableMessage()

        assertEquals("GitHub authentication expired. Sign in again and retry.", message)
    }

    @Test
    fun mapsRateLimitFailureWithResetTime() {
        val message = GitHubApiException(
            message = "API rate limit exceeded",
            statusCode = 403,
            apiMessage = "API rate limit exceeded",
            rateLimitResetEpochSeconds = 14 * 3_600L + 5 * 60L,
        ).actionableMessage()

        assertEquals("GitHub rate limit reached. Try again after 14:05 UTC.", message)
    }

    @Test
    fun mapsRateLimitWithoutResetTime() {
        val message = GitHubApiException(
            message = "Too many requests",
            statusCode = 429,
        ).actionableMessage()

        assertEquals("GitHub rate limit reached. Wait a few minutes and try again.", message)
    }

    @Test
    fun mapsNonRateLimitForbiddenToPermissionGuidance() {
        val message = GitHubApiException(
            message = "Forbidden",
            statusCode = 403,
            rateLimitResetEpochSeconds = 1_700_000_000,
        ).actionableMessage()

        assertEquals("GitHub denied this operation. Check repository permissions.", message)
    }

    @Test
    fun mapsNotFoundFailure() {
        val message = GitHubApiException(
            message = "Not Found",
            statusCode = 404,
        ).actionableMessage()

        assertEquals("The requested repository item was not found.", message)
    }

    @Test
    fun mapsConflictFailureAndKeepsDraftGuidance() {
        val message = GitHubApiException(
            message = "Conflict",
            statusCode = 409,
        ).actionableMessage()

        assertEquals(
            "This file changed on GitHub. Reload it before saving again; your draft is kept.",
            message,
        )
    }

    @Test
    fun mapsValidationFailureToApiMessage() {
        val message = GitHubApiException(
            message = "Validation Failed",
            statusCode = 422,
            apiMessage = "Invalid request.",
        ).actionableMessage()

        assertEquals("GitHub rejected this change: Invalid request.", message)
    }
}
