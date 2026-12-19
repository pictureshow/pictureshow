/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import app.pictureshow.core.catalogArrivalUsesAnimation

/** A phone page arrives in a short fade; the library's own 700 ms made every tap feel slow. */
internal const val TOUCH_ARRIVAL_MS = 200

/**
 * The phone's page changes. The starting mark gives way at once, so a cold start is one splash and then Home. Closing the
 * player is a cut: the app's bars come back with the page, and over a fading video they read as a flash.
 */
internal fun touchEnterTransition(source: String?): EnterTransition =
    if (touchArrivalIsCut(source)) EnterTransition.None else fadeIn(tween(TOUCH_ARRIVAL_MS))

internal fun touchExitTransition(source: String?): ExitTransition =
    if (touchArrivalIsCut(source)) ExitTransition.None else fadeOut(tween(TOUCH_ARRIVAL_MS))

internal fun touchArrivalIsCut(source: String?): Boolean = source == "waiting" || isPlayerRoute(source)

private fun animateCatalogArrival(accessible: Boolean, source: String?, destination: String?, returning: Boolean): Boolean =
    (returning || source != "waiting" || destination != "home") &&
        catalogArrivalUsesAnimation(accessible, source?.startsWith("player?") == true, destination?.startsWith("item?") == true, returning)

internal fun catalogEnterTransition(
    accessible: Boolean,
    source: String?,
    destination: String?,
    returning: Boolean = false
): EnterTransition = if (animateCatalogArrival(accessible, source, destination, returning)) fadeIn(tween(700)) else EnterTransition.None

internal fun catalogExitTransition(accessible: Boolean, source: String?, destination: String?, returning: Boolean = false): ExitTransition =
    if (animateCatalogArrival(accessible, source, destination, returning)) fadeOut(tween(700)) else ExitTransition.None
