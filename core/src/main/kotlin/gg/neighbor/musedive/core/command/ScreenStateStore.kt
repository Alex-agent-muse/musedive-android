// Copyright 2026 notef
// SPDX-License-Identifier: Apache-2.0

package gg.neighbor.musedive.core.command

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * The last state reported to the agent (observe, screen, or an action result), kept so the next call can diff
 * against it and `phone.tap` can resolve an `element_id` from that report. Hands out the element ids: a new
 * element gets the next number, an element [ScreenState.diff] can follow keeps the one it had. One immutable
 * holder swapped atomically; node refs are stripped before storing so old accessibility nodes are never retained.
 * Owned by the dispatcher, so sessions and tests do not share state. In memory only; a restart means the next
 * report is full, with new ids.
 */
class ScreenStateStore {
    /**
     * [ids] run parallel to the snapshot's observe list. [indexed] says whether the agent was given them: a
     * report made of `texts` (phone.screen, an action without `since`) is remembered so ids survive it, but it
     * can neither be diffed against nor tapped by id, because the agent never saw its ids.
     */
    data class Held(val snapshot: ScreenSnapshot, val fingerprint: String, val ids: List<Int>, val indexed: Boolean) {
        val items: List<ScreenItem> get() = snapshot.observeItems

        /**
         * The element [id] names, as it is in [current] — a screen with this report's fingerprint, so its
         * non-volatile elements are the same sequence and the element is the one of the same rank. A volatile
         * element is looked for near where it was. Null when it cannot be found.
         */
        fun locate(id: Int, current: List<ScreenItem>): ScreenItem? {
            val index = ids.indexOf(id)
            if (index < 0) return null
            val reported = items[index]
            if (ScreenState.volatile(reported)) return ScreenState.relocate(reported, current)
            val rank = items.subList(0, index).count { !ScreenState.volatile(it) }
            return current.filter { !ScreenState.volatile(it) }.getOrNull(rank)?.takeIf { it.key == reported.key }
        }
    }

    /** A snapshot matched against the held report, not yet remembered. [diff] is null when nothing was held. */
    class Tracked internal constructor(
        val snapshot: ScreenSnapshot,
        val fingerprint: String,
        val ids: List<Int>,
        val previous: Held?,
        val diff: ScreenState.Diff?,
    )

    @Volatile var held: Held? = null
        private set
    private var nextId = 1

    val last: ScreenSnapshot? get() = held?.snapshot
    val lastFingerprint: String? get() = held?.fingerprint

    @Synchronized
    fun track(snapshot: ScreenSnapshot): Tracked {
        val stripped = snapshot.copy(
            items = snapshot.items.map { if (it.ref == null) it else it.copy(ref = null) },
            elements = snapshot.elements?.map { if (it.ref == null) it else it.copy(ref = null) },
        )
        val previous = held
        val diff = previous?.let { ScreenState.diff(it.snapshot, stripped) }
        val ids = stripped.observeItems.indices.map { j ->
            val was = diff?.oldOf?.get(j) ?: -1
            if (was >= 0 && previous != null) previous.ids[was] else nextId++
        }
        return Tracked(stripped, ScreenState.fingerprint(stripped), ids, previous, diff)
    }

    @Synchronized
    fun remember(tracked: Tracked, indexed: Boolean) {
        held = Held(tracked.snapshot, tracked.fingerprint, tracked.ids, indexed)
    }

    /**
     * Writes what the agent is told about [snap]'s elements into [payload] and remembers the report:
     * - `since` names the held report and nothing it has to hear about changed: `changed: false`, no list;
     * - `since` names the held report, which carried ids, and the difference is small: `diff: true` with `added`,
     *   `changed_elements`, `removed`, `scrolled {dy, ids}` and `moved`;
     * - no `since` and [textsWithoutSince] (an action result in the iPhone shape): `texts`, without ids;
     * - anything else — [full], an unknown or outdated `since`, a held report without ids, a diff larger than
     *   half the screen: the full `elements` list.
     */
    fun report(
        payload: MutableMap<String, JsonElement>,
        snap: ScreenSnapshot,
        since: String?,
        full: Boolean = false,
        textsWithoutSince: Boolean = false,
    ): String {
        val tracked = track(snap)
        val previous = tracked.previous?.takeIf { since != null && it.fingerprint == since }
        val diff = tracked.diff.takeIf { previous != null }
        val items = tracked.snapshot.observeItems
        payload["fingerprint"] = JsonPrimitive(tracked.fingerprint)
        when {
            !full && previous != null && diff != null && diff.quiet && since == tracked.fingerprint -> {
                payload["changed"] = JsonPrimitive(false)
                remember(tracked, previous.indexed)
            }
            !full && since == null && textsWithoutSince -> {
                payload["texts"] = ScreenItems.toJson(snap.items)
                remember(tracked, indexed = false)
            }
            // A diff bigger than half the screen costs more than the full list; send the full list.
            !full && previous != null && diff != null && previous.indexed && diff.entries * 2 <= items.size -> {
                payload["changed"] = JsonPrimitive(true)
                payload["diff"] = JsonPrimitive(true)
                payload["added"] = JsonArray(diff.added.map { ScreenState.entry(tracked.ids[it], items[it]) })
                if (diff.changed.isNotEmpty()) {
                    payload["changed_elements"] = JsonArray(diff.changed.map { ScreenState.entry(tracked.ids[it], items[it]) })
                }
                payload["removed"] = JsonArray(diff.removed.map { JsonPrimitive(previous.ids[it]) })
                diff.scrolledDy?.let { dy ->
                    payload["scrolled"] = JsonObject(mapOf(
                        "dy" to JsonPrimitive(dy),
                        "ids" to JsonArray(diff.scrolled.map { JsonPrimitive(tracked.ids[it]) }),
                    ))
                }
                if (diff.moved.isNotEmpty()) {
                    payload["moved"] = JsonArray(diff.moved.map { ScreenState.place(tracked.ids[it], items[it]) })
                }
                remember(tracked, indexed = true)
            }
            else -> {
                if (since != null || !textsWithoutSince) payload["changed"] = JsonPrimitive(true)
                payload["elements"] = JsonArray(items.indices.map { ScreenState.entry(tracked.ids[it], items[it]) })
                remember(tracked, indexed = true)
            }
        }
        return tracked.fingerprint
    }
}
