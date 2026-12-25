/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.desktop

import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.window.DefaultWindowExceptionHandlerFactory
import androidx.compose.ui.window.WindowExceptionHandler
import androidx.compose.ui.window.WindowExceptionHandlerFactory

/** Failure location without exception messages: native messages may contain
 * authenticated stream URLs, paths or request headers. No media data is logged. */
internal fun recordDesktopPlayerFailure(stage: String, error: Throwable) {
    val seen = java.util.Collections.newSetFromMap(java.util.IdentityHashMap<Throwable, Boolean>())
    var cause: Throwable? = error
    while (cause != null && seen.add(cause) && seen.size <= 8) {
        val current = cause
        System.err.println("DESKTOP_PLAYER_FAILURE stage=$stage type=${current.javaClass.name}")
        current.stackTrace.filter { it.className.startsWith("app.pictureshow.desktop.") }.take(12)
            .forEach { System.err.println("DESKTOP_PLAYER_FRAME ${it.className}.${it.methodName}:${it.lineNumber}") }
        cause = current.cause
    }
}

/**
 * A panel or menu is a layer of its own. When the window gets so narrow that its page is laid out anew, the layer goes while Compose is
 * still telling every layer the new size, and it complains about the one that is gone. There is nothing left to do for it.
 */
internal fun layerIsGone(e: Throwable): Boolean =
    generateSequence(e) { it.cause }.take(8).any { it.message == "RootNodeOwner is already disposed" }

/**
 * Whatever goes wrong under a key or a click ends there: the press does nothing, and the app goes on. Everything else is Compose's to show.
 * Given to every window through Compose's own factory: a handler set on the window itself is replaced at its next change of size.
 */
@OptIn(ExperimentalComposeUiApi::class)
internal fun goingOn(smoke: Boolean) = WindowExceptionHandlerFactory { window ->
    val ordinary = DefaultWindowExceptionHandlerFactory.exceptionHandler(window)
    WindowExceptionHandler { e ->
        recordDesktopPlayerFailure("window", e)
        if (smoke || !underInput(e) && !layerIsGone(e)) ordinary.onException(e)
    }
}

/** Thrown by what a key or a click set off, and not while the page itself was being drawn. */
internal fun underInput(e: Throwable): Boolean = e.stackTrace.any { it.methodName in setOf("processKeyEvent", "processMouseEvent", "processMouseMotionEvent", "processMouseWheelEvent") } &&
    e.stackTrace.none { it.className.startsWith("androidx.compose.runtime.") && ("Recompos" in it.className || "Composer" in it.className || "CompositionImpl" in it.className) }
