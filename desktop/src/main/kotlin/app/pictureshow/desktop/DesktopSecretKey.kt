/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.desktop

import com.sun.jna.Library
import com.sun.jna.Memory
import com.sun.jna.Native
import com.sun.jna.NativeLibrary
import com.sun.jna.Platform
import com.sun.jna.Pointer
import com.sun.jna.Structure
import com.sun.jna.WString
import com.sun.jna.ptr.PointerByReference
import java.io.File
import java.io.IOException
import java.security.SecureRandom
import java.util.Base64
import java.util.UUID
import javax.crypto.spec.SecretKeySpec

/** The system has no such key any more: another computer, or another account on this one. Every other refusal may pass. */
internal class KeyGone(message: String) : IOException(message)

/** Where the system keeps a key for this person: what stands in our file is of no use on another computer or to another account. */
internal interface DesktopVault {
    /** What to write into our file so that [open] finds [key] again. */
    fun keep(key: ByteArray): String
    fun open(kept: String): ByteArray
}

/**
 * The key behind the secrets in one file. Windows encrypts it for the signed-in person, a Mac keeps it in the Keychain. Linux has no
 * store every desktop brings, so there it stands in [file], readable by its owner only, as it does wherever the system refuses.
 */
internal class DesktopSecretKey(private val file: File, private val vault: DesktopVault? = desktopVault()) {
    private var known: SecretKeySpec? = null

    /** Throws when the system doesn't give the key back. */
    @Synchronized fun toOpen(): SecretKeySpec = known ?: read()?.let { SecretKeySpec(it, "AES") }?.also { known = it } ?: throw KeyGone("No key") // Not shown: internal exception.

    /** Makes a key where there is none, or none any more. One that is only out of reach stays, and this throws. */
    @Synchronized fun toKeep(): SecretKeySpec = try { toOpen() } catch (e: IOException) {
        if (file.exists() && e !is KeyGone) throw e
        val key = ByteArray(32).also(SecureRandom()::nextBytes)
        write(key)
        SecretKeySpec(key, "AES").also { known = it }
    }

    private fun read(): ByteArray? {
        if (!file.exists()) return null
        val bytes = file.readBytes()
        // A bare key: from an earlier version, or from a day the system wouldn't take it.
        if (bytes.size == 32) return bytes.also { if (vault != null) runCatching { write(it) } }
        val text = String(bytes, Charsets.UTF_8)
        if (!text.startsWith(KEPT) || vault == null) throw KeyGone("Not a key of this system") // Not shown: internal exception.
        return vault.open(text.removePrefix(KEPT)).also { if (it.size != 32) throw IOException("Not a key") } // Not shown: internal exception.
    }

    private fun write(key: ByteArray) {
        val kept = vault?.let { v ->
            runCatching { v.keep(key).also { check(v.open(it).contentEquals(key)) } }
                .onFailure { recordDesktopPlayerFailure("secret-key", it) }.getOrNull()
        }
        atomicPrivateWrite(file, kept?.let { (KEPT + it).toByteArray(Charsets.UTF_8) } ?: key)
    }

    private companion object { const val KEPT = "system1:" }
}

internal fun desktopVault(): DesktopVault? = when {
    System.getProperty("pictureshow.vault") == "off" -> null // tests leave the person's Keychain alone
    Platform.isWindows() -> WindowsVault
    Platform.isMac() -> MacVault
    else -> null
}

/** Data protection: the file holds the key itself, encrypted by Windows for this account. */
private object WindowsVault : DesktopVault {
    @Structure.FieldOrder("size", "data")
    class Blob() : Structure() {
        @JvmField var size = 0
        @JvmField var data: Pointer? = null
        constructor(bytes: ByteArray) : this() { size = bytes.size; data = Memory(bytes.size.toLong()).also { it.write(0, bytes, 0, bytes.size) } }
    }
    private interface Crypt32 : Library {
        fun CryptProtectData(input: Blob, about: WString?, more: Blob?, reserved: Pointer?, prompt: Pointer?, flags: Int, output: Blob): Boolean
        fun CryptUnprotectData(input: Blob, about: PointerByReference?, more: Blob?, reserved: Pointer?, prompt: Pointer?, flags: Int, output: Blob): Boolean
    }
    private interface Kernel32 : Library { fun LocalFree(memory: Pointer?): Pointer? }
    private const val NO_QUESTIONS = 1
    // ERROR_INVALID_DATA and NTE_BAD_KEY_STATE: encrypted for somebody else, or before the password was reset from outside.
    private val GONE = setOf(13, 0x8009000B.toInt())
    private val crypt by lazy { Native.load("crypt32", Crypt32::class.java) }
    private val kernel by lazy { Native.load("kernel32", Kernel32::class.java) }

