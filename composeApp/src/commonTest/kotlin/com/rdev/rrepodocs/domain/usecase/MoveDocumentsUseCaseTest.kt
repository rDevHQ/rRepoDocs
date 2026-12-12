package com.rdev.rrepodocs.domain.usecase

import com.rdev.rrepodocs.data.repository.DocumentMove
import com.rdev.rrepodocs.data.repository.GitHubRepositoryService
import com.rdev.rrepodocs.data.repository.MovedDocument
import com.rdev.rrepodocs.domain.model.DocumentHistoryEntry
import com.rdev.rrepodocs.domain.model.DocumentPath
import com.rdev.rrepodocs.domain.model.MarkdownDocument
import com.rdev.rrepodocs.domain.model.RepoTreeNode
import com.rdev.rrepodocs.domain.model.RepositoryRef
import com.rdev.rrepodocs.domain.model.UserSession
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

class MoveDocumentsUseCaseTest {
    @Test
    fun forwardsAllMovesInOneServiceCall() = runBlocking {
        val service = RecordingRepositoryService()
        val useCase = MoveDocumentsUseCase(service)
        val moves = listOf(
            DocumentMove(DocumentPath("a.md"), DocumentPath("docs/a.md")),
            DocumentMove(DocumentPath("b.md"), DocumentPath("docs/b.md")),
        )

        val result = useCase(
            session = UserSession(userId = "1", username = "user", accessToken = "token"),
            repository = RepositoryRef(
                id = 1,
                name = "repo",
                fullName = "owner/repo",
                ownerLogin = "owner",
                ownerAvatarUrl = null,
                isPrivate = false,
                defaultBranch = "main",
            ),
            moves = moves,
            commitMessage = "Move files",
        )

        assertTrue(result.isSuccess)
        assertEquals(listOf(moves), service.batchMoveRequests)
        assertEquals(2, result.getOrThrow().size)
    }

    private class RecordingRepositoryService : GitHubRepositoryService {
        val batchMoveRequests = mutableListOf<List<DocumentMove>>()

        override suspend fun loadAccessibleRepositories(session: UserSession): Result<List<RepositoryRef>> =
            unsupported()

        override suspend fun loadRepositoryTree(
            session: UserSession,
            repository: RepositoryRef,
        ): Result<List<RepoTreeNode>> = unsupported()

        override suspend fun loadMarkdownDocument(
            session: UserSession,
            repository: RepositoryRef,
            path: DocumentPath,
        ): Result<MarkdownDocument> = unsupported()

        override suspend fun loadDocumentHistory(
            session: UserSession,
            repository: RepositoryRef,
            path: DocumentPath,
        ): Result<List<DocumentHistoryEntry>> = unsupported()

        override suspend fun saveMarkdownDocument(
            session: UserSession,
            repository: RepositoryRef,
            document: MarkdownDocument,
            updatedContent: String,
            commitMessage: String,
        ): Result<MarkdownDocument> = unsupported()

        override suspend fun createMarkdownDocument(
            session: UserSession,
            repository: RepositoryRef,
            path: DocumentPath,
            initialContent: String,
            commitMessage: String,
        ): Result<MarkdownDocument> = unsupported()

        override suspend fun createFolder(
            session: UserSession,
            repository: RepositoryRef,
            folderPath: String,
            commitMessage: String,
        ): Result<Unit> = unsupported()

        override suspend fun deleteRepositoryItems(
            session: UserSession,
            repository: RepositoryRef,
            paths: List<String>,
            commitMessage: String,
        ): Result<Unit> = unsupported()

        override suspend fun renameMarkdownDocument(
            session: UserSession,
            repository: RepositoryRef,
            document: MarkdownDocument,
            newPath: DocumentPath,
            commitMessage: String,
        ): Result<MarkdownDocument> = unsupported()

        override suspend fun moveMarkdownDocument(
            session: UserSession,
            repository: RepositoryRef,
            document: MarkdownDocument,
            destinationPath: DocumentPath,
            commitMessage: String,
        ): Result<MarkdownDocument> = unsupported()

        override suspend fun moveMarkdownDocuments(
            session: UserSession,
            repository: RepositoryRef,
            moves: List<DocumentMove>,
            commitMessage: String,
        ): Result<List<MovedDocument>> {
            batchMoveRequests += moves
            return Result.success(
                moves.map { move ->
                    MovedDocument(
                        sourcePath = move.sourcePath,
                        destinationPath = move.destinationPath,
                        blobSha = "sha-${move.destinationPath.value}",
                    )
                }
            )
        }

        private fun <T> unsupported(): Result<T> {
            return Result.failure(UnsupportedOperationException("Not used in this test"))
        }
    }
}
