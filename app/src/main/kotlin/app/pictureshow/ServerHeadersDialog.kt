/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.Button
import androidx.tv.material3.ButtonDefaults
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import app.pictureshow.core.CustomHeader
import app.pictureshow.core.HeaderValidationResult
import app.pictureshow.core.Server
import app.pictureshow.core.serverHeaderOrigin
import app.pictureshow.core.validateCustomHeader
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * AUTH-21: TV dialog for entering per-server custom HTTP headers (Cloudflare Zero Trust, reverse proxies).
 * Saved values are never displayed again after entry; only header names and a masked indicator appear.
 */
@Composable
internal fun TvServerHeadersDialog(
    serverTitle: String?,
    savedNames: List<String>,
    onAdd: suspend (CustomHeader) -> Unit,
    onRemove: suspend (String) -> Unit,
    onDismiss: () -> Unit,
    problem: HeaderProblem? = null,
    onRetry: (suspend () -> Unit)? = null,
    missingNames: Set<String> = emptySet(),
    onClear: (() -> Unit)? = null
) {
    var name by remember { mutableStateOf("") }
    var value by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val focusManager = LocalFocusManager.current

    val names = (savedNames + missingNames).distinctBy(String::lowercase)
    LaunchedEffect(problem, names) { error = null }

    fun submit() {
        val replacing = names.any { it.equals(name.trim(), ignoreCase = true) }
        when (val result = validateCustomHeader(name, value, names.size, replacing)) {
            is HeaderValidationResult.Valid -> {
                scope.launch {
                    error = runHeaderEdit { onAdd(result.header) }
                    if (error == null) {
                        name = ""
                        value = ""
                    }
                }
            }
            is HeaderValidationResult.Invalid -> {
                error = result.message
            }
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Column(
            Modifier
                .widthIn(max = 680.dp)
                .fillMaxWidth(0.86f)
                .background(Color(0xFF161B28), RoundedCornerShape(16.dp))
                .verticalScroll(rememberScrollState())
                .padding(28.dp)
                .testTag("server-headers:dialog"),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                if (serverTitle.isNullOrBlank()) "Custom headers" else "Custom headers · $serverTitle",
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.SemiBold,
                color = Color.White,
                modifier = Modifier.semantics { heading() }
            )
            if (names.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    names.forEach { savedName ->
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .background(Color(0xFF1F2638), RoundedCornerShape(10.dp))
                                .padding(horizontal = 14.dp, vertical = 10.dp)
                                .testTag("server-headers:item:$savedName"),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(
                                    savedName,
                                    style = MaterialTheme.typography.titleSmall,
                                    color = Color.White,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    if (savedName in missingNames) "Needs re-entry" else "••••••••",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = Color(0xFF97A0B3)
                                )
                            }
                            Action(
                                "Remove",
                                modifier = Modifier.testTag("server-headers:remove:$savedName")
                            ) { scope.launch { error = runHeaderEdit { onRemove(savedName) } } }
                        }
                    }
                }
            }
            RemoteField(
                label = "Header name",
                value = name,
                onValue = {
                    name = it
                    error = null
                },
                initial = true,
                onDone = { focusManager.moveFocus(FocusDirection.Down) }
            )
            RemoteField(
                label = "Header value",
                value = value,
                onValue = {
                    value = it
                    error = null
                },
                password = true,
                onDone = ::submit
            )
            Message(error ?: problem?.message)
            if (problem != null && problem != HeaderProblem.HTTPS_REQUIRED && onRetry != null) {
                Action("Try again") { scope.launch { error = runHeaderEdit(onRetry) } }
            }
            if (onClear != null) Action("Clear saved headers", onClick = onClear)
            Spacer(Modifier.height(4.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Button(
                    onClick = ::submit,
                    colors = ButtonDefaults.colors(
                        containerColor = Color(0xFFF1F3F8),
                        contentColor = Color(0xFF10131C),
                        focusedContainerColor = Color.White,
                        focusedContentColor = Color(0xFF10131C),
                        pressedContainerColor = Color.White,
                        pressedContentColor = Color(0xFF10131C)
                    ),
                    modifier = Modifier.testTag("server-headers:add")
                ) { Text("Add header") }
                Button(
                    onClick = onDismiss,
                    colors = ButtonDefaults.colors(
                        containerColor = Color(0xFF252C3D),
                        contentColor = Color(0xFFD8DEE9),
                        focusedContainerColor = Color.White,
                        focusedContentColor = Color(0xFF10131C),
                        pressedContainerColor = Color.White,
                        pressedContentColor = Color(0xFF10131C)
                    ),
                    modifier = Modifier.testTag("server-headers:done")
                ) { Text("Done") }
            }
        }
    }
}

