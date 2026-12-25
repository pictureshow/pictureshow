/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.edit
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import app.pictureshow.core.cleanDeviceName
import app.pictureshow.core.tr
import app.pictureshow.ui.DarkLook
import app.pictureshow.ui.TvLook
import app.pictureshow.ui.look.OutlinedTextField

/** SET-32: what Pictureshow puts in the row a TV's own home screen keeps for things to watch. */
internal enum class LauncherTitles { WatchingAndNext, Watching, Nothing }

/** SET-32: how this device presents itself outside Pictureshow. */
internal class DeviceChoices(context: Context) {
    private val stored = context.applicationContext.getSharedPreferences("device", Context.MODE_PRIVATE)

    /** Null goes by the device's own name. */
    var name: String?
        get() = stored.getString("name", null)?.takeIf(String::isNotBlank)
        set(value) = stored.edit { putString("name", cleanDeviceName(value)) }

    /** Whether a signed-in TV shows a code when a new device at home asks for one (JOIN-02). */
    var findable: Boolean
        get() = stored.getBoolean("findable", true)
        set(value) = stored.edit { putBoolean("findable", value) }

    var launcher: LauncherTitles
        get() = LauncherTitles.entries.find { it.name == stored.getString("launcher", null) } ?: LauncherTitles.WatchingAndNext
        set(value) = stored.edit { putString("launcher", value.name) }
}

@Composable
internal fun nameOfThisDevice(touch: Boolean): String =
    onThisDevice(touch, tr("Name of this TV"), tr("Name of this phone"), tr("Name of this tablet"))

@Composable
internal fun DeviceNameDialog(current: String, touch: Boolean, onDone: () -> Unit, onSave: (String) -> Unit) {
    var name by rememberSaveable { mutableStateOf(current) }
    val save = {
        onSave(name)
        onDone()
    }
    if (touch) {
        AlertDialog(
            onDismissRequest = onDone,
            title = { androidx.compose.material3.Text(nameOfThisDevice(true)) },
            text = {
                OutlinedTextField(
                    name,
                    { name = it },
                    singleLine = true,
                    label = { androidx.compose.material3.Text(tr("Name")) },
                    modifier = Modifier.fillMaxWidth().testTag("device-name:field")
                )
            },
            confirmButton = {
                TextButton(onClick = save, modifier = Modifier.heightIn(min = 48.dp).testTag("device-name:save")) {
                    androidx.compose.material3.Text(tr("Save"))
                }
            },
            dismissButton = {
                TextButton(onClick = onDone, modifier = Modifier.heightIn(min = 48.dp)) { androidx.compose.material3.Text(tr("Cancel")) }
            }
        )
        return
    }
    Dialog(onDismissRequest = onDone, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(
            Modifier.widthIn(
                max = 560.dp
            ).fillMaxWidth(0.7f).background(DarkLook.panel, RoundedCornerShape(TvLook.panelRadius)).padding(28.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Text(
                nameOfThisDevice(false),
                style = MaterialTheme.typography.headlineSmall,
                color = DarkLook.text,
                modifier = Modifier.semantics { heading() }
            )
            RemoteField(tr("Name"), name, { name = it }, initial = true)
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Action(tr("Save"), Modifier.testTag("device-name:save"), onClick = save)
                Action(tr("Cancel"), onClick = onDone)
            }
        }
    }
}
