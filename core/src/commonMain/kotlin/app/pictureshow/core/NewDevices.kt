/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.core

import kotlinx.serialization.Serializable

/** The devices a person is known to be signed in on, and since when somebody has been looking. Kept on each device for itself (JOIN-10). */
@Serializable
data class KnownDevices(val ids: List<String>, val sinceMs: Long, val wholeMs: Long = 0) {
    /** The owner's whole list costs the server a while, so once a day; in between, those that were here lately will do. */
    fun wantsWhole(nowMs: Long) = nowMs - wholeMs >= WHOLE_MS
}

data class DeviceNews(val new: List<SignedInDevice>, val known: KnownDevices)

private const val LEARNING_MS = 30 * 24 * 3_600_000L
private const val WHOLE_MS = 24 * 3_600_000L
private const val KEPT = 500

/**
 * Devices [user] was signed in on since the last look, newest last, and what to keep; a new one is kept with [KnownDevices.plus] once the
 * person has answered. Only Pictureshow's own and not its downloads' sign-ins: a browser is a new device every time. The first look
 * asks about nobody. The [whole] list only ever comes to the server's owner. Whoever gets no more than the devices that were here
 * lately learns for the first thirty days what isn't new.
 */
fun List<SignedInDevice>.newSince(known: KnownDevices?, here: String, user: String, nowMs: Long, whole: Boolean = true): DeviceNews {
    val theirs = filter { it.app == "Pictureshow" && !it.onlyDownloads && it.id != here && it.user.equals(user, ignoreCase = true) }
    val since = known?.sinceMs ?: nowMs
    val asks = known != null && (known.wholeMs > 0 || !whole && nowMs - since >= LEARNING_MS)
    val new = if (asks) theirs.filter { it.id !in known.ids }.reversed() else emptyList()
    val there = theirs.map { it.id }.filter { id -> new.none { it.id == id } }
    // Only the whole list tells which are gone from the server; of those the last ones are kept, in case they come back.
    val others = known?.ids.orEmpty() - there.toSet()
    val ids = (if (whole) others.takeLast(KEPT) else others) + there
    return DeviceNews(new, KnownDevices(ids, since, if (whole) nowMs else known?.wholeMs ?: 0))
}

operator fun KnownDevices.plus(id: String) = copy(ids = ids - id + id)

/** What one device keeps between its looks: whom it knows of a person's devices. */
interface KnownDevicesStore {
    fun known(account: Account): KnownDevices?

    fun keep(account: Account, known: KnownDevices)

    /** Somebody said yes to [device] here, or has seen it, so nobody is asked about it any more. By its id: two can have one name. */
    fun know(account: Account, device: String) {
        known(account)?.let { keep(account, it + device) }
    }

    /** Which of [devices] still are to be asked about: one of them may have been let in here since they were looked up. */
    fun stillNew(account: Account, devices: List<SignedInDevice>): List<SignedInDevice> {
        val ids = known(account)?.ids.orEmpty().toSet()
        return devices.filter { it.id !in ids }
    }
}

/** The devices to ask about. [owner]: whoever is asked can remove them. */
data class NewDevices(val owner: Boolean, val devices: List<SignedInDevice>)

/** One look at who is signed in as [account], other than [here]. Null when the server didn't say, or not whose it is ([owner]). */
suspend fun DevicesClient.lookForNew(account: Account, owner: Boolean?, here: String, store: KnownDevicesStore, nowMs: Long): NewDevices? {
    if (owner == null) return null
    val wants = owner && store.known(account)?.wantsWhole(nowMs) != false
    val everybody = if (wants) list(account, owner) as? ClientResult.Success else null
    // A server with many devices, or a slow one, may not get the whole list done in time.
    val list = everybody ?: list(account, owner, lately = true) as? ClientResult.Success ?: return null
    val news = list.value.newSince(store.known(account), here, account.user.name, nowMs, whole = everybody != null)
    store.keep(account, news.known)
    return NewDevices(owner, news.new)
}
