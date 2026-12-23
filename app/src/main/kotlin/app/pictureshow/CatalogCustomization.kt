/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package app.pictureshow

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Snackbar
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat
import app.pictureshow.core.Account
import app.pictureshow.core.CatalogService
import app.pictureshow.core.ClientResult
import app.pictureshow.core.FilterLanguage
import app.pictureshow.core.GridSorts
import app.pictureshow.core.HomePin
import app.pictureshow.core.HomePinKind
import app.pictureshow.core.HomePreferences
import app.pictureshow.core.ItemPage
import app.pictureshow.core.LanguageFacet
import app.pictureshow.core.LibraryFacets
import app.pictureshow.core.LibraryFilters
import app.pictureshow.core.LibraryLanguages
import app.pictureshow.core.MediaItem
import app.pictureshow.core.OPTIONAL_HOME_ROWS
import app.pictureshow.core.OPTIONAL_HOME_ROW_KEYS
import app.pictureshow.core.SeriesStatus
import app.pictureshow.core.VideoResolution
import app.pictureshow.core.editableHomeKeys
import app.pictureshow.core.filterLanguages
import app.pictureshow.core.homeEditorPinLabel
import app.pictureshow.core.homePinPickerSupport
import app.pictureshow.core.homeSavePresentation
import app.pictureshow.core.imageUrl
import app.pictureshow.core.isHomeRowVisible
import app.pictureshow.core.moveHomeRow
import app.pictureshow.core.namedPickerChoices
import app.pictureshow.core.namedPickerFocusTarget
import app.pictureshow.core.nextUpSeriesHint
import app.pictureshow.core.offerRestoreAllSeries
import app.pictureshow.core.resetHomeLayout
import app.pictureshow.core.summary
import app.pictureshow.core.toggleHomeRowVisibility
import app.pictureshow.core.withWatchState
import coil3.compose.AsyncImage
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch

/** Shared TV settings shell; touch uses a native app bar and a centred, bounded editor. */
@Composable
private fun CatalogEditor(
    title: String,
    close: () -> Unit,
    first: FocusRequester,
    list: LazyListState = rememberLazyListState(),
    footer: (@Composable () -> Unit)? = null,
    status: (@Composable () -> Unit)? = null,
    search: (@Composable () -> Unit)? = null,
    content: LazyListScope.() -> Unit
) {
    val tv = usesTvInterface(LocalContext.current)
    MaterialTheme(
        colorScheme = if (tv) darkColorScheme(background = CatalogBackground, surface = CatalogBackground) else MaterialTheme.colorScheme
    ) {
        CompositionLocalProvider(androidx.compose.material3.LocalContentColor provides MaterialTheme.colorScheme.onSurface) {
            if (tv) {
                TvSettingsPanel(
                    title,
                    close,
                    first,
                    scrollContent = false,
                    footer = footer,
                    lazyState = list,
                    preview = status,
                    footerDivider = footer != null
                ) {
                    LazyColumn(
                        state = list,
                        modifier = Modifier.fillMaxSize().testTag("catalog:editor"),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 2.dp),
                        verticalArrangement = Arrangement.spacedBy(0.dp),
                        content = content
                    )
                }
            } else {
                Dialog(
                    onDismissRequest = close,
                    properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)
                ) {
                    val density = LocalDensity.current
                    var noticeHeight by remember { mutableStateOf(0.dp) }
                    val window = (LocalView.current.parent as? DialogWindowProvider)?.window
                    val light = MaterialTheme.colorScheme.background.luminance() > 0.5f
                    SideEffect {
                        // The page is the whole screen, bars included, so the clock is drawn to read on it.
                        window?.let { WindowCompat.getInsetsController(it, it.decorView) }?.run {
                            isAppearanceLightStatusBars = light
                            isAppearanceLightNavigationBars = light
                        }
                    }
                    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                        Box(Modifier.fillMaxSize().safeDrawingPadding().imePadding()) {
                            Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
                                TopAppBar(modifier = Modifier.widthIn(max = 640.dp), windowInsets = WindowInsets(0, 0, 0, 0), title = {
                                    Text(title)
                                }, navigationIcon = {
                                    IconButton(onClick = close, modifier = Modifier.testTag("catalog:back")) {
                                        Icon(touchActionIcon("back"), "Back")
                                    }
                                })
                                search?.let {
                                    Box(Modifier.widthIn(max = 640.dp).fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) { it() }
                                }
                                LazyColumn(
                                    state = list,
                                    modifier = Modifier.weight(1f).widthIn(max = 640.dp).fillMaxWidth().testTag("catalog:editor"),
                                    contentPadding = PaddingValues(top = 8.dp, bottom = if (status != null) noticeHeight + 16.dp else 8.dp),
                                    verticalArrangement = Arrangement.spacedBy(4.dp),
                                    content = content
                                )
                                footer?.let {
                                    Box(Modifier.widthIn(max = 640.dp).fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
                                        it()
                                    }
                                }
                            }
                            status?.let {
                                Box(
                                    Modifier.align(Alignment.BottomCenter).widthIn(max = 640.dp).fillMaxWidth().onSizeChanged {
                                        noticeHeight =
                                            with(density) { it.height.toDp() }
                                    }.padding(16.dp)
                                ) { it() }
                            }
                        }
                    }
                }
            }
        }
    }
}

/** Non-row content meets the native row's inner text edge. */
@Composable
private fun CatalogBody(text: String, modifier: Modifier = Modifier) {
    Text(text, modifier.padding(horizontal = 16.dp))
}

@Composable
internal fun CatalogSection(title: String, first: Boolean = false) {
    Text(
        title,
        Modifier.padding(horizontal = 16.dp).padding(top = if (first) 0.dp else 24.dp, bottom = 8.dp)
            .testTag("catalog:section:$title").semantics { heading() },
        style = MaterialTheme.typography.titleMedium
    )
}

