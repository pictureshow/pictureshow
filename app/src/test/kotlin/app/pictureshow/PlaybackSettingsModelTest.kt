@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package app.pictureshow

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.lifecycle.ViewModelStore
import app.pictureshow.core.Account
import app.pictureshow.core.AccountStore
import app.pictureshow.core.ClientError
import app.pictureshow.core.ClientResult
import app.pictureshow.core.ErrorKind
import app.pictureshow.core.Server
import app.pictureshow.core.TextPersistence
import app.pictureshow.core.User
import app.pictureshow.core.UserConfiguration
import app.pictureshow.core.UserConfigurationService
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Rule

class PlaybackSettingsModelTest {
    @get:Rule
    val timeLimit = PerTestTimeLimit(180)

    @Test
    fun serverChangesAreSerializedPreserveOtherPreferencesAndFailuresLeaveLastSavedValues() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val directory = Files.createTempDirectory("settings-model").toFile()
        val diskScope = CoroutineScope(coroutineContext + SupervisorJob())
        val preferences = PreferenceDataStoreFactory.create(scope = diskScope, produceFile = {
            directory.resolve("settings.preferences_pb")
        })
        val owner = ViewModelStore()
        try {
            val account = Account(Server("s", "Test", "https://media.example.test", "12.0.0"), User("u", "Sam"), "fake")
            val accounts = AccountStore(object : TextPersistence {
                override suspend fun read(): String? = null
                override suspend fun write(value: String) = Unit
            })
            accounts.remember(account)
            val initial =
                UserConfiguration(
                    Json.parseToJsonElement(
                        """{"AudioLanguagePreference":"eng","SubtitleLanguagePreference":"eng","SubtitleMode":"Always","Other":{"keep":true}}"""
                    ).jsonObject
                )
            val writes = mutableListOf<UserConfiguration>()
            var gate = CompletableDeferred<Unit>()
            var saved = 0
            var reject = false
            var kept = initial
            val service = object : UserConfigurationService {
                override suspend fun configuration(account: Account) = ClientResult.Success(kept)
                override suspend fun saveConfiguration(account: Account, configuration: UserConfiguration): ClientResult<Unit> {
                    writes += configuration
                    gate.await()
                    saved++
                    if (reject) return ClientResult.Failure(ClientError(ErrorKind.SERVER, "Try again"))
                    kept = configuration
                    return ClientResult.Success(Unit)
                }
            }
            val vm = PlaybackSettingsViewModel(account, PlaybackPreferencesStore(preferences), service, accounts)
            owner.put("settings", vm)
            runCurrent()
            vm.server("AudioLanguagePreference", "jpn")
            runCurrent()
            vm.server("SubtitleMode", "None") // Controls are disabled while the first whole-object write is pending.
            assertEquals(1, writes.size)
            assertEquals("eng", vm.state.value.configuration!!.audioLanguage)
            gate.complete(Unit)
            runCurrent()
            assertEquals("jpn", vm.state.value.configuration!!.audioLanguage)
            vm.server("SubtitleMode", "None")
            runCurrent()
            assertEquals("jpn", writes.last().audioLanguage)
            assertEquals("eng", writes.last().subtitleLanguage)
            assertEquals(initial.fields["Other"], writes.last().fields["Other"])
            reject = true
            vm.server("SubtitleLanguagePreference", "fra")
            runCurrent()
            assertEquals("eng", vm.state.value.configuration!!.subtitleLanguage)
            assertNotNull(vm.state.value.error)
            assertFalse(vm.state.value.saving)
            vm.local { it.copy(passthrough = false, bitrateMbps = 40) }
            advanceUntilIdle()
            assertEquals(40_000_000, vm.state.value.local.deviceSettings().maxStreamingBitrate)
            assertFalse(vm.state.value.local.deviceSettings().passthroughEnabled)
            // Picked, and the page left while the server is still answering: it's saved all the same.
            gate = CompletableDeferred()
            val before = saved
            vm.server("AudioLanguagePreference", "deu")
            runCurrent()
            owner.clear()
            gate.complete(Unit)
            runCurrent()
            assertEquals(before + 1, saved)
        } finally {
            owner.clear()
            diskScope.cancel()
            diskScope.coroutineContext[kotlinx.coroutines.Job]!!.join()
            directory.deleteRecursively()
            Dispatchers.resetMain()
        }
    }

    /** The server as it is: the whole document is replaced by whichever write reaches it last. */
    private class SlowServer(initial: String) : UserConfigurationService {
        var kept = UserConfiguration(Json.parseToJsonElement(initial).jsonObject)
        var hold: CompletableDeferred<Unit>? = null
        override suspend fun configuration(account: Account) = ClientResult.Success(kept)
        override suspend fun saveConfiguration(account: Account, configuration: UserConfiguration): ClientResult<Unit> {
            hold?.also { hold = null }?.await()
            kept = configuration
            return ClientResult.Success(Unit)
        }
    }

    @Test
    fun aSettingPickedOnAPageThatWasLeftSurvivesOnePickedOnTheNext() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val directory = Files.createTempDirectory("settings-pages").toFile()
        val diskScope = CoroutineScope(coroutineContext + SupervisorJob())
        val preferences = PlaybackPreferencesStore(
            PreferenceDataStoreFactory.create(scope = diskScope, produceFile = { directory.resolve("settings.preferences_pb") })
        )
        val first = ViewModelStore()
        val second = ViewModelStore()
        try {
            val account = Account(Server("s", "Test", "https://media.example.test", "12.0.0"), User("pages", "Sam"), "fake")
            val accounts = AccountStore(object : TextPersistence {
                override suspend fun read(): String? = null
                override suspend fun write(value: String) = Unit
            })
            val server = SlowServer("""{"AudioLanguagePreference":"eng","SubtitleLanguagePreference":"eng"}""")
            val answer = CompletableDeferred<Unit>()
            server.hold = answer
            val left = PlaybackSettingsViewModel(account, preferences, server, accounts)
            first.put("settings", left)
            runCurrent()
            left.server("AudioLanguagePreference", "jpn")
            runCurrent()
            first.clear()
            val next = PlaybackSettingsViewModel(account, preferences, server, accounts)
            second.put("settings", next)
            runCurrent()
            next.server("SubtitleLanguagePreference", "fra")
            runCurrent()
            answer.complete(Unit)
            runCurrent()
            assertEquals("jpn", next.state.value.configuration!!.audioLanguage, "The next page shows what was saved")
            next.server("SubtitleLanguagePreference", "fra")
            runCurrent()
            assertEquals("jpn", server.kept.audioLanguage)
            assertEquals("fra", server.kept.subtitleLanguage)
            // Changed elsewhere, in the web client, while this page is open.
            server.kept = server.kept.withPreference("AudioLanguagePreference", "deu")
            next.server("SubtitleLanguagePreference", "spa")
            runCurrent()
            assertEquals("deu", server.kept.audioLanguage)
            assertEquals("deu", next.state.value.configuration!!.audioLanguage)
        } finally {
            first.clear()
            second.clear()
            diskScope.cancel()
            diskScope.coroutineContext[kotlinx.coroutines.Job]!!.join()
            directory.deleteRecursively()
            Dispatchers.resetMain()
        }
    }
}
