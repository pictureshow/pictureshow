package app.pictureshow

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import app.pictureshow.core.Account
import app.pictureshow.core.AccountSnapshot
import app.pictureshow.core.SignInHeaders
import app.pictureshow.core.TextPersistence
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json

internal val ACCOUNTS_PREF = stringPreferencesKey("accounts_v1")

/** The saved accounts. Their tokens are encrypted ([TokenCipher]); a store from before that is read once and encrypted. */
class AccountPersistence internal constructor(
    private val preferences: DataStore<Preferences>,
    /** AUTH-21: custom headers staged at Connect are written with the account that remembers their server. */
    private val headers: ServerHeadersStore?,
    private val tokens: TokenCipher
) : TextPersistence {
    constructor(preferences: DataStore<Preferences>, headers: ServerHeadersStore? = null) : this(preferences, headers, TokenCipher())

    /** Sign-ins the Keystore couldn't open this time. They're written back as they were, for the next start to try. */
    private val unopened = ConcurrentHashMap<String, String>()

    override suspend fun read(): String? {
        val saved = preferences.data.first()[ACCOUNTS_PREF] ?: return null
        return withContext(Dispatchers.IO) {
            val snapshot = accountsJson.decodeFromString<AccountSnapshot>(saved)
            val opened = snapshot.copy(
                accounts = snapshot.accounts.map(::open),
                retiredDeviceAccounts = snapshot.retiredDeviceAccounts.mapNotNull { old ->
                    tokens.open(old.key, old.accessToken)?.let { old.copy(accessToken = it) }
                }
            )
            if ((snapshot.accounts + snapshot.retiredDeviceAccounts).any {
                    it.accessToken.isNotBlank() &&
                        !TokenCipher.isSealed(it.accessToken)
                }
            ) {
                // Encrypting an older store is worth no failed start: it stays readable as it is.
                val text = accountsJson.encodeToString(seal(opened))
                runCatching { preferences.edit { if (it[ACCOUNTS_PREF] == saved) it[ACCOUNTS_PREF] = text } }
                    .onFailure { if (it is CancellationException) throw it }
            }
            accountsJson.encodeToString(opened)
        }
    }

    private fun open(account: Account): Account {
        val token = tokens.open(account.key, account.accessToken)
        if (token != null) return account.copy(accessToken = token)
        unopened[account.key] = account.accessToken
        return account.copy(accessToken = "", expired = true)
    }

    private fun seal(snapshot: AccountSnapshot) = snapshot.copy(
        accounts = snapshot.accounts.map { account ->
            if (account.accessToken.isNotBlank()) unopened.remove(account.key)
            val kept = unopened[account.key]
            if (kept != null && !account.signedOut) {
                account.copy(accessToken = kept, expired = false)
            } else {
                account.copy(accessToken = tokens.seal(account.key, account.accessToken))
            }
        },
        retiredDeviceAccounts = snapshot.retiredDeviceAccounts.map { it.copy(accessToken = tokens.seal(it.key, it.accessToken)) }
    )

    override suspend fun write(value: String) = persist(value, null)

    override suspend fun writeSignIn(value: String, headers: SignInHeaders?) = persist(value, headers)

    private suspend fun persist(value: String, attempt: SignInHeaders?) {
        val snapshot = accountsJson.decodeFromString<AccountSnapshot>(value)
        val text = withContext(Dispatchers.IO) { accountsJson.encodeToString(seal(snapshot)) }
        val write = { prefs: MutablePreferences ->
            retainSeerrAccounts(prefs, snapshot)
            prefs[ACCOUNTS_PREF] = text
        }
        if (headers == null) {
            check(attempt == null)
            preferences.edit { write(it) }
        } else {
            headers.writeAccounts(snapshot, attempt, write)
        }
    }

    private companion object {
        val accountsJson = Json { ignoreUnknownKeys = true }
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
