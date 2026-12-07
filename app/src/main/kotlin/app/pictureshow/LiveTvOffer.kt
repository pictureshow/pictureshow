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
import java.util.concurrent.ConcurrentHashMap
import org.koin.compose.getKoin

/**
 * The last answer per account, kept for the life of the process: Home is disposed whenever the viewer opens anything,
 * and starting each return from "unknown" made Live TV blink into the rail and out again on a server with no tuner
 * (review-f1 #2).
 */
internal object LiveTvOfferCache {
    private val answers = ConcurrentHashMap<String, Boolean>()

    fun get(accountKey: String): Boolean? = answers[accountKey]

    fun put(accountKey: String, offered: Boolean) {
        answers[accountKey] = offered
    }

    fun clear() = answers.clear()

    fun clear(accountKey: String) {
        answers.remove(accountKey)
    }
}

/**
 * HOME-24: whether the rail offers Live TV for [account]. Starts from the last answer for this account, or not offered
 * before the first, so a server without tuners never shows the entry even for a moment; a server with them adds it once
 * LiveTv/Info answers. Re-read each time Home composes, so a server that gains a tuner shows it on the next return. A
 * refusal (403: no Live TV access) is not offered; any other failed read keeps what was known. True when no Live TV
 * service is registered (test hosts that build only part of the graph), as before.
 */
@Composable
internal fun rememberLiveTvOffered(account: Account): Boolean {
    val koin = getKoin()
    val live = remember(koin) { koin.getOrNull<LiveTvService>() }
    val start = if (live == null) true else LiveTvOfferCache.get(account.key) ?: false
    val offered by produceState(initialValue = start, account.key, live) {
        if (live == null) return@produceState
        val answer = when (val result = live.info(account)) {
            is ClientResult.Success -> liveTvOffered(result.value, account.user.id)
            is ClientResult.Failure -> if (result.error.status == 403) false else null
        }
        if (answer != null) {
            LiveTvOfferCache.put(account.key, answer)
            value = answer
        }
    }
    return offered
}
