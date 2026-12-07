/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import app.pictureshow.core.Account
import app.pictureshow.core.ClientResult
import app.pictureshow.core.livetv.LiveTvService
import app.pictureshow.core.livetv.liveTvOffered
import org.koin.compose.getKoin

/**
 * HOME-24: whether the rail offers Live TV for [account], read once per account from the server's LiveTv/Info. True
 * until the server has answered, so the entry never blinks away on a server that has tuners, and when no Live TV
 * service is registered (test hosts that build only part of the graph).
 */
@Composable
internal fun rememberLiveTvOffered(account: Account): Boolean {
    val koin = getKoin()
    val live = remember(koin) { koin.getOrNull<LiveTvService>() }
    val offered by produceState(initialValue = true, account.key, live) {
        if (live != null) value = liveTvOffered((live.info(account) as? ClientResult.Success)?.value)
    }
    return offered
}
