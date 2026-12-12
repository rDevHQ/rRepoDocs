package com.rdev.rrepodocs.data.github

import io.ktor.client.HttpClient
import io.ktor.client.request.HttpRequestBuilder
import io.ktor.client.request.header
import io.ktor.client.request.parameter
import io.ktor.client.request.request
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.encodeURLPathPart
import io.ktor.http.isSuccess
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.delay
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray

class GitHubApiClient(
    private val httpClient: HttpClient = HttpClient(),
    private val baseUrl: String = "https://api.github.com",
) {
    suspend fun getCurrentUser(accessToken: String): Result<String> {
        return get(
            accessToken = accessToken,
            path = "/user",
        )
    }

    /**
     * Loads every accessible repository, following GitHub's Link header up to
     * [MAX_REPOSITORY_PAGES] pages. The merged JSON array keeps GitHub's order and
     * removes duplicates by repository id.
     */
    suspend fun getAccessibleRepositories(accessToken: String): Result<String> {
        val pages = mutableListOf<String>()
        var nextUrl: String? = null
        var pageCount = 0

        while (pageCount < MAX_REPOSITORY_PAGES) {
            val response = if (nextUrl == null) {
                getResponse(
                    accessToken = accessToken,
                    path = "/user/repos",
                ) {
                    parameter("per_page", 100)
                    parameter("sort", "updated")
                    parameter("affiliation", "owner,collaborator,organization_member")
                }
            } else {
                getResponse(
                    accessToken = accessToken,
                    url = nextUrl,
                )
            }.getOrElse { error -> return Result.failure(error) }

            pages += response.body
            pageCount += 1

            val next = parseNextLink(response.linkHeader, baseUrl) ?: break
            if (next == nextUrl) break
            nextUrl = next
        }

        return mergeRepositoryPagesJson(pages)
    }

    suspend fun getRepositoryDetails(
        accessToken: String,
        ownerLogin: String,
        repositoryName: String,
    ): Result<String> {
        return get(
            accessToken = accessToken,
            path = "/repos/${ownerLogin.urlPathPart()}/${repositoryName.urlPathPart()}",
        )
    }

    suspend fun getRepositoryTree(
        accessToken: String,
        ownerLogin: String,
        repositoryName: String,
        reference: String,
        recursive: Boolean = true,
    ): Result<String> {
        return get(
            accessToken = accessToken,
            path = "/repos/${ownerLogin.urlPathPart()}/${repositoryName.urlPathPart()}/git/trees/${reference.urlPathPart()}",
        ) {
            if (recursive) {
                parameter("recursive", 1)
            }
        }
    }

    suspend fun getRepositoryContent(
        accessToken: String,
        ownerLogin: String,
        repositoryName: String,
        path: String,
        reference: String,
    ): Result<String> {
        return get(
            accessToken = accessToken,
            path = "/repos/${ownerLogin.urlPathPart()}/${repositoryName.urlPathPart()}/contents/${path.urlPathPreservingSlashes()}",
        ) {
            parameter("ref", reference)
        }
    }

    suspend fun getRepositoryCommits(
        accessToken: String,
        ownerLogin: String,
        repositoryName: String,
        path: String,
    ): Result<String> {
        return get(
            accessToken = accessToken,
            path = "/repos/${ownerLogin.urlPathPart()}/${repositoryName.urlPathPart()}/commits",
        ) {
            parameter("path", path)
            parameter("per_page", 30)
        }
    }

    suspend fun getGitReference(
        accessToken: String,
        ownerLogin: String,
        repositoryName: String,
        branch: String,
    ): Result<String> {
        return get(
            accessToken = accessToken,
            path = "/repos/${ownerLogin.urlPathPart()}/${repositoryName.urlPathPart()}/git/ref/${branchReferencePath(branch)}",
        )
    }

    suspend fun getGitCommit(
        accessToken: String,
        ownerLogin: String,
        repositoryName: String,
        commitSha: String,
    ): Result<String> {
        return get(
            accessToken = accessToken,
            path = "/repos/${ownerLogin.urlPathPart()}/${repositoryName.urlPathPart()}/git/commits/${commitSha.urlPathPart()}",
        )
    }

    suspend fun getGitTree(
        accessToken: String,
        ownerLogin: String,
        repositoryName: String,
        treeSha: String,
        recursive: Boolean = true,
    ): Result<String> {
        return get(
            accessToken = accessToken,
            path = "/repos/${ownerLogin.urlPathPart()}/${repositoryName.urlPathPart()}/git/trees/${treeSha.urlPathPart()}",
        ) {
            if (recursive) {
                parameter("recursive", 1)
            }
        }
    }

    suspend fun createGitTree(
        accessToken: String,
        ownerLogin: String,
        repositoryName: String,
        payload: String,
    ): Result<String> {
        return send(
            accessToken = accessToken,
            method = HttpMethod.Post,
            path = "/repos/${ownerLogin.urlPathPart()}/${repositoryName.urlPathPart()}/git/trees",
            payload = payload,
        )
    }

    suspend fun createGitCommit(
        accessToken: String,
        ownerLogin: String,
        repositoryName: String,
        payload: String,
    ): Result<String> {
        return send(
            accessToken = accessToken,
            method = HttpMethod.Post,
            path = "/repos/${ownerLogin.urlPathPart()}/${repositoryName.urlPathPart()}/git/commits",
            payload = payload,
        )
    }

    suspend fun updateGitReference(
        accessToken: String,
        ownerLogin: String,
        repositoryName: String,
        branch: String,
        payload: String,
    ): Result<String> {
        return send(
            accessToken = accessToken,
            method = HttpMethod.Patch,
            path = "/repos/${ownerLogin.urlPathPart()}/${repositoryName.urlPathPart()}/git/refs/${branchReferencePath(branch)}",
            payload = payload,
        )
    }

    suspend fun updateRepositoryContent(
        accessToken: String,
        ownerLogin: String,
        repositoryName: String,
        path: String,
        payload: String,
    ): Result<String> {
        return send(
            accessToken = accessToken,
            method = HttpMethod.Put,
            path = "/repos/${ownerLogin.urlPathPart()}/${repositoryName.urlPathPart()}/contents/${path.urlPathPreservingSlashes()}",
            payload = payload,
        )
    }

    suspend fun deleteRepositoryContent(
        accessToken: String,
        ownerLogin: String,
        repositoryName: String,
        path: String,
        payload: String,
    ): Result<String> {
        return send(
            accessToken = accessToken,
            method = HttpMethod.Delete,
            path = "/repos/${ownerLogin.urlPathPart()}/${repositoryName.urlPathPart()}/contents/${path.urlPathPreservingSlashes()}",
            payload = payload,
        )
    }

    private suspend fun get(
        accessToken: String,
        path: String,
        configure: (HttpRequestBuilder.() -> Unit)? = null,
    ): Result<String> {
        return getResponse(
            accessToken = accessToken,
            path = path,
            configure = configure,
        ).map { response -> response.body }
    }

    private suspend fun getResponse(
        accessToken: String,
        path: String? = null,
        url: String? = null,
        configure: (HttpRequestBuilder.() -> Unit)? = null,
    ): Result<GitHubHttpResponse> {
        return executeWithRetries(
            accessToken = accessToken,
            method = HttpMethod.Get,
            url = url ?: "$baseUrl$path",
            payload = null,
            configure = configure,
        )
    }

    private suspend fun send(
        accessToken: String,
        method: HttpMethod,
        path: String,
        payload: String,
    ): Result<String> {
        return executeWithRetries(
            accessToken = accessToken,
            method = method,
            url = "$baseUrl$path",
            payload = payload,
            configure = null,
        ).map { response -> response.body }
    }

    private suspend fun executeWithRetries(
        accessToken: String,
        method: HttpMethod,
        url: String,
        payload: String?,
        configure: (HttpRequestBuilder.() -> Unit)?,
    ): Result<GitHubHttpResponse> {
        var retries = 0
        while (true) {
            try {
                val response = httpClient.request(url) {
                    this.method = method
                    header(HttpHeaders.Authorization, "Bearer $accessToken")
                    header(HttpHeaders.Accept, "application/vnd.github+json")
                    header("X-GitHub-Api-Version", "2022-11-28")
                    header(HttpHeaders.UserAgent, "rRepoDocs")
                    if (payload != null) {
                        header(HttpHeaders.ContentType, "application/json")
                        setBody(payload)
                    }
                    configure?.invoke(this)
                }

                val body = response.bodyAsText()
                val statusCode = response.status.value
                if (response.status.isSuccess()) {
                    return Result.success(
                        GitHubHttpResponse(
                            body = body,
                            linkHeader = response.headers["Link"],
                        )
                    )
                }

                val failure = GitHubApiException.fromResponse(
                    statusCode = statusCode,
                    responseBody = body,
                    rateLimitResetEpochSeconds = response.headers["X-RateLimit-Reset"]?.toLongOrNull(),
                )
                if (shouldRetryGitHubRequest(statusCode, retries)) {
                    retries += 1
                    delay(retryDelayMillis(retries))
                    continue
                }
                return Result.failure(failure)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Throwable) {
                if (shouldRetryGitHubRequest(statusCode = null, completedRetries = retries)) {
                    retries += 1
                    delay(retryDelayMillis(retries))
                    continue
                }
                return Result.failure(
                    GitHubApiException(
                        message = "Could not contact GitHub API",
                        cause = error,
                    )
                )
            }
        }
    }
}

