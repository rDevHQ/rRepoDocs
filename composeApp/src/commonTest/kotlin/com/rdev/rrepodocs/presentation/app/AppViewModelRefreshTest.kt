package com.rdev.rrepodocs.presentation.app

import com.rdev.rrepodocs.domain.model.RepositoryRef
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AppViewModelRefreshTest {
    @Test
    fun refreshKeepsExistingRepositoriesWhileTheRequestIsInFlight() {
        val viewModel = AppViewModel().apply {
            onRepositoriesLoaded(listOf(repo(1, "one")))
            onRepositoriesLoadFailed("Earlier failure")
        }

        viewModel.refreshRepositoryLoad()

        assertEquals(listOf("one"), viewModel.uiState.repositoryOptions.map { it.name })
        assertNull(viewModel.uiState.repositoriesError)
        assertEquals(1, viewModel.uiState.repositoryRefreshNonce)
        assertFalse(viewModel.uiState.repositoriesLoading)
    }

    @Test
    fun failedRefreshKeepsThePreviousListAndShowsTheError() {
        val viewModel = AppViewModel().apply {
            onRepositoriesLoaded(listOf(repo(1, "one"), repo(2, "two")))
        }

        viewModel.refreshRepositoryLoad()
        viewModel.beginRepositoryLoad()
        assertTrue(viewModel.uiState.repositoriesLoading)

        viewModel.onRepositoriesLoadFailed("Rate limit reached")

        assertEquals(listOf("one", "two"), viewModel.uiState.repositoryOptions.map { it.name })
        assertEquals("Rate limit reached", viewModel.uiState.repositoriesError)
        assertFalse(viewModel.uiState.repositoriesLoading)
    }

    @Test
    fun refreshIsIgnoredWhileARepositoryLoadIsRunning() {
        val viewModel = AppViewModel().apply {
            onRepositoriesLoaded(listOf(repo(1, "one")))
            beginRepositoryLoad()
        }

        viewModel.refreshRepositoryLoad()

        assertEquals(0, viewModel.uiState.repositoryRefreshNonce)
        assertTrue(viewModel.uiState.repositoriesLoading)
    }

    @Test
    fun successfulRefreshReplacesTheList() {
        val viewModel = AppViewModel().apply {
            onRepositoriesLoaded(listOf(repo(1, "one")))
        }

        viewModel.refreshRepositoryLoad()
        viewModel.beginRepositoryLoad()
        viewModel.onRepositoriesLoaded(listOf(repo(2, "two"), repo(3, "three")))

        assertEquals(listOf("two", "three"), viewModel.uiState.repositoryOptions.map { it.name })
        assertNull(viewModel.uiState.repositoriesError)
        assertFalse(viewModel.uiState.repositoriesLoading)
    }

    @Test
    fun selectingARepositoryClearsAStaleRefreshSpinner() {
        val viewModel = AppViewModel().apply {
            beginRepositoryLoad()
        }

        viewModel.selectRepository(repo(1, "one"))

        assertFalse(viewModel.uiState.repositoriesLoading)
    }

    @Test
    fun returningToThePickerDoesNotReplayTheLastRefresh() {
        val viewModel = AppViewModel().apply {
            refreshRepositoryLoad()
        }
        assertEquals(1, viewModel.uiState.repositoryRefreshNonce)

        viewModel.openRepositoryPicker()

        assertEquals(0, viewModel.uiState.repositoryRefreshNonce)
    }

    private fun repo(id: Long, name: String) = RepositoryRef(
        id = id,
        name = name,
        fullName = "owner/$name",
        ownerLogin = "owner",
        ownerAvatarUrl = null,
        isPrivate = false,
    )
}
