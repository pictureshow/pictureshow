/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.desktop

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.pictureshow.core.*
import app.pictureshow.core.previews.*
import java.io.File
import java.text.NumberFormat
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Properties
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** SET-24: the preview pictures the server makes, for the administrator who can switch them on. */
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

/** The last count of each server, so there are numbers before a new count is done, and the pace the nights left are worked out from. */
internal class SeekPreviewMemory(private val file: File) {
    private val stored = Properties().apply { runCatching { file.takeIf(File::exists)?.inputStream()?.use(::load) } }
    private fun int(key: String) = stored.getProperty(key)?.toIntOrNull()

    @Synchronized fun progress(server: String, mode: SeekPreviewMode): PreviewProgress? {
        if (stored.getProperty("$server.mode") != mode.name) return null
        return PreviewProgress(int("$server.eligible") ?: return null, int("$server.made") ?: 0, int("$server.exact") ?: 0)
    }

    /** Keeps [progress] and gives the days left at the pace since the kept snapshot. */
    @Synchronized fun record(server: String, mode: SeekPreviewMode, progress: PreviewProgress, nowMs: Long): Int? {
        val done = SeekPreviewPolicy.done(progress, mode)
        val now = PreviewSnapshot(nowMs, done)
        val before = stored.getProperty("$server.snapAt")?.toLongOrNull()?.let { PreviewSnapshot(it, int("$server.snapDone") ?: 0) }
        val beforeMode = SeekPreviewMode.entries.firstOrNull { it.name == stored.getProperty("$server.snapMode") }
        val kept = SeekPreviewPolicy.keptSnapshot(before, beforeMode, mode, now)
        mapOf("mode" to mode.name, "eligible" to progress.eligible, "made" to progress.made, "exact" to progress.exact,
            "snapMode" to mode.name, "snapAt" to kept.epochMs, "snapDone" to kept.done).forEach { (key, value) -> stored.setProperty("$server.$key", "$value") }
        runCatching { atomicPrivateWrite(file, java.io.ByteArrayOutputStream().also { stored.store(it, null) }.toByteArray()) }
        return SeekPreviewPolicy.daysLeft(kept.takeIf { it != now }, now, progress.eligible - done)
    }
}

internal class SeekPreviewModel(private val client: SeekPreviewClient, private val account: Account, private val memory: SeekPreviewMemory, private val scope: CoroutineScope) {
    private val mutable = MutableStateFlow(SeekPreviewUi())
    val state: StateFlow<SeekPreviewUi> = mutable
    private var reading: Job? = null

    /** What the server says, then a count of its videos. A change still being saved isn't read over. */
    fun load() {
        if (mutable.value.saving) return
        reading?.cancel()
        reading = scope.launch { read() }
    }
    fun leave() { reading?.cancel() }

    private suspend fun read() {
        val server = when (val answer = client.load(account)) {
            is ClientResult.Failure -> { mutable.update { it.copy(error = answer.error.message) }; return }
            is ClientResult.Success -> answer.value
        }
        val mode = server.mode
        mutable.update { SeekPreviewUi(server, mode?.let { m -> memory.progress(account.server.id, m) }) }
        val options = server.options ?: return
        if (!server.admin || mode == null || mode == SeekPreviewMode.Off) return
        mutable.update { it.copy(counting = 0 to 0) }
        val counted = client.count(account, server.videoLibraries.filter { it.enabled }.map { it.id }) { done, total -> mutable.update { it.copy(counting = done to total) } }
        when (counted) {
            is ClientResult.Failure -> mutable.update { it.copy(counting = null, error = counted.error.message) }
            is ClientResult.Success -> {
                val progress = SeekPreviewPolicy.progress(counted.value, options, mode)
                val days = memory.record(account.server.id, mode, progress, System.currentTimeMillis())
                mutable.update { it.copy(progress = progress, counting = null, daysLeft = days) }
            }
        }
    }

    /** From Off every video library starts with keyframes (Pictureshow's default). */
    fun turnOn() = write { server -> keyframes(server) ?: server.videoLibraries.filterNot { it.enabled }.firstNotNullOfOrNull { failure(client.setLibrary(account, it.id, true)) } }
    fun setLibrary(id: String, on: Boolean) = write { server -> (if (on && server.mode == SeekPreviewMode.Off) keyframes(server) else null) ?: failure(client.setLibrary(account, id, on)) }
    fun setExact(exact: Boolean) = write { server -> options(server, if (exact) SeekPreviewMode.Exact else SeekPreviewMode.Keyframes) }
    fun everyNight() = write { server -> server.task?.let { failure(client.scheduleNightly(account, it.id)) } }

    private suspend fun keyframes(server: SeekPreviewServer) = options(server, SeekPreviewMode.Keyframes)
    private suspend fun options(server: SeekPreviewServer, wanted: SeekPreviewMode): ClientError? {
        val now = server.options ?: return null
        val next = SeekPreviewPolicy.optionsFor(wanted, now, server.mode ?: return null)
        return if (next == now) null else failure(client.setOptions(account, next))
    }
    private fun failure(answer: ClientResult<Unit>): ClientError? = (answer as? ClientResult.Failure)?.error

