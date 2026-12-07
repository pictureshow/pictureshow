package app.pictureshow

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import app.pictureshow.core.TextPersistence
import java.util.UUID
import kotlinx.coroutines.flow.first

class AccountPersistence(
    private val preferences: DataStore<Preferences>,
    /** AUTH-21: custom headers staged at Connect are written with the account that remembers their server. */
    private val headers: ServerHeadersStore? = null
) : TextPersistence {
    override suspend fun read(): String? = preferences.data.first()[ACCOUNTS]

    override suspend fun write(value: String) = persist(value, commitStaged = false)

    override suspend fun writeSignIn(value: String) = persist(value, commitStaged = true)

    private suspend fun persist(value: String, commitStaged: Boolean) {
        val snapshot = kotlinx.serialization.json.Json { ignoreUnknownKeys = true }
            .decodeFromString<app.pictureshow.core.AccountSnapshot>(value)
        val stagedHeaders = if (commitStaged) headers?.stagedFor(snapshot).orEmpty() else emptyMap()
        preferences.edit {
            retainSeerrAccounts(it, snapshot)
            mergeServerHeaders(it, stagedHeaders)
            retainServerHeaders(it, snapshot)
            it[ACCOUNTS] = value
        }
        headers?.committed(snapshot, stagedHeaders.keys)
    }

    private companion object {
        val ACCOUNTS = stringPreferencesKey("accounts_v1")
    }
}

/** Generation happens inside DataStore's serialized transaction, including concurrent first reads. */
class DeviceIdentityStore(private val preferences: DataStore<Preferences>) {
    suspend fun getOrCreate(): String {
        val saved = preferences.edit { values ->
            if (values[DEVICE_ID].isNullOrBlank()) values[DEVICE_ID] = UUID.randomUUID().toString()
        }
        return checkNotNull(saved[DEVICE_ID])
    }

    private companion object {
        val DEVICE_ID = stringPreferencesKey("device_id")
    }
}

/** Profile PINs (AUTH-16): salted hashes and the wait after wrong guesses, never a PIN. */
class ProfileLockPersistence(private val preferences: DataStore<Preferences>) : TextPersistence {
    override suspend fun read(): String? = preferences.data.first()[LOCKS]

    override suspend fun write(value: String) {
        preferences.edit { it[LOCKS] = value }
    }

    private companion object {
        val LOCKS = stringPreferencesKey("profile_locks_v1")
    }
}
