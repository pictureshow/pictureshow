/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.unit.IntOffset
import kotlin.math.roundToInt

/**
 * How much of the picture above the panel to keep for captions (PLAY-12): nothing while two lines ([captions] tall) fit between
 * the buttons and the panel, else that much, as long as the buttons still fit above it. The buttons then stand higher and
 * the words under them, rather than one on the other: a short window with large type leaves little between the two.
 */
internal fun captionRoom(buttonsBottom: Int, panelTop: Int, captions: Int, buttonsHeight: Int, safeTop: Int): Int = when {
    panelTop - buttonsBottom >= captions -> 0
    panelTop - safeTop >= captions + buttonsHeight -> captions
    else -> (panelTop - safeTop - buttonsHeight).coerceAtLeast(0)
}

/** Keep transport over the visible video, using free space beside cards before resorting to letterbox space. */
internal fun touchTransportPlacement(
    width: Int,
    height: Int,
    panelHeight: Int,
    video: Rect,
    blockers: List<Rect>,
    transportWidth: Int,
    transportHeight: Int,
    safeArea: Rect = Rect(0f, 0f, width.toFloat(), height.toFloat()),
    clearance: Float = 0f
): IntOffset {
    val bottom = (height - panelHeight).coerceAtLeast(0).toFloat()
    val left = safeArea.left.coerceIn(0f, width.toFloat())
    val top = safeArea.top.coerceIn(0f, bottom)
    val viewport = Rect(left, top, safeArea.right.coerceIn(left, width.toFloat()), safeArea.bottom.coerceIn(top, bottom))
    val frame = if (video.overlaps(viewport)) video.intersect(viewport) else viewport
    val preferred = frame.center
    val halfWidth = transportWidth / 2f
    val halfHeight = transportHeight / 2f
    fun place(area: Rect): Offset? {
        var free = listOf(area)
        for (bounds in blockers) {
            val blocker = bounds.inflate(clearance.coerceAtLeast(0f))
            free = free.flatMap { room ->
                if (!room.overlaps(blocker)) {
                    listOf(room)
                } else {
                    val overlap = room.intersect(blocker)
                    listOf(
                        Rect(room.left, room.top, overlap.left, room.bottom),
                        Rect(overlap.right, room.top, room.right, room.bottom),
                        Rect(room.left, room.top, room.right, overlap.top),
                        Rect(room.left, overlap.bottom, room.right, room.bottom)
                    )
                }
            }.filter { it.width >= transportWidth && it.height >= transportHeight }
        }
        return free.filter { it.width >= transportWidth && it.height >= transportHeight }.map {
            Offset(
                preferred.x.coerceIn(it.left + halfWidth, it.right - halfWidth),
                if (clearance > 0f && preferred.y !in (it.top + halfHeight)..(it.bottom - halfHeight)) {
                    it.center.y
                } else {
                    preferred.y.coerceIn(it.top + halfHeight, it.bottom - halfHeight)
                }
            )
        }.minByOrNull { (it - preferred).getDistanceSquared() }
    }
    val center = place(frame) ?: place(viewport) ?: preferred
    return IntOffset((center.x - width / 2f).roundToInt(), (center.y - halfHeight).roundToInt().coerceAtLeast(0))
}
