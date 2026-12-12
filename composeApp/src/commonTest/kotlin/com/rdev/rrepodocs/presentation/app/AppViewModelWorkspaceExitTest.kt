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

class AppViewModelWorkspaceExitTest {
    @Test
    fun cleanBackLeavesWorkspaceWithoutDialog() {
        val viewModel = workspaceViewModel()

        val exit = viewModel.requestWorkspaceExit(PendingWorkspaceExit(WorkspaceExitReason.BackToRepositories))

        assertEquals(WorkspaceExitReason.BackToRepositories, exit?.reason)
        assertNull(viewModel.uiState.pendingExit)
        assertEquals(AppMode.RepositorySelection, viewModel.uiState.mode)
        assertNull(viewModel.uiState.documentEditState)
    }

    @Test
    fun dirtyBackStagesGuardAndKeepsEdits() {
        val viewModel = workspaceViewModel()
        viewModel.updateDocumentContent("# Changed")

        val exit = viewModel.requestWorkspaceExit(PendingWorkspaceExit(WorkspaceExitReason.BackToRepositories))

        assertNull(exit)
        assertEquals(WorkspaceExitReason.BackToRepositories, viewModel.uiState.pendingExit?.reason)
        assertEquals(AppMode.Workspace, viewModel.uiState.mode)
        assertEquals("# Changed", viewModel.uiState.documentEditState?.currentContent)
    }

    @Test
    fun cancelGuardKeepsWorkspaceAndEdits() {
        val viewModel = workspaceViewModel()
        viewModel.updateDocumentContent("# Changed")
        viewModel.requestWorkspaceExit(PendingWorkspaceExit(WorkspaceExitReason.BackToRepositories))

        viewModel.cancelPendingWorkspaceExit()

        assertNull(viewModel.uiState.pendingExit)
        assertEquals(AppMode.Workspace, viewModel.uiState.mode)
        assertTrue(viewModel.uiState.documentEditState?.isDirty == true)
    }

    @Test
    fun confirmGuardDiscardsEditsAndRunsBack() {
        val viewModel = workspaceViewModel()
        viewModel.updateDocumentContent("# Changed")
        viewModel.requestWorkspaceExit(PendingWorkspaceExit(WorkspaceExitReason.BackToRepositories))

        val exit = viewModel.confirmPendingWorkspaceExit()

        assertEquals(WorkspaceExitReason.BackToRepositories, exit?.reason)
        assertNull(viewModel.uiState.pendingExit)
        assertEquals(AppMode.RepositorySelection, viewModel.uiState.mode)
        assertNull(viewModel.uiState.documentEditState)
    }

    @Test
    fun dirtyAccountAndSignOutExitsAreGuarded() {
        val exits = listOf(
            PendingWorkspaceExit(WorkspaceExitReason.SwitchAccount, accountUserId = "user-2"),
            PendingWorkspaceExit(WorkspaceExitReason.AddAccount),
            PendingWorkspaceExit(WorkspaceExitReason.SignOut),
        )

        exits.forEach { requestedExit ->
            val viewModel = workspaceViewModel()
            viewModel.updateDocumentContent("# Changed")

            val immediateExit = viewModel.requestWorkspaceExit(requestedExit)

            assertNull(immediateExit)
            assertEquals(requestedExit, viewModel.uiState.pendingExit)
            assertEquals(AppMode.Workspace, viewModel.uiState.mode)
            assertEquals("user-1", viewModel.uiState.session?.userId)
        }
    }

    @Test
    fun confirmGuardRunsRequestedAccountExit() {
        val viewModel = workspaceViewModel()
        viewModel.updateDocumentContent("# Changed")
        val requested = PendingWorkspaceExit(WorkspaceExitReason.SwitchAccount, accountUserId = "user-2")
        viewModel.requestWorkspaceExit(requested)

        val exit = viewModel.confirmPendingWorkspaceExit()

        assertEquals(requested, exit)
        assertEquals(AppMode.Workspace, viewModel.uiState.mode)
        assertTrue(viewModel.uiState.documentEditState?.isDirty == true)
    }

    @Test
    fun cleanSignOutStillSignsOutImmediately() {
        val viewModel = workspaceViewModel()

        val exit = viewModel.requestWorkspaceExit(PendingWorkspaceExit(WorkspaceExitReason.SignOut))

        assertEquals(WorkspaceExitReason.SignOut, exit?.reason)
        assertNull(viewModel.uiState.pendingExit)
        assertEquals(AppMode.SignedOut, viewModel.uiState.mode)
        assertNull(viewModel.uiState.session)
    }

    @Test
    fun dirtyLocalFolderSelectionIsGuarded() {
        val viewModel = workspaceViewModel()
        viewModel.updateDocumentContent("# Changed")
        val target = localRepository()

        val immediateExit = viewModel.requestWorkspaceExit(
            PendingWorkspaceExit(WorkspaceExitReason.SelectRepository, repository = target)
        )

        assertNull(immediateExit)
        assertEquals(target, viewModel.uiState.pendingExit?.repository)
        assertEquals(AppMode.Workspace, viewModel.uiState.mode)

        val confirmed = viewModel.confirmPendingWorkspaceExit()

        assertEquals(target, confirmed?.repository)
        assertEquals(target, viewModel.uiState.selectedRepository)
        assertEquals(AppMode.Workspace, viewModel.uiState.mode)
        assertNull(viewModel.uiState.documentEditState)
    }

    @Test
    fun cleanLocalFolderSelectionRunsImmediately() {
        val viewModel = workspaceViewModel()
        val target = localRepository()

        val exit = viewModel.requestWorkspaceExit(
            PendingWorkspaceExit(WorkspaceExitReason.SelectRepository, repository = target)
        )

        assertEquals(target, exit?.repository)
        assertEquals(target, viewModel.uiState.selectedRepository)
        assertEquals(AppMode.Workspace, viewModel.uiState.mode)
        assertNull(viewModel.uiState.pendingExit)
    }

    @Test
    fun cleanSwitchAccountDefersToCaller() {
        val viewModel = workspaceViewModel()
        val requested = PendingWorkspaceExit(WorkspaceExitReason.SwitchAccount, accountUserId = "user-2")

        val exit = viewModel.requestWorkspaceExit(requested)

        assertEquals(requested, exit)
        assertNull(viewModel.uiState.pendingExit)
        assertFalse(viewModel.uiState.mode == AppMode.SignedOut)
    }

    private fun localRepository() = RepositoryRef(
        id = 2L,
        name = "notes",
        fullName = "/tmp/notes",
        ownerLogin = "Local folder",
        ownerAvatarUrl = null,
        isPrivate = true,
    )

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
