/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class, androidx.compose.foundation.ExperimentalFoundationApi::class)

package app.pictureshow.desktop

import androidx.compose.foundation.draganddrop.dragAndDropTarget
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draganddrop.DragAndDropEvent
import androidx.compose.ui.draganddrop.DragAndDropTarget
import androidx.compose.ui.draganddrop.DragData
import androidx.compose.ui.draganddrop.dragData
import java.io.File
import java.net.URI

private val SUBTITLE_ENDINGS = setOf("srt", "ass", "ssa", "vtt", "sub", "sup", "smi")

/** The first subtitle among files dropped from the computer, given as file addresses. */
internal fun droppedSubtitle(files: List<String>): File? = files.firstNotNullOfOrNull { address ->
    runCatching { File(URI(address)) }.getOrNull()?.takeIf { it.extension.lowercase() in SUBTITLE_ENDINGS }
}

/** A subtitle file dropped anywhere on the picture shows with it, as in the players people know. */
internal fun Modifier.subtitleDrop(c: DesktopController): Modifier = composed {
    val target = remember(c) {
        object : DragAndDropTarget {
            override fun onDrop(event: DragAndDropEvent): Boolean {
                val file = (event.dragData() as? DragData.FilesList)?.readFiles()?.let(::droppedSubtitle) ?: return false
                c.showSubtitleFile(file)
                return true
            }
        }
    }
    dragAndDropTarget(shouldStartDragAndDrop = { it.dragData() is DragData.FilesList }, target = target)
}