/** One compact progress line; failures live in the pinned footer or touch Snackbar. */
@Composable
private fun HomeSaveProgress(state: CatalogHomeState) {
    Box(Modifier.fillMaxWidth().height(32.dp).testTag("home:status-slot"), contentAlignment = Alignment.CenterStart) {
        if (homeSavePresentation(true, state.saving, state.preferenceRetryable, !state.preferenceStatus.isNullOrBlank()) ==
            "progress"
        ) {
            Text(
                "Saving layout…",
                Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodyMedium
            )
        }
    }
}

@Composable
private fun HomeSaveFailure(state: CatalogHomeState, retry: () -> Unit) {
    val message = state.preferenceStatus ?: return
    if (homeSavePresentation(usesTvInterface(LocalContext.current), state.saving, state.preferenceRetryable, message.isNotBlank()) !=
        "failure"
    ) {
        return
    }
    if (!usesTvInterface(LocalContext.current)) {
        val foreground = MaterialTheme.colorScheme.onErrorContainer
        Snackbar(
            modifier = Modifier.testTag("home:save-notice"),
            containerColor = MaterialTheme.colorScheme.errorContainer,
            contentColor = foreground,
            action = {
                TextButton(
                    retry,
                    Modifier.testTag("home:retry-save"),
                    colors = ButtonDefaults.textButtonColors(contentColor = foreground)
                ) {
                    Text("Retry")
                }
            }
        ) { Text(message, Modifier.semantics { liveRegion = LiveRegionMode.Polite }) }
    } else {
        Row(
            Modifier.fillMaxWidth().testTag("home:save-notice"),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                message,
                Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite },
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodyMedium
            )
            CatalogCommand("Retry", retry, Modifier.testTag("home:retry-save"))
        }
    }
}

/** These adapt touch roles to the same TV components used by the main settings page. */
@Composable
private fun <T> CatalogChoiceRow(
    title: String,
    value: T,
    values: List<T>,
    label: (T) -> String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    change: (T) -> Unit
) {
    val tv = usesTvInterface(LocalContext.current)
    if (tv) {
        TvSettingsChoiceRow(
            title,
            value,
            values,
            label,
            modifier,
            enabled = enabled,
            pickerTitle = if (title ==
                "Genre"
            ) {
                "Choose a genre"
            } else {
                title
            },
            onSelect = change
        )
    } else {
        var choosing by remember { mutableStateOf(false) }
        ListItem(
            headlineContent = { Text(title) },
            supportingContent = { Text(label(value)) },
            trailingContent = { Icon(touchActionIcon("chevron-right"), null) },
            modifier = modifier.clickable(enabled = enabled) { choosing = true }.semantics { stateDescription = label(value) }
        )
        if (choosing) {
            CatalogChoicePicker(
                if (title ==
                    "Genre"
                ) {
                    "Choose a genre"
                } else {
                    title
                },
                value,
                values,
                label,
                change,
                close = { choosing = false }
            )
        }
    }
}

/** Custom year/person pickers retain the shared value-row role and opener restoration. */
@Composable
private fun CatalogPickerRow(
    title: String,
    value: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    picker: @Composable (() -> Unit) -> Unit
) {
    val tv = usesTvInterface(LocalContext.current)
    val opener = remember { FocusRequester() }
    var choosing by remember { mutableStateOf(false) }
    var restore by remember { mutableStateOf(false) }
    if (tv) {
        TvSettingsValueRow(title, value, modifier.focusRequester(opener), enabled = enabled, onClick = { choosing = true })
    } else {
        ListItem(
            headlineContent = { Text(title) },
            supportingContent = { Text(value) },
            trailingContent = { Icon(touchActionIcon("chevron-right"), null) },
            modifier = modifier.clickable(enabled = enabled) { choosing = true }.semantics { stateDescription = value }
        )
    }
    if (choosing) {
        picker {
            choosing = false
            restore = true
        }
    }
    LaunchedEffect(choosing, restore) {
        if (tv && !choosing && restore) {
            withFrameNanos { }
            opener.requestFocus()
            restore = false
        }
    }
}

@Composable
private fun CatalogToggleRow(
    title: String,
    checked: Boolean,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    supportingText: String? = null,
    change: (Boolean) -> Unit
) {
    if (usesTvInterface(LocalContext.current)) {
        TvSettingsToggleRow(title, checked, modifier, supportingText = supportingText, enabled = enabled, onToggle = change)
    } else {
        ListItem(
            headlineContent = { Text(title) },
            supportingContent = supportingText?.let { { Text(it) } },
            trailingContent = { Switch(checked, onCheckedChange = null, enabled = enabled) },
            modifier = modifier.clickable(enabled = enabled, role = Role.Switch) { change(!checked) }.semantics {
                toggleableState =
                    if (checked) androidx.compose.ui.state.ToggleableState.On else androidx.compose.ui.state.ToggleableState.Off
                stateDescription = if (checked) "On" else "Off"
            }
        )
    }
}

@Composable
private fun CatalogActionRow(title: String, action: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) {
    if (usesTvInterface(LocalContext.current)) {
        TvSettingsActionRow(title, modifier, enabled = enabled, onClick = action)
    } else {
        ListItem(
            headlineContent = { Text(title) },
            trailingContent = { Icon(touchActionIcon("chevron-right"), null) },
            modifier = modifier.clickable(enabled = enabled, onClick = action)
        )
    }
}