    /** Goes on when the viewer leaves the page: half of a change would be worse than all of it. */
    private fun write(action: suspend (SeekPreviewServer) -> ClientError?) {
        val server = mutable.value.server ?: return
        if (mutable.value.saving || !server.admin) return
        reading?.cancel()
        mutable.update { it.copy(saving = true, counting = null, error = null) }
        scope.launch {
            val failed = action(server)
            mutable.update { it.copy(saving = false) }
            reading = scope.launch { read(); if (failed != null) mutable.update { it.copy(error = failed.message) } }
        }
    }
}

private fun number(value: Int) = NumberFormat.getIntegerInstance().format(value)

/** "42% · 6,401 of 15,324 · about 12 nights left", or the running count. */
internal fun seekPreviewProgress(state: SeekPreviewUi): String? {
    state.counting?.let { (done, total) ->
        return if (total == 0) tr("Counting videos…") else tr("Counting videos… {done} of {total}", "done" to number(done), "total" to number(total))
    }
    val mode = state.mode?.takeIf { it != SeekPreviewMode.Off } ?: return null
    val progress = state.progress ?: return null
    val done = SeekPreviewPolicy.done(progress, mode)
    val percent = SeekPreviewPolicy.percent(done, progress.eligible) ?: return tr("No videos to make previews for yet")
    val left = state.daysLeft?.takeIf { done < progress.eligible }?.coerceAtLeast(1)
    return listOfNotNull(tr("{n}%", "n" to percent), tr("{done} of {total}", "done" to number(done), "total" to number(progress.eligible)),
        left?.let { trn(it, "about a night left", "about {n} nights left", "n" to number(it)) }).joinToString(" · ")
}

/** When the server's own task makes them: it runs whether or not Pictureshow is open. */
internal fun seekPreviewSchedule(task: PreviewTask?): String {
    if (task == null) return tr("This server has no preview task.")
    if (task.running) return listOfNotNull(tr("Making previews now"), task.runningPercent?.let { tr("{n}% of tonight's pass", "n" to it.toInt()) }).joinToString(" · ")
    val at = task.dailyAtTicks ?: return if (task.triggerCount == 0) tr("Not scheduled: no previews will be made.") else tr("Runs on the server's own schedule.")
    val minutes = (at / 600_000_000L).toInt()
    val clock = LocalTime.of(minutes / 60 % 24, minutes % 60).format(DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT).withLocale(Words.locale))
    val limit = task.maxRuntimeTicks?.takeIf { it > 0 } ?: return tr("Runs every night at {time}, on the server", "time" to clock)
    val hours = limit / 36_000_000_000L
    return if (hours >= 1) tr("Runs every night at {time}, up to {n} h, on the server", "time" to clock, "n" to hours)
    else tr("Runs every night at {time}, up to {n} min, on the server", "time" to clock, "n" to limit / 600_000_000L)
}

/** Only an administrator sees any of it, and only once the server has said so. */
@Composable
internal fun SeekPreviewSection(state: DesktopState, c: DesktopController) {
    val account = state.account?.takeIf { it.signedIn } ?: return
    val model = remember(account.key) { c.seekPreviews(account) }
    DisposableEffect(model) { model.load(); onDispose(model::leave) }
    val ui by model.state.collectAsState()
    val server = ui.server?.takeIf { it.admin } ?: return
    val mode = ui.mode ?: return
    SettingsSection(tr("Your server")) {
        val facts = if (mode == SeekPreviewMode.Off) "" else listOfNotNull(seekPreviewProgress(ui), seekPreviewSchedule(server.task)).joinToString("\n")
        SettingRow(tr("Seek previews"), facts, fact = true) {
            when {
                mode == SeekPreviewMode.Off -> QuietButton(model::turnOn, Modifier.controlFocus().probe("previews:turn-on"), enabled = !ui.saving) { Text(tr("Turn on")) }
                server.task?.triggerCount == 0 -> QuietButton(model::everyNight, Modifier.controlFocus().probe("previews:schedule"), enabled = !ui.saving) { Text(tr("Run every night")) }
            }
        }
        if (mode != SeekPreviewMode.Off) SettingSwitch(tr("Exact frames"), tr("Redoes previews at the exact frame, a few each night. Slower; current previews stay until each is redone."),
            mode == SeekPreviewMode.Exact, "previews:exact", !ui.saving && server.options?.keyframeOnly != null, model::setExact)
        server.videoLibraries.forEach { library ->
            SettingSwitch(tr("Previews for {library}", "library" to library.name.ifBlank { tr("Library") }), tr("Previews are made on the server for everyone who uses it."), library.enabled, "previews:library:${library.id}", !ui.saving) { model.setLibrary(library.id, it) }
        }
        ui.error?.let { error ->
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                Text(error, Modifier.weight(1f, fill = false).semantics { liveRegion = LiveRegionMode.Polite }, color = MaterialTheme.colorScheme.error)
                TextButton(model::load, Modifier.controlFocus().probe("previews:retry"), enabled = !ui.saving) { Text(tr("Try again")) }
            }
        }
    }
}