/** AUTH-21: Touch dialog for entering per-server custom HTTP headers without ever revealing saved values. */
@Composable
internal fun TouchServerHeadersDialog(
    serverTitle: String?,
    savedNames: List<String>,
    onAdd: suspend (CustomHeader) -> Unit,
    onRemove: suspend (String) -> Unit,
    onDismiss: () -> Unit,
    problem: HeaderProblem? = null,
    onRetry: (suspend () -> Unit)? = null,
    missingNames: Set<String> = emptySet(),
    onClear: (() -> Unit)? = null
) {
    var name by remember { mutableStateOf("") }
    var value by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    val names = (savedNames + missingNames).distinctBy(String::lowercase)
    LaunchedEffect(problem, names) { error = null }

    fun submit() {
        val replacing = names.any { it.equals(name.trim(), ignoreCase = true) }
        when (val result = validateCustomHeader(name, value, names.size, replacing)) {
            is HeaderValidationResult.Valid -> {
                scope.launch {
                    error = runHeaderEdit { onAdd(result.header) }
                    if (error == null) {
                        name = ""
                        value = ""
                    }
                }
            }
            is HeaderValidationResult.Invalid -> {
                error = result.message
            }
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            androidx.compose.material3.Text(
                if (serverTitle.isNullOrBlank()) "Custom headers" else "Custom headers · $serverTitle"
            )
        },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                names.forEach { savedName ->
                    Row(
                        Modifier.fillMaxWidth().testTag("touch:server-headers:item:$savedName"),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(Modifier.weight(1f)) {
                            androidx.compose.material3.Text(savedName, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            androidx.compose.material3.Text(if (savedName in missingNames) "Needs re-entry" else "••••••••")
                        }
                        TextButton(onClick = { scope.launch { error = runHeaderEdit { onRemove(savedName) } } }) {
                            androidx.compose.material3.Text("Remove")
                        }
                    }
                }
                OutlinedTextField(
                    value = name,
                    onValueChange = {
                        name = it
                        error = null
                    },
                    label = { androidx.compose.material3.Text("Header name") },
                    placeholder = { androidx.compose.material3.Text("CF-Access-Client-Id") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, imeAction = ImeAction.Next),
                    modifier = Modifier.fillMaxWidth().testTag("touch:server-headers:name")
                )
                OutlinedTextField(
                    value = value,
                    onValueChange = {
                        value = it
                        error = null
                    },
                    label = { androidx.compose.material3.Text("Header value") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(
                        autoCorrectEnabled = false,
                        keyboardType = KeyboardType.Password,
                        imeAction = ImeAction.Done
                    ),
                    modifier = Modifier.fillMaxWidth().testTag("touch:server-headers:value")
                )
                TouchMessage(error ?: problem?.message)
                if (problem != null && problem != HeaderProblem.HTTPS_REQUIRED && onRetry != null) {
                    TouchSecondaryAction("Try again") { scope.launch { error = runHeaderEdit(onRetry) } }
                }
                if (onClear != null) TouchSecondaryAction("Clear saved headers", onClick = onClear)
            }
        },
        confirmButton = {
            TextButton(onClick = ::submit, modifier = Modifier.testTag("touch:server-headers:add")) {
                androidx.compose.material3.Text("Add")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, modifier = Modifier.testTag("touch:server-headers:done")) {
                androidx.compose.material3.Text("Done")
            }
        }
    )
}