@Composable
private fun CatalogCommand(
    title: String,
    action: () -> Unit,
    modifier: Modifier = Modifier,
    primary: Boolean = false,
    enabled: Boolean = true
) {
    if (usesTvInterface(LocalContext.current)) {
        if (primary) {
            androidx.tv.material3.Button(
                onClick = action,
                modifier = modifier.heightIn(min = 48.dp),
                enabled = enabled,
                colors = androidx.tv.material3.ButtonDefaults.colors(
                    containerColor = androidx.compose.ui.graphics.Color.White,
                    contentColor = CatalogBackground,
                    focusedContainerColor = androidx.compose.ui.graphics.Color.White,
                    focusedContentColor = CatalogBackground,
                    pressedContainerColor = androidx.compose.ui.graphics.Color(0xFFE8EBF3),
                    pressedContentColor = CatalogBackground
                ),
                border = androidx.tv.material3.ButtonDefaults.border(
                    focusedBorder = androidx.tv.material3.Border(
                        androidx.compose.foundation.BorderStroke(3.dp, SelectedSeasonOutline),
                        inset = (-3).dp
                    )
                )
            ) {
                androidx.tv.material3.Text(title)
            }
        } else {
            androidx.tv.material3.OutlinedButton(onClick = action, modifier = modifier.heightIn(min = 48.dp), enabled = enabled) {
                androidx.tv.material3.Text(title)
            }
        }
    } else if (primary) {
        Button(onClick = action, modifier = modifier.heightIn(min = 48.dp), enabled = enabled) { Text(title) }
    } else {
        TextButton(onClick = action, modifier = modifier.padding(horizontal = 4.dp).heightIn(min = 48.dp), enabled = enabled) {
            Text(title)
        }
    }
}

@Composable
private fun <T> CatalogChoicePicker(
    title: String,
    value: T,
    values: List<T>,
    label: (T) -> String,
    select: (T) -> Unit,
    close: () -> Unit,
    supportingText: ((T) -> String?)? = null
) {
    if (usesTvInterface(LocalContext.current)) {
        TvSettingsChoicePicker(title, value, values, label, select, close, supportingText)
    } else {
        val first = remember { FocusRequester() }
        val index = values.indexOf(value).coerceAtLeast(0)
        val list = rememberLazyListState(initialFirstVisibleItemIndex = index)
        CatalogEditor(title, close, first, list) {
            items(values.indices.toList()) { i ->
                val selected = values[i] == value
                ListItem(
                    headlineContent = { Text(label(values[i])) },
                    supportingContent = supportingText?.invoke(values[i])?.let { { Text(it) } },
                    trailingContent = { RadioButton(selected, onClick = null) },
                    modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp).testTag("catalog:option:$i")
                        .semantics {
                            this.selected = selected
                            role = Role.RadioButton
                            stateDescription = if (selected) "Selected" else ""
                        }
                        .clickable {
                            select(values[i])
                            close()
                        }
                )
            }
        }
    }
}

@Composable
internal fun CatalogSortPicker(state: CatalogGridState, sort: (String, Boolean) -> Unit, close: () -> Unit) =
    CatalogSortPicker(state.sortBy, state.descending, GridSorts, sort, close)

