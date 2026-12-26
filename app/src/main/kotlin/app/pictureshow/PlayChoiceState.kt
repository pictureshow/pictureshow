/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import android.content.Context
import android.view.accessibility.CaptioningManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLocale
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import app.pictureshow.core.Account
import app.pictureshow.core.ClientIdentity
import app.pictureshow.core.ClientResult
import app.pictureshow.core.ItemUserData
import app.pictureshow.core.MediaItem
import app.pictureshow.core.PlaybackExtrasClient
import app.pictureshow.core.UserConfigurationClient
import app.pictureshow.core.decimal
import app.pictureshow.core.isMissing
import app.pictureshow.core.mediaBadges
import app.pictureshow.core.playback.MediaSourceInfo
import app.pictureshow.core.playback.MediaStreamType
import app.pictureshow.core.playback.PlayChoice
import app.pictureshow.core.playback.PlayChoices
import app.pictureshow.core.playback.PlayOutcome
import app.pictureshow.core.playback.PlaybackClient
import app.pictureshow.core.playback.PlaybackEngineContext
import app.pictureshow.core.playback.PlaybackEngineRule
import app.pictureshow.core.playback.PlaybackRequest
import app.pictureshow.core.playback.detailMediaFacts
import app.pictureshow.core.playback.trackLanguage
import app.pictureshow.core.tr
import io.ktor.client.HttpClient
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.koin.compose.koinInject

/** Rows a sheet shows without scrolling on the smallest phone and on a TV. */
private const val CHOICE_ROWS_IN_VIEW = 5

internal val PLAY_CHOICE_TYPES = setOf("Movie", "Episode", "Video")

/** One heading of the sheet and its rows; the pair is the row's key and its words. */
internal data class PlayChoiceGroup(val title: String, val tag: String, val rows: List<Pair<String, String>>, val selected: String?)

/** What Play will open on a title's page, and everything it could open instead (PLAY-65). */
internal class PlayChoiceState(
    val current: PlayChoice,
    val sources: List<MediaSourceInfo>,
    /** The chosen version's own place, once read; null leaves the page's. */
    val version: ItemUserData?,
    /** This version's track lists; null until they are prepared, which the line doesn't wait for. */
    menus: PlayerTrackMenus?,
    private val locale: Locale,
    private val onChoose: (PlayChoice) -> Unit
) {
    private val source = sources.first { it.id == current.sourceId }
    val line = PlayChoices.line(current, sources, ::trackLanguage)

    /** The same as the page draws it, each part apart: the version when there is a choice of one, the audio, the subtitles. */
    val parts: List<String> = detailMediaFacts(source, current).let { facts ->
        listOfNotNull(
            if (sources.size > 1) PlayChoices.versionName(source, sources) else null,
            facts.audio?.label,
            facts.subtitle?.label?.let { if (subtitlesOff()) tr("Subtitles off") else it }
        )
    }

    private fun subtitlesOff() = source.mediaStreams.none { it.type == MediaStreamType.Subtitle && it.index == current.subtitleIndex }

    /** The sheet opens once its lists are there, so that it opens whole and at the chosen row. */
    val ready = menus != null
    val groups: List<PlayChoiceGroup> = if (menus == null) emptyList() else groups(menus)

    private fun groups(menus: PlayerTrackMenus) = buildList {
        if (sources.size > 1) {
            add(PlayChoiceGroup(tr("Version"), "version", sources.map { it.id.orEmpty() to versionLabel(it) }, current.sourceId))
        }
        fun rows(menu: PlayerTrackMenu) = menu.choices.map { (index, label) -> index.toString() to label }
        if (menus.audio.choices.size > 1) add(PlayChoiceGroup(tr("Audio"), "audio", rows(menus.audio), current.audioIndex?.toString()))
        if (menus.subtitles.choices.isNotEmpty()) {
            add(PlayChoiceGroup(tr("Subtitles"), "subtitles", rows(menus.subtitles), (current.subtitleIndex ?: -1).toString()))
        }
    }

    /** The list the sheet opens at. */
    val leading get() = groups.firstOrNull { it.tag == "audio" } ?: groups.last()

    /**
     * Where the sheet opens in a list of headings and rows: at the top while the chosen audio is near it, else a couple of
     * rows above that one.
     */
    val opensAt: Int
        get() {
            var index = 0
            groups.forEach { group ->
                val chosen = index + 1 + group.rows.indexOfFirst { it.first == group.selected }.coerceAtLeast(0)
                if (group === leading) return if (chosen > CHOICE_ROWS_IN_VIEW) chosen - 2 else 0
                index += 1 + group.rows.size
            }
            return 0
        }

    /** One pick saves all three as the page shows them, so what the line says is what opens, and which one was picked. */
    fun choose(group: PlayChoiceGroup, key: String) {
        val next = when (group.tag) {
            "version" -> PlayChoices.onVersion(current, source, sources.first { it.id == key }, locale.language)
            "audio" -> PlayChoices.onAudio(current, source, key.toInt())
            else -> PlayChoices.onSubtitle(current, source, key.toInt())
        }
        if (!next.plays(current)) onChoose(next)
    }

    /** The page as the chosen version sees it: its facts, and its own resume point where the server keeps one. */
    fun applied(screen: CatalogDetailState): CatalogDetailState {
        val item = screen.item ?: return screen
        val opening = source.copy(defaultAudioStreamIndex = current.audioIndex, defaultSubtitleStreamIndex = current.subtitleIndex)
        val facts = item.copy(mediaSources = listOf(opening) + (item.mediaSources - source))
        val place = version?.takeUnless { screen.playbackPending }
            ?.let { item.userData.copy(playbackPositionTicks = PlayChoices.position(item.userData, it), playedPercentage = null) }
        return screen.copy(item = if (place == null) facts else facts.copy(userData = place))
    }

    private fun versionLabel(source: MediaSourceInfo): String {
        val name = PlayChoices.versionName(source, sources) ?: tr("Version {n}", "n" to sources.indexOf(source) + 1)
        val size = source.size?.takeIf { it > 0 }?.let { tr("{size} GB", "size" to decimal(it / 1_000_000_000.0, 1, fixed = true)) }
        return (listOf(name) + (mediaBadges(source) - name) + listOfNotNull(size)).joinToString(" · ")
    }
}

