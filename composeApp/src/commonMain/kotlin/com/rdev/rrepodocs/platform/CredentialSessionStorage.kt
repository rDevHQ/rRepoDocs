package com.rdev.rrepodocs.platform

import com.rdev.rrepodocs.domain.model.UserSession

internal const val AccountsCredentialService = "com.rdev.rrepodocs.accounts"
internal const val AccountsCredentialAccount = "saved-github-accounts"

/**
 * Port for a platform credential store. Implementations must throw when the OS store is
 * unavailable so callers can fail closed instead of persisting plaintext.
 */
internal interface SessionCredentialStore {
    fun read(service: String, account: String): String?
    fun write(service: String, account: String, value: String)
    fun delete(service: String, account: String)
}

/**
 * Stores all accounts as a single credential. A legacy plaintext value, for example a
 * java.util.prefs entry from an older desktop build, is migrated once and then cleared.
 */
internal class CredentialBackedSessionStorage(
    private val credentials: SessionCredentialStore,
    private val service: String = AccountsCredentialService,
    private val account: String = AccountsCredentialAccount,
    legacyRaw: String? = null,
    private val clearLegacy: () -> Unit = {},
    private val onPersistFailure: (Throwable) -> Unit = {},
) : SecureSessionStorage {
    private val accounts: MutableList<UserSession>
    private var activeUserId: String?

    init {
        val storedAccounts = credentials.read(service, account)?.let(::decodeStoredAccounts)
        val legacyAccounts = legacyRaw?.let(::decodeLegacyAccounts)
        val initialAccounts = storedAccounts ?: legacyAccounts
        accounts = (initialAccounts?.accounts ?: emptyList()).toMutableList()
        activeUserId = initialAccounts?.activeUserId ?: accounts.firstOrNull()?.userId

        if (storedAccounts == null && legacyAccounts != null) {
            // Throws when the credential store cannot be written, letting the caller fall
            // back to memory without leaving the plaintext value behind.
            writeToStore()
        }
        if (legacyRaw != null) {
            runCatching(clearLegacy)
        }
    }

    override fun load(): UserSession? = accounts.firstOrNull { it.userId == activeUserId }

    override fun save(session: UserSession) {
        accounts.removeAll { it.userId == session.userId }
        accounts.add(session)
        activeUserId = session.userId
        persist()
    }

    override fun loadAccounts(): List<UserSession> = accounts.toList()

    override fun setActiveAccount(userId: String): UserSession? {
        val account = accounts.firstOrNull { it.userId == userId } ?: return null
        activeUserId = userId
        persist()
        return account
    }

    override fun removeAccount(userId: String) {
        accounts.removeAll { it.userId == userId }
        if (activeUserId == userId) activeUserId = accounts.firstOrNull()?.userId
        persist()
    }

    override fun clear() {
        accounts.clear()
        activeUserId = null
        persist()
    }

    private fun persist() {
        runCatching { writeToStore() }.onFailure(onPersistFailure)
    }

    private fun writeToStore() {
        if (accounts.isEmpty()) {
            credentials.delete(service, account)
        } else {
            credentials.write(service, account, encodeStoredAccounts(accounts, activeUserId))
        }
    }
}

/**
 * Creates credential-backed storage and falls back to an in-memory store when the OS
 * credential store cannot be opened. The fallback never writes the token elsewhere.
 */
internal fun createCredentialSessionStorage(
    credentials: () -> SessionCredentialStore,
    legacyRaw: () -> String? = { null },
    clearLegacy: () -> Unit = {},
    onWarning: (String) -> Unit = {},
): SecureSessionStorage {
    val rawLegacy = runCatching(legacyRaw).getOrNull()
    return runCatching {
        CredentialBackedSessionStorage(
            credentials = credentials(),
            legacyRaw = rawLegacy,
            clearLegacy = clearLegacy,
            onPersistFailure = { error ->
                onWarning("Could not persist the GitHub session: ${error.message ?: "unknown error"}")
            },
        )
    }.getOrElse { error ->
        onWarning(
            "OS credential store unavailable (${error.message ?: "unknown error"}). " +
                "GitHub sessions will be kept in memory for this run only; re-authenticate after restart.",
        )
        inMemorySessionStorageFromLegacy(rawLegacy, clearLegacy)
    }
}

/** Builds the fail-closed fallback, seeding it with a legacy session for this run only. */
internal fun inMemorySessionStorageFromLegacy(
    legacyRaw: String?,
    clearLegacy: () -> Unit = {},
): SecureSessionStorage {
    val storage = InMemorySecureSessionStorage()
    decodeLegacyAccounts(legacyRaw)?.let { stored ->
        stored.accounts.forEach(storage::save)
        stored.activeUserId?.let(storage::setActiveAccount)
    }
    runCatching(clearLegacy)
    return storage
}

internal fun decodeLegacyAccounts(raw: String?): StoredAccounts? {
    if (raw == null) return null
    return decodeStoredAccounts(raw)
        ?: decodeUserSession(raw)?.let { session ->
            StoredAccounts(accounts = listOf(session), activeUserId = session.userId)
        }
}
