package com.rdev.rrepodocs.platform

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey

private const val SessionPrefsFile = "rrepodocs.session.secure"
private const val SessionKey = "session_json"
private const val LogTag = "SecureSessionStorage"

internal object AndroidAppContextRegistry {
    var context: Context? = null
}

fun registerAndroidAppContext(context: Context) {
    AndroidAppContextRegistry.context = context.applicationContext
}

internal fun getRegisteredAndroidAppContext(): Context? {
    return AndroidAppContextRegistry.context
}

/**
 * Keeps the encoded accounts under the legacy [SessionKey] so sessions written by older
 * builds to the encrypted preferences file keep working.
 */
private class EncryptedPreferencesCredentialStore(
    private val preferences: SharedPreferences,
) : SessionCredentialStore {
    override fun read(service: String, account: String): String? {
        return preferences.getString(SessionKey, null)
    }

    override fun write(service: String, account: String, value: String) {
        check(preferences.edit().putString(SessionKey, value).commit()) {
            "Could not write the encrypted GitHub session"
        }
    }

    override fun delete(service: String, account: String) {
        check(preferences.edit().remove(SessionKey).commit()) {
            "Could not remove the encrypted GitHub session"
        }
    }

    companion object {
        fun create(context: Context): EncryptedPreferencesCredentialStore {
            val masterKey = MasterKey.Builder(context)
                .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
                .build()
            val preferences = EncryptedSharedPreferences.create(
                context,
                SessionPrefsFile,
                masterKey,
                EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
            )
            return EncryptedPreferencesCredentialStore(preferences)
        }
    }
}

actual fun provideSecureSessionStorage(): SecureSessionStorage {
    val context = getRegisteredAndroidAppContext() ?: return InMemorySecureSessionStorage()
    return runCatching {
        CredentialBackedSessionStorage(
            credentials = EncryptedPreferencesCredentialStore.create(context),
            onPersistFailure = { error ->
                Log.w(LogTag, "Could not persist the GitHub session", error)
            },
        )
    }.getOrElse { error ->
        Log.w(
            LogTag,
            "Encrypted session storage unavailable; GitHub sessions will be kept in memory " +
                "for this run only. Re-authenticate after restart.",
            error,
        )
        // Older builds could have written the token unencrypted to the same preferences
        // file. Reuse a readable legacy value for this process only, then remove it. An
        // encrypted file is not readable through plain SharedPreferences, so leave it alone.
        val legacyPreferences = context.getSharedPreferences(SessionPrefsFile, Context.MODE_PRIVATE)
        val legacyRaw = runCatching { legacyPreferences.getString(SessionKey, null) }.getOrNull()
        if (decodeLegacyAccounts(legacyRaw) != null) {
            inMemorySessionStorageFromLegacy(legacyRaw) {
                legacyPreferences.edit().remove(SessionKey).commit()
            }
        } else {
            InMemorySecureSessionStorage()
        }
    }
}
