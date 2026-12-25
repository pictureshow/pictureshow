/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.pictureshow.core.tr
import app.pictureshow.ui.DarkLook
import app.pictureshow.ui.TvType
import app.pictureshow.ui.look.PanelShape
import kotlinx.coroutines.delay

/** PLAY-61's notice, word for word on every platform with a second engine. */
internal val ENGINE_FALLBACK_NOTICE get() = tr("MPV couldn't decode this video on this device; playing with the built-in player")
internal const val ENGINE_FALLBACK_NOTICE_MS = 8_000L

/**
 * PLAY-61: after mpv gives way to the built-in player, says so once the built-in player has a picture, for
 * [ENGINE_FALLBACK_NOTICE_MS]. Never focusable: the remote keeps its target and playback continues underneath.
 */
@Composable
internal fun EngineFallbackNotice(host: PlaybackHostState, shown: Boolean, modifier: Modifier = Modifier, large: Boolean = true) {
    if (!shown) return
    if (host.engineFallbackNotice) {
        PlayerNotice(ENGINE_FALLBACK_NOTICE, "player:engine-fallback-notice", modifier, large) { host.engineFallbackNotice = false }
        return
    }
    // BROWSE-06: a list whose rest couldn't be read says so once, on the last title it has.
    val list = LocalPlayingList.current?.takeIf { it.cutShort } ?: return
    val last = remember(list.titles, host.item.id) { list.after(host.item.id) == null }
    if (last) PlayerNotice(LIST_CUT_SHORT, "player:list-cut-short", modifier, large) { list.cutShort = false }
}

@Composable
private fun PlayerNotice(text: String, tag: String, modifier: Modifier, large: Boolean, onSaid: () -> Unit) {
    LaunchedEffect(tag) {
        delay(ENGINE_FALLBACK_NOTICE_MS)
        onSaid()
    }
    BasicText(
        text,
        modifier.widthIn(max = 560.dp).testTag(tag)
            .semantics { liveRegion = LiveRegionMode.Polite }
            .background(DarkLook.panel, PanelShape).padding(20.dp),
        style = (if (large) TvType.rowHeading else TvType.body).copy(color = DarkLook.text)
    )
}
