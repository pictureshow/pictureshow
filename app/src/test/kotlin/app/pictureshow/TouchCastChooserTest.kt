/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import app.pictureshow.core.cast.CHOOSER_ROUTE
import app.pictureshow.core.cast.CastLocalMoment
import app.pictureshow.core.cast.CastLocalOutput
import app.pictureshow.core.cast.CastPlayItem
import app.pictureshow.core.cast.CastPlayRequest
import app.pictureshow.core.cast.CastRoute
import app.pictureshow.core.cast.CastSenderHost
import app.pictureshow.core.cast.CastUi
import app.pictureshow.core.cast.castCapabilityMessage
import app.pictureshow.core.cast.detachedCastSender
import app.pictureshow.core.cast.signedInCastSender
import app.pictureshow.core.control.CastCapability
import app.pictureshow.core.control.RemoteTarget
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30], application = Application::class, qualifiers = "w400dp-h800dp-port-xhdpi")
class TouchCastChooserTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private fun chooser(
        remote: RemoteControllerUi = RemoteControllerUi(),
        ui: CastUi = CastUi(chooserOpen = true),
        thisDevice: Boolean = true,
        showCast: Boolean = true
    ) {
        compose.setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                TouchCastChooser(remote, ui, showCast, if (thisDevice) ({}) else null, {}, {}, {}, {})
            }
        }
        compose.waitForIdle()
    }

    private fun text(text: String) = compose.onNodeWithText(text).getBoundsInRoot()

    private fun assertHeading(text: String) {
        compose.onNodeWithText(text).assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading))
    }

    @Test
    fun theNoTvsLineSitsUnderItsOwnHeading() {
        chooser()
        assertHeading("TVs and other devices")
        assertHeading("Google Cast")
        val empty = text("None found. Open Pictureshow on your TV and sign in.")
        val heading = text("TVs and other devices")
        assertTrue(heading.bottom <= empty.top, "the line belongs to the heading above it")
        assertTrue(compose.onNodeWithTag("cast:this-device").getBoundsInRoot().bottom < heading.top)
    }

    @Test
    fun withoutThisDeviceTheHeadingLeadsTheBody() {
        chooser(thisDevice = false)
        assertEquals(0, compose.onAllNodes(hasTestTag("cast:this-device")).fetchSemanticsNodes().size)
        assertHeading("TVs and other devices")
    }

    private val castOff = CastUi(chooserOpen = true, capability = CastCapability("viewer-disabled", visible = true, canDiscover = false))

    @Test
    fun turningCastOffIsNotOneOfThePlaces() {
        chooser()
        compose.onNodeWithText("Turn off Google Cast").assertDoesNotExist()
        compose.onNodeWithTag("cast:disable").assertDoesNotExist()
    }

    @Test
    fun aRouteDescribingItselfWithItsOwnNameSaysItOnce() {
        val same = CastRoute("route-1111", "Living room", "Living room")
        val other = CastRoute("route-2222", "Bedroom", "Chromecast")
        chooser(ui = CastUi(chooserOpen = true, routes = listOf(same, other)))
        assertEquals(1, compose.onAllNodesWithText("Living room", useUnmergedTree = true).fetchSemanticsNodes().size)
        compose.onNodeWithText("Chromecast", useUnmergedTree = true).assertExists()
    }

    @Test
    fun capabilityLinesAndTheFailedListUseOneNameAndAskForNothing() {
        assertEquals(
            "Google Cast needs a newer version of Google Play services.",
            castCapabilityMessage("services-update-required")
        )
        assertTrue(castCapabilityMessage("services-missing")!!.endsWith("TVs signed in to this server still work."))
        chooser(RemoteControllerUi(listFailed = true))
        compose.onNodeWithText("Couldn't reach the server. Check your connection.").assertExists()
    }

    private val tv = RemoteTarget("session", "device", "Bedroom TV")
    private val route = CastRoute("route-1234", "Living room")

    // The rule is about the window the app is in. Compose gives a dialog's content its own window info, so the
    // decision has to be taken outside the dialog: faking the outer window must change it, whatever the real one is.
    private class FixedWindow(width: androidx.compose.ui.unit.Dp, height: androidx.compose.ui.unit.Dp, density: Float) :
        androidx.compose.ui.platform.WindowInfo {
        override val isWindowFocused = true
        override val containerSize = androidx.compose.ui.unit.IntSize((width.value * density).toInt(), (height.value * density).toInt())
    }

    private fun chooserInWindow(width: androidx.compose.ui.unit.Dp, height: androidx.compose.ui.unit.Dp) {
        compose.setContent {
            val density = androidx.compose.ui.platform.LocalDensity.current.density
            androidx.compose.runtime.CompositionLocalProvider(
                androidx.compose.ui.platform.LocalWindowInfo provides FixedWindow(width, height, density)
            ) {
                MaterialTheme(colorScheme = darkColorScheme()) {
                    val ui = CastUi(chooserOpen = true, routes = listOf(route))
                    TouchCastChooser(RemoteControllerUi(targets = listOf(tv)), ui, true, {}, {}, {}, {}, {})
                }
            }
        }
        compose.waitForIdle()
    }

    @Config(qualifiers = "w400dp-h800dp-port-xhdpi")
    @Test
    fun theColumnsFollowTheAppsWindowEvenInsideANarrowRealOne() {
        chooserInWindow(780.dp, 360.dp)
        assertEquals(text("TVs and other devices").top.value, text("Google Cast").top.value, 1f)
    }

    @Config(qualifiers = "w780dp-h360dp-land-xxhdpi")
    @Test
    fun theColumnsDontFollowTheDialogsOwnWindow() {
        chooserInWindow(400.dp, 800.dp)
        assertTrue(text("Google Cast").top > text("TVs and other devices").bottom)
    }

    private fun dialog(
        sender: CastSenderHost,
        remote: RemoteControllerUi = RemoteControllerUi(targets = listOf(tv)),
        onAttach: () -> Unit = {},
        onOpened: () -> Unit = {}
    ) {
        // Fixed state, so nothing recomposes it: this is the frame a late tap lands in.
        compose.setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                TouchPlayOnDialog(remote, CastUi(chooserOpen = true), sender, { onAttach() }, { null }, {}, onOpened, {})
            }
        }
        compose.waitForIdle()
    }

    private fun filmRequest() = CastPlayRequest(listOf(CastPlayItem("film", "A film")))

    @Test
    fun aTapOnTheChooserOnScreenAttachesTheTvAndOpensTheRemote() {
        val sender = signedInCastSender()
        var attached = 0
        var opened = 0
        var picked = 0
        sender.openChooser(CastPlayRequest(listOf(CastPlayItem("film", "A film")), onJellyfinPick = { picked++ }))
        dialog(sender, onAttach = { attached++ }, onOpened = { opened++ })
        compose.onNodeWithTag("remote:target:session").performClick()
        compose.waitForIdle()
        assertEquals(listOf(1, 1, 1), listOf(attached, picked, opened))
        assertFalse(sender.state.value.chooserOpen)
    }

    @Test
    fun aTapOnAChooserThatIsNoLongerTheCurrentOneDoesNothing() {
        val sender = signedInCastSender()
        var attached = 0
        var opened = 0
        var picked = 0
        sender.openChooser(CastPlayRequest(listOf(CastPlayItem("film", "A film")), onJellyfinPick = { picked++ }))
        dialog(sender, onAttach = { attached++ }, onOpened = { opened++ })
        compose.runOnIdle { sender.openChooser(filmRequest()) }
        compose.onNodeWithTag("remote:target:session").performClick()
        compose.waitForIdle()
        assertEquals(listOf(0, 0, 0), listOf(attached, picked, opened))
    }

    @Test
    fun thisDeviceOnScreenCancelsAPickWaitingOnARejoin() {
        val sender = detachedCastSender()
        val player = object : CastLocalOutput {
            override suspend fun pauseAndRead() = CastLocalMoment(0, false)
            override fun release() = Unit
            override fun resume() = Unit
        }
        sender.openChooser(CastPlayRequest(listOf(CastPlayItem("another", "Another film")), local = player))
        sender.pick(CHOOSER_ROUTE)
        sender.openChooser(CastPlayRequest(listOf(CastPlayItem("another", "Another film")), local = player))
        assertTrue(sender.holdsNextStep(player))
        dialog(sender)
        compose.onNodeWithTag("cast:this-device").performClick()
        compose.waitForIdle()
        assertFalse(sender.holdsNextStep(player))
    }

    @Test
    fun choosingATvForRemoteNamesControlInsteadOfStartingPlayback() {
        val case = syncSocialRoleCase("remote-only-picker")
        val input = case.getValue("input").jsonObject
        val expected = case.getValue("expected").jsonObject
        val sender = signedInCastSender()
        sender.openChooser(null)
        assertEquals(input.getValue("mediaRequestPresent").jsonPrimitive.boolean, sender.chooserRequest != null)
        dialog(sender)
        assertHeading(expected.getValue("dialogTitle").jsonPrimitive.content)
        assertTrue(expected.getValue("titleIsHeading").jsonPrimitive.boolean)
        assertFalse(expected.getValue("thisDeviceOption").jsonPrimitive.boolean)
        compose.onNodeWithText("Play on").assertDoesNotExist()
        compose.onNodeWithTag("cast:this-device").assertDoesNotExist()
    }

    @Test
    fun choosingATvForActualMediaStillNamesPlayback() {
        val case = syncSocialRoleCase("media-play-picker")
        val input = case.getValue("input").jsonObject
        val expected = case.getValue("expected").jsonObject
        val sender = signedInCastSender()
        sender.openChooser(filmRequest())
        assertEquals(input.getValue("mediaRequestPresent").jsonPrimitive.boolean, sender.chooserRequest != null)
        dialog(sender)
        assertHeading(expected.getValue("dialogTitle").jsonPrimitive.content)
        assertTrue(expected.getValue("titleIsHeading").jsonPrimitive.boolean)
        compose.onNodeWithText("Choose a TV").assertDoesNotExist()
    }
}
