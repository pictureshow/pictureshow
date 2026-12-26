/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import android.util.Log
import java.util.concurrent.ConcurrentHashMap

/**
 * Access tokens as they stand on this device: encrypted with a key that never leaves the Android Keystore, each bound to its
 * owner. A Keystore that can't do it must not cost anybody their sign-in, so a token it can't give back is stored as it is.
 */
internal class TokenCipher(private val cipher: ServerHeadersCipher = ServerHeadersCipher()) {
    // The account file is written often (a search, Home's order); the Keystore is slow and each token needs it once.
    private val sealed = ConcurrentHashMap<Pair<String, String>, String>()
    private val opened = ConcurrentHashMap<Pair<String, String>, String>()

    fun seal(owner: String, token: String): String {
        if (token.isBlank() || isSealed(token)) return token
        sealed[owner to token]?.let { return it }
        return try {
            val text = PREFIX + cipher.encrypt(scope(owner), token)
            check(cipher.decrypt(scope(owner), text.removePrefix(PREFIX)) == token)
            text.also { remember(owner, token, it) }
        } catch (e: Exception) {
            // Not shown: for the log.
            note("This device's Keystore can't keep a sign-in: ${e.javaClass.simpleName}")
            token
        }
    }

    /** The token, or null when the Keystore can't open it. A busy Keystore gets two more tries. Blocks. */
    fun open(owner: String, stored: String): String? {
        if (!isSealed(stored)) return stored
        opened[owner to stored]?.let { return it }
        repeat(TRIES) { tried ->
            if (tried > 0) Thread.sleep(RETRY_MS)
            val token = runCatching { cipher.decrypt(scope(owner), stored.removePrefix(PREFIX)) }.getOrNull()
            if (token != null) return token.also { remember(owner, it, stored) }
        }
        // Not shown: for the log.
        note("The Keystore can't open a saved sign-in")
        return null
    }

    private fun remember(owner: String, token: String, stored: String) {
        sealed[owner to token] = stored
        opened[owner to stored] = token
    }

    /** Saying so never costs anybody a sign-in either. */
    private fun note(words: String) {
        runCatching { Log.w("Pictureshow", words) }
    }

    private fun scope(owner: String) = "token:$owner"

    companion object {
        private const val PREFIX = "sealed1:"
        private const val TRIES = 3
        private const val RETRY_MS = 150L

        fun isSealed(value: String) = value.startsWith(PREFIX)
    }
}
