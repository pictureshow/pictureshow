/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.desktop

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.pictureshow.core.*
import app.pictureshow.core.join.*
import app.pictureshow.core.join.JoinSession.Answer
import app.pictureshow.core.join.JoinSession.Outcome
import app.pictureshow.touchActionIcon
import app.pictureshow.ui.WideLook
import app.pictureshow.ui.LocalLook
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

private fun Modifier.polite() = semantics { liveRegion = LiveRegionMode.Polite }

@Composable
private fun Quiet(text: String, modifier: Modifier = Modifier) = Text(text, modifier.polite(), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)

@Composable
private fun Waiting(words: String) = Row(Modifier.heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
    CircularProgressIndicator(Modifier.size(18.dp), color = MaterialTheme.colorScheme.onSurfaceVariant, strokeWidth = 2.dp)
    Quiet(words)
}

/** A device that can be picked: what it is, and what happens then. */
@Composable
internal fun JoinDeviceCard(device: JoinDevice, line: String, tag: String, modifier: Modifier = Modifier, onClick: () -> Unit) = Surface(
    onClick, modifier.fillMaxWidth().pressed().probe(tag).controlFocus(RoundedCornerShape(14.dp), allowInModal = true), shape = RoundedCornerShape(14.dp), color = LocalLook.current.panel
) {
    Row(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        // A tablet has no picture of its own here.
        Icon(touchActionIcon(when (device.kind) { JoinKind.TV -> "tv"; JoinKind.COMPUTER -> "computer"; JoinKind.PHONE, JoinKind.TABLET -> "phone" }), null, Modifier.size(22.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Column(Modifier.weight(1f)) {
            Text(nameOf(device), style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(line, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Icon(touchActionIcon("chevron-right"), null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** Dark on white with four empty places around it, whatever the page looks like: that is what a camera reads. */
@Composable
private fun QrCard(text: String, size: Dp) {
    val matrix = remember(text) { encodeQrCode(text) } ?: return
    val words = tr("QR code for Pictureshow on your other device")
    Canvas(Modifier.size(size).clip(RoundedCornerShape(14.dp)).background(Color.White).probe("join:qr").semantics { contentDescription = words }) {
        // Whole dots, or thin lines show between them.
        val dot = kotlin.math.floor(minOf(this.size.width, this.size.height) / (matrix.size + 8))
        val start = Offset((this.size.width - dot * matrix.size) / 2, (this.size.height - dot * matrix.size) / 2)
        for (y in 0 until matrix.size) for (x in 0 until matrix.size) if (matrix[x, y]) drawRect(Color.Black, Offset(start.x + x * dot, start.y + y * dot), Size(dot, dot))
    }
}

@Composable
private fun CodeDigits(code: String) {
    val spoken = tr("Code {code}", "code" to code.toList().joinToString(" "))
    Text(code.chunked(3).joinToString(" "), Modifier.probe("join:code").semantics { contentDescription = spoken; liveRegion = LiveRegionMode.Polite }, style = MaterialTheme.typography.displayMedium)
}

/** Six boxes over one field. [typing]: the question it answers, null while nothing can be typed. */
@Composable
private fun CodeField(typing: Any?, wrong: Answer?, onCode: (JoinSecret) -> Unit) {
    // Every new question starts empty.
    var digits by remember(typing) { mutableStateOf("") }
    val field = remember { FocusRequester() }
    val spoken = tr("Code, six digits")
    LaunchedEffect(typing) { if (typing != null) { withFrameNanos { }; runCatching { field.requestFocus() } } }
    BasicTextField(
        digits, { new ->
            val plain = new.mapNotNull { it.digitToIntOrNull() }.take(6).joinToString("")
            if (typing != null && plain != digits) { digits = plain; JoinSecret.typed(plain)?.let(onCode) }
        },
        Modifier.focusRequester(field).probe("join:code-field").semantics { contentDescription = spoken },
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword, autoCorrectEnabled = false), singleLine = true, cursorBrush = SolidColor(Color.Transparent),
        decorationBox = {
            Row(Modifier.padding(vertical = 8.dp).alpha(if (typing == null) .5f else 1f), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                repeat(6) { place ->
                    val here = typing != null && place == digits.length
                    Box(Modifier.size(44.dp, 56.dp).background(LocalLook.current.panel, RoundedCornerShape(10.dp))
                        .border(if (here) 2.dp else 1.dp, if (here) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.outline, RoundedCornerShape(10.dp)), contentAlignment = Alignment.Center) {
                        Text(digits.getOrNull(place)?.toString().orEmpty(), style = MaterialTheme.typography.headlineSmall)
                    }
                }
            }
        }
    )
    when (wrong) {
        Answer.WRONG -> tr("That wasn't the code. Try again.")
        Answer.WRONG_NEW_CODE -> tr("That wasn't the code. There's a new one now.")
        else -> null
    }?.let { Text(it, Modifier.polite(), color = MaterialTheme.colorScheme.error) }
}

// This computer as the new device

/** What the first page knows of the ways in without a password. Null away from home, and where a page is drawn without the app around it. */
internal class NewComputerPage(val computer: DesktopNewComputer) {
    /** The television whose code is typed. */
    var picked by mutableStateOf<JoinNewPhone.Helper?>(null)
    var asked by mutableStateOf(!computer.asksFirst)
}

@Composable
internal fun rememberNewComputer(c: AuthActions): NewComputerPage? {
    val page = remember(c) { c.newComputer()?.let(::NewComputerPage) } ?: return null
    LaunchedEffect(page, page.asked) { if (page.asked) page.computer.wait() }
    val shown by page.computer.device.step.collectAsState()
    val typed by page.computer.typing.step.collectAsState()
    // Whichever of the two lets this computer in, the page is about that one.
    LaunchedEffect(shown) { if (shown == JoinNewDevice.Step.SigningIn) page.picked = null }
    val arrival = (shown as? JoinNewDevice.Step.Ended)?.arrival ?: (typed as? JoinNewPhone.Step.Ended)?.arrival
    LaunchedEffect(arrival) { if (arrival is JoinArrival.SignedIn) page.computer.accept(arrival) }
    return page
}

/** Address and name came over without a key; null while there is nothing to ask. */
@Composable
internal fun NewComputerPage.offered(): JoinArrival.Password? {
    val shown by computer.device.step.collectAsState()
    val typed by computer.typing.step.collectAsState()
    return ((shown as? JoinNewDevice.Step.Ended)?.arrival ?: (typed as? JoinNewPhone.Step.Ended)?.arrival) as? JoinArrival.Password
}

/** The televisions at home that are signed in, above the servers. */
@Composable
internal fun SignedInHere(page: NewComputerPage) {
    val cards by page.computer.typing.cards.collectAsState()
    if (cards.isEmpty()) return
    Text(tr("Found at home"), Modifier.semantics { heading() }, style = MaterialTheme.typography.titleMedium)
    cards.forEachIndexed { i, one -> JoinDeviceCard(one.device, tr("Signed in. Type the code it shows."), "join:helper:$i") { page.picked = one } }
}

/** Beside the servers, or [under] them: the code and the QR another device lets this computer in with. Nothing until one could. */
@Composable
internal fun NewComputerCode(page: NewComputerPage, modifier: Modifier = Modifier, under: Boolean = false) {
    val shown by page.computer.device.shown.collectAsState()
    val step by page.computer.device.step.collectAsState()
    val signingIn = step == JoinNewDevice.Step.SigningIn
    if (page.asked && shown == null && !signingIn) return
    Surface(modifier.probe("join:new-computer"), shape = RoundedCornerShape(16.dp), color = LocalLook.current.panel) {
        Column(Modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            val now = shown
            val kept by produceState(false, now == null) {
                while (now != null && page.computer.asksFirst) { value = withContext(Dispatchers.IO) { windowsKeepsOthersOut() }; delay(2_000) }
                value = false
            }
            Text(if (signingIn) tr("Continue on your other device") else tr("Already have Pictureshow on another device?"), Modifier.semantics { heading() }, style = MaterialTheme.typography.titleLarge)
            if (signingIn) { Quiet(tr("It asks whether to let this computer in.")); return@Column }
            val ended = (step as? JoinNewDevice.Step.Ended)?.let { over ->
                when (over.arrival) {
                    null -> tr("The connection to your other device broke off. Try again.")
                    JoinArrival.NotReached -> tr("This computer can't reach your server. Check that both are on the same network.")
                    JoinArrival.Refused -> tr("Your other device didn't let this computer in.")
                    JoinArrival.SomethingElse -> tr("Something else was let in, not this computer. Look at the devices on your server.")
                    is JoinArrival.SignedIn, is JoinArrival.Password -> null
                }
            }
            if (ended != null) Text(ended, Modifier.polite())
            else if (kept) {
                Text(tr("Windows keeps your other devices from reaching this computer. Choose Allow when it asks, or tick Pictureshow in the firewall settings."), Modifier.polite())
                QuietButton({ runCatching { ProcessBuilder("control.exe", "/name", "Microsoft.WindowsFirewall", "/page", "pageConfigureApps").start() } },
                    Modifier.controlFocus().heightIn(min = 48.dp).probe("join:firewall")) { Text(tr("Firewall settings")) }
            }
            else Quiet(if (page.asked) tr("Open Settings → Account → Add a device there. Scan this, or type the code.") else tr("It can sign this computer in, without a password. Windows may ask whether Pictureshow can use your network: choose Allow."))
            if (now == null) QuietButton({ page.asked = true }, Modifier.controlFocus().heightIn(min = 48.dp).probe("join:show-code")) { Text(tr("Show a code")) }
            else {
                // Under the servers the window's edge comes sooner: the digits, which people look for, stay above it.
                if (under) now.code?.let { CodeDigits(it) }
                QrCard(now.ticket, 208.dp)
                if (!under) now.code?.let { CodeDigits(it) }
            }
        }
    }
}

/** The code on the television that was picked, typed here; or what became of it. In place of the servers. */
@Composable
internal fun ColumnScope.NewComputerTyping(page: NewComputerPage, picked: JoinNewPhone.Helper) {
    val typing = page.computer.typing
    val step by typing.step.collectAsState()
    val name = nameOf(picked.device)
    // It stays on its page however long the code takes.
    LaunchedEffect(picked) { typing.join(picked, page.computer.typed) }
    val ended = when (val now = step) {
        JoinNewPhone.Step.TooManyTries -> tr("That wasn't the code. Check that you picked the right screen.")
        is JoinNewPhone.Step.Ended -> when (now.arrival) {
            null -> tr("The connection to {tv} broke off. Try again.", "tv" to name)
            JoinArrival.NotReached -> tr("This computer can't reach your server. Check that both are on the same network.")
            JoinArrival.Refused -> tr("{tv} didn't let this computer in.", "tv" to name)
            JoinArrival.SomethingElse -> tr("Something else answered instead of your server. You're not signed in. Look at your devices on {tv}.", "tv" to name)
            is JoinArrival.SignedIn, is JoinArrival.Password -> null
        }
        else -> null
    }
    when {
        ended != null -> Text(ended, Modifier.polite())
        step == JoinNewPhone.Step.NoCode -> Waiting(tr("Open Settings → Account → Add a device there."))
        else -> {
            val now = step as? JoinNewPhone.Step.Typing
            CodeField(now, now?.wrong) { page.computer.typed.trySend(it) }
            if (step == JoinNewPhone.Step.SigningIn || step is JoinNewPhone.Step.Ended) Waiting(tr("Signing in…"))
            if (now?.twin == true) Quiet(tr("Another device here has the same name. If this one shows no code, go back and pick the other."))
        }
    }
    QuietButton({ page.picked = null }, Modifier.controlFocus().heightIn(min = 48.dp).probe("join:back")) { Text(tr("Back")) }
}

// This computer letting others in

/** JOIN-08, AUTH-15: Settings → Account → Add a device. The viewer's PIN stands before all of it. */
@Composable
internal fun AddDeviceSection(account: Account, c: DesktopController) {
    var open by remember(account.key) { mutableStateOf(false) }
    val opener = remember { FocusRequester() }
    SettingRow(tr("Add a device"), tr("Signs in your phone, TV or another computer as you, without a password.")) {
        Box {
            QuietButton({ c.pins.askBeforeApproving(account) { open = true } }, Modifier.focusRequester(opener).controlFocus().probe("settings:add-device")) { Text(tr("Add a device")) }
            AddDeviceSheet(open, opener, account, c) { open = false }
        }
    }
    val away by c.outOfSight.collectAsState()
    LaunchedEffect(away) { if (away) open = false }
    LaunchedEffect(open) {
        if (!open) return@LaunchedEffect
        untilItSlept()
        open = false
    }
    // JOIN-09: a PIN typed here counts for whoever sits here now.
    LaunchedEffect(open) {
        if (!open || c.pins.lock(account.key) == null) return@LaunchedEffect
        c.untilNobodyIsHere()
        open = false
    }
}

@Composable
private fun BoxScope.AddDeviceSheet(open: Boolean, opener: FocusRequester, account: Account, c: DesktopController, onClose: () -> Unit) {
    val letting = remember(account) { c.lettingIn(account) }
    // Apart from the work below, which may take a moment to end: how it went is told outside as soon as the page is gone.
    DisposableEffect(open, letting) { letting.seen = open; onDispose { letting.seen = false } }
    LaunchedEffect(open, letting) { if (open) letting.run() }
    val step by letting.typing.step.collectAsState()
    val card by letting.showing.step.collectAsState()
    val found by letting.typing.found.collectAsState()
    val access by letting.withAccess.collectAsState()
    val looking = step == JoinPhoneHelper.Step.Looking && card == JoinHelper.Step.Quiet
    // After the yes nothing takes it back: the page may be closed, and it is told how it ended.
    val going = step is JoinPhoneHelper.Step.LettingIn || card is JoinHelper.Step.LettingIn
    val person = account.user.name
    val title = when (val now = step) {
        is JoinPhoneHelper.Step.Typing -> tr("Enter the code shown on {tv}", "tv" to nameOf(now.device))
        is JoinPhoneHelper.Step.Question -> if (now.name.isEmpty()) tr("Let the new device in?") else tr("Let {device} in?", "device" to now.name)
        is JoinPhoneHelper.Step.LettingIn -> if (now.name.isEmpty()) tr("Letting the new device in…") else tr("Letting {device} in…", "device" to now.name)
        else -> when (val shown = card) {
            is JoinHelper.Step.Showing -> tr("{device} wants to join", "device" to nameOf(shown.device))
            is JoinHelper.Step.Question -> if (shown.name.isEmpty()) tr("Let the new device in?") else tr("Let {device} in?", "device" to shown.name)
            is JoinHelper.Step.LettingIn -> if (shown.name.isEmpty()) tr("Letting the new device in…") else tr("Letting {device} in…", "device" to shown.name)
            else -> tr("Add a device")
        }
    }
    DesktopSheet(open, title, opener, { if (!looking && !going) letting.back(); onClose() }, width = WideLook.sheetWidth, side = true, tag = "add-device-sheet",
        page = if (looking) "looking" else title, onBack = if (looking || going) null else letting::back) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            when {
                looking -> LookingForNew(found, letting::pick) { onClose(); c.approval.open() }
                card != JoinHelper.Step.Quiet -> when (val now = card) {
                    is JoinHelper.Step.Showing -> { CodeDigits(now.code); Quiet(tr("Type this there. For your own devices only: it can do everything you can.")) }
                    is JoinHelper.Step.Question -> Question(person, access, letting::answer)
                    is JoinHelper.Step.Ended -> Ended(outcomeWords(now.name, now.person, now.outcome), now.outcome, letting::back)
                    else -> Waiting(tr("Just a moment…"))
                }
                else -> when (val now = step) {
                    is JoinPhoneHelper.Step.Typing -> {
                        CodeField(now, now.wrong) { letting.typed.trySend(it) }
                        if (found.count { it.device == now.device } > 1) Quiet(tr("Two devices here have the same name. If the code is wrong for one, pick the other."))
                    }
                    is JoinPhoneHelper.Step.Question -> Question(person, access, letting::answer)
                    is JoinPhoneHelper.Step.Ended -> Ended(outcomeWords(now.name, person, now.outcome), now.outcome, letting::back)
                    is JoinPhoneHelper.Step.Failed -> {
                        Text(failedWords(now.why), Modifier.polite())
                        SheetButton(tr("Try again"), "join:again", first = true, onClick = letting::back)
                    }
                    else -> Waiting(tr("Just a moment…"))
                }
            }
        }
    }
}

private fun failedWords(why: JoinPhoneHelper.Why) = when (why) {
    JoinPhoneHelper.Why.NO_CODE -> tr("It isn't showing a code any more. Close Pictureshow there and open it again.")
    JoinPhoneHelper.Why.TOO_MANY_TRIES -> tr("That wasn't the code. Check that you picked the right screen.")
    JoinPhoneHelper.Why.OLD_QR -> tr("That code isn't valid any more. Use the one on the screen now.")
    JoinPhoneHelper.Why.NOT_REACHED -> tr("Couldn't reach it. Check that both are on the same Wi-Fi.")
    JoinPhoneHelper.Why.SERVER_SAID_NO -> tr("Your server didn't let it in. Try again.")
    JoinPhoneHelper.Why.BROKE_OFF -> tr("The connection broke off. Try again.")
}

@Composable
private fun SheetButton(label: String, tag: String, first: Boolean = false, onClick: () -> Unit) {
    val focus = remember { FocusRequester() }
    val modifier = Modifier.focusRequester(focus).controlFocus(allowInModal = true).heightIn(min = 44.dp).probe(tag)
    if (first) Button(onClick, modifier) { Text(label) } else QuietButton(onClick, modifier) { Text(label) }
    if (first) LaunchedEffect(Unit) { withFrameNanos { }; withFrameNanos { }; runCatching { focus.requestFocus() } }
}

@Composable
private fun LookingForNew(found: List<JoinPhoneHelper.NewDevice>, onPick: (JoinPhoneHelper.NewDevice) -> Unit, onQuickConnect: () -> Unit) {
    var long by remember { mutableStateOf(false) }
    LaunchedEffect(found.isEmpty()) { long = false; delay(10_000); long = true }
    Text(tr("Open Pictureshow on the new device."))
    if (found.isEmpty()) Waiting(if (long) tr("Nothing yet. Check that both devices are on the same Wi-Fi, and that Pictureshow is open on the new one.") else tr("Looking for new devices at home…"))
    found.forEachIndexed { i, one -> JoinDeviceCard(one.device, tr("Wants to join"), "join:new:$i") { onPick(one) } }
    HorizontalDivider(color = veil(.08f))
    Quiet(tr("To type the code on a TV, pick the TV above."))
    SheetButton(tr("Enter a Quick Connect code"), "settings:approve", onClick = onQuickConnect)
}

/** Nobody is in without this yes, however the code came (JOIN-08). */
@Composable
private fun Question(person: String, access: Boolean, onAnswer: (Boolean) -> Unit) {
    Text(tr("It signs in as {user} and can do everything you can. Only go on if you're looking at that screen.", "user" to person), Modifier.polite())
    if (access) Quiet(tr("It also gets the access key for your server."))
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        SheetButton(tr("Let it in"), "join:yes", first = true) { onAnswer(true) }
        SheetButton(tr("Not now"), "join:no") { onAnswer(false) }
    }
}

@Composable
private fun Ended(words: String, outcome: Outcome, onAgain: () -> Unit) {
    Text(words, Modifier.polite(), style = MaterialTheme.typography.titleMedium, color = if (outcome == Outcome.SIGNED_IN || outcome == Outcome.ASKED_FOR_PASSWORD) Color.Unspecified else MaterialTheme.colorScheme.error)
    SheetButton(tr("Add another device"), "join:another", first = true, onClick = onAgain)
}

/** Good news goes by itself after six seconds, a warning when it was read. */
@Composable
internal fun JoinNoticeBar(notice: JoinNotice, modifier: Modifier, onRead: () -> Unit) {
    LaunchedEffect(notice) { if (!notice.warns) { delay(6_000); onRead() } }
    Surface(modifier.padding(24.dp).widthIn(max = 620.dp).polite(), shape = RoundedCornerShape(14.dp), color = SheetColor, contentColor = MaterialTheme.colorScheme.onSurface, shadowElevation = 8.dp) {
        Row(Modifier.padding(start = 18.dp, end = 8.dp, top = 6.dp, bottom = 6.dp).heightIn(min = 44.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(notice.words, Modifier.weight(1f, fill = false), style = MaterialTheme.typography.bodyMedium)
            TextButton(onRead, Modifier.controlFocus().probe("join:read")) { Text(tr("Close")) }
        }
    }
}
