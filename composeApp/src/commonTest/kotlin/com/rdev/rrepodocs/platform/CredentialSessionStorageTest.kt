package com.rdev.rrepodocs.platform

import com.rdev.rrepodocs.domain.model.UserSession
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CredentialSessionStorageTest {
    @Test
    fun migratesLegacySessionIntoCredentialStoreAndClearsLegacy() {
        val store = FakeCredentialStore()
        var legacyCleared = false
        val first = session(userId = "1", username = "octo-one")

        val storage = CredentialBackedSessionStorage(
            credentials = store,
            legacyRaw = encodeUserSession(first),
            clearLegacy = { legacyCleared = true },
        )

        assertEquals(first, storage.load())
        assertTrue(legacyCleared)
        assertEquals(
            encodeStoredAccounts(listOf(first), first.userId),
            store.read(AccountsCredentialService, AccountsCredentialAccount),
        )
    }

    @Test
    fun prefersTheStoredCredentialOverLegacyPlaintext() {
        val store = FakeCredentialStore()
        val stored = session(userId = "2", username = "octo-two")
        val legacy = session(userId = "1", username = "octo-one")
        store.write(
            AccountsCredentialService,
            AccountsCredentialAccount,
            encodeStoredAccounts(listOf(stored), stored.userId),
        )
        var legacyCleared = false

        val storage = CredentialBackedSessionStorage(
            credentials = store,
            legacyRaw = encodeUserSession(legacy),
            clearLegacy = { legacyCleared = true },
        )

        assertEquals(stored, storage.load())
        assertTrue(legacyCleared)
        assertEquals(
            encodeStoredAccounts(listOf(stored), stored.userId),
            store.read(AccountsCredentialService, AccountsCredentialAccount),
        )
    }

    @Test
    fun writesAccountChangesThroughTheCredentialStore() {
        val store = FakeCredentialStore()
        val storage = CredentialBackedSessionStorage(credentials = store)
        val first = session(userId = "1", username = "octo-one")
        val second = session(userId = "2", username = "octo-two")

        storage.save(first)
        storage.save(second)
        assertEquals(listOf(first, second), storage.loadAccounts())
        assertEquals(second, storage.load())

        assertEquals(first, storage.setActiveAccount(first.userId))
        assertEquals(first, storage.load())
        assertEquals(
            encodeStoredAccounts(listOf(first, second), first.userId),
            store.read(AccountsCredentialService, AccountsCredentialAccount),
        )

        storage.removeAccount(first.userId)
        assertEquals(second, storage.load())
        assertEquals(
            encodeStoredAccounts(listOf(second), second.userId),
            store.read(AccountsCredentialService, AccountsCredentialAccount),
        )

        storage.clear()
        assertNull(storage.load())
        assertNull(store.read(AccountsCredentialService, AccountsCredentialAccount))
    }

    @Test
    fun fallsBackToMemoryWhenTheCredentialStoreCannotBeOpened() {
        val legacy = session(userId = "1", username = "octo-one")
        var legacyCleared = false
        val warnings = mutableListOf<String>()

        val storage = createCredentialSessionStorage(
            credentials = { error("keychain unavailable") },
            legacyRaw = { encodeUserSession(legacy) },
            clearLegacy = { legacyCleared = true },
            onWarning = warnings::add,
        )

        assertEquals(legacy, storage.load())
        assertTrue(legacyCleared)
        assertTrue(warnings.single().contains("in memory"))

        // The fallback keeps the session for this run without writing it anywhere else.
        val second = session(userId = "2", username = "octo-two")
        storage.save(second)
        assertEquals(listOf(legacy, second), storage.loadAccounts())
        assertEquals(second, storage.load())
    }

    @Test
    fun fallsBackToMemoryWhenTheInitialCredentialReadFails() {
        val legacy = session(userId = "1", username = "octo-one")
        val store = FakeCredentialStore(failRead = true)
        var legacyCleared = false
        val warnings = mutableListOf<String>()

        val storage = createCredentialSessionStorage(
            credentials = { store },
            legacyRaw = { encodeUserSession(legacy) },
            clearLegacy = { legacyCleared = true },
            onWarning = warnings::add,
        )

        assertEquals(legacy, storage.load())
        assertTrue(legacyCleared)
        assertTrue(warnings.single().contains("in memory"))
        store.failRead = false
        assertNull(store.read(AccountsCredentialService, AccountsCredentialAccount))
    }

    @Test
    fun keepsSessionInMemoryWhenPersistingFailsAfterStartup() {
        val store = FakeCredentialStore()
        val warnings = mutableListOf<String>()
        val storage = CredentialBackedSessionStorage(
            credentials = store,
            onPersistFailure = { warnings += it.message.orEmpty() },
        )
        store.failWrite = true

        storage.save(session(userId = "1", username = "octo-one"))

        assertEquals("octo-one", storage.load()?.username)
        assertTrue(warnings.isNotEmpty())
    }

    @Test
    fun clearsUndecodableLegacyWithoutCreatingASession() {
        val store = FakeCredentialStore()
        var legacyCleared = false

        val storage = CredentialBackedSessionStorage(
            credentials = store,
            legacyRaw = "not-a-session",
            clearLegacy = { legacyCleared = true },
        )

        assertNull(storage.load())
        assertTrue(legacyCleared)
        assertNull(store.read(AccountsCredentialService, AccountsCredentialAccount))
    }

    @Test
    fun decodesSingleAccountLegacyDocuments() {
        val legacy = session(userId = "1", username = "octo-one")

        assertEquals(
            StoredAccounts(accounts = listOf(legacy), activeUserId = legacy.userId),
            decodeLegacyAccounts(encodeUserSession(legacy)),
        )
    }

    private fun session(userId: String, username: String) = UserSession(
        userId = userId,
        username = username,
        avatarUrl = null,
        accessToken = "token-$userId",
    )
}

private class FakeCredentialStore(
    var failRead: Boolean = false,
    var failWrite: Boolean = false,
    var failDelete: Boolean = false,
) : SessionCredentialStore {
    private val values = mutableMapOf<String, String>()

    override fun read(service: String, account: String): String? {
        if (failRead) error("credential read unavailable")
        return values[key(service, account)]
    }

    override fun write(service: String, account: String, value: String) {
        if (failWrite) error("credential write unavailable")
        values[key(service, account)] = value
    }

    override fun delete(service: String, account: String) {
        if (failDelete) error("credential delete unavailable")
        values.remove(key(service, account))
    }

    private fun key(service: String, account: String) = "$service|$account"
}
