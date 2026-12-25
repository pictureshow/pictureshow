/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.pictureshow.core.Account
import app.pictureshow.core.AccountStore
import app.pictureshow.core.ClientResult
import app.pictureshow.core.ErrorKind
import app.pictureshow.core.UserConfiguration
import app.pictureshow.core.UserConfigurationService
import app.pictureshow.core.Words
import app.pictureshow.core.tr
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal data class PlaybackSettingsState(
    val local: PlaybackPreferences = PlaybackPreferences(),
    val configuration: UserConfiguration? = null,
    val loading: Boolean = true,
    val saving: Boolean = false,
    val error: String? = null
)

internal class PlaybackSettingsViewModel(
    private val account: Account,
    private val preferences: PlaybackPreferencesStore,
    private val service: UserConfigurationService,
    private val accounts: AccountStore
) : ViewModel() {
    private val mutable = MutableStateFlow(PlaybackSettingsState())
    val state = mutable.asStateFlow()

    init {
        viewModelScope.launch {
            try {
                preferences.values.collect { value -> mutable.update { it.copy(local = value) } }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                mutable.update { it.copy(error = tr("Could not read playback settings. Try again.")) }
            }
        }
        reload()
    }

    fun reload() {
        if (mutable.value.saving) return
        mutable.update { it.copy(loading = true, error = null) }
        viewModelScope.launch {
            when (val result = ServerSettings.read(service, account)) {
                is ClientResult.Success -> mutable.update { it.copy(configuration = result.value, loading = false) }

                is ClientResult.Failure -> {
                    if (result.error.kind == ErrorKind.INVALID_CREDENTIALS) accounts.expire(account.key, account.accessToken)
                    mutable.update { it.copy(loading = false, error = result.error.message) }
                }
            }
        }
    }

    fun local(change: (PlaybackPreferences) -> PlaybackPreferences) {
        viewModelScope.launch {
            try {
                withContext(NonCancellable) { preferences.update(change) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                mutable.update { it.copy(error = tr("Could not save playback settings. Try again.")) }
            }
        }
    }

    fun server(name: String, value: String) = server { it.withPreference(name, value) }

    fun server(name: String, value: Boolean) = server { it.withPreference(name, value) }

    private fun server(change: (UserConfiguration) -> UserConfiguration) {
        val current = mutable.value
        if (current.saving || current.loading) return
        if (current.configuration == null) return
        mutable.update { it.copy(saving = true, error = null) }
        viewModelScope.launch {
            // Leaving the page doesn't take back what was picked on it.
            when (val result = ServerSettings.change(service, account, change)) {
                is ClientResult.Success -> mutable.update { it.copy(configuration = result.value, saving = false) }

                is ClientResult.Failure -> {
                    if (result.error.kind == ErrorKind.INVALID_CREDENTIALS) accounts.expire(account.key, account.accessToken)
                    mutable.update { it.copy(saving = false, error = result.error.message) }
                }
            }
        }
    }
}

internal val preferenceLanguages = listOf("", "eng", "spa", "fra", "deu", "jpn", "zho", "kor", "por", "ita", "rus", "ara", "hin")
internal fun preferenceLanguageOption(saved: String?): String =
    app.pictureshow.core.playback.StreamDefaults.languagePreferenceOption(saved, preferenceLanguages)

internal fun preferenceLanguageChoices(current: String): List<String> =
    if (current in preferenceLanguages) preferenceLanguages else preferenceLanguages + current

// Not shown: the server's names for them.
internal val subtitleModes = listOf("Default", "Always", "OnlyForced", "None", "Smart")
internal fun <T> nextSetting(values: List<T>, current: T): T = values[(values.indexOf(current) + 1).mod(values.size)]
internal fun preferenceLanguageLabel(value: String): String {
    if (value.isBlank()) return tr("No preference")
    val shownIn = java.util.Locale.forLanguageTag(if (Words.isTest) Words.ENGLISH else Words.language)
    return app.pictureshow.core.playback.trackLanguage(value, shownIn)?.let(Words::given) ?: value
}

/**
 * [server] is the server's display name (SHELL-01), null when it has none worth showing; [address] and [version] only
 * show in the "About this server" row, the one place a viewer sees the address (AUTH-20).
 */
internal data class SettingsAccount(val user: String, val server: String?, val address: String = "", val version: String = "")