/** The lists of every version, so that picking another one shows its tracks at once. Too slow for the main thread on a TV. */
internal suspend fun preparePlayChoiceMenus(
    sources: List<MediaSourceInfo>,
    languages: PlayerTrackLanguages
): Map<String, PlayerTrackMenus> = withContext(Dispatchers.Default) {
    sources.associate {
        it.id.orEmpty() to
            preparePlayerTrackMenus(it.mediaStreams, preferredLanguages = languages.subtitles, audioLanguages = languages.audio)
    }
}

private class PlayChoiceMenus(val sources: List<MediaSourceInfo>, val bySource: Map<String, PlayerTrackMenus>)

/**
 * The state an open sheet shows: the newest whose lists are prepared, so new facts about the title never empty it. Null
 * while there has been none.
 */
@Composable
internal fun rememberReadyChoice(choice: PlayChoiceState): PlayChoiceState? {
    val last = remember { arrayOfNulls<PlayChoiceState>(1) }
    if (choice.ready) last[0] = choice
    return last[0]
}

/**
 * Null while there is nothing to choose, or nothing known yet. The usual pick is worked out the way the player will: the
 * series' last choice for an episode, the system's captions, and with several versions the server's own answer for this device.
 */
@Composable
internal fun rememberPlayChoice(account: Account, screen: CatalogDetailState, catalog: CatalogSession, local: Boolean): PlayChoiceState? {
    val listed = screen.item?.mediaSources.orEmpty()
    val sources = remember(listed) { PlayChoices.choosable(listed) }
    val item = screen.item?.takeIf { it.type in PLAY_CHOICE_TYPES && !it.isMissing && !local && PlayChoices.offered(sources) }
    val http: HttpClient = koinInject()
    val identities: DeviceIdentityStore = koinInject()
    val preferences: PlaybackPreferencesStore = koinInject()
    val store = preferences.choices
    val context = LocalContext.current
    // The words, the numbers and the usual tracks all follow the device's language, also when it changes under an open page.
    val locale = LocalLocale.current.platformLocale
    val scope = rememberCoroutineScope()
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    // A return from the player may have moved this version's place, or the series' last choice.
    var visit by remember { mutableIntStateOf(0) }
    LaunchedEffect(lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            visit++
            awaitCancellation()
        }
    }
    val savedFlow = remember(account.key, item?.id) { store.choice(account, item?.id.orEmpty()).map { SavedChoice(it) } }
    val saved by androidx.compose.runtime.produceState<SavedChoice?>(null, savedFlow) { savedFlow.collect { value = it } }
    var usual by remember(account.key, item?.id, sources, locale) { mutableStateOf<PlayChoice?>(null) }
    var languages by remember(account.key, locale) { mutableStateOf(PlayerTrackLanguages.of(null, null, locale.language)) }
    LaunchedEffect(account.key, item?.id, sources, visit, locale) {
        val shown = item ?: return@LaunchedEffect
        val identity = ClientIdentity(
            deviceDisplayName(context),
            account.deviceId?.takeIf(String::isNotBlank) ?: identities.getOrCreate(),
            BuildConfig.VERSION_NAME
        )
        val offered = shown.copy(mediaSources = sources)
        usualChoice(context, http, identity, account, offered, preferences, locale) { languages = it }?.let { usual = it }
    }
    val chosen = saved?.choice?.let { PlayChoices.resolve(it, sources) }
    val current = when {
        item == null || saved == null -> null
        chosen != null -> {
            // A kind of track the file no longer has goes back to that file's own.
            val file = sources.first { it.id == chosen.sourceId }
            val own = PlayChoices.usual(file, locale.language)
            PlayChoices.of(
                file,
                chosen.audioIndex ?: own.audioIndex,
                chosen.subtitleIndex ?: own.subtitleIndex,
                chosen.versionPicked,
                chosen.audioPicked,
                chosen.subtitlePicked
            )
        }
        else -> usual?.takeIf { pick -> sources.any { it.id == pick.sourceId } }
    }
    var version by remember(item?.id, current?.sourceId) { mutableStateOf<ItemUserData?>(null) }
    LaunchedEffect(item?.id, current?.sourceId, item?.userData, screen.playbackPending, visit) {
        val id = current?.sourceId?.takeIf { it != item?.id } ?: return@LaunchedEffect
        (catalog.call(account) { this.item(account, id) } as? ClientResult.Success)?.value?.let { version = it.userData }
    }
    var prepared by remember(account.key, item?.id, locale) { mutableStateOf<PlayChoiceMenus?>(null) }
    LaunchedEffect(account.key, item?.id, sources, languages, locale) {
        if (item != null) prepared = PlayChoiceMenus(sources, preparePlayChoiceMenus(sources, languages))
    }
    val menus = prepared?.takeIf { it.sources == sources }?.bySource?.get(current?.sourceId)
    val plain by rememberUpdatedState(usual)
    return if (item == null || current == null) {
        null
    } else {
        remember(current, sources, version, menus, locale) {
            PlayChoiceState(current, sources, version, menus, locale) { next ->
                scope.launch { store.save(account, item.id, next.takeUnless { it.plays(plain) }) }
            }
        }
    }
}

