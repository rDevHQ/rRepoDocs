package com.rdev.rrepodocs.data.github

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray

class GitHubApiClientPaginationTest {
    @Test
    fun extractsNextLinkFromHeader() {
        val header = "<https://api.github.com/user/repos?page=2>; rel=\"next\", " +
            "<https://api.github.com/user/repos?page=5>; rel=\"last\""

        assertEquals(
            "https://api.github.com/user/repos?page=2",
            parseNextLink(header, "https://api.github.com"),
        )
    }

    @Test
    fun ignoresNextLinkOutsideConfiguredBaseUrl() {
        val header = "<https://evil.example/user/repos?page=2>; rel=\"next\""

        assertNull(parseNextLink(header, "https://api.github.com"))
    }

    @Test
    fun returnsNullWhenThereIsNoNextPage() {
        val header = "<https://api.github.com/user/repos?page=1>; rel=\"first\""

        assertNull(parseNextLink(header, "https://api.github.com"))
    }

    @Test
    fun mergesPagesAndRemovesDuplicatesByIdPreservingOrder() {
        val firstPage = """
            [
              {"id": 1, "full_name": "owner/one"},
              {"id": 2, "full_name": "owner/two"}
            ]
        """.trimIndent()
        val secondPage = """
            [
              {"id": 2, "full_name": "owner/two"},
              {"id": 3, "full_name": "owner/three"}
            ]
        """.trimIndent()

        val merged = mergeRepositoryPagesJson(listOf(firstPage, secondPage)).getOrThrow()
        val ids = Json.parseToJsonElement(merged).jsonArray.map { element ->
            element.toString()
        }

        assertEquals(3, ids.size)
        assertEquals(true, ids[0].contains("\"id\":1"))
        assertEquals(true, ids[1].contains("\"id\":2"))
        assertEquals(true, ids[2].contains("\"id\":3"))
    }

    @Test
    fun retriesOnlyWhenNoStatusOrServerError() {
        assertTrue(shouldRetryGitHubRequest(statusCode = null, completedRetries = 0))
        assertTrue(shouldRetryGitHubRequest(statusCode = 502, completedRetries = 1))
        assertFalse(shouldRetryGitHubRequest(statusCode = 502, completedRetries = 2))
        assertFalse(shouldRetryGitHubRequest(statusCode = 401, completedRetries = 0))
        assertFalse(shouldRetryGitHubRequest(statusCode = 409, completedRetries = 0))
        assertFalse(shouldRetryGitHubRequest(statusCode = 422, completedRetries = 0))
    }
}
