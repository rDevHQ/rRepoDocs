package com.rdev.rrepodocs.platform

import com.github.javakeyring.Keyring
import com.github.javakeyring.PasswordAccessException
import java.util.prefs.Preferences

private const val LegacySessionNode = "com/rdev/rrepodocs/session"
private const val LegacySessionKey = "session_json"

/**
 * Desktop credential store backed by the OS keychain (macOS Keychain, Windows Credential
 * Manager, Linux Secret Service/KWallet).
 */
private class KeyringSessionCredentialStore : SessionCredentialStore {
    override fun read(service: String, account: String): String? {
        return Keyring.create().use { keyring ->
            runCatching { keyring.getPassword(service, account) }
                .getOrElse { error ->
                    if (error is PasswordAccessException) null else throw error
                }
        }
    }

    override fun write(service: String, account: String, value: String) {
        Keyring.create().use { keyring -> keyring.setPassword(service, account, value) }
    }

    override fun delete(service: String, account: String) {
        Keyring.create().use { keyring ->
            runCatching { keyring.deletePassword(service, account) }
                .getOrElse { error ->
                    if (error is PasswordAccessException) Unit else throw error
                }
        }
    }
}

actual fun provideSecureSessionStorage(): SecureSessionStorage {
    fun legacyPreferences() = Preferences.userRoot().node(LegacySessionNode)
    return createCredentialSessionStorage(
        credentials = { KeyringSessionCredentialStore() },
        legacyRaw = { legacyPreferences().get(LegacySessionKey, null) },
        clearLegacy = {
            legacyPreferences().let { preferences ->
                preferences.remove(LegacySessionKey)
                preferences.flush()
            }
        },
        onWarning = { message -> System.err.println("rRepoDocs: $message") },
    )
}
