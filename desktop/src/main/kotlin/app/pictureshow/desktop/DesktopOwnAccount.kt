/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.desktop

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import app.pictureshow.core.Account
import app.pictureshow.core.ClientResult
import app.pictureshow.core.OwnUser
import app.pictureshow.core.tr
import app.pictureshow.ui.look.OutlinedTextField
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.request.CachePolicy
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.toBitmap
import java.awt.FileDialog
import java.awt.Frame
import java.awt.KeyboardFocusManager
import java.io.File
import java.util.Properties
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image

/** Which picture each viewer has, so one kept under the old address isn't shown after a change. */
internal object DesktopProfilePictures {
    private val versions = mutableStateMapOf<String, String>()
    @Volatile private var file: File? = null

    fun load(directory: File) {
        val stored = File(directory, "profile-pictures.properties").also { file = it }
        runCatching { if (stored.exists()) Properties().apply { stored.inputStream().use(::load) }.forEach { (key, value) -> versions["$key"] = "$value" } }
    }

    fun version(serverId: String, userId: String): String? = versions["$serverId/$userId"]

    fun saw(account: Account, user: OwnUser) {
        val key = "${account.server.id}/${account.user.id}"
        val version = user.pictureTag?.takeIf(String::isNotBlank) ?: "none"
        if (versions[key] == version) return
        versions[key] = version
        // A lost file only means that an old picture may be shown until the next look at the account.
        runCatching { file?.outputStream()?.use { out -> Properties().apply { putAll(versions.toMap()) }.store(out, null) } }
    }
}

/** AUTH-30: the viewer's own password and picture, only where the server lets them. */
@Composable
internal fun OwnAccountSection(account: Account, c: DesktopController) {
    val scope = rememberCoroutineScope()
    var changes by remember(account.key) { mutableStateOf(0) }
    val user = produceState<OwnUser?>(null, account.key, changes) {
        (c.ownAccount.read(account) as? ClientResult.Success)?.value?.let { DesktopProfilePictures.saw(account, it); value = it }
    }.value
    if (user?.allowed != true) return
    var busy by remember(account.key) { mutableStateOf(false) }
    var problem by remember(account.key) { mutableStateOf<String?>(null) }
    var password by remember(account.key) { mutableStateOf(false) }
    var said by remember(account.key) { mutableStateOf<String?>(null) }
    fun send(work: suspend () -> String?) {
        if (busy) return
        busy = true; problem = null
        scope.launch { try { problem = work(); changes++ } finally { busy = false } }
    }
    SettingRow(tr("Profile picture"), "") {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            AccountAvatar(account, 40.dp)
            if (user.hasPicture) TextButton({ send { (c.ownAccount.removePicture(account) as? ClientResult.Failure)?.error?.message } }, Modifier.controlFocus().probe("picture:remove"), enabled = !busy) { Text(tr("Remove picture")) }
            QuietButton({
                val chosen = choosePicture()
                if (chosen != null) send {
                    val picture = profilePicture(chosen) ?: return@send tr("This picture can't be opened. Choose another.")
                    (c.ownAccount.setPicture(account, picture.first, picture.second) as? ClientResult.Failure)?.error?.message
                }
            }, modifier = Modifier.controlFocus().probe("picture:choose"), enabled = !busy) { Text(if (busy) tr("Saving…") else tr("Choose a picture")) }
        }
    }
    problem?.let { Text(it, Modifier.semantics { liveRegion = LiveRegionMode.Polite }.probe("picture:problem"), color = MaterialTheme.colorScheme.error) }
    SettingRow(tr("Password"), said.orEmpty()) {
        QuietButton({ said = null; password = true }, modifier = Modifier.controlFocus().probe("password:open")) { Text(tr("Change password")) }
    }
    if (password) ChangePassword(account, user.hasPassword, c, { password = false }) { password = false; said = tr("Password changed") }
}