internal const val MAX_REPOSITORY_PAGES = 10
internal const val GITHUB_MAX_RETRIES = 2

internal fun shouldRetryGitHubRequest(statusCode: Int?, completedRetries: Int): Boolean {
    if (completedRetries >= GITHUB_MAX_RETRIES) return false
    return statusCode == null || statusCode >= 500
}

private fun retryDelayMillis(completedRetries: Int): Long = 200L * completedRetries

private data class GitHubHttpResponse(
    val body: String,
    val linkHeader: String?,
)

/**
 * Extracts the `rel="next"` URL from a Link header and refuses links outside the
 * configured API base URL.
 */
internal fun parseNextLink(linkHeader: String?, baseUrl: String): String? {
    if (linkHeader.isNullOrBlank()) return null
    val normalizedBase = baseUrl.trimEnd('/')
    return linkHeader
        .split(',')
        .map { it.trim() }
        .firstOrNull { it.contains("rel=\"next\"") || it.contains("rel=next") }
        ?.substringAfter('<', "")
        ?.substringBefore('>', "")
        ?.trim()
        ?.takeIf { url -> url == normalizedBase || url.startsWith("$normalizedBase/") }
}

/**
 * Merges paginated repository arrays into one JSON array. Duplicates are removed by
 * repository id while the first occurrence (and therefore GitHub's ordering) wins.
 */
