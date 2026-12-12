package com.rdev.rrepodocs.domain.usecase

import com.rdev.rrepodocs.data.repository.DocumentMove
import com.rdev.rrepodocs.data.repository.GitHubRepositoryService
import com.rdev.rrepodocs.data.repository.MovedDocument
import com.rdev.rrepodocs.domain.model.RepositoryRef
import com.rdev.rrepodocs.domain.model.UserSession

class MoveDocumentsUseCase(
    private val repositoryService: GitHubRepositoryService,
) {
    suspend operator fun invoke(
        session: UserSession,
        repository: RepositoryRef,
        moves: List<DocumentMove>,
        commitMessage: String,
    ): Result<List<MovedDocument>> {
        return repositoryService.moveMarkdownDocuments(
            session = session,
            repository = repository,
            moves = moves,
            commitMessage = commitMessage,
        )
    }
}
