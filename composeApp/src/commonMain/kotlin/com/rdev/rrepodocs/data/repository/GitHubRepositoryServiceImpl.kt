package com.rdev.rrepodocs.data.repository

import com.rdev.rrepodocs.data.github.GitHubApiClient
import com.rdev.rrepodocs.data.github.GitHubApiException
import com.rdev.rrepodocs.domain.model.DocumentHistoryEntry
import com.rdev.rrepodocs.domain.model.DocumentPath
import com.rdev.rrepodocs.domain.model.MarkdownDocument
import com.rdev.rrepodocs.domain.model.RepoTreeNode
import com.rdev.rrepodocs.domain.model.RepoTreeNodeKind
import com.rdev.rrepodocs.domain.model.RepositoryRef
import com.rdev.rrepodocs.domain.model.RepositorySource
import com.rdev.rrepodocs.domain.model.UserSession
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put

class GitHubRepositoryServiceImpl(
    private val gitHubApiClient: GitHubApiClient,
    private val localFolderRepositoryService: LocalFolderRepositoryService,
) : GitHubRepositoryService {
    private val mockMarkdownContentOverrides = mutableMapOf<String, String>()
    private val mockRemovedPaths = mutableSetOf<String>()
    private val defaultBranchResolver = DefaultBranchResolver()

    override suspend fun loadAccessibleRepositories(session: UserSession): Result<List<RepositoryRef>> {
        if (session.accessToken.startsWith("mock-")) {
            return Result.success(mockRepositories())
        }

        val rawResponse = gitHubApiClient.getAccessibleRepositories(session.accessToken)
        return rawResponse.fold(
            onSuccess = { body -> parseRepositories(body) },
            onFailure = { error -> Result.failure(error) },
        )
    }

    override suspend fun loadRepositoryTree(
        session: UserSession,
        repository: RepositoryRef,
    ): Result<List<RepoTreeNode>> {
        if (repository.source == RepositorySource.LocalFolder) {
            return localFolderRepositoryService.loadTree(repository)
        }
        if (session.accessToken.startsWith("mock-")) {
            return Result.success(mockTree())
        }

        return resolveDefaultBranch(session, repository).fold(
            onSuccess = { defaultBranch ->
                gitHubApiClient.getRepositoryTree(
                    accessToken = session.accessToken,
                    ownerLogin = repository.ownerLogin,
                    repositoryName = repository.name,
                    reference = defaultBranch,
                    recursive = true,
                ).fold(
                    onSuccess = ::parseRepositoryTree,
                    onFailure = { error -> Result.failure(error) },
                )
            },
            onFailure = { error -> Result.failure(error) },
        )
    }

    override suspend fun loadMarkdownDocument(
        session: UserSession,
        repository: RepositoryRef,
        path: DocumentPath,
    ): Result<MarkdownDocument> {
        if (repository.source == RepositorySource.LocalFolder) {
            return localFolderRepositoryService.loadDocument(repository, path)
        }
        if (session.accessToken.startsWith("mock-")) {
            val content = mockMarkdownContentOverrides[path.value] ?: mockDocumentContent(path.value)
            return Result.success(
                MarkdownDocument(
                    path = path,
                    content = content,
                )
            )
        }

        return resolveDefaultBranch(session, repository).fold(
            onSuccess = { defaultBranch ->
                gitHubApiClient.getRepositoryContent(
                    accessToken = session.accessToken,
                    ownerLogin = repository.ownerLogin,
                    repositoryName = repository.name,
                    path = path.value,
                    reference = defaultBranch,
                ).fold(
                    onSuccess = { body -> parseMarkdownDocument(body, path) },
                    onFailure = { error -> Result.failure(error) },
                )
            },
            onFailure = { error -> Result.failure(error) },
        )
    }

    override suspend fun loadDocumentHistory(
        session: UserSession,
        repository: RepositoryRef,
        path: DocumentPath,
    ): Result<List<DocumentHistoryEntry>> {
        if (repository.source == RepositorySource.LocalFolder) {
            return localFolderRepositoryService.loadHistory(repository, path)
        }
        if (session.accessToken.startsWith("mock-")) {
            return Result.success(mockDocumentHistory(path.value))
        }

        return gitHubApiClient.getRepositoryCommits(
            accessToken = session.accessToken,
            ownerLogin = repository.ownerLogin,
            repositoryName = repository.name,
            path = path.value,
        ).fold(
            onSuccess = ::parseDocumentHistory,
            onFailure = { error -> Result.failure(error) },
        )
    }

    override suspend fun saveMarkdownDocument(
        session: UserSession,
        repository: RepositoryRef,
        document: MarkdownDocument,
        updatedContent: String,
        commitMessage: String,
    ): Result<MarkdownDocument> {
        if (repository.source == RepositorySource.LocalFolder) {
            return localFolderRepositoryService.saveDocument(repository, document, updatedContent)
        }
        val normalizedContent = updatedContent.replace("\r\n", "\n")
        if (session.accessToken.startsWith("mock-")) {
            mockMarkdownContentOverrides[document.path.value] = normalizedContent
            return Result.success(
                document.copy(
                    content = normalizedContent,
                    sha = "mock-sha-${normalizedContent.hashCode()}",
                )
            )
        }

        val payload = buildJsonObject {
            put("message", commitMessage)
            put("content", encodeBase64(normalizedContent))
            document.sha?.let { currentSha ->
                put("sha", currentSha)
            }
        }.toString()

        return gitHubApiClient.updateRepositoryContent(
            accessToken = session.accessToken,
            ownerLogin = repository.ownerLogin,
            repositoryName = repository.name,
            path = document.path.value,
            payload = payload,
        ).fold(
            onSuccess = { body ->
                parseSavedDocument(
                    rawJson = body,
                    document = document,
                    normalizedContent = normalizedContent,
                )
            },
            onFailure = { error -> Result.failure(error) },
        )
    }

    override suspend fun createMarkdownDocument(
        session: UserSession,
        repository: RepositoryRef,
        path: DocumentPath,
        initialContent: String,
        commitMessage: String,
    ): Result<MarkdownDocument> {
        if (repository.source == RepositorySource.LocalFolder) {
            return localFolderRepositoryService.createDocument(repository, path, initialContent)
        }
        val normalizedContent = initialContent.replace("\r\n", "\n")
        if (session.accessToken.startsWith("mock-")) {
            mockRemovedPaths -= path.value
            mockMarkdownContentOverrides[path.value] = normalizedContent
            return Result.success(
                MarkdownDocument(
                    path = path,
                    content = normalizedContent,
                    sha = "mock-sha-${path.value.hashCode()}-${normalizedContent.hashCode()}",
                )
            )
        }

        val payload = buildJsonObject {
            put("message", commitMessage)
            put("content", encodeBase64(normalizedContent))
        }.toString()

        return gitHubApiClient.updateRepositoryContent(
            accessToken = session.accessToken,
            ownerLogin = repository.ownerLogin,
            repositoryName = repository.name,
            path = path.value,
            payload = payload,
        ).fold(
            onSuccess = { body ->
                parseCreatedDocument(
                    rawJson = body,
                    path = path,
                    normalizedContent = normalizedContent,
                )
            },
            onFailure = { error -> Result.failure(error) },
        )
    }

    override suspend fun createFolder(
        session: UserSession,
        repository: RepositoryRef,
        folderPath: String,
        commitMessage: String,
    ): Result<Unit> {
        if (repository.source == RepositorySource.LocalFolder) {
            return localFolderRepositoryService.createFolder(repository, folderPath)
        }
        val normalizedFolder = folderPath.trim().trim('/')
        if (normalizedFolder.isBlank()) {
            return Result.failure(GitHubApiException("Folder name is required."))
        }

        val placeholderPath = "$normalizedFolder/.gitkeep"
        if (session.accessToken.startsWith("mock-")) {
            mockRemovedPaths -= placeholderPath
            mockMarkdownContentOverrides[placeholderPath] = ""
            return Result.success(Unit)
        }

        val payload = buildJsonObject {
            put("message", commitMessage)
            put("content", encodeBase64(""))
        }.toString()

        return gitHubApiClient.updateRepositoryContent(
            accessToken = session.accessToken,
            ownerLogin = repository.ownerLogin,
            repositoryName = repository.name,
            path = placeholderPath,
            payload = payload,
        ).fold(
            onSuccess = { Result.success(Unit) },
            onFailure = { error -> Result.failure(error) },
        )
    }

    override suspend fun deleteRepositoryItems(
        session: UserSession,
        repository: RepositoryRef,
        paths: List<String>,
        commitMessage: String,
    ): Result<Unit> {
        if (repository.source == RepositorySource.LocalFolder) {
            return localFolderRepositoryService.deleteItems(repository, paths)
        }
        val normalizedPaths = paths
            .map { it.trim().trim('/') }
            .filter { it.isNotBlank() }
            .distinct()
        if (normalizedPaths.isEmpty()) {
            return Result.failure(GitHubApiException("Select at least one item to delete."))
        }

        if (session.accessToken.startsWith("mock-")) {
            normalizedPaths.forEach { path ->
                mockRemovedPaths += path
                mockMarkdownContentOverrides.remove(path)
            }
            return Result.success(Unit)
        }

        val snapshot = resolveBranchSnapshot(session, repository).getOrElse { error ->
            return Result.failure(error)
        }
        val removals = normalizedPaths.filter { path -> snapshot.entries.containsKey(path) }
        if (removals.isEmpty()) {
            return Result.success(Unit)
        }

        return commitTreeChanges(
            session = session,
            repository = repository,
            snapshot = snapshot,
            additions = emptyList(),
            removals = removals,
            commitMessage = commitMessage,
        ).map { Unit }
    }

    override suspend fun renameMarkdownDocument(
        session: UserSession,
        repository: RepositoryRef,
        document: MarkdownDocument,
        newPath: DocumentPath,
        commitMessage: String,
    ): Result<MarkdownDocument> {
        if (repository.source == RepositorySource.LocalFolder) {
            return localFolderRepositoryService.moveDocument(repository, document, newPath)
        }
        if (document.path.value == newPath.value) {
            return Result.failure(
                GitHubApiException("Rename target matches current path.")
            )
        }

        val normalizedContent = document.content.replace("\r\n", "\n")
        if (session.accessToken.startsWith("mock-")) {
            mockRemovedPaths += document.path.value
            mockRemovedPaths -= newPath.value
            mockMarkdownContentOverrides.remove(document.path.value)
            mockMarkdownContentOverrides[newPath.value] = normalizedContent
            return Result.success(
                MarkdownDocument(
                    path = newPath,
                    content = normalizedContent,
                    sha = "mock-sha-${newPath.value.hashCode()}-${normalizedContent.hashCode()}",
                )
            )
        }

        return moveDocumentsInternal(
            session = session,
            repository = repository,
            moves = listOf(DocumentMove(document.path, newPath)),
            commitMessage = commitMessage,
            fallbackBlobShas = document.sha?.let { mapOf(document.path.value to it) }.orEmpty(),
        ).map { movedDocuments ->
            val moved = movedDocuments.first()
            MarkdownDocument(
                path = moved.destinationPath,
                content = normalizedContent,
                sha = moved.blobSha,
            )
        }
    }

    override suspend fun moveMarkdownDocument(
        session: UserSession,
        repository: RepositoryRef,
        document: MarkdownDocument,
        destinationPath: DocumentPath,
        commitMessage: String,
    ): Result<MarkdownDocument> {
        return renameMarkdownDocument(
            session = session,
            repository = repository,
            document = document,
            newPath = destinationPath,
            commitMessage = commitMessage,
        )
    }

    override suspend fun moveMarkdownDocuments(
        session: UserSession,
        repository: RepositoryRef,
        moves: List<DocumentMove>,
        commitMessage: String,
    ): Result<List<MovedDocument>> {
        if (repository.source == RepositorySource.LocalFolder) {
            return moveLocalDocuments(session, repository, moves)
        }
        val normalizedMoves = moves
            .map { move ->
                DocumentMove(
                    sourcePath = DocumentPath(move.sourcePath.value.trim().trim('/')),
                    destinationPath = DocumentPath(move.destinationPath.value.trim().trim('/')),
                )
            }
            .filter { move -> move.sourcePath.value.isNotBlank() && move.destinationPath.value.isNotBlank() }
            .distinct()
        if (normalizedMoves.isEmpty()) {
            return Result.failure(GitHubApiException("Select at least one file to move."))
        }

        if (session.accessToken.startsWith("mock-")) {
            val moved = normalizedMoves.map { move ->
                val content = mockMarkdownContentOverrides.remove(move.sourcePath.value)
                    ?: mockDocumentContent(move.sourcePath.value)
                mockRemovedPaths += move.sourcePath.value
                mockRemovedPaths -= move.destinationPath.value
                mockMarkdownContentOverrides[move.destinationPath.value] = content
                MovedDocument(
                    sourcePath = move.sourcePath,
                    destinationPath = move.destinationPath,
                    blobSha = "mock-sha-${move.destinationPath.value.hashCode()}-${content.hashCode()}",
                )
            }
            return Result.success(moved)
        }

        return moveDocumentsInternal(
            session = session,
            repository = repository,
            moves = normalizedMoves,
            commitMessage = commitMessage,
            fallbackBlobShas = emptyMap(),
        )
    }

    private suspend fun moveLocalDocuments(
        session: UserSession,
        repository: RepositoryRef,
        moves: List<DocumentMove>,
    ): Result<List<MovedDocument>> {
        val moved = mutableListOf<MovedDocument>()
        moves.forEach { move ->
            val document = localFolderRepositoryService
                .loadDocument(repository, move.sourcePath)
                .getOrElse { error -> return Result.failure(error) }
            localFolderRepositoryService
                .moveDocument(repository, document, move.destinationPath)
                .onFailure { error -> return Result.failure(error) }
            moved += MovedDocument(
                sourcePath = move.sourcePath,
                destinationPath = move.destinationPath,
                blobSha = document.sha,
            )
        }
        return Result.success(moved)
    }

    private suspend fun moveDocumentsInternal(
        session: UserSession,
        repository: RepositoryRef,
        moves: List<DocumentMove>,
        commitMessage: String,
        fallbackBlobShas: Map<String, String>,
    ): Result<List<MovedDocument>> {
        val snapshot = resolveBranchSnapshot(session, repository).getOrElse { error ->
            return Result.failure(error)
        }
        val plan = planMoveEntries(snapshot.entries, moves, fallbackBlobShas).getOrElse { error ->
            return Result.failure(error)
        }

        return commitTreeChanges(
            session = session,
            repository = repository,
            snapshot = snapshot,
            additions = plan.additions,
            removals = plan.removals,
            commitMessage = commitMessage,
        ).map { plan.movedDocuments }
    }

    private suspend fun commitTreeChanges(
        session: UserSession,
        repository: RepositoryRef,
        snapshot: BranchSnapshot,
        additions: List<GitTreeEntry>,
        removals: List<String>,
        commitMessage: String,
    ): Result<String> {
        val treePayload = buildAtomicTreePayload(
            baseTreeSha = snapshot.treeSha,
            additions = additions,
            removals = removals,
        )
        val newTreeSha = gitHubApiClient.createGitTree(
            accessToken = session.accessToken,
            ownerLogin = repository.ownerLogin,
            repositoryName = repository.name,
            payload = treePayload,
        ).fold(
            onSuccess = { body -> parseGitTreeSha(body).getOrElse { return Result.failure(it) } },
            onFailure = { error -> return Result.failure(error) },
        )

        val commitPayload = buildJsonObject {
            put("message", commitMessage)
            put("tree", buildJsonObject { put("sha", newTreeSha) })
            put("parents", buildJsonArray { add(JsonPrimitive(snapshot.headSha)) })
        }.toString()
        val newCommitSha = gitHubApiClient.createGitCommit(
            accessToken = session.accessToken,
            ownerLogin = repository.ownerLogin,
            repositoryName = repository.name,
            payload = commitPayload,
        ).fold(
            onSuccess = { body -> parseCommitSha(body).getOrElse { return Result.failure(it) } },
            onFailure = { error -> return Result.failure(error) },
        )

        val refPayload = buildJsonObject {
            put("sha", newCommitSha)
            put("force", false)
        }.toString()
        return gitHubApiClient.updateGitReference(
            accessToken = session.accessToken,
            ownerLogin = repository.ownerLogin,
            repositoryName = repository.name,
            branch = snapshot.branch,
            payload = refPayload,
        ).fold(
            onSuccess = { Result.success(newCommitSha) },
            onFailure = { error ->
                Result.failure(
                    GitHubApiException(
                        message = "Created commit ${newCommitSha.take(7)} but could not update " +
                            "branch ${snapshot.branch}. Reload the repository and retry.",
                        statusCode = (error as? GitHubApiException)?.statusCode,
                        apiMessage = (error as? GitHubApiException)?.apiMessage,
                        rateLimitResetEpochSeconds = (error as? GitHubApiException)?.rateLimitResetEpochSeconds,
                        cause = error,
                    )
                )
            },
        )
    }

    private suspend fun resolveDefaultBranch(
        session: UserSession,
        repository: RepositoryRef,
    ): Result<String> {
        return defaultBranchResolver.resolve(repository) {
            gitHubApiClient
                .getRepositoryDetails(
                    accessToken = session.accessToken,
                    ownerLogin = repository.ownerLogin,
                    repositoryName = repository.name,
                )
                .fold(
                    onSuccess = { body -> parseDefaultBranch(body) },
                    onFailure = { error -> Result.failure(error) },
                )
        }
    }

    private suspend fun resolveBranchSnapshot(
        session: UserSession,
        repository: RepositoryRef,
    ): Result<BranchSnapshot> {
        val branch = resolveDefaultBranch(session, repository).getOrElse { error ->
            return Result.failure(error)
        }
        val headSha = gitHubApiClient.getGitReference(
            accessToken = session.accessToken,
            ownerLogin = repository.ownerLogin,
            repositoryName = repository.name,
            branch = branch,
        ).fold(
            onSuccess = { body -> parseGitReferenceSha(body).getOrElse { return Result.failure(it) } },
            onFailure = { error -> return Result.failure(error) },
        )
        val treeSha = gitHubApiClient.getGitCommit(
            accessToken = session.accessToken,
            ownerLogin = repository.ownerLogin,
            repositoryName = repository.name,
            commitSha = headSha,
        ).fold(
            onSuccess = { body -> parseGitCommitTreeSha(body).getOrElse { return Result.failure(it) } },
            onFailure = { error -> return Result.failure(error) },
        )
        val entries = gitHubApiClient.getGitTree(
            accessToken = session.accessToken,
            ownerLogin = repository.ownerLogin,
            repositoryName = repository.name,
            treeSha = treeSha,
        ).fold(
            onSuccess = { body -> parseGitTreeEntries(body).getOrElse { return Result.failure(it) } },
            onFailure = { error -> return Result.failure(error) },
        )
        return Result.success(
            BranchSnapshot(
                branch = branch,
                headSha = headSha,
                treeSha = treeSha,
                entries = entries,
            )
        )
    }

    private fun parseRepositories(rawJson: String): Result<List<RepositoryRef>> {
        return try {
            val repositories = Json.parseToJsonElement(rawJson)
                .jsonArray
                .mapNotNull(::toRepositoryRef)
                .sortedBy { it.fullName.lowercase() }
            Result.success(repositories)
        } catch (error: Throwable) {
            Result.failure(
                GitHubApiException(
                    message = "Could not parse repository list from GitHub",
                    cause = error,
                )
            )
        }
    }

    private fun parseDefaultBranch(rawJson: String): Result<String> {
        return try {
            val defaultBranch = Json.parseToJsonElement(rawJson)
                .jsonObject
                .string("default_branch")
                ?.trim()
                ?.takeIf { it.isNotEmpty() }
                ?: return Result.failure(
                    GitHubApiException("GitHub did not return a default branch for this repository.")
                )
            Result.success(defaultBranch)
        } catch (error: Throwable) {
            Result.failure(
                GitHubApiException(
                    message = "Could not parse repository details from GitHub",
                    cause = error,
                )
            )
        }
    }

    private fun parseGitReferenceSha(rawJson: String): Result<String> {
        return try {
            val sha = Json.parseToJsonElement(rawJson)
                .jsonObject
                .objectField("object")
                ?.string("sha")
                ?: return Result.failure(
                    GitHubApiException("GitHub did not return the branch head commit.")
                )
            Result.success(sha)
        } catch (error: Throwable) {
            Result.failure(
                GitHubApiException(
                    message = "Could not parse the branch reference from GitHub",
                    cause = error,
                )
            )
        }
    }

    private fun parseGitCommitTreeSha(rawJson: String): Result<String> {
        return try {
            val sha = Json.parseToJsonElement(rawJson)
                .jsonObject
                .objectField("tree")
                ?.string("sha")
                ?: return Result.failure(
                    GitHubApiException("GitHub did not return the branch tree.")
                )
            Result.success(sha)
        } catch (error: Throwable) {
            Result.failure(
                GitHubApiException(
                    message = "Could not parse the branch commit from GitHub",
                    cause = error,
                )
            )
        }
    }

    private fun parseGitTreeEntries(rawJson: String): Result<Map<String, GitTreeEntry>> {
        return try {
            val response = Json.parseToJsonElement(rawJson).jsonObject
            if (response.boolean("truncated") == true) {
                return Result.failure(
                    GitHubApiException(
                        "GitHub returned a truncated repository tree. Reload the repository and retry."
                    )
                )
            }
            val entries = response.array("tree")
                .orEmpty()
                .mapNotNull { element ->
                    val entry = element as? JsonObject ?: return@mapNotNull null
                    val path = entry.string("path") ?: return@mapNotNull null
                    val sha = entry.string("sha") ?: return@mapNotNull null
                    GitTreeEntry(
                        path = path,
                        mode = entry.string("mode") ?: "100644",
                        type = entry.string("type") ?: "blob",
                        sha = sha,
                    )
                }
                .associateBy { entry -> entry.path }
            Result.success(entries)
        } catch (error: Throwable) {
            Result.failure(
                GitHubApiException(
                    message = "Could not parse the repository tree from GitHub",
                    cause = error,
                )
            )
        }
    }

    private fun parseGitTreeSha(rawJson: String): Result<String> {
        return parseShaField(rawJson, "GitHub did not return the created tree.")
    }

    private fun parseCommitSha(rawJson: String): Result<String> {
        return parseShaField(rawJson, "GitHub did not return the created commit.")
    }

    private fun parseShaField(rawJson: String, missingMessage: String): Result<String> {
        return try {
            val sha = Json.parseToJsonElement(rawJson).jsonObject.string("sha")
                ?: return Result.failure(GitHubApiException(missingMessage))
            Result.success(sha)
        } catch (error: Throwable) {
            Result.failure(
                GitHubApiException(
                    message = missingMessage,
                    cause = error,
                )
            )
        }
    }

    private fun parseRepositoryTree(rawJson: String): Result<List<RepoTreeNode>> {
        return try {
            val entries = Json.parseToJsonElement(rawJson)
                .jsonObject
                .array("tree")
                .orEmpty()
            Result.success(buildTreeFromEntries(entries))
        } catch (error: Throwable) {
            Result.failure(
                GitHubApiException(
                    message = "Could not parse repository tree from GitHub",
                    cause = error,
                )
            )
        }
    }

    private fun parseMarkdownDocument(
        rawJson: String,
        path: DocumentPath,
    ): Result<MarkdownDocument> {
        return try {
            val contentObject = Json.parseToJsonElement(rawJson).jsonObject
            val type = contentObject.string("type")
            if (type != null && type != "file") {
                return Result.failure(
                    GitHubApiException("Path does not point to a file: ${path.value}")
                )
            }

            val encodedContent = contentObject.string("content")
                ?: return Result.failure(
                    GitHubApiException("GitHub did not return file content for ${path.value}")
                )
            val encoding = contentObject.string("encoding")
            val decodedContent = when (encoding?.lowercase()) {
                "base64" -> decodeBase64(encodedContent)
                null -> encodedContent
                else -> {
                    return Result.failure(
                        GitHubApiException("Unsupported GitHub content encoding: $encoding")
                    )
                }
            }

            Result.success(
                MarkdownDocument(
                    path = path,
                    content = decodedContent.replace("\r\n", "\n"),
                    sha = contentObject.string("sha"),
                )
            )
        } catch (error: Throwable) {
            Result.failure(
                GitHubApiException(
                    message = "Could not parse markdown document from GitHub",
                    cause = error,
                )
            )
        }
    }

    private fun parseDocumentHistory(rawJson: String): Result<List<DocumentHistoryEntry>> {
        return try {
            val entries = Json.parseToJsonElement(rawJson)
                .jsonArray
                .mapNotNull { item ->
                    val obj = item as? JsonObject ?: return@mapNotNull null
                    val hash = obj.string("sha") ?: return@mapNotNull null
                    val commitObject = obj.objectField("commit") ?: return@mapNotNull null
                    val message = commitObject
                        .string("message")
                        ?.lineSequence()
                        ?.firstOrNull()
                        ?.trim()
                        .orEmpty()
                    val authorObject = commitObject.objectField("author")
                    val committerObject = commitObject.objectField("committer")
                    val authorUserObject = obj.objectField("author")
                    val authorAvatarUrl = authorUserObject?.string("avatar_url")
                    val authorName = authorObject?.string("name")
                        ?: committerObject?.string("name")
                        ?: "Unknown"
                    val authoredDate = authorObject?.string("date")
                        ?: committerObject?.string("date")
                        ?: ""
                    DocumentHistoryEntry(
                        hash = hash.take(7),
                        message = if (message.isBlank()) "(No commit message)" else message,
                        authorName = authorName,
                        authoredDate = authoredDate,
                        authorAvatarUrl = authorAvatarUrl,
                    )
                }
            Result.success(entries)
        } catch (error: Throwable) {
            Result.failure(
                GitHubApiException(
                    message = "Could not parse document history from GitHub",
                    cause = error,
                )
            )
        }
    }

    private fun parseSavedDocument(
        rawJson: String,
        document: MarkdownDocument,
        normalizedContent: String,
    ): Result<MarkdownDocument> {
        return try {
            val response = Json.parseToJsonElement(rawJson).jsonObject
            val contentObject = response.objectField("content")
            val returnedPath = contentObject?.string("path")
            val returnedSha = contentObject?.string("sha")

            if (returnedPath != null && returnedPath != document.path.value) {
                return Result.failure(
                    GitHubApiException(
                        message = "Saved path mismatch. Expected ${document.path.value}, got $returnedPath",
                    )
                )
            }

            Result.success(
                document.copy(
                    content = normalizedContent,
                    sha = returnedSha ?: document.sha,
                )
            )
        } catch (error: Throwable) {
            Result.failure(
                GitHubApiException(
                    message = "Could not parse save response from GitHub",
                    cause = error,
                )
            )
        }
    }

    private fun parseCreatedDocument(
        rawJson: String,
        path: DocumentPath,
        normalizedContent: String,
    ): Result<MarkdownDocument> {
        return try {
            val response = Json.parseToJsonElement(rawJson).jsonObject
            val contentObject = response.objectField("content")
            val returnedPath = contentObject?.string("path")
            val returnedSha = contentObject?.string("sha")

            if (returnedPath != null && returnedPath != path.value) {
                return Result.failure(
                    GitHubApiException(
                        message = "Created path mismatch. Expected ${path.value}, got $returnedPath",
                    )
                )
            }

            Result.success(
                MarkdownDocument(
                    path = path,
                    content = normalizedContent,
                    sha = returnedSha,
                )
            )
        } catch (error: Throwable) {
            Result.failure(
                GitHubApiException(
                    message = "Could not parse create response from GitHub",
                    cause = error,
                )
            )
        }
    }

    @OptIn(ExperimentalEncodingApi::class)
    private fun decodeBase64(raw: String): String {
        val sanitized = raw.replace("\n", "")
        return Base64.Default.decode(sanitized).decodeToString()
    }

    @OptIn(ExperimentalEncodingApi::class)
    private fun encodeBase64(content: String): String {
        return Base64.Default.encode(content.encodeToByteArray())
    }

    private fun buildTreeFromEntries(entries: List<JsonElement>): List<RepoTreeNode> {
        val folders = entries
            .filter { it.jsonObject.string("type") == "tree" }
            .mapNotNull { it.jsonObject.string("path") }
            .sortedBy { pathDepth(it) }
        val files = entries
            .filter { it.jsonObject.string("type") == "blob" }
            .mapNotNull { it.jsonObject.string("path") }
            .sorted()

        val rootNodes = mutableListOf<MutableTreeNode>()
        val foldersByPath = mutableMapOf<String, MutableTreeNode>()

        fun ensureFolder(path: String): MutableTreeNode {
            foldersByPath[path]?.let { return it }

            val folderNode = MutableTreeNode(
                path = path,
                name = path.substringAfterLast('/'),
                kind = RepoTreeNodeKind.Folder,
            )
            foldersByPath[path] = folderNode

            val parentPath = path.substringBeforeLast('/', "")
            if (parentPath.isEmpty()) {
                rootNodes += folderNode
            } else {
                ensureFolder(parentPath).children += folderNode
            }

            return folderNode
        }

        folders.forEach(::ensureFolder)

        files.forEach { filePath ->
            val fileNode = MutableTreeNode(
                path = filePath,
                name = filePath.substringAfterLast('/'),
                kind = RepoTreeNodeKind.File,
                isMarkdownFile = isMarkdownPath(filePath),
            )
            val parentPath = filePath.substringBeforeLast('/', "")
            if (parentPath.isEmpty()) {
                rootNodes += fileNode
            } else {
                ensureFolder(parentPath).children += fileNode
            }
        }

        return rootNodes
            .sortedWith(treeNodeComparator)
            .map { node -> node.toImmutable() }
    }

    private fun MutableTreeNode.toImmutable(): RepoTreeNode {
        val sortedChildren = children
            .sortedWith(treeNodeComparator)
            .map { child -> child.toImmutable() }
        return RepoTreeNode(
            path = path,
            name = name,
            kind = kind,
            isMarkdownFile = isMarkdownFile,
            children = sortedChildren,
        )
    }

    private fun toRepositoryRef(item: JsonElement): RepositoryRef? {
        val obj = item as? JsonObject ?: return null

        val id = obj.long("id") ?: return null
        val name = obj.string("name") ?: return null
        val fullName = obj.string("full_name") ?: return null
        val privateRepo = obj.boolean("private") ?: false
        val owner = obj.objectField("owner")
        val ownerLogin = owner?.string("login") ?: "unknown"
        val ownerAvatarUrl = owner?.string("avatar_url")
        val defaultBranch = obj.string("default_branch") ?: "HEAD"

        return RepositoryRef(
            id = id,
            name = name,
            fullName = fullName,
            ownerLogin = ownerLogin,
            ownerAvatarUrl = ownerAvatarUrl,
            isPrivate = privateRepo,
            defaultBranch = defaultBranch,
            createdAt = obj.string("created_at"),
            updatedAt = obj.string("updated_at"),
            pushedAt = obj.string("pushed_at"),
        )
    }

    private fun mockRepositories(): List<RepositoryRef> {
        return listOf(
            RepositoryRef(
                id = 1,
                name = "rRepoDocs",
                fullName = "demo-user/rRepoDocs",
                ownerLogin = "demo-user",
                ownerAvatarUrl = "https://github.com/demo-user.png",
                isPrivate = true,
                defaultBranch = "main",
                createdAt = "2025-01-10T09:00:00Z",
                updatedAt = "2026-07-15T12:30:00Z",
                pushedAt = "2026-07-15T12:30:00Z",
            ),
            RepositoryRef(
                id = 2,
                name = "personal-notes",
                fullName = "demo-user/personal-notes",
                ownerLogin = "demo-user",
                ownerAvatarUrl = "https://github.com/demo-user.png",
                isPrivate = true,
                defaultBranch = "main",
                createdAt = "2023-09-02T10:15:00Z",
                updatedAt = "2026-07-12T09:45:00Z",
                pushedAt = "2026-07-12T09:45:00Z",
            ),
            RepositoryRef(
                id = 3,
                name = "kitchen-recipes",
                fullName = "demo-user/kitchen-recipes",
                ownerLogin = "demo-user",
                ownerAvatarUrl = "https://github.com/demo-user.png",
                isPrivate = false,
                defaultBranch = "main",
                createdAt = "2024-04-17T08:00:00Z",
                updatedAt = "2026-06-28T16:20:00Z",
                pushedAt = "2026-06-28T16:20:00Z",
            ),
        )
    }

    private fun mockTree(): List<RepoTreeNode> {
        val baseFiles = listOf(
            "docs/README.md",
            "docs/architecture.md",
            "notes/todo.md",
            "notes/diagram.png",
            "CHANGELOG.md",
            "build.gradle.kts",
        )
        val allFiles = (baseFiles + mockMarkdownContentOverrides.keys)
            .filterNot { path -> path in mockRemovedPaths }
            .distinct()
            .sorted()

        val folderPaths = mutableSetOf<String>()
        allFiles.forEach { filePath ->
            var folderPath = filePath.substringBeforeLast('/', "")
            while (folderPath.isNotEmpty()) {
                folderPaths += folderPath
                folderPath = folderPath.substringBeforeLast('/', "")
            }
        }

        val entries = mutableListOf<JsonElement>()
        folderPaths
            .sortedBy(::pathDepth)
            .forEach { folderPath ->
                entries += buildJsonObject {
                    put("type", "tree")
                    put("path", folderPath)
                }
            }
        allFiles.forEach { filePath ->
            entries += buildJsonObject {
                put("type", "blob")
                put("path", filePath)
            }
        }

        return buildTreeFromEntries(entries)
    }

    private fun mockDocumentContent(path: String): String {
        return when (path) {
            "docs/README.md" -> {
                """
                # Welcome

                This is mock content for `$path`.

                - Edit this text in the Markdown editor.
                - Dirty state should update while typing.
                """.trimIndent()
            }

            "docs/architecture.md" -> {
                """
                # Architecture Notes

                The app is split into:

                - presentation
                - domain
                - data
                - platform
                """.trimIndent()
            }

            "notes/todo.md" -> {
                """
                # TODO

                - [ ] Ship Phase 6
                - [ ] Start Phase 7 preview rendering
                """.trimIndent()
            }

            "CHANGELOG.md" -> {
                """
                # Changelog

                ## Unreleased

                - Added repository tree loading.
                - Added markdown document open/edit flow.
                """.trimIndent()
            }

            else -> {
                """
                # $path

                Mock markdown content for this file.
                """.trimIndent()
            }
        }
    }

    private fun mockDocumentHistory(path: String): List<DocumentHistoryEntry> {
        val fileName = path.substringAfterLast('/').ifBlank { path }
        return listOf(
            DocumentHistoryEntry(
                hash = "a13f2b0",
                message = "Refine $fileName",
                authorName = "demo-user",
                authoredDate = "2026-04-16T11:32:00Z",
                authorAvatarUrl = null,
            ),
            DocumentHistoryEntry(
                hash = "7de44b1",
                message = "Adjust headings and links",
                authorName = "demo-user",
                authoredDate = "2026-04-15T08:14:00Z",
                authorAvatarUrl = null,
            ),
            DocumentHistoryEntry(
                hash = "04d8ec8",
                message = "Create $fileName",
                authorName = "demo-user",
                authoredDate = "2026-04-12T18:05:00Z",
                authorAvatarUrl = null,
            ),
        )
    }

    private fun isMarkdownPath(path: String): Boolean {
        return path.endsWith(".md", ignoreCase = true) ||
            path.endsWith(".markdown", ignoreCase = true)
    }

    private fun pathDepth(path: String): Int {
        return path.count { it == '/' }
    }

    private fun JsonObject.array(key: String): List<JsonElement>? {
        return (this[key] as? JsonArray)?.toList()
    }

    private fun JsonObject.string(key: String): String? {
        return (this[key] as? JsonPrimitive)?.let { primitive ->
            runCatching { primitive.content }.getOrNull()
        }
    }

    private fun JsonObject.long(key: String): Long? {
        return string(key)?.toLongOrNull()
    }

    private fun JsonObject.boolean(key: String): Boolean? {
        return string(key)?.toBooleanStrictOrNull()
    }

    private fun JsonObject.objectField(key: String): JsonObject? {
        return this[key] as? JsonObject
    }

    private data class MutableTreeNode(
        val path: String,
        val name: String,
        val kind: RepoTreeNodeKind,
        val isMarkdownFile: Boolean = false,
        val children: MutableList<MutableTreeNode> = mutableListOf(),
    )

    private companion object {
        val treeNodeComparator = compareBy<MutableTreeNode>(
            { it.kind != RepoTreeNodeKind.Folder },
            { it.name.lowercase() },
        )
    }
}

