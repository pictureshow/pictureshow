/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import androidx.navigation.NavController
import app.pictureshow.core.Account
import app.pictureshow.core.CatalogService
import app.pictureshow.core.HomePreferences
import app.pictureshow.core.HomeRow
import app.pictureshow.core.MediaItem
import app.pictureshow.core.homeCardCaption
import app.pictureshow.core.homeCardSubtitle
import app.pictureshow.core.missingItemLabel
import app.pictureshow.core.tr
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch
import org.koin.androidx.compose.koinViewModel
import org.koin.core.parameter.parametersOf

/** The viewer's local date, `yyyy-MM-dd`, for "Aired" or "Airs" on a missing episode (CAT-21). */
internal fun localToday(): String = java.time.LocalDate.now().toString()

/**
 * The line under a Home card's title: a missing episode says so (CAT-21); otherwise the merged row's "Next · S1 E2" or
 * what is left of a started film (HOME-33) and, for a title also on Home from another library, that library's name
 * (HOME-12, HOME-13). Null keeps the card's own.
 */
internal fun homeRowSubtitle(row: HomeRow, item: MediaItem): String? = missingItemLabel(item, localToday())
    ?: homeCardCaption(row.key, item, row.captions[item.id]).let { caption ->
        val library = row.libraryNames[item.id]
        if (caption == null && library == null) null else homeCardSubtitle(item, caption, library)
    }

/** The viewer's Home layout for Settings, null until it is read, and how to change it (kept on the server with the rest). */
@Composable
internal fun rememberHomeLayout(
    catalog: CatalogSession,
    account: Account?
): Pair<HomePreferences?, ((HomePreferences) -> HomePreferences) -> Unit> {
    var layout: HomePreferences? by remember(account?.key) { mutableStateOf<HomePreferences?>(null) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(catalog, account?.key) { layout = account?.let { catalog.homePreferences.read(it).preferences } }
    return layout to { change ->
        if (account != null) {
            layout = layout?.let(change)
            // Begun at once: leaving in the same moment would otherwise end it before it started.
            scope.launch(start = CoroutineStart.UNDISPATCHED) { layout = catalog.homePreferences.change(account, change).preferences }
        }
    }
}

/** Home's model for this viewer alone: a page left open under a locked or switched profile never lends its rows to the next. */
@Composable
internal fun homeModel(
    account: Account,
    catalog: CatalogSession,
    owner: ViewModelStoreOwner = checkNotNull(LocalViewModelStoreOwner.current)
): CatalogHomeViewModel =
    koinViewModel(key = "home:${account.key}", viewModelStoreOwner = owner, parameters = { parametersOf(account, catalog) })

/**
 * Edit Home, opened from Settings: the same editor over Home's own model, so Home shows the change at once. Null while
 * Home isn't in the back stack (an entry straight into Settings).
 */
@Composable
internal fun rememberHomeEditor(nav: NavController, account: Account, catalog: CatalogSession, service: CatalogService): (() -> Unit)? {
    val home = remember(nav) { runCatching { nav.getBackStackEntry("home") }.getOrNull() } ?: return null
    val vm = homeModel(account, catalog, home)
    var editing by rememberSaveable { mutableStateOf(false) }
    if (editing) {
        val state by vm.state.collectAsStateWithLifecycle()
        HomeCustomization(state, account, service, vm::customize) { editing = false }
    }
    return {
        vm.customizationOpened()
        editing = true
    }
}

/** The switch's line says what Home does now, so it never reads "Off" beside a switch that is on. */
internal fun separateNextUpSummary(separate: Boolean): String = if (separate) {
    tr("Next up has its own row on Home.")
} else {
    tr("Next episodes follow what you're watching in one Continue watching row on Home.")
}
