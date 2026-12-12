package com.rdev.rrepodocs.presentation.app

import com.rdev.rrepodocs.domain.model.DocumentPath
import com.rdev.rrepodocs.domain.model.MarkdownDocument
import com.rdev.rrepodocs.domain.model.RepositoryRef
import com.rdev.rrepodocs.domain.model.UserSession
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AppViewModelMoveTest {
    @Test
    fun batchMoveWithoutMovingTheOpenDocumentKeepsItOpen() {
        val viewModel = workspaceViewModel()
        val initialLoadNonce = viewModel.uiState.repoTreeLoadNonce
        viewModel.beginDocumentMove()

        viewModel.onDocumentsMoved(2)

        assertEquals("notes.md", viewModel.uiState.activeDocument?.path?.value)
        assertEquals("# Note", viewModel.uiState.documentEditState?.currentContent)
        assertEquals("Moved 2 files", viewModel.uiState.saveSuccess)
        assertFalse(viewModel.uiState.moveInProgress)
        assertNull(viewModel.uiState.moveError)
        assertTrue(viewModel.uiState.repoTreeLoadNonce > initialLoadNonce)
    }

    @Test
    fun singleMovedFileUsesSingularStatusText() {
        val viewModel = workspaceViewModel()

        viewModel.onDocumentsMoved(1)

        assertEquals("Moved 1 file", viewModel.uiState.saveSuccess)
    }

    private fun workspaceViewModel(): AppViewModel = AppViewModel().apply {
        onSignedIn(UserSession(userId = "user-1", username = "octocat", accessToken = "token-1"))
        selectRepository(
            RepositoryRef(
                id = 1L,
                name = "docs",
                fullName = "octo/docs",
                ownerLogin = "octo",
                ownerAvatarUrl = null,
                isPrivate = false,
            )
        )
        onDocumentLoaded(MarkdownDocument(DocumentPath("notes.md"), "# Note"))
    }
}