@Composable
internal fun CatalogSortPicker(
    sortBy: String,
    initiallyDescending: Boolean,
    sorts: List<Pair<String, String>>,
    sort: (String, Boolean) -> Unit,
    close: () -> Unit
) {
    var descending by remember(initiallyDescending) { mutableStateOf(initiallyDescending) }
    var orderTouched by remember { mutableStateOf(false) }
    val selectedIndex = sorts.indexOfFirst { it.first == sortBy }.coerceAtLeast(0)
    val first = remember { FocusRequester() }
    TvSettingsPanel("Sort", close, first) {
        if (app.pictureshow.core.sortHasDirection(sortBy)) {
            val orderLabel = if (descending) "Descending" else "Ascending"
            TvSettingsRow(
                title = "Order",
                supportingText = null,
                valueLabel = orderLabel,
                modifier = Modifier.testTag("sort:direction"),
                onClick = {
                    descending = !descending
                    orderTouched = true
                    sort(sortBy, descending)
                },
                trailing = {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        androidx.tv.material3.Text(
                            orderLabel,
                            style = androidx.tv.material3.MaterialTheme.typography.bodyMedium
                        )
                        androidx.tv.material3.Icon(
                            touchActionIcon(if (descending) "arrow-down" else "arrow-up"),
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            )
        }
        sorts.forEachIndexed { index, (key, label) ->
            val selected = key == sortBy
            TvSettingsRow(
                title = label,
                supportingText = null,
                selected = selected,
                modifier = (if (index == selectedIndex) Modifier.focusRequester(first) else Modifier)
                    .testTag("tv-settings:option:$index").semantics { role = Role.RadioButton },
                onClick = {
                    val nextDescending = when {
                        !app.pictureshow.core.sortHasDirection(key) -> false
                        selected || orderTouched -> descending
                        else -> app.pictureshow.core.defaultSortDescending(key)
                    }
                    sort(key, nextDescending)
                    close()
                },
                trailing = {
                    androidx.tv.material3.RadioButton(
                        selected,
                        onClick = null,
                        modifier = Modifier.testTag("tv-settings:radio:$index").clearAndSetSemantics {},
                        colors = androidx.tv.material3.RadioButtonDefaults.colors(
                            selectedColor = androidx.tv.material3.LocalContentColor.current,
                            unselectedColor = androidx.tv.material3.LocalContentColor.current
                        )
                    )
                }
            )
        }
    }
}

@Composable
internal fun HomeCustomization(
    state: CatalogHomeState,
    account: Account,
    service: CatalogService,
    change: ((HomePreferences) -> HomePreferences) -> Unit,
    close: () -> Unit
) {
    val tv = usesTvInterface(LocalContext.current)
    val first = remember { FocusRequester() }
    val list = rememberLazyListState()
    val scope = rememberCoroutineScope()
    var picker by remember { mutableStateOf<HomePinKind?>(null) }
    var confirmingReset by remember { mutableStateOf(false) }
    val resetOpener = remember { FocusRequester() }
    var restoreResetFocus by remember { mutableStateOf(false) }
    LaunchedEffect(confirmingReset, restoreResetFocus) {
        if (tv && !confirmingReset && restoreResetFocus) {
            withFrameNanos { }
            resetOpener.requestFocus()
            restoreResetFocus = false
        }
    }
    var moving by remember { mutableStateOf<String?>(null) }
    var draftOrder by remember { mutableStateOf<List<String>?>(null) }
    val preferences = state.preferences
    val savePresentation = homeSavePresentation(tv, state.saving, state.preferenceRetryable, !state.preferenceStatus.isNullOrBlank())
    // HOME-27: the editor lists rows in Home's own default order, Latest before Libraries.
    val defaults =
        listOf(
            "resume" to "Continue watching",
            "nextup" to "Next up",
            "watching" to "Continue watching and next up"
        ) +
            state.libraries
                .filter { it.collectionType in listOf("movies", "tvshows") }
                .map { "latest:${it.id}" to "Latest in ${it.name}" } +
            listOf("libraries" to "Libraries")
    val enabledOptional = OPTIONAL_HOME_ROWS.filter { it.first in preferences.optionalRows }
    val known = (
        defaults + enabledOptional +
            state.availableRows.filterNot { it.key.startsWith("pin:") || it.key in OPTIONAL_HOME_ROW_KEYS }
                .map { it.key to it.title } +
            preferences.pins.map { it.key to homeEditorPinLabel(it, state.availableRows) }
        ).distinctBy { it.first }.toMap()
    val rows = editableHomeKeys(known.keys.toList(), preferences.copy(order = draftOrder ?: preferences.order))
    fun finish() {
        draftOrder?.let { order -> if (order != preferences.order) change { it.copy(order = order) } }
        moving = null
        draftOrder = null
    }
    BackHandler(enabled = moving != null) {
        moving = null
        draftOrder = null
    }
    CatalogEditor(
        "Edit Home",
        {
            if (moving != null) {
                moving = null
                draftOrder = null
            } else {
                close()
            }
        },
        first,
        list,
        status = if (tv) {
            ({ HomeSaveProgress(state) })
        } else if (savePresentation ==
            "failure"
        ) {
            ({ HomeSaveFailure(state) { change { it } } })
        } else {
            null
        },
        footer = if (tv && savePresentation == "failure") ({ HomeSaveFailure(state) { change { it } } }) else null
    ) {
        item("rows-heading") { CatalogSection("Rows", first = true) }
        items(rows, key = { it }) { key ->
            val index = rows.indexOf(key)
            HomeReorderRow(
                key, known.getValue(key), isHomeRowVisible(key, preferences), tv, moving == key,
                !state.saving && (moving == null || moving == key),
                index > 0, index < rows.lastIndex,
                toggle = { if (moving == null) change { toggleHomeRowVisibility(it, key) } },
                pickOrDrop = {
                    if (moving == key) {
                        finish()
                    } else {
                        moving = key
                        draftOrder = preferences.order
                    }
                },
                move = { delta ->
                    draftOrder = moveHomeRow(draftOrder ?: preferences.order, rows, key, delta)
                    // Touch keeps its existing drag-follow behavior; TV follows the keyed row.
                    if (!tv) {
                        scope.launch {
                            list.animateScrollToItem(
                                1 +
                                    (index + delta).coerceIn(rows.indices)
                            )
                        }
                    }
                }, endDrag = ::finish,
                unpin = if (key.startsWith("pin:")) {
                    (
                        {
                            change {
                                it.copy(
                                    pins = it.pins.filterNot { pin -> pin.key == key },
                                    order =
                                    it.order - key,
                                    hidden = it.hidden - key
                                )
                            }
                        }
                        )
                } else {
                    null
                },
                position = index,
                modifier = Modifier.animateItem(),
                bodyModifier = if (index == 0) Modifier.focusRequester(first) else Modifier
            )
        }
        item("display-heading") { CatalogSection("Display") }
        item("combine") {
            CatalogToggleRow(
                "Separate Next up row",
                !preferences.mergeWatching,
                Modifier.testTag("home:combine"),
                enabled = !state.saving && moving == null
            ) { value ->
                change { it.copy(mergeWatching = !value) }
            }
        }
        item("landing") {
            val values = listOf("home" to "Home", "libraries" to "Libraries") + state.libraries.map { "library:${it.id}" to it.name }
            CatalogChoiceRow(
                "Open the app on",
                preferences.landing,
                values.map { it.first },
                { key ->
                    values.firstOrNull { it.first == key }?.second
                        ?: "Home"
                },
                Modifier.testTag("home:landing"),
                enabled = !state.saving
            ) { value -> change { it.copy(landing = value) } }
        }
        item("personal-heading") { CatalogSection("Personal rows") }
        items(OPTIONAL_HOME_ROWS, key = { "optional:${it.first}" }) { (key, label) ->
            val enabled = isHomeRowVisible(key, preferences)
            CatalogToggleRow(
                label,
                enabled,
                Modifier.testTag("home:optional:$key"),
                enabled = !state.saving && moving == null
            ) { _ ->
                change { toggleHomeRowVisibility(it, key) }
            }
        }
        item("add-heading") { CatalogSection("Add a row") }
        items(HomePinKind.entries) { kind ->
            val label = when (kind) {
                HomePinKind.COLLECTION -> "Add a collection"
                HomePinKind.PLAYLIST -> "Add a playlist"
                HomePinKind.FAVORITES -> "Add favorites"
                HomePinKind.GENRE -> "Add a genre"
                HomePinKind.STUDIO -> "Add a studio"
            }
            CatalogActionRow(label, {
                if (kind == HomePinKind.FAVORITES) {
                    change { it.copy(pins = (it.pins + HomePin(kind)).distinctBy(HomePin::key)) }
                } else {
                    picker = kind
                }
            }, enabled = !state.saving)
        }
        item("next-heading") { CatalogSection("Next up") }
        val episodes = state.availableRows.firstOrNull {
            it.key == "nextup"
        }?.items.orEmpty().filter { it.seriesId != null }.distinctBy { it.seriesId }
        if (episodes.isEmpty() && preferences.hiddenSeries.isEmpty()) item { CatalogBody("No series in Next up.") }
        items(episodes, key = { "hide:${it.seriesId}" }) { episode ->
            val id = requireNotNull(episode.seriesId)
            CatalogToggleRow(
                episode.seriesName ?: episode.name,
                id !in preferences.hiddenSeries,
                Modifier.testTag("home:nextup:$id"),
                enabled = !state.saving,
                supportingText = nextUpSeriesHint(id !in preferences.hiddenSeries)
            ) { show ->
                change { it.copy(hiddenSeries = if (show) it.hiddenSeries - id else it.hiddenSeries + id) }
            }
        }
        if (offerRestoreAllSeries(preferences.hiddenSeries, episodes.mapNotNull { it.seriesId }.toSet())) {
            item {
                CatalogCommand("Restore all removed series", { change { it.copy(hiddenSeries = emptySet()) } }, enabled = !state.saving)
            }
        }
        item("reset-heading") { CatalogSection("Layout") }
        item {
            CatalogActionRow(
                "Restore default layout",
                { confirmingReset = true },
                Modifier.focusRequester(resetOpener).testTag("home:reset-opener"),
                enabled = !state.saving && moving == null
            )
        }
    }
    if (confirmingReset) {
        HomeLayoutResetConfirmation(
            confirm = {
                confirmingReset = false
                restoreResetFocus = true
                change { resetHomeLayout(it, confirmed = true) }
            },
            close = {
                confirmingReset = false
                restoreResetFocus = true
            }
        )
    }
    picker?.let { kind ->
        NamedCatalogPicker(
            account,
            service,
            when (kind) {
                HomePinKind.COLLECTION -> "BoxSet"
                HomePinKind.PLAYLIST -> "Playlist"
                HomePinKind.GENRE -> "Genres"
                HomePinKind.STUDIO -> "Studios"
                HomePinKind.FAVORITES -> error("Favorites needs no picker")
            },
            selectedKeys = preferences.pins.filter { it.kind == kind }.map { it.value }.toSet(),
            pickingHomeRows = true,
            select = { item ->
                val pin = HomePin(kind, if (kind in listOf(HomePinKind.GENRE, HomePinKind.STUDIO)) item.name else item.id)
                change { it.copy(pins = (it.pins + pin).distinctBy(HomePin::key)) }
                picker = null
            },
            close = { picker = null }
        )
    }
}

@Composable
internal fun HomeLayoutResetConfirmation(confirm: () -> Unit, close: () -> Unit) {
    val body = "Restore your Home rows and the page the app opens on. Library display choices stay as they are."
    if (!usesTvInterface(LocalContext.current)) {
        AlertDialog(
            onDismissRequest = close,
            title = { Text("Restore default layout?") },
            text = { Text(body) },
            dismissButton = { TextButton(close, Modifier.testTag("home:reset-cancel")) { Text("Cancel") } },
            confirmButton = { TextButton(confirm, Modifier.testTag("home:reset-confirm")) { Text("Restore") } }
        )
        return
    }
    val first = remember { FocusRequester() }
    CatalogEditor("Restore default layout?", close, first) {
        item { CatalogBody(body) }
        item {
            Row(
                Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                CatalogCommand("Restore", confirm, Modifier.testTag("home:reset-confirm"), primary = true)
                CatalogCommand("Cancel", close, Modifier.focusRequester(first).testTag("home:reset-cancel"))
            }
        }
    }
}

@Composable
internal fun NamedCatalogPicker(
    account: Account,
    service: CatalogService,
    kind: String,
    parentId: String = "",
    select: (MediaItem) -> Unit,
    close: () -> Unit,
    selectedKeys: Set<String> = emptySet(),
    pickingHomeRows: Boolean = false,
    selectAny: (() -> Unit)? = null
) {
    val tv = usesTvInterface(LocalContext.current)
    val first = remember { FocusRequester() }
    val choiceFocus = remember { FocusRequester() }
    val list = rememberLazyListState()
    val keyboard = LocalSoftwareKeyboardController.current
    var query by remember { mutableStateOf("") }
    var requested by remember { mutableStateOf("") }
    var page by remember { mutableIntStateOf(0) }
    var retry by remember { mutableIntStateOf(0) }
    var pageChoices by remember(account.key, kind, parentId) { mutableStateOf(emptyList<MediaItem>()) }
    var currentChoices by remember(account.key, kind, parentId) { mutableStateOf(emptyList<MediaItem>()) }
    var total by remember { mutableIntStateOf(0) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(account.key, kind, parentId, selectedKeys) {
        currentChoices = emptyList()
        val parentAllowed = parentId.isBlank() || service.item(account, parentId) is ClientResult.Success
        val authorized = if (!parentAllowed) {
            emptyList()
        } else {
            selectedKeys.take(60).mapNotNull { key ->
                if (kind in listOf("Genres", "Studios", "Tags")) {
                    (service.namedItems(account, kind, parentId, key, 0) as? ClientResult.Success)?.value?.items
                        ?.firstOrNull { it.name == key }
                } else {
                    (service.item(account, key) as? ClientResult.Success)?.value?.takeIf { it.id == key && it.name.isNotBlank() }
                }
            }
        }
        currentCoroutineContext().ensureActive()
        currentChoices = authorized
    }
    LaunchedEffect(query) {
        delay(300)
        page = 0
        requested = query.trim()
    }
    LaunchedEffect(kind, parentId, requested, page, retry) {
        loading = true
        pageChoices = emptyList()
        error = null
        val result = service.namedItems(account, kind, parentId, requested, page)
        currentCoroutineContext().ensureActive()
        when (result) {
            is ClientResult.Success -> {
                pageChoices = result.value.items.distinctBy(MediaItem::id)
                total = result.value.totalRecordCount
            }
            is ClientResult.Failure -> {
                pageChoices = emptyList()
                error = result.error.message
            }
        }
        loading = false
    }
    val choices = if (loading || error != null || query.trim() != requested) {
        emptyList()
    } else {
        namedPickerChoices(currentChoices, pageChoices, requested, page)
    }
    fun selected(item: MediaItem) = item.id in selectedKeys || item.name in selectedKeys
    val initial = choices.indexOfFirst(::selected).coerceAtLeast(0)
    var searchEditing by remember(account.key, kind, parentId) { mutableStateOf(false) }
    val focusTarget = namedPickerFocusTarget(choices.isNotEmpty(), selectAny != null, selectedKeys.isNotEmpty(), searchEditing)
    val focusAny = focusTarget == "any"
    val searchField = remember { FocusRequester() }
    val title = when (kind) {
        "BoxSet" -> "Choose a collection"
        "Playlist" -> "Choose a playlist"
        "Genres" -> "Choose a genre"
        "Studios" -> "Choose a studio"
        "Persons" -> "Choose a person"
        "Tags" -> "Choose a tag"
        else -> "Choose a row"
    }
    val initialFocus = if (tv) {
        when (focusTarget) {
            "search-field" -> searchField
            "choice", "any" -> choiceFocus
            else -> first
        }
    } else {
        first
    }
    val searchInput: @Composable () -> Unit = {
        OutlinedTextField(
            query,
            { query = it.take(200) },
            label = { Text("Find by name") },
            modifier = Modifier.fillMaxWidth().padding(
                bottom = if (tv) 8.dp else 0.dp
            ).testTag("catalog:query").focusRequester(if (tv) searchField else first),
            singleLine = true,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = {
                requested = query.trim()
                page = 0
                keyboard?.hide()
                searchEditing = false
            })
        )
    }
    CatalogEditor(title, {
        if (tv && searchEditing) {
            keyboard?.hide()
            searchEditing = false
        } else {
            close()
        }
    }, initialFocus, list, search = if (tv) null else searchInput) {
        if (tv) {
            item("search") {
                if (!searchEditing) {
                    TvSettingsActionRow(
                        "Find by name",
                        Modifier.focusRequester(first).testTag("catalog:search"),
                        supportingText = query.ifBlank {
                            null
                        }
                    ) {
                        searchEditing = true
                    }
                } else {
                    searchInput()
                }
            }
        }
        if (loading) item("loading") { CatalogBody("Loading choices…") }
        error?.let {
            item("error") {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    CatalogBody(it)
                    CatalogCommand("Retry", { retry++ })
                }
            }
        }
        if (!loading &&
            error == null &&
            choices.isEmpty()
        ) {
            item("empty") { CatalogBody(if (requested.isBlank()) "No choices available" else "No matches for “$requested”") }
        }
        if (selectAny != null) {
            item("any-choice") {
                val checked = selectedKeys.isEmpty()
                val modifier = (if (focusAny) Modifier.focusRequester(choiceFocus) else Modifier).testTag("catalog:choice:any")
                    .semantics {
                        selected = checked
                        role = Role.RadioButton
                        stateDescription = if (checked) "Selected" else ""
                    }
                if (tv) {
                    TvSettingsRow("Any", null, modifier, selected = checked, onClick = selectAny, trailing = {
                        TvSettingsRadioIndicator(checked)
                    })
                } else {
                    ListItem(headlineContent = {
                        Text("Any")
                    }, trailingContent = { RadioButton(checked, onClick = null) }, modifier = modifier.clickable(onClick = selectAny))
                }
            }
        }
        items(choices, key = MediaItem::id) { item ->
            val checked = selected(item)
            val count = item.recursiveItemCount ?: item.childCount
            val support = if (pickingHomeRows) homePinPickerSupport(checked, count) else null
            val modifier = (
                if (choices.indexOf(item) == initial &&
                    (selectAny == null || selectedKeys.isNotEmpty())
                ) {
                    Modifier.focusRequester(choiceFocus)
                } else {
                    Modifier
                }
                )
                .testTag("catalog:choice:${item.id}").semantics {
                    if (!pickingHomeRows) this.selected = checked
                    role = if (pickingHomeRows) Role.Button else Role.RadioButton
                    stateDescription =
                        if (checked) {
                            if (pickingHomeRows) "On your home" else "Selected"
                        } else {
                            ""
                        }
                }
            val avatar: (@Composable () -> Unit)? = if (kind == "Persons") ({ CatalogPersonAvatar(item, account) }) else null
            if (tv) {
                TvSettingsRow(
                    item.name,
                    support,
                    modifier,
                    selected = if (pickingHomeRows) null else checked,
                    onClick = { select(item) },
                    leading = avatar,
                    trailing = {
                        if (pickingHomeRows) {
                            if (checked) androidx.tv.material3.Icon(touchActionIcon("check"), null)
                        } else {
                            TvSettingsRadioIndicator(checked)
                        }
                    }
                )
            } else {
                ListItem(
                    headlineContent = { Text(item.name) },
                    supportingContent = support?.let { { Text(it) } },
                    leadingContent = avatar,
                    trailingContent = {
                        if (pickingHomeRows) {
                            if (checked) Icon(touchActionIcon("check"), null)
                        } else {
                            RadioButton(checked, onClick = null)
                        }
                    },
                    modifier = modifier.clickable { select(item) }
                )
            }
        }
        if (page > 0) item { CatalogCommand("Previous choices", { page = (page - 60).coerceAtLeast(0) }, enabled = !loading) }
        if (page + pageChoices.size < total &&
            pageChoices.isNotEmpty()
        ) {
            item { CatalogCommand("More choices", { page += 60 }, enabled = !loading) }
        }
    }
    LaunchedEffect(searchEditing) {
        if (tv && searchEditing) {
            list.scrollToItem(0)
            withFrameNanos { }
            searchField.requestFocus()
            keyboard?.show()
        }
    }
    LaunchedEffect(loading, requested, page, currentChoices, searchEditing) {
        if (tv && !loading && !searchEditing) {
            val hasChoice = focusTarget != "search"
            list.scrollToItem(
                if (!hasChoice) {
                    0
                } else if (focusAny) {
                    1
                } else {
                    initial + (if (selectAny != null) 2 else 1)
                }
            )
            withFrameNanos { }
            if (hasChoice) choiceFocus.requestFocus() else first.requestFocus()
            keyboard?.hide()
        }
    }
}

@Composable
private fun CatalogPersonAvatar(item: MediaItem, account: Account) {
    Box(
        Modifier.size(40.dp).clip(CircleShape).background(MaterialTheme.colorScheme.secondaryContainer),
        contentAlignment = Alignment.Center
    ) {
        Text(
            item.name.split(' ').mapNotNull {
                it.firstOrNull()
            }.take(2).joinToString(""),
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSecondaryContainer
        )
        imageUrl(account.server, item, 80)?.let {
            AsyncImage(it, null, Modifier.fillMaxSize(), contentScale = androidx.compose.ui.layout.ContentScale.Crop)
        }
    }
}

@Composable
private fun CatalogYearPicker(year: Int?, years: List<Int>, select: (Int?) -> Unit, close: () -> Unit) {
    var decade by remember { mutableStateOf<Int?>(null) }
    val decades = years.map { it / 10 * 10 }.distinct().sortedDescending()
    if (decade == null) {
        CatalogChoicePicker(
            "Choose a decade",
            year?.let { it / 10 * 10 },
            listOf(null) + decades,
            { it?.let { start -> "$start–${start + 9}" } ?: "Any year" },
            { value ->
                if (value == null) {
                    select(null)
                    close()
                } else {
                    decade = value
                }
            },
            { if (decade == null) close() }
        )
        BackHandler { close() }
    } else {
        CatalogChoicePicker(
            "Choose a year",
            year,
            years.filter { it / 10 * 10 == decade }.sortedDescending().map { it as Int? },
            { it.toString() },
            {
                select(it)
                close()
            },
            { decade = null }
        )
    }
}

private val cachedLibraryFacets = java.util.WeakHashMap<CatalogService, MutableMap<Pair<String, String>, LibraryFacets>>()

private fun getCachedFacets(service: CatalogService, key: Pair<String, String>): LibraryFacets? =
    synchronized(cachedLibraryFacets) { cachedLibraryFacets[service]?.get(key) }

private fun putCachedFacets(service: CatalogService, key: Pair<String, String>, value: LibraryFacets) =
    synchronized(cachedLibraryFacets) { cachedLibraryFacets.getOrPut(service) { mutableMapOf() }[key] = value }

@Composable
internal fun LibraryFilterEditor(
    state: CatalogGridState,
    service: CatalogService,
    apply: (LibraryFilters) -> Unit,
    count: suspend (LibraryFilters) -> Int?,
    close: () -> Unit
) {
    val first = remember { FocusRequester() }
    val cacheKey = state.account.key to state.parent.id
    val cached = remember(service, cacheKey) { getCachedFacets(service, cacheKey) }
    var draft by remember(state.parent.id) { mutableStateOf(state.filters) }
    var facets by remember(service, cacheKey) { mutableStateOf(cached ?: LibraryFacets()) }
    var loading by remember(service, cacheKey) { mutableStateOf(cached == null) }
    var error by remember(service, cacheKey) { mutableStateOf<String?>(null) }
    var retry by remember { mutableIntStateOf(0) }
    var personLabel by remember { mutableStateOf(draft.personName ?: "Selected person") }
    LaunchedEffect(state.account.key, state.parent.id, draft.personId) {
        personLabel = draft.personName ?: "Selected person"
        draft.personId?.let { id ->
            val parent = service.item(state.account, state.parent.id)
            val result = if (parent is ClientResult.Success) service.item(state.account, id) else parent
            currentCoroutineContext().ensureActive()
            if (result is ClientResult.Success && result.value.name.isNotBlank()) {
                personLabel = result.value.name
                draft = draft.copy(personName = result.value.name)
            }
        }
    }
    LaunchedEffect(state.parent.id, retry) {
        val existing = getCachedFacets(service, cacheKey)
        if (existing == null || retry > 0) {
            loading = true
            facets = existing ?: LibraryFacets()
            error = null
        }
        val result = service.facets(state.account, state.parent.id)
        currentCoroutineContext().ensureActive()
        when (result) {
            is ClientResult.Success -> {
                facets = result.value
                putCachedFacets(service, cacheKey, result.value)
            }
            is ClientResult.Failure -> if (getCachedFacets(service, cacheKey) == null) error = result.error.message
        }
        loading = false
    }
    var languages by remember(service, cacheKey) { mutableStateOf(LibraryLanguages()) }
    LaunchedEffect(cacheKey) {
        (service.languages(state.account, state.parent) as? ClientResult.Success)?.let { languages = it.value }
    }
    // The button says what it will show, before it is pressed.
    var matching by remember { mutableStateOf(state.total.takeIf { state.items.isNotEmpty() || !state.loading }) }
    val latestCount by androidx.compose.runtime.rememberUpdatedState(count)
    LaunchedEffect(draft.copy(personName = null)) {
        if (draft == state.filters && matching != null) return@LaunchedEffect
        delay(200)
        matching = latestCount(draft)
    }
    val shows = state.parent.collectionType == "tvshows"
    CatalogEditor("Filter", close, first, footer = {
        // Large type puts Clear all under the answer instead of squeezing it to nothing.
        FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), itemVerticalAlignment = Alignment.CenterVertically) {
            CatalogCommand(filterResultLabel(matching, state.parent.collectionType, draft.active), {
                apply(draft.copy(personName = personLabel.takeIf { draft.personId != null }))
                close()
            }, Modifier.testTag("filters:apply"), primary = true)
            CatalogCommand("Clear all", { draft = LibraryFilters() }, Modifier.testTag("filters:clear"))
        }
    }) {
        item {
            CatalogChoiceRow(
                "Watched or not",
                WatchState.of(draft),
                WatchState.entries,
                WatchState::label,
                Modifier.focusRequester(first).testTag("filters:watch-state")
            ) { draft = draft.withWatchState(it.key, it != WatchState.Any) }
        }
        item { CatalogToggleRow("Favorites", draft.favorite, Modifier.testTag("filters:favorites")) { draft = draft.copy(favorite = it) } }
        if (shows) {
            item {
                CatalogChoiceRow(
                    "Still being made",
                    draft.status,
                    listOf(null) + SeriesStatus.entries,
                    {
                        when (it) {
                            null -> "Any"
                            SeriesStatus.Continuing -> "Still running"
                            SeriesStatus.Ended -> "Ended"
                        }
                    },
                    Modifier.testTag("filters:status")
                ) { draft = draft.copy(status = it) }
            }
        }
        item {
            CatalogChoiceRow(
                "Genre",
                draft.genre,
                listOf(null) + facets.genres.distinct(),
                { it ?: "Any" },
                Modifier.testTag("filters:genre"),
                enabled = error == null
            ) { draft = draft.copy(genre = it) }
        }
        item {
            CatalogPickerRow("Studio", draft.studio ?: "Any", Modifier.testTag("filters:studio")) { done ->
                NamedCatalogPicker(state.account, service, "Studios", state.parent.id, {
                    draft = draft.copy(studio = it.name)
                    done()
                }, done, selectedKeys = setOfNotNull(draft.studio), selectAny = {
                    draft = draft.copy(studio = null)
                    done()
                })
            }
        }
        if (facets.tags.isNotEmpty()) {
            item {
                val tags = remember(service, facets.tags) { TagChoices(service, facets.tags) }
                CatalogPickerRow("Tag", draft.tag ?: "Any", Modifier.testTag("filters:tag")) { done ->
                    NamedCatalogPicker(state.account, tags, "Tags", state.parent.id, {
                        draft = draft.copy(tag = it.name)
                        done()
                    }, done, selectedKeys = setOfNotNull(draft.tag), selectAny = {
                        draft = draft.copy(tag = null)
                        done()
                    })
                }
            }
        }
        item {
            CatalogPickerRow(
                "Year",
                draft.year?.toString() ?: "Any",
                Modifier.testTag("filters:year"),
                enabled = error == null
            ) { done ->
                CatalogYearPicker(draft.year, facets.years, { draft = draft.copy(year = it) }, done)
            }
        }
        item {
            CatalogChoiceRow(
                "Age rating",
                draft.officialRating,
                listOf(null) + facets.ratings.distinct(),
                { it ?: "Any" },
                Modifier.testTag("filters:rating"),
                enabled = error == null
            ) { draft = draft.copy(officialRating = it) }
        }
        item {
            val widths = if (shows) listOf(VideoResolution.ANY, VideoResolution.HD, VideoResolution.UHD) else VideoResolution.entries
            fun words(value: VideoResolution) = if (shows && value == VideoResolution.HD) "HD or better" else value.summary()
            CatalogChoiceRow("Picture quality", draft.resolution, widths, ::words, Modifier.testTag("filters:resolution")) {
                draft = draft.copy(resolution = it)
            }
        }
        languageChoice("Audio language", "filters:audio", languages.audio, draft.audio) { draft = draft.copy(audio = it) }
        languageChoice("Subtitle language", "filters:subtitles", languages.subtitles, draft.subtitles) {
            draft = draft.copy(subtitles = it)
        }
        item {
            CatalogToggleRow("Has subtitles", draft.hasSubtitles, Modifier.testTag("filters:has-subtitles")) {
                draft = draft.copy(hasSubtitles = it)
            }
        }
        item {
            CatalogToggleRow("Has a trailer", draft.hasTrailer, Modifier.testTag("filters:has-trailer")) {
                draft = draft.copy(hasTrailer = it)
            }
        }
        item {
            CatalogToggleRow("Has extras", draft.hasExtras, Modifier.testTag("filters:has-extras")) { draft = draft.copy(hasExtras = it) }
        }
        item {
            CatalogPickerRow("Person", if (draft.personId == null) "Any" else personLabel, Modifier.testTag("filters:person")) { done ->
                NamedCatalogPicker(state.account, service, "Persons", state.parent.id, {
                    draft = draft.copy(personId = it.id, personName = it.name)
                    personLabel = it.name
                    done()
                }, done, selectedKeys = setOfNotNull(draft.personId), selectAny = {
                    draft = draft.copy(personId = null, personName = null)
                    done()
                })
            }
        }
        if (loading) item { CatalogBody("Loading choices…") }
        error?.let {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    CatalogBody(it)
                    CatalogCommand("Retry", { retry++ })
                }
            }
        }
    }
}

