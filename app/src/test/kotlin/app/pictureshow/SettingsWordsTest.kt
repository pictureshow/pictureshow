/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import android.app.Application
import android.content.pm.PackageManager
import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.LayoutDirection
import androidx.test.core.app.ApplicationProvider
import app.pictureshow.core.Account
import app.pictureshow.core.HomePreferences
import app.pictureshow.core.QuickConnectApprovalResult
import app.pictureshow.core.Server
import app.pictureshow.core.SettingsGroup
import app.pictureshow.core.User
import app.pictureshow.core.UserConfiguration
import app.pictureshow.core.Words
import app.pictureshow.core.playback.PassthroughEncoding
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.LooperMode

private const val TV = "w960dp-h540dp-land-xhdpi"
private const val PHONE = "w400dp-h850dp-port-xhdpi"

/**
 * Every Settings page, and every list a row opens, in the made-up test language. Whatever went through tr() is inside
 * ⟦brackets⟧ and longer than in English, so anything outside them was missed, and anything cut off will be in German too.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30], application = Application::class, qualifiers = TV)
@LooperMode(LooperMode.Mode.PAUSED)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SettingsWordsTest {
    @get:Rule(order = -2)
    val timeLimit = PerTestTimeLimit(400)

    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private val account = Account(Server("server", "Den", "https://media.example", "12.0"), User("viewer", "Ana"), "token")
    private var shown by mutableStateOf<Pair<Int, @Composable () -> Unit>>(0 to {})
    private var started = false

    @After fun english() = Words.use(Words.ENGLISH)

    private fun env() = SettingsEnv(
        PlaybackSettingsState(
            configuration = UserConfiguration(
                Json.parseToJsonElement(
                    """{"AudioLanguagePreference":"deu","SubtitleLanguagePreference":"","SubtitleMode":"Always"}"""
                ).jsonObject
            ),
            loading = false
        ),
        supportedPassthrough = setOf(PassthroughEncoding.entries.first()),
        account = SettingsAccount("Ana", "Den", "media.example", "12.0"),
        onApproveSignIn = {},
        home = HomePreferences(),
        onEditHome = {},
        castEnabled = true,
        onUpdateServices = {},
        seerrUser = "Ana"
    )

    private fun show(content: @Composable () -> Unit) {
        shown = shown.first + 1 to content
        if (!started) {
            compose.setContent {
                val direction = if (Words.rightToLeft) LayoutDirection.Rtl else LayoutDirection.Ltr
                CompositionLocalProvider(LocalLayoutDirection provides direction) { key(shown.first) { shown.second() } }
            }
            started = true
        }
        compose.waitForIdle()
    }

    private fun nodes(): List<SemanticsNode> = compose.onAllNodes(SemanticsMatcher("anything") { true }, useUnmergedTree = true)
        .fetchSemanticsNodes(atLeastOneRootRequired = false)

    /** What can be read or heard on screen that didn't come through tr(), was glued from parts, or doesn't fit. */
    private fun problems(where: String): List<String> = nodes().flatMap { node ->
        val said = node.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text } +
            node.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty() +
            listOfNotNull(
                node.config.getOrNull(SemanticsProperties.StateDescription),
                node.config.getOrNull(SemanticsProperties.PaneTitle)
            )
        val layouts = mutableListOf<TextLayoutResult>()
        node.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(layouts)
        said.filter { plain(it) }.map { "$where, plain English: $it" } +
            said.filter { glued(it) }.map { "$where, glued: $it" } +
            layouts.filter { it.hasVisualOverflow }.map { "$where, cut off: ${it.layoutInput.text}" }
    }.distinct()

    private fun plain(text: String): Boolean {
        var depth = 0
        val outside = buildString {
            text.forEach {
                if (it == '⟧') depth--
                if (depth == 0 && it !in "⟦⟧") append(it)
                if (it == '⟦') depth++
            }
        }
        return outside.split(" · ", "\n", ", ").map(String::trim).any { part -> part.any(Char::isLetter) && part !in notWords }
    }

    /** A sentence inside a sentence; an amount with its unit may stand in one. */
    private fun glued(text: String) = Regex("⟦[^⟧]*⟦([^⟧]*)⟧").findAll(text).any { !it.groupValues[1].first().isDigit() }

    /** Names of things, and what the server or the viewer typed. */
    private val notWords = setOf(
        "Pictureshow", "Jellyfin", "Seerr", "Google Cast", "HDR10", "HDR10+", "HLG", "Dolby Vision", "H.264", "HEVC", "AV1",
        "Dolby Digital", "Dolby Digital Plus", "Dolby TrueHD", "Dolby Digital Plus with Atmos", "DTS", "DTS-HD", "DTS-HD MA",
        "Den", "Ana", "media.example", "Aa", "Mozilla Public License 2.0", "Legitimate LLC",
        "https://github.com/pictureshow/pictureshow", "https://pictureshow.app/privacy/", "English"
    )

    private fun everyPage(touch: Boolean): List<String> {
        val context = ApplicationProvider.getApplicationContext<Application>()
        shadowOf(context.packageManager).setSystemFeature(PackageManager.FEATURE_TELEPHONY, true)
        val found = mutableListOf<String>()
        val pages = SettingsGroup.entries.filter { it != SettingsGroup.Downloads }.map { group ->
            group.name to @Composable {
                if (touch) TouchTheme { TouchSettings(env(), group) } else PictureshowTheme { TvSettings(env(), group) {} }
            }
        }
        var opened = 0
        pages.forEach { (name, page) ->
            show(page)
            found += problems(name)
            val buttons = SemanticsMatcher("opens something") {
                it.config.getOrNull(SemanticsProperties.Role) == Role.Button && it.config.getOrNull(SemanticsActions.OnClick) != null
            }
            val count = compose.onAllNodes(buttons).fetchSemanticsNodes().size
            repeat(count) { index ->
                show(page)
                val node = compose.onAllNodes(buttons).fetchSemanticsNodes()[index]
                val row = node.config.getOrNull(SemanticsProperties.TestTag) ?: "row $index"
                compose.runOnIdle { node.config[SemanticsActions.OnClick].action?.invoke() }
                compose.waitForIdle()
                found += problems("$name > $row")
                opened++
            }
        }
        assertTrue(opened > 30, "only $opened rows were opened")
        return found.distinctBy { it.substringAfter(", ") }
    }

    private fun check(language: String, touch: Boolean) {
        Words.use(language)
        assertEquals("", everyPage(touch).joinToString("\n"))
    }

    @Test fun nothingOnTvIsPlainEnglishOrCutOff() = check(Words.TEST, touch = false)

    @Config(qualifiers = PHONE)
    @Test
    fun nothingOnAPhoneIsPlainEnglishOrCutOff() = check(Words.TEST, touch = true)

    @Test fun nothingOnTvIsCutOffRightToLeft() = check(Words.TEST_RIGHT_TO_LEFT, touch = false)

    @Config(qualifiers = PHONE)
    @Test
    fun nothingOnAPhoneIsCutOffRightToLeft() = check(Words.TEST_RIGHT_TO_LEFT, touch = true)

    private fun screens(vararg pages: Pair<String, @Composable () -> Unit>): String = pages.flatMap { (name, page) ->
        show(page)
        problems(name)
    }.joinToString("\n")

    @Test fun thePagesTvSettingsOpenAreTranslated() {
        Words.use(Words.TEST)
        assertEquals(
            "",
            screens(
                "PIN" to { PictureshowTheme { ProfilePinSetup(true, "Ana", {}, {}) } },
                "name" to { PictureshowTheme { DeviceNameDialog("Den", false, {}, {}) } },
                "support" to { PictureshowTheme { SupporterScreen(SupporterState.Offer(SupporterProduct("$2.99", "P1M")), {}, {}) } },
                "supporting" to { PictureshowTheme { SupporterScreen(SupporterState.Active("Den"), {}, {}) } },
                "no billing" to { PictureshowTheme { SupporterScreen(SupporterState.Unavailable(BillingFailure.Network), {}, {}) } }
            )
        )
    }

    @Config(qualifiers = PHONE)
    @Test
    fun thePagesPhoneSettingsOpenAreTranslated() {
        Words.use(Words.TEST)
        assertEquals(
            "",
            screens(
                "PIN" to { TouchTheme { ProfilePinSetup(false, "Ana", {}, {}) } },
                "name" to { TouchTheme { DeviceNameDialog("Den", true, {}, {}) } },
                "approve" to
                    { TouchTheme { TouchQuickConnectApproval(account, "Den", { _, _ -> QuickConnectApprovalResult.OFFLINE }, {}) } },
                "about" to { TouchTheme { TouchAbout({}, {}) } },
                "support" to { TouchTheme { TouchSupporter(SupporterState.Offer(SupporterProduct("$2.99", "P1M")), {}, {}) } }
            )
        )
    }
}
