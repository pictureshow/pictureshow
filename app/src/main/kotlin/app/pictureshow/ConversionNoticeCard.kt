/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import app.pictureshow.core.playback.ConversionNotice
import app.pictureshow.core.playback.PlayDecision
import app.pictureshow.core.tr
import app.pictureshow.ui.DarkLook
import app.pictureshow.ui.look.PanelShape
import kotlinx.coroutines.delay

internal const val CONVERSION_NOTICE_MS = 10_000L

/** Which device this is, for core and [forDevice]. A name in the code: what the viewer reads is a whole sentence for each. */
internal const val CONVERSION_NOTICE_DEVICE = "this TV" // Not shown: core gets it.

/** The sentence for the device named [device], whole for each, because other languages bend "this TV" to fit its place. */
internal fun forDevice(device: String, tv: String, phone: String, tablet: String, other: String = tv): String = when (device) {
    CONVERSION_NOTICE_DEVICE -> tv
    TOUCH_PHONE_DEVICE -> phone
    TOUCH_TABLET_DEVICE -> tablet
    else -> other
}

/**
 * Down always opens the player controls (OK may skip an intro instead); since round 4 Playback info is a row in the
 * Options sheet the gear opens. Six words, so the longest reason and fix still fit the 30-word line.
 */
internal val CONVERSION_NOTICE_ACTION: String
    // For translators: Down is a button on the remote; Options and Playback info are names on the screen.
    get() = tr("Press Down, then Options, Playback info.")

/** What the player composes: the viewer's switch (SET-11) decides whether a qualifying decision becomes a notice. */
@Composable
internal fun PlayerConversionNotice(
    decision: PlayDecision?,
    subtitleIndex: Int,
    preferences: PlaybackPreferences,
    allowed: Boolean,
    modifier: Modifier = Modifier,
    memory: ConversionNoticeMemory = remember { ConversionNoticeMemory() },
    onDetails: () -> Unit
) {
    val notice = decision?.takeIf { preferences.conversionNotice }?.let {
        ConversionNotice.of(it, subtitleIndex, CONVERSION_NOTICE_DEVICE, preferences.tuning)
    }
    ConversionNoticeHost(notice, allowed, modifier, memory, onDetails = onDetails)
}

/**
 * PLAY-27: what one viewing has already shown. The playback host holds it, so a viewer who leaves for the mini player and
 * comes back isn't told again.
 */
internal class ConversionNoticeMemory {
    /** 0 waiting, 1 showing, 2 done for this viewing. */
    var phase by mutableIntStateOf(0)
    var shown by mutableStateOf<ConversionNotice?>(null)
    var announced by mutableStateOf(false)
}

/**
 * PLAY-27 host: shows the first qualifying notice of a viewing once, for [CONVERSION_NOTICE_MS]; [memory] is what makes it
 * once per viewing.
 * [notice] is the current decision's notice: when a later decision no longer converts (null), a notice
 * that already appeared leaves at once and stays gone for the viewing, so it never states a conversion
 * that has stopped. [allowed] hides it (without restarting it) while playback is not visibly running,
 * a panel is open or a top-positioned subtitle is on screen. Only its first appearance is a live region,
 * so a screen reader hears it once even when a panel hides it and it comes back.
 */
@Composable
internal fun ConversionNoticeHost(
    notice: ConversionNotice?,
    allowed: Boolean,
    modifier: Modifier = Modifier,
    memory: ConversionNoticeMemory = remember { ConversionNoticeMemory() },
    card: @Composable (ConversionNotice, Modifier, Boolean, () -> Unit) -> Unit = { shown, placement, announce, details ->
        ConversionNoticeCard(shown, placement, announce, details)
    },
    onDetails: () -> Unit
) {
    LaunchedEffect(memory, notice, allowed) {
        if (memory.phase == 0 && notice != null && allowed) {
            memory.shown = notice
            memory.phase = 1
        } else if (memory.phase == 1 && notice == null) {
            memory.phase = 2
        }
    }
    LaunchedEffect(memory, memory.phase) {
        if (memory.phase == 1) {
            delay(CONVERSION_NOTICE_MS)
            memory.phase = 2
        }
    }
    // Leaving the player for the mini player ends it: the viewer has seen it, and the same viewing comes back.
    DisposableEffect(memory) { onDispose { if (memory.phase == 1) memory.phase = 2 } }
    val current = memory.shown
    // `notice != null` hides it in the same frame the conversion stops, before the effect retires it.
    if (memory.phase == 1 && allowed && current != null && notice != null) {
        card(current, modifier, !memory.announced, onDetails)
        DisposableEffect(memory) { onDispose { memory.announced = true } }
    }
}

/** Never focusable: the remote keeps its current target and playback continues underneath. */
@Composable
internal fun ConversionNoticeCard(
    notice: ConversionNotice,
    modifier: Modifier = Modifier,
    announce: Boolean = true,
    onDetails: () -> Unit
) {
    Column(
        modifier.widthIn(max = 560.dp).testTag("player:conversion-notice")
            .semantics(mergeDescendants = true) {
                if (announce) liveRegion = LiveRegionMode.Polite
                onClick(label = tr("Open Playback info")) {
                    onDetails()
                    true
                }
            }
            .playerTouchClick(onDetails)
            .background(DarkLook.panel, PanelShape).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Text(notice.title, style = MaterialTheme.typography.titleMedium)
        Text("${notice.reason} ${notice.fix} $CONVERSION_NOTICE_ACTION", style = MaterialTheme.typography.bodyLarge)
    }
}

/** One line saying why the server is converting this, for Options and the head of Playback info; null when it isn't. */
internal fun conversionReason(host: PlaybackHostState, device: String): String? {
    val decision = host.state.decision?.takeIf { it.method == app.pictureshow.core.playback.PlayMethod.Transcode } ?: return null
    return conversionReason(decision, host.state, device, host.localPreferences.tuning, host.effectiveSettings.maxStreamingBitrate)
}

/** What this app saw itself comes first: after a failed start the server's reasons are about the second request, not the file. */
internal fun conversionReason(
    decision: PlayDecision,
    state: PlaybackState,
    device: String,
    tuning: app.pictureshow.core.playback.PlaybackTuning,
    maxBitrate: Int
): String = when (state.converted) {
    ConvertedAfter.SlowStart -> tr("The original didn't start in time, so the server is converting it this time.")
    ConvertedAfter.Failure -> forDevice(
        device,
        tr("The original wouldn't play on this TV, so the server is converting it."),
        tr("The original wouldn't play on this phone, so the server is converting it."),
        tr("The original wouldn't play on this tablet, so the server is converting it.")
    )
    ConvertedAfter.SoundFailure -> forDevice(
        device,
        tr("The original sound wouldn't play on this TV, so the server is converting it."),
        tr("The original sound wouldn't play on this phone, so the server is converting it."),
        tr("The original sound wouldn't play on this tablet, so the server is converting it.")
    )
    null -> ConversionNotice.of(decision, state.subtitleIndex, device, tuning)?.reason
        ?: app.pictureshow.core.playback.PlaybackInformation.explanation(
            decision,
            state.subtitleIndex,
            device,
            (maxBitrate / 1_000_000).takeIf { it > 0 }
        ).summary
}