/** One choice: a title is in one of these states at a time. */
private enum class WatchState(val key: String, val label: String) {
    Any("", "Any"),
    Unwatched("unwatched", "Unwatched"),
    InProgress("in-progress", "In progress"),
    Watched("watched", "Watched");

    companion object {
        fun of(filters: LibraryFilters) = when {
            filters.unwatched -> Unwatched
            filters.inProgress -> InProgress
            filters.watched -> Watched
            else -> Any
        }
    }
}

/** A library's languages, once each by name; nothing at all where the server doesn't list them. */
private fun LazyListScope.languageChoice(
    title: String,
    tag: String,
    facets: List<LanguageFacet>,
    chosen: FilterLanguage?,
    pick: (FilterLanguage?) -> Unit
) {
    val languages = filterLanguages(facets, ::trackLanguage)
    if (languages.isEmpty() && chosen == null) return
    item(tag) {
        val values = (listOf(null, chosen) + languages).distinct()
        CatalogChoiceRow(title, chosen, values, { it?.name ?: "Any" }, Modifier.testTag(tag), change = pick)
    }
}

/** The library's own tags, found by name like the server's genres and people; there can be thousands. */
private class TagChoices(service: CatalogService, tags: List<String>) : CatalogService by service {
    private val sorted = tags.distinct().sortedBy(String::lowercase)

    override suspend fun namedItems(
        account: Account,
        kind: String,
        parentId: String,
        term: String,
        startIndex: Int
    ): ClientResult<ItemPage> {
        val found = sorted.filter { term.isBlank() || it.contains(term, ignoreCase = true) }
        return ClientResult.Success(ItemPage(found.drop(startIndex).take(60).map { MediaItem("tag:$it", it, type = "Tag") }, found.size))
    }
}

/** "Show 51 movies" on the button that shows them. */
internal fun filterResultLabel(matching: Int?, collectionType: String?, filtered: Boolean): String {
    val many = when (collectionType) {
        "movies" -> "movies"
        "tvshows" -> "shows"
        else -> "titles"
    }
    return when (matching) {
        null -> "Show results"
        0 -> "No $many match"
        1 -> "Show 1 ${many.dropLast(1)}"
        else -> "Show ${if (filtered) "" else "all "}${java.text.NumberFormat.getIntegerInstance().format(matching)} $many"
    }
}
