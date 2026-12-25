/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
@file:kotlinx.serialization.UseSerializers(DecimalLongSerializer::class)

package app.pictureshow.core.control

import kotlinx.serialization.Serializable

@Serializable
data class QueueEntry(val id: String, val media: String, val downloaded: Boolean = false)

@Serializable
data class QueueState(
    val server: String,
    val viewer: String,
    val entries: List<QueueEntry> = emptyList(),
    val order: List<String> = entries.map { it.id },
    val current: String? = null,
    val history: List<String> = emptyList(),
    val visited: List<String> = history.distinct(),
    val positionTicks: Long = 0,
    val paused: Boolean = true,
    val repeat: String = "off",
    val shuffled: Boolean = false,
    val revision: Long = 0,
    val generation: Long = 0,
    val completion: Long = 0,
    val operations: List<String> = emptyList(),
    val failed: List<String> = emptyList(),
    /** Entries that only continue what was asked for (a series' remaining episodes). Anything the viewer adds plays ahead of them. */
    val automatic: List<String> = emptyList(),
    /** Entries the viewer put where they are: Play next, Add to queue, moved. One that was removed stays listed, for its Undo. */
    val byHand: List<String> = emptyList()
)

@Serializable
data class QueueEvent(
    val op: String,
    val revision: Long = 0,
    val generation: Long = 0,
    val operationId: String = "",
    val entries: List<QueueEntry> = emptyList(),
    val automatic: List<QueueEntry> = emptyList(),
    val entry: String? = null,
    val index: Int = 0,
    val follows: String? = null,
    val permutation: List<String> = emptyList(),
    val list: List<String> = emptyList(),
    val repeat: String = "off",
    val ticks: Long = 0,
    val completion: Long = 0,
    val music: Boolean = false,
    /** A play-now that is really an Add to queue, on an empty queue. */
    val byHand: Boolean = false
)

@Serializable
data class QueueReduction(val queue: QueueState, val outcome: String = "unchanged", val removed: List<String> = emptyList())

private fun validQueue(q: QueueState): Boolean {
    val ids = q.entries.map { it.id }
    return q.server.isNotBlank() &&
        q.viewer.isNotBlank() &&
        q.entries.all { it.id.isNotBlank() && it.media.isNotBlank() } &&
        ids.distinct().size == ids.size &&
        q.order.size == ids.size &&
        q.order.toSet() == ids.toSet() &&
        (q.current == null || q.current in ids) &&
        q.history.all { it in ids } &&
        q.visited.all { it in ids } &&
        q.automatic.all { it in ids } &&
        q.positionTicks >= 0 &&
        q.repeat in listOf("off", "one", "all") &&
        q.revision >= 0 &&
        q.generation >= 0 &&
        q.completion >= 0
}