/** Told apart from a choice that hasn't been read yet. */
private class SavedChoice(val choice: PlayChoice?)

private suspend fun usualChoice(
    context: Context,
    http: HttpClient,
    identity: ClientIdentity,
    account: Account,
    item: MediaItem,
    store: PlaybackPreferencesStore,
    device: Locale,
    /** The viewer's own languages lead each list, as in the player (PLAY-32). */
    onLanguages: (PlayerTrackLanguages) -> Unit
): PlayChoice? = coroutineScope {
    val captions = (context.getSystemService(Context.CAPTIONING_SERVICE) as? CaptioningManager)?.isEnabled == true
    val configuration = async {
        (UserConfigurationClient(http, identity).configuration(account) as? ClientResult.Success)?.value
    }
    val recent = item.seriesId?.takeIf { it.isNotBlank() && item.type == "Episode" }
        ?.let { series -> async { PlaybackExtrasClient(http, identity).recentlyPlayedEpisodes(account, series) } }
    val captionLanguage = if (captions) captionSubtitleLanguage(true, configuration.await(), device.toLanguageTag()) else null
    val source = if (item.mediaSources.size > 1) {
        opensWith(context, http, identity, account, item, store) ?: item.mediaSources.first()
    } else {
        item.mediaSources.first()
    }
    val usual = PlayChoices.usual(source, device.language)
    val carried = recent?.let {
        seriesTrackCarry(item.id, it, configuration, source, usual.audioIndex ?: -1, usual.subtitleIndex ?: -1, log = {})
    }
    val subtitle = carried?.subtitleIndex ?: usual.subtitleIndex
    // The player's order: a carried choice first, then the system's captions where the server left subtitles empty (PLAY-10).
    val filled = captionLanguage?.takeIf { subtitle == null || subtitle == -1 }
        ?.takeIf { carried?.subtitleIndex == null || carried.subtitleComputed }
        ?.let { captionSubtitleIndex(source, it) }
    configuration.await()?.let {
        onLanguages(
            PlayerTrackLanguages.of(
                it.subtitleLanguage.takeIf(String::isNotBlank),
                it.audioLanguage.takeIf(String::isNotBlank),
                device.language
            )
        )
    }
    PlayChoices.of(source, carried?.audioIndex ?: usual.audioIndex, filled ?: subtitle)
}

/** With several versions the server picks by what this device can play, so it is asked, as Play itself will ask. */
internal suspend fun opensWith(
    context: Context,
    http: HttpClient,
    identity: ClientIdentity,
    account: Account,
    item: MediaItem,
    store: PlaybackPreferencesStore
): MediaSourceInfo? = try {
    val network = playbackNetwork(context, account.server.url)
    val settings = store.read()
    val capabilities = DeviceCapabilityProbe(context, settings.deviceSettings(network)).use { it.capture().capabilities }
    val engine = PlaybackEngineRule.first(PlaybackEngineContext(settings.tuning.engine, MpvAvailability.available))
    val answer = PlaybackClient(http, identity).prepare(account, item.id, capabilities, PlaybackRequest(engine = engine, hdr10Base = true))
    val opened = ((answer as? ClientResult.Success)?.value as? PlayOutcome.Play)?.decision?.mediaSourceId
    item.mediaSources.firstOrNull { it.id == opened }
} catch (cancelled: CancellationException) {
    throw cancelled
} catch (_: Exception) {
    null
}