@Composable
internal fun SavedServerHeadersDialog(store: ServerHeadersStore, server: Server, serverTitle: String?, tv: Boolean, onDismiss: () -> Unit) {
    val scope = rememberCoroutineScope()
    val savedNames by store.savedNames.collectAsStateWithLifecycle(emptyMap())
    val issues by store.issues.collectAsStateWithLifecycle(HeaderIssues())
    val names = serverHeaderOrigin(server.url)?.let(savedNames::get)
    val problem = issues.forDialog(server.url)
    var confirming by remember(server.url) { mutableStateOf(false) }
    var clearing by remember(server.url) { mutableStateOf(false) }
    var clearError by remember(server.url) { mutableStateOf<String?>(null) }
    val add: suspend (CustomHeader) -> Unit = { withContext(Dispatchers.IO) { store.addHeader(server.url, it) } }
    val remove: suspend (String) -> Unit = { withContext(Dispatchers.IO) { store.removeHeader(server.url, it) } }
    val retry: suspend () -> Unit = { withContext(Dispatchers.IO) { store.load() } }
    val clear: (() -> Unit)? = if (names != null || problem != null) {
        {
            clearError = null
            confirming = true
        }
    } else {
        null
    }
    if (tv) {
        TvServerHeadersDialog(serverTitle, names?.names.orEmpty(), add, remove, onDismiss, problem, retry, names?.missing.orEmpty(), clear)
    } else {
        TouchServerHeadersDialog(
            serverTitle, names?.names.orEmpty(), add, remove, onDismiss, problem, retry, names?.missing.orEmpty(), clear
        )
    }
    if (confirming) {
        val cancel = { if (!clearing) confirming = false }
        val confirm: () -> Unit = {
            if (!clearing) {
                clearing = true
                scope.launch {
                    clearError = runHeaderEdit { withContext(Dispatchers.IO) { store.clearHeaders(server.url) } }
                    clearing = false
                    if (clearError == null) confirming = false
                }
            }
        }
        if (tv) {
            Dialog(
                onDismissRequest = cancel,
                properties = DialogProperties(dismissOnBackPress = !clearing, dismissOnClickOutside = !clearing)
            ) {
                Column(
                    Modifier.background(Color(0xFF161B28), RoundedCornerShape(16.dp)).padding(28.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text("Clear saved headers?", style = MaterialTheme.typography.headlineSmall)
                    Message(clearError)
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Action("Cancel", initial = true, enabled = !clearing, onClick = cancel)
                        Action("Clear headers", enabled = !clearing, onClick = confirm)
                    }
                }
            }
        } else {
            AlertDialog(
                onDismissRequest = cancel,
                title = { androidx.compose.material3.Text("Clear saved headers?") },
                text = { TouchMessage(clearError) },
                confirmButton = {
                    TextButton(onClick = confirm, enabled = !clearing) {
                        androidx.compose.material3.Text("Clear headers", color = androidx.compose.material3.MaterialTheme.colorScheme.error)
                    }
                },
                dismissButton = { TextButton(onClick = cancel, enabled = !clearing) { androidx.compose.material3.Text("Cancel") } }
            )
        }
    }
}

internal data class HomeHeaderRecovery(val message: String, val open: () -> Unit)

@Composable
internal fun homeHeaderRecovery(server: Server, serverTitle: String?, tv: Boolean, onRecovered: () -> Unit): HomeHeaderRecovery? {
    val store = remember { org.koin.mp.KoinPlatform.getKoinOrNull()?.getOrNull<ServerHeadersStore>() } ?: return null
    val issues by store.issues.collectAsStateWithLifecycle(HeaderIssues())
    val problem = issues.forRequest(server.url)
    var wasBlocked by remember(server.url) { mutableStateOf(false) }
    var showDialog by remember(server.url) { mutableStateOf(false) }
    val recover by rememberUpdatedState(onRecovered)
    LaunchedEffect(problem) {
        if (problem == null && wasBlocked) recover()
        wasBlocked = problem != null
    }
    if (showDialog) SavedServerHeadersDialog(store, server, serverTitle, tv) { showDialog = false }
    return problem?.let { HomeHeaderRecovery(it.message) { showDialog = true } }
}

private suspend fun runHeaderEdit(edit: suspend () -> Unit): String? = try {
    edit()
    null
} catch (e: CancellationException) {
    throw e
} catch (e: HeaderEditException) {
    e.problem.message
} catch (_: Exception) {
    HeaderProblem.RETRY.message
}