/** Pure proposal. The commit reducer below persists it before any observer sees the edit. */
fun reduceQueue(q: QueueState, event: QueueEvent): QueueReduction {
    val known = listOf(
        "play-now", "play-next", "append", "remove", "put-back", "put-back-upcoming", "move", "clear-upcoming", "clear-all", "repeat",
        "shuffle", "unshuffle", "end", "next", "previous", "error", "retry", "play", "pause", "position", "jump"
    )
    if (event.op !in known) error("Unknown queue operation: ${event.op}")
    if (!validQueue(q)) return QueueReduction(q, "invalid-queue")
    if (event.generation != q.generation) return QueueReduction(q, "stale-generation")
    if (event.operationId.isNotEmpty() && event.operationId in q.operations) return QueueReduction(q, "duplicate")
    if (event.revision != q.revision) return QueueReduction(q, "refresh-required")
    if (q.revision == Long.MAX_VALUE) return QueueReduction(q, "revision-exhausted")
    if (q.completion == Long.MAX_VALUE && event.op in listOf("play-now", "remove", "clear-all", "previous", "play", "retry", "jump")) {
        return QueueReduction(q, "completion-exhausted")
    }
    fun changed(next: QueueState, outcome: String = "changed"): QueueReduction = QueueReduction(
        next.copy(revision = q.revision + 1, operations = q.operations + listOf(event.operationId).filter(String::isNotEmpty)),
        outcome
    )
    fun invalid(reason: String) = QueueReduction(q, reason)
    val ids = q.entries.map { it.id }
    val currentIndex = q.order.indexOf(q.current)
    return when (event.op) {
        "play-now", "play-next", "append" -> {
            val block = event.entries.map { it.id }
            val continuation = event.automatic.map { it.id }
            val added = block + continuation
            if (added.isEmpty() ||
                (event.op == "play-now" && block.isEmpty()) ||
                added.distinct().size != added.size ||
                (event.entries + event.automatic).any { it.id.isBlank() || it.media.isBlank() } ||
                (event.op != "play-now" && added.any { it in ids })
            ) {
                return invalid("invalid-entries")
            }
            if (event.op == "play-now") {
                // A chosen track starts that entry inside its whole context; a permutation is Shuffle's whole audible order.
                val shuffled = event.permutation.isNotEmpty()
                if (shuffled && (event.permutation.size != added.size || event.permutation.toSet() != added.toSet())) {
                    return invalid("invalid-permutation")
                }
                val order = if (shuffled) event.permutation else added
                val start = event.entry ?: order.first()
                if (start !in added) return invalid("missing-entry")
                val before = order.take(order.indexOf(start))
                return changed(
                    q.copy(
                        entries = event.entries + event.automatic,
                        order = order,
                        current = start,
                        history = emptyList(),
                        visited = before,
                        automatic = continuation,
                        byHand = if (event.byHand) block else emptyList(),
                        positionTicks = 0,
                        paused = false,
                        shuffled = shuffled,
                        completion = q.completion + 1,
                        failed = emptyList()
                    )
                )
            }
            val upcoming = q.order.drop(currentIndex + 1).toSet()
            // A title the viewer names now plays where they put it, so its automatic copy would only play it twice.
            val named = event.entries.map { it.media }.toSet()
            val superseded = q.entries.filter { it.id in q.automatic && it.id in upcoming && it.media in named }.map { it.id }.toSet()
            val remaining = q.automatic.filter { it !in superseded }
            val upcomingAutomatic = remaining.filter { it in upcoming }.toSet()
            fun insertAt(list: List<String>): Int {
                if (q.current == null) return 0
                val beforeAutomatic = list.indexOfFirst { it in upcomingAutomatic }.takeIf { it >= 0 } ?: list.size
                // While shuffled, canonical order can hold current after the automatic entries; unshuffle still plays this first.
                return if (event.op == "play-next") minOf(list.indexOf(q.current) + 1, beforeAutomatic) else beforeAutomatic
            }
            val order = q.order.filter { it !in superseded }.toMutableList().also { it.addAll(insertAt(it), block) }
            val canonical = q.entries.filter { it.id !in superseded }.toMutableList().also { list ->
                list.addAll(insertAt(list.map { it.id }), event.entries)
            }
            // A continuation adds only what the queue does not already hold, at the very end.
            val present = canonical.map { it.media }.toMutableSet()
            val fresh = event.automatic.filter { present.add(it.media) }
            val freshIds = fresh.map { it.id }
            changed(
                q.copy(
                    entries = canonical + fresh,
                    order = order + freshIds,
                    automatic = remaining + freshIds,
                    byHand = q.byHand + block,
                    history = q.history.filter { it !in superseded },
                    visited = q.visited.filter { it !in superseded },
                    failed = q.failed.filter { it !in superseded },
                    paused = if (q.current == null) true else q.paused
                )
            )
        }
        "remove" -> {
            if (event.entry !in ids) return invalid("missing-entry")
            val order = q.order.filter { it != event.entry }
            val removedCurrent = event.entry == q.current
            val current = if (removedCurrent) order.getOrNull(currentIndex) ?: order.lastOrNull() else q.current
            changed(
                q.copy(
                    entries = q.entries.filter { it.id != event.entry },
                    order = order,
                    current = current,
                    history = q.history.filter { it != event.entry && it != current },
                    visited = q.visited.filter { it != event.entry && it != current },
                    automatic = q.automatic.filter { it != event.entry },
                    positionTicks = if (removedCurrent) 0 else q.positionTicks,
                    completion = if (removedCurrent) q.completion + 1 else q.completion,
                    paused = if (current == null) true else q.paused,
                    failed = q.failed.filter { it != event.entry }
                )
            )
        }
        // Undoes a remove: the same entry after the one it followed in the playing order ([QueueEvent.follows]), wherever that
        // is now, or at its old place there ([QueueEvent.index]) when that one is gone or played; never before what plays now.
        // [QueueEvent.entry] is the one it followed in the list itself, which Shuffle keeps apart from the order.
        "put-back" -> {
            val back = (event.entries + event.automatic).singleOrNull()
            if (back == null || back.id.isBlank() || back.media.isBlank() || back.id in ids) return invalid("invalid-entries")
            val followed = q.order.indexOf(event.follows)
            val place = if (followed >= 0 && followed >= currentIndex) followed + 1 else event.index
            val order = q.order.toMutableList().also { it.add(place.coerceIn(currentIndex + 1, it.size), back.id) }
            val entries = q.entries.toMutableList()
            val after = ids.indexOf(event.entry)
            entries.add(if (after < 0 && event.entry != null) entries.size else after + 1, back)
            changed(
                q.copy(
                    entries = if (q.shuffled) entries else order.map { id -> entries.first { it.id == id } },
                    order = order,
                    automatic = if (event.automatic.isEmpty()) q.automatic else order.filter { it in q.automatic || it == back.id }
                )
            )
        }
        // Undoes a clear-upcoming. [QueueEvent.permutation] is the whole playing order from before it, [QueueEvent.entry] what played
        // then and [QueueEvent.list] the list's own order. What stood before that entry goes back before it, the rest to where it
        // stood, or after whatever has come in since. Without an entry the permutation holds only what comes back, all of it after.
        "put-back-upcoming" -> {
            val back = event.entries + event.automatic
            val backIds = back.map { it.id }
            if (back.isEmpty() ||
                back.any { it.id.isBlank() || it.media.isBlank() } ||
                backIds.distinct().size != backIds.size ||
                backIds.any { it in ids }
            ) {
                return invalid("invalid-entries")
            }
            val was = event.permutation
            if (was.distinct().size != was.size || !was.containsAll(backIds) || event.entry == null && was.size != backIds.size) {
                return invalid("invalid-permutation")
            }
            val turn = event.entry?.let(was::indexOf) ?: -1
            val passed = was.take(turn.coerceAtLeast(0)).filter { it in backIds }
            val order = if (event.entry != null && q.order == was.filter { it in ids }) {
                was.filter { it in ids || it in backIds }
            } else {
                val next = q.order.toMutableList()
                passed.asReversed().forEach { id ->
                    val follower = was.drop(was.indexOf(id) + 1).firstOrNull { it in next }
                    next.add(follower?.let(next::indexOf) ?: 0, id)
                }
                next + was.filter { it in backIds && it !in passed }
            }
            val byId = (q.entries + back).associateBy { it.id }
            val automatic = (q.automatic + event.automatic.map { it.id }).toSet()
            val place = event.list.withIndex().associate { (at, id) -> id to at }
            changed(
                q.copy(
                    entries = if (q.shuffled) {
                        (q.entries + back).sortedBy { place[it.id] ?: Int.MAX_VALUE }
                    } else {
                        order.map(byId::getValue)
                    },
                    order = order,
                    visited = (q.visited + passed).distinct(),
                    automatic = order.filter { it in automatic }
                )
            )
        }
        // [QueueEvent.index] is a place in the order that is heard and shown. Under Shuffle the list's own order stays, for when it goes off.
        "move" -> {
            val moving = event.entry?.takeIf { it in ids && event.index in ids.indices } ?: return invalid("invalid-move")
            val order = q.order.toMutableList().also {
                it.remove(moving)
                it.add(event.index, moving)
            }
            val byId = q.entries.associateBy { it.id }
            changed(
                q.copy(
                    entries = if (q.shuffled) q.entries else order.map(byId::getValue),
                    order = order,
                    byHand = (q.byHand + moving).distinct()
                )
            )
        }
        "clear-upcoming" -> {
            val keep = (q.history + listOfNotNull(q.current)).toSet()
            changed(
                q.copy(
                    entries = q.entries.filter { it.id in keep },
                    order = q.order.filter { it in keep },
                    visited = q.visited.filter {
                        it in
                            keep
                    },
                    automatic = q.automatic.filter { it in keep }
                )
            )
        }
        "clear-all" -> changed(
            q.copy(
                entries = emptyList(), order = emptyList(), current = null, history = emptyList(), visited = emptyList(),
                automatic = emptyList(), byHand = emptyList(),
                positionTicks = 0,
                paused = true, failed = emptyList(), shuffled = false, completion = q.completion + 1
            )
        )
        "repeat" -> if (event.repeat !in listOf("off", "one", "all")) invalid("invalid-repeat") else changed(q.copy(repeat = event.repeat))
        "shuffle" -> {
            val visited = (q.visited + listOfNotNull(q.current)).toSet()
            val upcoming = ids.filter { it !in visited }
            if (event.permutation.size != upcoming.size ||
                event.permutation.toSet() != upcoming.toSet()
            ) {
                return invalid("invalid-permutation")
            }
            // Shuffle mixes within each group; what the viewer added still plays ahead of the automatic continuation.
            val (added, automatic) = event.permutation.partition { it !in q.automatic }
            changed(q.copy(order = q.order.filter { it in visited } + added + automatic, shuffled = true))
        }
        "unshuffle" -> {
            val visited = (q.visited + listOfNotNull(q.current)).toSet()
            changed(q.copy(order = q.order.filter { it in visited } + ids.filter { it !in visited }, shuffled = false))
        }
        "position" -> if (event.ticks < 0) invalid("invalid-ticks") else changed(q.copy(positionTicks = event.ticks))
        "pause" -> changed(q.copy(paused = true))
        "play" -> changed(
            q.copy(
                current = q.current ?: q.order.firstOrNull(),
                paused = q.order.isEmpty(),
                failed = emptyList(),
                completion =
                q.completion + 1
            )
        )
        "retry" -> if (q.current ==
            null
        ) {
            invalid("no-current")
        } else {
            changed(q.copy(paused = false, failed = emptyList(), completion = q.completion + 1))
        }
        // The listener picked a row of the queue: it plays from there, and what it passed over counts as visited.
        "jump" -> {
            val entry = event.entry ?: return invalid("missing-entry")
            if (entry !in q.order) return invalid("missing-entry")
            val before = q.order.take(q.order.indexOf(entry))
            changed(
                q.copy(
                    current = entry,
                    history = (q.history + listOfNotNull(q.current?.takeIf { it != entry })).filter { it != entry },
                    visited = before,
                    positionTicks = 0,
                    paused = false,
                    completion = q.completion + 1,
                    failed = emptyList()
                )
            )
        }
        "previous" -> {
            if (q.current == null) return invalid("no-current")
            if (q.positionTicks > 30_000_000) return changed(q.copy(positionTicks = 0, failed = emptyList(), completion = q.completion + 1))
            val prior = q.history.lastOrNull() ?: q.order.getOrNull(currentIndex - 1)
                ?: q.order.lastOrNull().takeIf { q.repeat == "all" } ?: q.current
            changed(
                q.copy(
                    current = prior,
                    visited = q.order.take(q.order.indexOf(prior)),
                    completion = q.completion + 1,
                    positionTicks = 0,
                    history = if (q.history.lastOrNull() == prior) q.history.dropLast(1) else q.history,
                    failed = emptyList()
                )
            )
        }
        else -> {
            if (event.completion != q.completion) return invalid("duplicate-completion")
            if (q.current == null) return invalid("no-current")
            if (q.completion == Long.MAX_VALUE) return invalid("completion-exhausted")
            val error = event.op == "error"
            if (error && !event.music) return changed(q.copy(paused = true, completion = q.completion + 1), "video-error")
            if (event.op == "end" && q.repeat == "one") {
                return changed(q.copy(positionTicks = 0, completion = q.completion + 1, failed = emptyList()))
            }
            val failed = if (error) (q.failed + q.current).distinct() else emptyList()
            val upcoming = q.order.drop(currentIndex + 1) + if (q.repeat == "all") q.order.take(currentIndex + 1) else emptyList()
            val next = upcoming.firstOrNull { it !in failed }
            if (next == null && event.op == "end") {
                // Played out: it stands at its first song, ready to play again, and nothing in it counts as placed any more.
                return changed(
                    q.copy(
                        current = q.order.first(),
                        positionTicks = 0,
                        paused = true,
                        completion = q.completion + 1,
                        history = emptyList(),
                        visited = emptyList(),
                        failed = emptyList(),
                        byHand = emptyList()
                    ),
                    "stopped"
                )
            }
            if (next == null) {
                return changed(
                    q.copy(paused = true, completion = q.completion + 1, failed = failed),
                    if (error) "exhausted" else "stopped"
                )
            }
            changed(
                q.copy(
                    current = next,
                    history = q.history + q.current,
                    visited = if (q.order.indexOf(next) <= currentIndex) emptyList() else (q.visited + q.current).distinct(),
                    positionTicks = 0,
                    completion = q.completion + 1,
                    failed = failed
                ),
                if (error) "skipped-unavailable" else "changed"
            )
        }
    }
}

