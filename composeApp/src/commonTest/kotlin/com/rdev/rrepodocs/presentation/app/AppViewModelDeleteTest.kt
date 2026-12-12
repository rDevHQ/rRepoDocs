package com.rdev.rrepodocs.presentation.app

import com.rdev.rrepodocs.domain.model.DocumentPath
import com.rdev.rrepodocs.domain.model.MarkdownDocument
import com.rdev.rrepodocs.domain.model.RepoTreeNode
import com.rdev.rrepodocs.domain.model.RepoTreeNodeKind
import com.rdev.rrepodocs.domain.model.RepositoryRef
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AppViewModelDeleteTest {
    @Test
    fun requestStagesConfirmationWithoutDeleting() {
        val viewModel = viewModelWithTree()

        viewModel.requestDeleteExplorerPaths(listOf("docs"))

        assertTrue(viewModel.uiState.deleteDialogVisible)
        assertTrue(viewModel.uiState.pendingDeleteTargetIsFolder)
        assertEquals("docs", viewModel.uiState.pendingDeleteTargetLabel)
        assertEquals(listOf("docs/a.md", "docs/b.md"), viewModel.uiState.pendingDeleteFilePaths)
        assertEquals(0, viewModel.uiState.deleteRequestNonce)
        assertTrue(viewModel.uiState.deleteRequestPaths.isEmpty())
    }

    @Test
    fun confirmStartsDeleteAndSuccessClosesDialog() {
        val viewModel = viewModelWithTree()
        viewModel.requestDeleteExplorerPaths(listOf("docs"))

        viewModel.confirmDeleteExplorerPaths()

        assertEquals(listOf("docs/a.md", "docs/b.md"), viewModel.uiState.deleteRequestPaths)
        assertEquals(1, viewModel.uiState.deleteRequestNonce)
        assertTrue(viewModel.uiState.deleteDialogVisible)

        viewModel.beginDeleteRepositoryItems()
        assertTrue(viewModel.uiState.deleteInProgress)

        viewModel.onRepositoryItemsDeleted(listOf("docs/a.md", "docs/b.md"))

        assertFalse(viewModel.uiState.deleteDialogVisible)
        assertFalse(viewModel.uiState.deleteInProgress)
        assertTrue(viewModel.uiState.pendingDeleteFilePaths.isEmpty())
        assertTrue(viewModel.uiState.deleteRequestPaths.isEmpty())
    }

    @Test
    fun cancelClosesDialogWithoutRequestingDelete() {
        val viewModel = viewModelWithTree()
        viewModel.requestDeleteExplorerPaths(listOf("docs"))

        viewModel.dismissDeleteDialog()

        assertFalse(viewModel.uiState.deleteDialogVisible)
        assertTrue(viewModel.uiState.pendingDeleteFilePaths.isEmpty())
        assertEquals(0, viewModel.uiState.deleteRequestNonce)
        assertTrue(viewModel.uiState.deleteRequestPaths.isEmpty())
    }

    @Test
    fun emptyFolderCannotBeConfirmed() {
        val viewModel = viewModelWithTree()
        viewModel.requestDeleteExplorerPaths(listOf("empty"))

        assertTrue(viewModel.uiState.deleteDialogVisible)
        assertTrue(viewModel.uiState.pendingDeleteFilePaths.isEmpty())

        viewModel.confirmDeleteExplorerPaths()

        assertEquals(0, viewModel.uiState.deleteRequestNonce)
        assertTrue(viewModel.uiState.deleteRequestPaths.isEmpty())
        assertNotNull(viewModel.uiState.deleteError)
        assertTrue(viewModel.uiState.deleteDialogVisible)
    }

    @Test
    fun failureKeepsDialogOpenAndAllowsRetry() {
        val viewModel = viewModelWithTree()
        viewModel.requestDeleteExplorerPaths(listOf("docs"))
        viewModel.confirmDeleteExplorerPaths()
        viewModel.beginDeleteRepositoryItems()

        viewModel.onRepositoryItemsDeleteFailed("GitHub denied this operation.")

        assertTrue(viewModel.uiState.deleteDialogVisible)
        assertFalse(viewModel.uiState.deleteInProgress)
        assertEquals("GitHub denied this operation.", viewModel.uiState.deleteError)

        viewModel.confirmDeleteExplorerPaths()

        assertEquals(2, viewModel.uiState.deleteRequestNonce)
        assertNull(viewModel.uiState.deleteError)
        assertTrue(viewModel.uiState.deleteDialogVisible)
    }

    @Test
    fun dirtyActiveDocumentBlocksConfirmation() {
        val viewModel = viewModelWithTree()
        viewModel.onDocumentLoaded(MarkdownDocument(DocumentPath("docs/a.md"), "# A"))
        viewModel.updateDocumentContent("# Changed")
        viewModel.requestDeleteExplorerPaths(listOf("docs"))

        viewModel.confirmDeleteExplorerPaths()

        assertEquals(0, viewModel.uiState.deleteRequestNonce)
        assertEquals(
            "Save or discard current edits before deleting.",
            viewModel.uiState.deleteError,
        )
        assertTrue(viewModel.uiState.deleteDialogVisible)
    }

    @Test
    fun switchingRepositoryClearsStaleDeleteProgress() {
        val viewModel = viewModelWithTree()
        viewModel.requestDeleteExplorerPaths(listOf("docs"))
        viewModel.confirmDeleteExplorerPaths()
        viewModel.beginDeleteRepositoryItems()
        assertTrue(viewModel.uiState.deleteInProgress)

        viewModel.selectRepository(
            RepositoryRef(
                id = 2L,
                name = "other",
                fullName = "octo/other",
                ownerLogin = "octo",
                ownerAvatarUrl = null,
                isPrivate = false,
            )
        )

        assertFalse(viewModel.uiState.deleteInProgress)
        assertFalse(viewModel.uiState.deleteDialogVisible)
    }

    private fun viewModelWithTree(): AppViewModel = AppViewModel().apply {
        onRepoTreeLoaded(
            listOf(
                folder(
                    path = "docs",
                    children = arrayOf(
                        markdownFile("docs/a.md"),
                        markdownFile("docs/b.md"),
                    ),
                ),
                markdownFile("readme.md"),
                folder(path = "empty"),
            )
        )
    }

    private fun folder(path: String, children: Array<RepoTreeNode> = emptyArray()) = RepoTreeNode(
        path = path,
        name = path.substringAfterLast('/'),
        kind = RepoTreeNodeKind.Folder,
        children = children.toList(),
    )

    private fun markdownFile(path: String) = RepoTreeNode(
        path = path,
        name = path.substringAfterLast('/'),
        kind = RepoTreeNodeKind.File,
        isMarkdownFile = true,
    )
}
