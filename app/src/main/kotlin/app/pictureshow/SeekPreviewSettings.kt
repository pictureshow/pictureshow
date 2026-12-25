/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import android.content.Context
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.core.content.edit
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.Text
import app.pictureshow.core.Account
import app.pictureshow.core.AccountStore
import app.pictureshow.core.ClientIdentity
import app.pictureshow.core.ClientResult
import app.pictureshow.core.ErrorKind
import app.pictureshow.core.previews.PreviewProgress
import app.pictureshow.core.previews.PreviewSnapshot
import app.pictureshow.core.previews.SeekPreviewClient
import app.pictureshow.core.previews.SeekPreviewMode
import app.pictureshow.core.previews.SeekPreviewPolicy
import app.pictureshow.core.previews.SeekPreviewServer
import app.pictureshow.core.tr
import app.pictureshow.core.trn
import io.ktor.client.HttpClient
import java.text.NumberFormat
import java.util.Calendar
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** SET-24 state for one signed-in account. */
internal data class SeekPreviewUi(
    val server: SeekPreviewServer? = null,
    val progress: PreviewProgress? = null,
    /** Videos counted so far and the total, while a count runs. */
    val counting: Pair<Int, Int>? = null,
    val daysLeft: Int? = null,
    val saving: Boolean = false,
    val error: String? = null
) {
    val mode: SeekPreviewMode? get() = server?.mode
}

/** The last count per server, so the Settings row has numbers before a new count finishes, and the pace estimate. */
internal class SeekPreviewMemory(context: Context) {
    private val stored = context.applicationContext.getSharedPreferences("seek_previews", Context.MODE_PRIVATE)

    fun progress(server: String, mode: SeekPreviewMode): PreviewProgress? {
        if (stored.getString("$server.mode", null) != mode.name) return null
        val eligible = stored.getInt("$server.eligible", -1).takeIf { it >= 0 } ?: return null
        return PreviewProgress(eligible, stored.getInt("$server.made", 0), stored.getInt("$server.exact", 0))
    }

    /** Saves [progress] and returns the days left at the pace measured since the kept snapshot. */
    fun record(server: String, mode: SeekPreviewMode, progress: PreviewProgress, nowMs: Long): Int? {
        val done = SeekPreviewPolicy.done(progress, mode)
        val now = PreviewSnapshot(nowMs, done)
        val storedMode = stored.getString("$server.snapMode", null)?.let { runCatching { SeekPreviewMode.valueOf(it) }.getOrNull() }
        val snapAt = stored.getLong("$server.snapAt", -1)
        val storedSnapshot = if (snapAt >= 0) PreviewSnapshot(snapAt, stored.getInt("$server.snapDone", 0)) else null
        val kept = SeekPreviewPolicy.keptSnapshot(storedSnapshot, storedMode, mode, now)
        stored.edit {
            putString("$server.mode", mode.name)
            putInt("$server.eligible", progress.eligible)
            putInt("$server.made", progress.made)
            putInt("$server.exact", progress.exact)
            putString("$server.snapMode", mode.name)
            putLong("$server.snapAt", kept.epochMs)
            putInt("$server.snapDone", kept.done)
        }
        return SeekPreviewPolicy.daysLeft(kept.takeIf { it != now }, now, progress.eligible - done)
    }
}

