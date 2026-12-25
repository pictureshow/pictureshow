/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.pictureshow.core.join.JoinTicket

/**
 * JOIN-08: a code the phone's own camera read, on its way to "Add a device", and whose PIN was typed at the lock after it came. In memory
 * only, for it holds a secret, and only for the person it came to. Nothing of it stays for a later visit: whoever goes back or leaves the
 * app drops it.
 */
internal class ScannedCode {
    private var ticket by mutableStateOf<JoinTicket?>(null)
    private var person by mutableStateOf<String?>(null)
    private var unlocked by mutableStateOf<String?>(null)

    /** The PIN of [account] was typed at the lock. */
    fun unlocked(account: String) {
        unlocked = account
    }

    fun came(ticket: JoinTicket, account: String) {
        this.ticket = ticket
        person = account
    }

    fun of(account: String): JoinTicket? = ticket.takeIf { person == account }

    /** Whether the lock's PIN stands for "Add a device" too: once, together with the code. */
    fun opens(account: String): Boolean = of(account) != null && unlocked == account

    fun drop() {
        ticket = null
        person = null
        unlocked = null
    }
}
