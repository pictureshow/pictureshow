/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import app.pictureshow.core.Account
import app.pictureshow.core.ClientResult
import app.pictureshow.core.livetv.LiveTvService
import app.pictureshow.core.livetv.liveTvOffered
import org.koin.compose.koinInject

/**
 * HOME-24: whether the rail offers Live TV for [account], read once per account from the server's LiveTv/Info. True
 * until the server has answered, so the entry never blinks away on a server that has tuners.
 */
@Composable
internal fun rememberLiveTvOffered(account: Account): Boolean {
    val live: LiveTvService = koinInject()
    val offered by produceState(initialValue = true, account.key) {
        value = liveTvOffered((live.info(account) as? ClientResult.Success)?.value)
    }
    return offered
}