/** A blob or tree entry from the branch's recursive tree. */
internal data class GitTreeEntry(
    val path: String,
    val mode: String,
    val type: String,
    val sha: String,
)

internal data class BranchSnapshot(
    val branch: String,
    val headSha: String,
    val treeSha: String,
    val entries: Map<String, GitTreeEntry>,
)

internal data class MovePlan(
    val additions: List<GitTreeEntry>,
    val removals: List<String>,
    val movedDocuments: List<MovedDocument>,
)

/**
 * Resolves the branch used for reads and atomic writes. Repositories already carry a
 * usable default branch from the repository list, so we only fall back to the details
 * endpoint (once per repository id) when it is blank or `HEAD`.
 */
internal class DefaultBranchResolver {
    private val cachedBranches = mutableMapOf<Long, String>()

    suspend fun resolve(
        repository: RepositoryRef,
        lookupFallback: suspend () -> Result<String>,
    ): Result<String> {
        val declared = repository.defaultBranch.trim()
        if (declared.isNotEmpty() && !declared.equals("HEAD", ignoreCase = true)) {
            return Result.success(declared)
        }

        cachedBranches[repository.id]?.let { cached ->
            return Result.success(cached)
        }

        return lookupFallback().onSuccess { branch ->
            val normalized = branch.trim()
            if (normalized.isNotEmpty()) {
                cachedBranches[repository.id] = normalized
            }
        }
    }
}

