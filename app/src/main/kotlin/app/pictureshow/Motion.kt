/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import android.content.Context
import android.provider.Settings
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.platform.WindowRecomposerPolicy
import androidx.compose.ui.platform.createLifecycleAwareWindowRecomposer

/** SET-28: "Less motion" ends every animation at once, as the system's own setting does; otherwise the system decides. */
internal class ViewerMotion(private val lessMotion: () -> Boolean, private val system: () -> Float) : MotionDurationScale {
    override val scaleFactor: Float get() = if (lessMotion()) 0f else system().takeIf { it.isFinite() && it >= 0f } ?: 1f
}

/** Compose offers one place to scale every animation of every window: the recomposer each window is given. */
@OptIn(InternalComposeUiApi::class)
internal fun followMotionSetting(context: Context) {
    val look = AppearanceSettings.of(context)
    val resolver = context.contentResolver
    val motion = ViewerMotion(look::lessMotion) { Settings.Global.getFloat(resolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) }
    WindowRecomposerPolicy.setFactory { root -> root.createLifecycleAwareWindowRecomposer(motion) }
}
