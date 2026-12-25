/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow.core.cast

import app.pictureshow.core.control.CastViewedItem

/**
 * A long list of songs on its way to a device that already plays the first of them: the order everything is to play in, and
 * what the device doesn't have yet.
 */
internal class CastFollowing(songs: List<CastPlayItem>, opening: Set<String>) {
    /** Of the viewing it belongs to. */
    var nonce: String? = null

    /** The whole list with what the viewer added, whether the device has it or not. */
    var order: List<String> = songs.map { it.entry.orEmpty() }
        private set
    private val missing = songs.filter { it.entry !in opening }.associateByTo(LinkedHashMap()) { it.entry.orEmpty() }

    /** Prepared by the server and not taken by the device yet: the next try asks the server for nothing twice. */
    val ready = mutableMapOf<String, Pair<CastLoadItem, CastViewedItem>>()

    val size get() = missing.size

    /** What plays soonest goes first: from [current] to the end, then what stands before it. */
    fun next(current: String?, count: Int): List<CastPlayItem> {
        val from = order.indexOf(current) + 1
        return (order.drop(from) + order.take(from)).mapNotNull(missing::get).take(count)
    }

    /** The device has these. */
    fun arrived(entries: Collection<String>) = entries.forEach {
        missing.remove(it)
        ready.remove(it)
    }

    /** These play no more: the server refuses them, or the viewer took them out. */
    fun drop(entries: Collection<String>) {
        arrived(entries)
        order = order.filterNot { it in entries }
    }

    /** Only what plays up to [current], and what stands before it. */
    fun endAt(current: String?) {
        val at = order.indexOf(current)
        if (at >= 0) drop(order.drop(at + 1))
    }

    /** Where [entry] goes on the device: before the next of the order that is there, or null for the end. */
    fun before(entry: String, there: Set<String>): String? = order.drop(order.indexOf(entry) + 1).firstOrNull { it in there }

    /** What the viewer adds goes right after [current], or behind everything that is still to come. */
    fun add(entries: List<String>, current: String?) {
        val at = order.indexOf(current).takeIf { it >= 0 }?.plus(1) ?: order.size
        order = order.take(at) + entries + order.drop(at)
    }

    /** The viewer moved [entry]; [device] is how the device's queue is to stand. */
    fun moved(entry: String, device: List<String>) {
        val follower = device.getOrNull(device.indexOf(entry) + 1)
        val rest = order - entry
        val at = rest.indexOf(follower).takeIf { it >= 0 } ?: rest.size
        order = rest.take(at) + entry + rest.drop(at)
    }

    fun arrange(entries: List<String>) {
        order = entries
    }

    /** The whole list for playing on elsewhere: what the device has, and what never reached it, each at its place. */
    fun whole(queue: List<CastViewedItem>): List<CastViewedItem> {
        val there = queue.associateBy { it.entry }
        return order.mapNotNull { there[it] ?: missing[it]?.let(::viewed) } + queue.filterNot { it.entry in order }
    }

    private fun viewed(item: CastPlayItem) = CastViewedItem(
        item.entry.orEmpty(),
        item.id,
        title = item.title,
        imageUrl = item.imageUrl,
        music = item.music,
        artist = item.artist,
        album = item.album
    )
}