internal class SeekPreviewModel(
    private val client: SeekPreviewClient,
    private val account: Account,
    private val memory: SeekPreviewMemory,
    private val accounts: AccountStore,
    private val scope: CoroutineScope
) {
    private val mutable = MutableStateFlow(SeekPreviewUi())
    val state: StateFlow<SeekPreviewUi> = mutable.asStateFlow()
    private var loadJob: Job? = null
    private var countJob: Job? = null
    private var generation = 0L

    fun load(count: Boolean = false) {
        if (mutable.value.saving) return
        startLoad(count = count, clearError = true)
    }

    private fun startLoad(count: Boolean, clearError: Boolean) {
        val gen = ++generation
        loadJob?.cancel()
        loadJob = scope.launch {
            when (val result = client.load(account)) {
                is ClientResult.Success -> {
                    if (gen != generation) return@launch
                    val server = result.value
                    val remembered = server.mode?.let { memory.progress(account.server.id, it) }
                    mutable.update { current ->
                        val sameTarget = current.server?.mode == server.mode &&
                            current.server?.options?.grid == server.options?.grid &&
                            current.server?.videoLibraries == server.videoLibraries
                        current.copy(
                            server = server,
                            progress = if (sameTarget) current.progress ?: remembered else remembered,
                            daysLeft = if (sameTarget) current.daysLeft else null,
                            error = if (clearError) null else current.error
                        )
                    }
                    if (count && server.admin) count(gen)
                }
                is ClientResult.Failure -> {
                    if (gen != generation) return@launch
                    if (clearError) fail(result)
                }
            }
        }
    }

    fun count() = count(generation)

    private fun count(gen: Long) {
        if (gen != generation) return
        val server = mutable.value.server ?: return
        val options = server.options ?: return
        val mode = server.mode ?: return
        val libraries = server.videoLibraries.filter { it.enabled }.map { it.id }
        countJob?.cancel()
        countJob = scope.launch {
            mutable.update { it.copy(counting = 0 to 0) }
            val result = client.count(account, libraries) { done, total ->
                if (gen == generation) mutable.update { it.copy(counting = done to total) }
            }
            if (gen != generation) return@launch
            when (result) {
                is ClientResult.Success -> {
                    val progress = SeekPreviewPolicy.progress(result.value, options, mode)
                    val days = memory.record(account.server.id, mode, progress, System.currentTimeMillis())
                    mutable.update { it.copy(progress = progress, counting = null, daysLeft = days) }
                }
                is ClientResult.Failure -> {
                    mutable.update { it.copy(counting = null) }
                    fail(result)
                }
            }
        }
    }

    /** From Off: every video library on, with keyframes (Pictureshow's default). */
    fun turnOn() = write {
        val server = it
        server.options?.let { options ->
            val target = SeekPreviewPolicy.optionsFor(SeekPreviewMode.Keyframes, options, SeekPreviewMode.Off)
            if (target != options) client.setOptions(account, target).failure()?.let { failure -> return@write failure }
        }
        server.videoLibraries.filterNot { it.enabled }.forEach { library ->
            client.setLibrary(account, library.id, true).failure()?.let { failure -> return@write failure }
        }
        null
    }

    fun setLibrary(id: String, enabled: Boolean) = write { server ->
        val options = server.options
        if (enabled && server.mode == SeekPreviewMode.Off && options != null) {
            val target = SeekPreviewPolicy.optionsFor(SeekPreviewMode.Keyframes, options, SeekPreviewMode.Off)
            if (target != options) client.setOptions(account, target).failure()?.let { return@write it }
        }
        client.setLibrary(account, id, enabled).failure()
    }

    fun setExact(exact: Boolean) = write { server ->
        val options = server.options ?: return@write null
        val mode = server.mode ?: return@write null
        val target = SeekPreviewPolicy.optionsFor(if (exact) SeekPreviewMode.Exact else SeekPreviewMode.Keyframes, options, mode)
        if (target == options) null else client.setOptions(account, target).failure()
    }

    fun scheduleNightly() = write { server ->
        server.task?.let { client.scheduleNightly(account, it.id).failure() }
    }

    private fun write(action: suspend (SeekPreviewServer) -> ClientResult.Failure?) {
        val current = mutable.value
        val server = current.server ?: return
        if (current.saving || !server.admin) return
        val gen = ++generation
        loadJob?.cancel()
        countJob?.cancel()
        mutable.update { it.copy(saving = true, counting = null, error = null) }
        scope.launch {
            val failure = action(server)
            if (gen != generation) return@launch
            if (failure == null) {
                mutable.update { it.copy(saving = false, progress = null, daysLeft = null) }
                startLoad(count = true, clearError = true)
            } else {
                mutable.update { it.copy(saving = false) }
                fail(failure)
                if (failure.error.kind == ErrorKind.SERVER) startLoad(count = false, clearError = false)
            }
        }
    }

    private fun fail(failure: ClientResult.Failure) {
        if (failure.error.kind == ErrorKind.INVALID_CREDENTIALS) {
            scope.launch { runCatching { accounts.expire(account.key, account.accessToken) } }
        }
        mutable.update { it.copy(error = failure.error.message) }
    }

    private fun <T> ClientResult<T>.failure(): ClientResult.Failure? = this as? ClientResult.Failure
}

