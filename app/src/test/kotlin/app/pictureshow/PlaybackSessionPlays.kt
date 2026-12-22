/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import app.pictureshow.core.playback.PlayDecision

/** Ready, and then its clock moves, as both engines tell it. A test about a stream that never plays calls [PlaybackSession.ready] alone. */
internal fun PlaybackSession.plays() {
    ready()
    moved()
}

internal fun PlaybackSession.plays(source: PlayDecision?) {
    ready(source)
    moved(source)
}

internal fun PlaybackSession.plays(source: PlayDecision?, position: PlaybackPosition, targetMs: Long) {
    ready(source, position, targetMs)
    moved(source)
}