/**
 * Validates moves against the branch tree and builds the additions/removals for one
 * atomic tree update. Moved blobs keep their original SHA; nothing is re-uploaded.
 */
internal fun planMoveEntries(
    entries: Map<String, GitTreeEntry>,
    moves: List<DocumentMove>,
    fallbackBlobShas: Map<String, String> = emptyMap(),
): Result<MovePlan> {
    val additions = mutableListOf<GitTreeEntry>()
    val removals = mutableListOf<String>()
    val destinations = mutableSetOf<String>()
    val movedDocuments = mutableListOf<MovedDocument>()

    moves.forEach { move ->
        val source = move.sourcePath.value
        val destination = move.destinationPath.value
        if (source.isBlank() || destination.isBlank()) {
            return Result.failure(GitHubApiException("Move source and target are required."))
        }
        if (source == destination) {
            return Result.failure(
                GitHubApiException("Move target matches current path: $source")
            )
        }
        if (source in removals) {
            return Result.failure(GitHubApiException("Duplicate move source: $source"))
        }
        if (!destinations.add(destination)) {
            return Result.failure(
                GitHubApiException("Two files cannot move to the same path: $destination")
            )
        }
        if (entries.containsKey(destination)) {
            return Result.failure(
                GitHubApiException("A file already exists at $destination.")
            )
        }

        val sourceEntry = entries[source]
        if (sourceEntry != null && sourceEntry.type != "blob") {
            return Result.failure(GitHubApiException("Only files can be moved: $source"))
        }
        val blobSha = sourceEntry?.sha ?: fallbackBlobShas[source]
            ?: return Result.failure(
                GitHubApiException("Could not find $source in the branch tree. Reload and retry.")
            )

        additions += GitTreeEntry(
            path = destination,
            mode = sourceEntry?.mode ?: "100644",
            type = "blob",
            sha = blobSha,
        )
        removals += source
        movedDocuments += MovedDocument(
            sourcePath = move.sourcePath,
            destinationPath = move.destinationPath,
            blobSha = blobSha,
        )
    }

    return Result.success(
        MovePlan(
            additions = additions,
            removals = removals,
            movedDocuments = movedDocuments,
        )
    )
}

/**
 * Builds the single tree payload used for atomic moves and deletes. Additions reuse
 * existing blob SHAs; removals set `sha` to null while the base tree supplies the rest.
 */
internal fun buildAtomicTreePayload(
    baseTreeSha: String,
    additions: List<GitTreeEntry>,
    removals: List<String>,
): String {
    val tree = buildJsonArray {
        additions.forEach { entry ->
            add(
                buildJsonObject {
                    put("path", entry.path)
                    put("mode", entry.mode.ifBlank { "100644" })
                    put("type", entry.type.ifBlank { "blob" })
                    put("sha", entry.sha)
                }
            )
        }
        removals.distinct().forEach { path ->
            add(
                buildJsonObject {
                    put("path", path)
                    put("sha", JsonNull)
                }
            )
        }
    }
    return buildJsonObject {
        put("base_tree", baseTreeSha)
        put("tree", tree)
    }.toString()
}