/** One model per signed-in account while Settings is open; null until the account and device identity are read. */
@Composable
internal fun rememberSeekPreviewModel(): SeekPreviewModel? {
    // Previews and tests that render Settings without the app's graph get no row.
    val koin = remember { org.koin.mp.KoinPlatform.getKoinOrNull() }
    val accounts = remember(koin) { koin?.getOrNull<AccountStore>() } ?: return null
    val http = remember(koin) { koin?.getOrNull<HttpClient>() } ?: return null
    val identity = remember(koin) { koin?.getOrNull<DeviceIdentityStore>() } ?: return null
    val snapshot by accounts.snapshots.collectAsStateWithLifecycle()
    val account = snapshot.currentAccount?.takeUnless { it.expired || it.signedOut } ?: return null
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var model by remember(account.key) { mutableStateOf<SeekPreviewModel?>(null) }
    LaunchedEffect(account.key) {
        val client = SeekPreviewClient(
            http,
            ClientIdentity(
                deviceDisplayName(context),
                account.deviceId?.takeIf(String::isNotBlank) ?: identity.getOrCreate(),
                BuildConfig.VERSION_NAME
            )
        )
        model = SeekPreviewModel(client, account, SeekPreviewMemory(context), accounts, scope).also { it.load() }
    }
    return model
}

private val counts: NumberFormat get() = NumberFormat.getIntegerInstance()

/** The Settings row's one-line summary: the mode and how far it has got. */
internal fun seekPreviewSummary(state: SeekPreviewUi): String {
    val mode = state.mode ?: return tr("Checking…")
    val progress = state.progress
    return when (mode) {
        SeekPreviewMode.Off -> tr("Off")
        SeekPreviewMode.Keyframes -> listOfNotNull(
            tr("Keyframes"),
            percentOf(progress?.made, progress)?.let { tr("{n}% made", "n" to it) }
        ).joinToString(" · ")
        SeekPreviewMode.Exact -> listOfNotNull(
            tr("Exact frames"),
            percentOf(progress?.exact, progress)?.let { tr("{n}%", "n" to it) }
        ).joinToString(" · ")
    }
}

private fun percentOf(done: Int?, progress: PreviewProgress?): Int? =
    if (done == null || progress == null) null else SeekPreviewPolicy.percent(done, progress.eligible)

/** "42% · 6,401 of 15,324 · about 12 nights left", or the running count. */
internal fun seekPreviewProgressLine(state: SeekPreviewUi): String? {
    state.counting?.let { (done, total) ->
        return if (total ==
            0
        ) {
            tr("Counting videos…")
        } else {
            tr(
                "Counting videos… {done} of {total}",
                "done" to counts.format(done),
                "total" to counts.format(total)
            )
        }
    }
    val mode = state.mode ?: return null
    val progress = state.progress ?: return null
    if (mode == SeekPreviewMode.Off) return null
    val done = SeekPreviewPolicy.done(progress, mode)
    val percent = SeekPreviewPolicy.percent(done, progress.eligible) ?: return tr("No videos to make previews for yet")
    val left = when {
        done >= progress.eligible -> null
        state.daysLeft == null -> null
        state.daysLeft <= 1 -> tr("about a night left")
        else -> trn(state.daysLeft, "about a night left", "about {n} nights left", "n" to counts.format(state.daysLeft))
    }
    return listOfNotNull(
        tr("{n}%", "n" to percent),
        tr("{done} of {total}", "done" to counts.format(done), "total" to counts.format(progress.eligible)),
        left
    ).joinToString(" · ")
}

