/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.pictureshow.core.join.JoinDevice
import app.pictureshow.core.join.JoinHelper
import app.pictureshow.core.join.JoinKind
import app.pictureshow.core.join.JoinSession
import app.pictureshow.core.tr

/**
 * Debug + shell DUMP permission only: the joining pages with made-up devices.
 * `--es page code|wrong|ask|ask-owner|devices|mine` on a phone, `card|card-pin|letting|in|doubt` on a TV; `--ez large true` as "Add a device" has them.
 */
class JoiningFixtureActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val page = intent.getStringExtra("page") ?: "code"
        val tv = usesTvInterface(this)
        setContent {
            if (tv) PictureshowTheme { Television(page) } else TouchTheme { Box(Modifier.safeDrawingPadding()) { Touch(page) } }
        }
    }

    @Composable
    private fun Television(page: String) = Box(Modifier.fillMaxSize().background(AppBackground)) {
        val phone = JoinDevice(JoinKind.PHONE, "iPhone")
        val step = when (page) {
            "card-pin" -> JoinHelper.Step.Knocking(phone)
            "letting" -> JoinHelper.Step.LettingIn("iPhone")
            "in" -> JoinHelper.Step.Ended("iPhone", "Sam", JoinSession.Outcome.SIGNED_IN)
            "doubt" -> JoinHelper.Step.Ended("iPhone", "Sam", JoinSession.Outcome.SOMETHING_ELSE_MAY_BE_IN)
            else -> JoinHelper.Step.Showing(phone, "482913")
        }
        if (intent.getBooleanExtra("large", false)) {
            TvSettingsPage(tr("Add a device"), ::finish, ready = true) {
                JoinOnPage(step)
                JoinDone(step, ::finish, ::finish)
            }
            return@Box
        }
        JoinCard(step, Modifier.align(Alignment.TopEnd).padding(top = 66.dp, end = 48.dp))
    }

    @Composable
    private fun Touch(page: String) {
        when (page) {
            "devices", "mine" -> TouchDevices(DeviceList(page == "devices", devices), null, {}, {}, {}, ::finish)

            "ask", "ask-owner" -> LetInSheet("Bedroom TV", DeviceKind.TV, "Sam", page == "ask-owner", ::finish, ::finish)

            else -> {
                var code by remember { mutableStateOf(if (page == "wrong") "482913" else "4829") }
                val wrong = if (page == "wrong") tr("That wasn't the code. Try again.") else null
                TouchCodePage("Living room TV", DeviceKind.TV, code, { code = it }, wrong, checking = false, ::finish)
            }
        }
    }

    private val devices = listOf(
        JoinedDevice("1", "Pixel", DeviceKind.Phone, "Today", current = true),
        JoinedDevice("2", "Living room TV", DeviceKind.TV, "Today"),
        JoinedDevice("3", "MacBook Air", DeviceKind.Computer, "Yesterday"),
        JoinedDevice("4", "iPad", DeviceKind.Tablet, "December 19"),
        JoinedDevice("5", "Firefox on Windows", DeviceKind.Browser, "December 2")
    )
}
