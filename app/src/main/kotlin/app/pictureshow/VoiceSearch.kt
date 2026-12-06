/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.speech.RecognizerIntent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalContext
import app.pictureshow.core.voiceSearchQuery

/** CAT-14: platform voice input bridge for TV Search; overridable in tests via [LocalVoiceSearchController]. */
internal interface VoiceSearchController {
    val available: Boolean

    fun start(onResult: (String) -> Unit, onUnavailable: () -> Unit)
}

internal val LocalVoiceSearchController = staticCompositionLocalOf<VoiceSearchController?> { null }

internal fun voiceSearchIntent(prompt: String): Intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
    putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
    putExtra(RecognizerIntent.EXTRA_PROMPT, prompt)
}

@Composable
internal fun rememberVoiceSearchController(prompt: String): VoiceSearchController {
    LocalVoiceSearchController.current?.let { return it }
    val context = LocalContext.current
    val intent = remember(prompt) { voiceSearchIntent(prompt) }
    val available = remember(context, intent) {
        runCatching { context.packageManager.resolveActivity(intent, 0) != null }.getOrDefault(false)
    }
    var pendingCallback by remember { mutableStateOf<((String) -> Unit)?>(null) }
    val currentPrompt by rememberUpdatedState(prompt)
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val callback = pendingCallback
        pendingCallback = null
        if (result.resultCode == Activity.RESULT_OK && callback != null) {
            val transcripts = result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)
            voiceSearchQuery(transcripts)?.let(callback)
        }
    }
    return remember(available, launcher) {
        object : VoiceSearchController {
            override val available: Boolean get() = available

            override fun start(onResult: (String) -> Unit, onUnavailable: () -> Unit) {
                pendingCallback = onResult
                try {
                    launcher.launch(voiceSearchIntent(currentPrompt))
                } catch (_: ActivityNotFoundException) {
                    pendingCallback = null
                    onUnavailable()
                }
            }
        }
    }
}