/** When the server's own task makes previews: it runs whether or not Pictureshow is open. */
internal fun seekPreviewScheduleLine(context: Context, state: SeekPreviewUi): String? {
    val task = state.server?.task ?: return tr("This server has no preview task.")
    if (task.running) {
        return listOfNotNull(
            tr("Making previews now"),
            task.runningPercent?.let { tr("{n}% of tonight's pass", "n" to it.toInt()) }
        ).joinToString(" · ")
    }
    val at = task.dailyAtTicks
    if (at ==
        null
    ) {
        return if (task.triggerCount ==
            0
        ) {
            tr("Not scheduled: no previews will be made.")
        } else {
            tr("Runs on the server's own schedule.")
        }
    }
    val minutes = (at / 600_000_000L).toInt()
    val time = Calendar.getInstance().apply {
        set(Calendar.HOUR_OF_DAY, minutes / 60)
        set(Calendar.MINUTE, minutes % 60)
    }.time
    val clock = android.text.format.DateFormat.getTimeFormat(context).format(time)
    val limit = task.maxRuntimeTicks?.takeIf { it > 0 } ?: return tr("Runs every night at {time}, on the server", "time" to clock)
    val hours = limit / 36_000_000_000L
    return if (hours >= 1) {
        tr("Runs every night at {time}, up to {n} h, on the server", "time" to clock, "n" to hours)
    } else {
        tr("Runs every night at {time}, up to {n} min, on the server", "time" to clock, "n" to limit / 600_000_000L)
    }
}

@Composable
internal fun TvSeekPreviewPanel(model: SeekPreviewModel, onClose: () -> Unit) {
    val state by model.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val first = remember { FocusRequester() }
    LaunchedEffect(model) { model.load(count = true) }
    val server = state.server
    val mode = state.mode
    TvSettingsPanel(
        title = tr("Seek previews"),
        onClose = onClose,
        firstFocus = first,
        contentFocusKey = mode ?: (state.error != null),
        repairLostContentFocus = true,
        contentFocusRequestAllowed = { mode != null || state.error != null }
    ) {
        val status = when {
            mode == null && state.error != null -> tr("Couldn't load seek previews")
            mode == null -> tr("Checking…")
            mode == SeekPreviewMode.Off -> tr("Off")
            mode == SeekPreviewMode.Keyframes -> tr("Keyframes")
            else -> tr("Exact frames")
        }
        TvSettingsSectionHeader(
            status,
            Modifier.testTag("previews:status"),
            supportingText = listOfNotNull(
                seekPreviewProgressLine(state),
                if (mode == null || mode == SeekPreviewMode.Off) null else seekPreviewScheduleLine(context, state)
            )
                .joinToString("\n").ifBlank { null }
        )
        when (mode) {
            null -> if (state.error == null) TvSettingsRowPlaceholder(Modifier.focusRequester(first))
            SeekPreviewMode.Off -> TvSettingsActionRow(
                tr("Turn on"),
                Modifier.focusRequester(first).testTag("previews:turn-on"),
                supportingText = tr("Keyframe previews for every video library. Fast: a library takes a night or a few.")
            ) { model.turnOn() }
            else -> TvSettingsToggleRow(
                tr("Exact frames"),
                mode == SeekPreviewMode.Exact,
                Modifier.focusRequester(first).testTag("previews:exact"),
                supportingText = if (mode == SeekPreviewMode.Exact) {
                    tr("Every preview is the exact moment. Off makes new previews from keyframes again.")
                } else {
                    tr("Redoes previews at the exact frame, a few each night. Slower; current previews stay until each is redone.")
                },
                enabled = server?.options?.keyframeOnly != null
            ) { model.setExact(it) }
        }
        if (server?.task?.triggerCount == 0 && mode != SeekPreviewMode.Off) {
            TvSettingsActionRow(
                tr("Run every night"),
                Modifier.testTag("previews:schedule"),
                supportingText = tr("Runs the server's preview task at 3:00 each night, as Jellyfin does by default.")
            ) { model.scheduleNightly() }
        }
        if (server != null && server.videoLibraries.isNotEmpty()) {
            TvSettingsSectionHeader(tr("Libraries"), supportingText = tr("Previews are made on the server for everyone who uses it."))
            server.videoLibraries.forEach { library ->
                TvSettingsToggleRow(
                    library.name.ifBlank { tr("Library") },
                    library.enabled,
                    Modifier.testTag("previews:library:${library.id}")
                ) { model.setLibrary(library.id, it) }
            }
        }
        if (state.saving) Text(tr("Saving…"), Modifier.padding(16.dp))
        state.error?.let { error ->
            TvSettingsActionRow(
                tr("Retry"),
                Modifier.then(if (mode == null) Modifier.focusRequester(first) else Modifier).testTag("previews:retry"),
                supportingText = error
            ) { model.load(count = true) }
        }
    }
}