    private fun through(bytes: ByteArray, call: (Blob, Blob) -> Boolean): ByteArray {
        val out = Blob()
        if (!call(Blob(bytes), out)) Native.getLastError().let { throw if (it in GONE) KeyGone("Windows can't open it: $it") else IOException("Windows refused: $it") } // Not shown: internal exception.
        val memory = out.data ?: throw IOException("Windows gave nothing back") // Not shown: internal exception.
        return try { memory.getByteArray(0, out.size) } finally { kernel.LocalFree(memory) }
    }
    override fun keep(key: ByteArray): String =
        Base64.getEncoder().encodeToString(through(key) { from, to -> crypt.CryptProtectData(from, null, null, null, null, NO_QUESTIONS, to) })
    override fun open(kept: String): ByteArray =
        through(Base64.getDecoder().decode(kept)) { from, to -> crypt.CryptUnprotectData(from, null, null, null, null, NO_QUESTIONS, to) }
}

/** The login Keychain: the file holds only the entry's name. Our signed app opens it without a question, any other program has to ask. */
private object MacVault : DesktopVault {
    private interface CoreFoundation : Library {
        fun CFStringCreateWithCString(allocator: Pointer?, text: String, encoding: Int): Pointer
        fun CFDataCreate(allocator: Pointer?, bytes: ByteArray, length: Long): Pointer
        fun CFDataGetLength(data: Pointer): Long
        fun CFDataGetBytePtr(data: Pointer): Pointer
        fun CFDictionaryCreateMutable(allocator: Pointer?, capacity: Long, keys: Pointer, values: Pointer): Pointer
        fun CFDictionarySetValue(dictionary: Pointer, key: Pointer, value: Pointer)
        fun CFRelease(value: Pointer)
    }
    private interface Security : Library {
        fun SecItemAdd(item: Pointer, result: PointerByReference?): Int
        fun SecItemCopyMatching(query: Pointer, result: PointerByReference): Int
    }
    private const val UTF8 = 0x08000100
    private const val SERVICE = "Pictureshow"
    private const val NOT_FOUND = -25300
    private val foundation by lazy { Native.load("CoreFoundation", CoreFoundation::class.java) }
    private val security by lazy { Native.load("Security", Security::class.java) } // Not shown: macOS framework name.

    private fun constant(name: String): Pointer = NativeLibrary.getInstance("Security").getGlobalVariableAddress(name).getPointer(0) // Not shown: macOS framework name.
    private fun shared(name: String): Pointer = NativeLibrary.getInstance("CoreFoundation").getGlobalVariableAddress(name)

    /** One entry of ours, described for the Keychain; [more] adds what this call needs. */
    private fun <T> entry(name: String, more: (put: (String, Pointer) -> Unit) -> Unit = {}, call: (Pointer) -> T): T {
        val item = foundation.CFDictionaryCreateMutable(null, 0, shared("kCFTypeDictionaryKeyCallBacks"), shared("kCFTypeDictionaryValueCallBacks"))
        val put = { key: String, value: Pointer -> foundation.CFDictionarySetValue(item, constant(key), value) }
        val words = listOf("kSecAttrService" to SERVICE, "kSecAttrAccount" to name)
        try {
            put("kSecClass", constant("kSecClassGenericPassword"))
            for ((key, text) in words) {
                val value = foundation.CFStringCreateWithCString(null, text, UTF8)
                put(key, value); foundation.CFRelease(value)
            }
            more(put)
            return call(item)
        } finally { foundation.CFRelease(item) }
    }
    private fun check(status: Int) { if (status != 0) throw if (status == NOT_FOUND) KeyGone("Not in this Keychain") else IOException("The Keychain refused: $status") } // Not shown: internal exception.

    override fun keep(key: ByteArray): String {
        val name = "sign-ins " + UUID.randomUUID()
        entry(name, { put -> foundation.CFDataCreate(null, key, key.size.toLong()).let { put("kSecValueData", it); foundation.CFRelease(it) } }) {
            check(security.SecItemAdd(it, null))
        }
        return name
    }
    override fun open(kept: String): ByteArray = entry(kept, { put -> put("kSecReturnData", shared("kCFBooleanTrue").getPointer(0)) }) { query ->
        val found = PointerByReference()
        check(security.SecItemCopyMatching(query, found))
        val data = found.value ?: throw IOException("The Keychain gave nothing back") // Not shown: internal exception.
        try { foundation.CFDataGetBytePtr(data).getByteArray(0, foundation.CFDataGetLength(data).toInt()) } finally { foundation.CFRelease(data) }
    }
}