internal fun mergeRepositoryPagesJson(pages: List<String>): Result<String> {
    return try {
        val seen = mutableSetOf<String>()
        val merged = mutableListOf<JsonElement>()
        pages.forEach { page ->
            val elements = Json.parseToJsonElement(page).jsonArray
            elements.forEach { element ->
                val key = repositoryIdentity(element)
                if (key == null || seen.add(key)) {
                    merged += element
                }
            }
        }
        Result.success(JsonArray(merged).toString())
    } catch (error: Throwable) {
        Result.failure(
            GitHubApiException(
                message = "Could not parse repository list from GitHub",
                cause = error,
            )
        )
    }
}

private fun repositoryIdentity(element: JsonElement): String? {
    val obj = element as? JsonObject ?: return null
    (obj["id"] as? JsonPrimitive)?.content?.takeIf { it.isNotBlank() }?.let { return "id:$it" }
    (obj["full_name"] as? JsonPrimitive)?.content?.takeIf { it.isNotBlank() }?.let { return "full_name:$it" }
    return null
}

private fun String.urlPathPart(): String = encodeURLPathPart()

private fun String.urlPathPreservingSlashes(): String =
    trimStart('/')
        .split('/')
        .joinToString("/") { it.urlPathPart() }

private fun branchReferencePath(branch: String): String {
    return branch
        .trim()
        .trimStart('/')
        .removePrefix("refs/")
        .removePrefix("heads/")
        .let { normalized -> "heads/${normalized.urlPathPreservingSlashes()}" }
}