@Composable
private fun ChangePassword(account: Account, asksCurrent: Boolean, c: DesktopController, onClose: () -> Unit, onChanged: () -> Unit) {
    val scope = rememberCoroutineScope()
    val first = remember { FocusRequester() }
    // Never in the saved state: a password isn't written anywhere.
    var current by remember { mutableStateOf("") }
    var new by remember { mutableStateOf("") }
    var again by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }
    val ready = !busy && new.isNotEmpty() && again.isNotEmpty() && (!asksCurrent || current.isNotEmpty())
    fun change() {
        if (!ready) return
        if (new != again) { problem = tr("The new passwords aren't the same."); return }
        busy = true; problem = null
        scope.launch {
            try {
                when (val answer = c.ownAccount.changePassword(account, current, new)) {
                    is ClientResult.Success -> onChanged()
                    is ClientResult.Failure -> problem = answer.error.message
                }
            } finally { busy = false }
        }
    }
    DesktopDialog(onDismissRequest = { if (!busy) onClose() }, modifier = Modifier.probe("password-dialog"),
        title = { Text(tr("Change password")) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(tr("Every other device signed in as {user} is signed out. This one stays signed in.", "user" to account.user.name))
                if (asksCurrent) PasswordField(tr("Current password"), current, "password:current", !busy, Modifier.focusRequester(first)) { current = it; problem = null }
                PasswordField(tr("New password"), new, "password:new", !busy, if (asksCurrent) Modifier else Modifier.focusRequester(first)) { new = it; problem = null }
                PasswordField(tr("New password again"), again, "password:again", !busy, onDone = ::change) { again = it; problem = null }
                problem?.let { Text(it, Modifier.semantics { liveRegion = LiveRegionMode.Polite }.probe("password:problem"), color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = { Button(::change, enabled = ready, modifier = Modifier.controlFocus(allowInModal = true).probe("password:change")) { Text(if (busy) tr("Saving…") else tr("Change password")) } },
        dismissButton = { TextButton(onClose, enabled = !busy, modifier = Modifier.controlFocus(allowInModal = true).probe("password:cancel")) { Text(tr("Cancel")) } })
    LaunchedEffect(Unit) { withFrameNanos { }; runCatching { first.requestFocus() } }
}

@Composable
private fun PasswordField(label: String, value: String, tag: String, enabled: Boolean, modifier: Modifier = Modifier, onDone: (() -> Unit)? = null, onChange: (String) -> Unit) {
    val focus = LocalFocusManager.current
    var show by remember { mutableStateOf(false) }
    OutlinedTextField(value, onChange, label = { Text(label) }, singleLine = true, enabled = enabled,
        visualTransformation = if (show) VisualTransformation.None else PasswordVisualTransformation(),
        trailingIcon = {
            // For translators: button to reveal or mask the typed password.
            val action = if (show) tr("Hide") else tr("Show")
            val spoken = if (show) tr("Hide password") else tr("Show password")
            TextButton({ show = !show }, Modifier.controlFocus(allowInModal = true).semantics { contentDescription = spoken }) { Text(action) }
        },
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = if (onDone == null) ImeAction.Next else ImeAction.Done, autoCorrectEnabled = false),
        keyboardActions = KeyboardActions(onNext = { focus.moveFocus(FocusDirection.Down) }, onDone = { onDone?.invoke() }),
        modifier = modifier.fillMaxWidth().probe(tag))
}

private val PICTURE_ENDINGS = listOf("jpg", "jpeg", "png", "webp", "gif", "bmp")

/** The computer's own window for choosing a file. */
private fun choosePicture(): File? {
    val dialog = FileDialog(KeyboardFocusManager.getCurrentKeyboardFocusManager().activeWindow as? Frame, tr("Choose a picture"), FileDialog.LOAD)
    dialog.setFilenameFilter { _, name -> name.substringAfterLast('.').lowercase() in PICTURE_ENDINGS }
    // Windows takes no filter, only a pattern in the name.
    if (System.getProperty("os.name").startsWith("Windows")) dialog.file = PICTURE_ENDINGS.joinToString(";") { "*.$it" }
    dialog.isVisible = true
    return dialog.files.firstOrNull()
}

/** A camera's photo is many megabytes and carries where it was taken; the server gets a small copy without that. */
private suspend fun profilePicture(file: File): Pair<ByteArray, String>? = withContext(Dispatchers.IO) {
    runCatching {
        val request = ImageRequest.Builder(PlatformContext.INSTANCE).data(file).size(PICTURE_SIDE)
            .memoryCachePolicy(CachePolicy.DISABLED).diskCachePolicy(CachePolicy.DISABLED).build()
        val bitmap = (SingletonImageLoader.get(PlatformContext.INSTANCE).execute(request) as? SuccessResult)?.image?.toBitmap() ?: return@runCatching null
        val opaque = bitmap.computeIsOpaque()
        Image.makeFromBitmap(bitmap).encodeToData(if (opaque) EncodedImageFormat.JPEG else EncodedImageFormat.PNG, 90)?.bytes?.let { it to if (opaque) "image/jpeg" else "image/png" }
    }.getOrNull()
}

private const val PICTURE_SIDE = 800