@Serializable
data class QueueStoreState(
    val committed: QueueState,
    val pending: QueueState? = null,
    val retry: QueueState? = null,
    val ticket: Long = 0,
    val effect: String = "none",
    val reason: String? = null,
    val removed: List<String> = emptyList()
)

@Serializable
data class QueueStoreEvent(
    val op: String,
    val edit: QueueEvent? = null,
    val ticket: Long = 0,
    val saved: QueueState? = null,
    val server: String? = null,
    val viewer: String? = null,
    val accessible: List<String> = emptyList(),
    val offline: Boolean = false
)

/** Adapter supplies validation results, persists pending, then acknowledges the exact ticket. */
fun reduceQueueStore(state: QueueStoreState, event: QueueStoreEvent): QueueStoreState {
    val s = state.copy(effect = "none", reason = null)
    when (event.op) {
        "persisted", "persist-failed" -> {
            if (event.ticket != s.ticket || s.pending == null) return s.copy(reason = "stale-ticket")
            return if (event.op == "persisted") {
                s.copy(committed = s.pending, pending = null, retry = null, effect = "publish")
            } else {
                s.copy(
                    pending = null,
                    retry = s.pending,
                    reason = "persist-failed",
                    effect = "offer-retry"
                )
            }
        }
        "edit", "restore", "partition", "retry-persist" -> Unit
        else -> error("Unknown queue-store operation: ${event.op}")
    }
    if (s.ticket == Long.MAX_VALUE) return s.copy(reason = "ticket-exhausted")
    if (event.op == "partition") {
        val server = event.server?.takeIf(String::isNotBlank) ?: return s.copy(reason = "invalid-partition")
        val viewer = event.viewer?.takeIf(String::isNotBlank) ?: return s.copy(reason = "invalid-partition")
        if (s.committed.generation == Long.MAX_VALUE) return s.copy(reason = "generation-exhausted")
        return s.copy(
            committed = QueueState(server, viewer, generation = s.committed.generation + 1),
            pending = null,
            retry = null,
            ticket = s.ticket + 1,
            removed = emptyList()
        )
    }
    if (s.pending != null) return s.copy(reason = "commit-pending")
    if (event.op == "retry-persist") {
        val retry = s.retry ?: return s.copy(reason = "nothing-to-retry")
        return s.copy(pending = retry, retry = null, ticket = s.ticket + 1, effect = "persist")
    }
    val result = if (event.op == "edit") {
        reduceQueue(s.committed, event.edit ?: return s.copy(reason = "missing-edit"))
    } else {
        val saved = event.saved ?: return s.copy(reason = "missing-saved")
        if (saved.server != s.committed.server || saved.viewer != s.committed.viewer) return s.copy(reason = "wrong-partition")
        if (!validQueue(saved) || maxOf(saved.generation, s.committed.generation) == Long.MAX_VALUE) return s.copy(reason = "invalid-queue")
        val entries = saved.entries.filter { it.id in event.accessible && (!event.offline || it.downloaded) }
        val keep = entries.map { it.id }.toSet()
        val order = saved.order.filter { it in keep }
        val current = saved.current?.takeIf { it in keep } ?: order.firstOrNull()
        QueueReduction(
            saved.copy(
                entries = entries,
                order = order,
                current = current,
                history = saved.history.filter { it in keep && it != current },
                visited = saved.visited.filter { it in keep && it != current },
                automatic = saved.automatic.filter { it in keep },
                paused = true,
                positionTicks = if (current == saved.current) saved.positionTicks else 0,
                failed = emptyList(),
                generation = maxOf(saved.generation, s.committed.generation) + 1,
                operations = emptyList()
            ),
            "changed",
            saved.entries.map { it.id }.filter { it !in keep }
        )
    }
    if (result.outcome !in
        listOf("changed", "video-error", "exhausted", "stopped", "skipped-unavailable")
    ) {
        return s.copy(reason = result.outcome)
    }
    return s.copy(pending = result.queue, retry = null, ticket = s.ticket + 1, effect = "persist", removed = result.removed)
}

@Serializable
data class TransferState(
    val queue: QueueState,
    val intent: ControlIntent,
    val effect: String = "none",
    val unavailable: List<String> = emptyList()
)

@Serializable
data class TransferEvent(
    val op: String,
    val capabilities: List<String> = emptyList(),
    val matchingAudio: List<Int> = emptyList(),
    val matchingSubtitles: List<Int> = emptyList(),
    val confirmed: Boolean = false,
    val authoritative: QueueState? = null
)

fun reduceTransfer(state: TransferState, event: TransferEvent): TransferState {
    val s = state.copy(effect = "none", unavailable = emptyList())
    if (event.op == "attach") {
        val q = event.authoritative ?: return s.copy(effect = "refresh")
        if (!validQueue(q) || q.server != s.queue.server || q.viewer != s.queue.viewer) return s.copy(effect = "reject-partition")
        return s.copy(
            queue = q,
            intent = ControlIntent(q.current, q.positionTicks, q.paused, q.order, q.repeat, if (q.shuffled) q.order else emptyList())
        )
    }
    if (event.op != "prepare") error("Unknown queue-transfer operation: ${event.op}")
    if (s.intent.entry != s.queue.current || s.intent.queue != s.queue.order) return s.copy(effect = "refresh")
    val audioMatches = "audio" in event.capabilities && s.intent.audio in event.matchingAudio
    val subtitleMatches = "subtitle" in event.capabilities && s.intent.subtitle in event.matchingSubtitles
    val required = listOfNotNull(
        "queue",
        "repeat".takeIf { s.queue.repeat != "off" },
        "shuffle".takeIf { s.queue.shuffled },
        "audio".takeIf { s.intent.audio != null },
        "subtitle".takeIf { s.intent.subtitle != null }
    )
    val unavailable = required.filter {
        it !in event.capabilities || (it == "audio" && !audioMatches) || (it == "subtitle" && !subtitleMatches)
    }
    if (unavailable.isNotEmpty() && !event.confirmed) return s.copy(effect = "require-replacement", unavailable = unavailable)
    return s.copy(
        effect = "transfer",
        unavailable = unavailable,
        intent = s.intent.copy(
            audio = s.intent.audio.takeIf { audioMatches },
            subtitle = s.intent.subtitle.takeIf { subtitleMatches },
            repeat = if ("repeat" in event.capabilities) s.intent.repeat else "off",
            shuffle = if ("shuffle" in event.capabilities) s.intent.shuffle else emptyList(),
            queue = if ("queue" in event.capabilities) s.intent.queue else listOfNotNull(s.intent.entry)
        )
    )
}
