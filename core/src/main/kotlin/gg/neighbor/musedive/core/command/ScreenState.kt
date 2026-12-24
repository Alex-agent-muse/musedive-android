// Copyright 2026 notef
// SPDX-License-Identifier: Apache-2.0

package gg.neighbor.musedive.core.command

import java.security.MessageDigest
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject

/**
 * Local screen preprocessing for `phone.observe`: instead of a screenshot (or the full text list on every call),
 * the phone reports a compact structured state — indexed elements with roles and flags — plus a fingerprint of
 * that state. Passing the fingerprint back as `since` lets the phone answer "unchanged" with no element list at
 * all, or a diff against the last reported state. This keeps the cloud side's per-observation cost at a few
 * hundred tokens for a changed screen and near zero for an unchanged one.
 *
 * Identity rules (review fixes): the fingerprint covers the ordered (text, role, flags) sequence plus package and
 * keyboard — never coordinates, so sub-pixel layout drift cannot flip it. Position tolerance lives in diff/tap
 * matching instead: same identity, nearest centre within [MATCH_TOLERANCE_DP]. Diff `added`/`changed` entries
 * carry `i` = index in the NEW full list; `removed` is just the old indices. `phone.tap` by `element_index`
 * must present the fingerprint of the report the index came from, so a stale index fails instead of silently
 * tapping whatever now sits at that position.
 */
object ScreenState {
    /** Stable identity of one element across reads: label, role and state flags — deliberately no coordinates. */
    fun key(item: ScreenItem): String = listOf(
        item.text, item.role.orEmpty(),
        item.clickable, item.scrollable, item.editable, item.checked, item.selected, item.focused,
        item.enabled, item.hint, item.password,
    ).joinToString("|")

    /** Short hex fingerprint of the whole visible state (package, keyboard, element keys in order). */
    fun fingerprint(snapshot: ScreenSnapshot): String {
        val digest = MessageDigest.getInstance("SHA-256")
        digest.update((snapshot.packageName.orEmpty() + "\n" + snapshot.keyboardVisible + "\n").toByteArray())
        for (item in snapshot.observeItems) digest.update((key(item) + "\n").toByteArray())
        return digest.digest().take(FINGERPRINT_BYTES).joinToString("") { "%02x".format(it) }
    }

    /** One diff entry: [index] is the position in the new full element list. */
    data class Indexed(val index: Int, val item: ScreenItem)

    /**
     * [added]/[changed] carry new-list indices; [removed] is old-list indices only. [scrolledDy] is set when the
     * surviving elements all moved by the same vertical offset (a list scroll): matched elements are not listed,
     * the cloud shifts their y by [scrolledDy] instead.
     */
    data class Diff(
        val added: List<Indexed>,
        val changed: List<Indexed>,
        val removed: List<Int>,
        val scrolledDy: Int? = null,
    ) {
        val entries: Int get() = added.size + changed.size + removed.size
    }

    /**
     * Match [before] to [now]: first exact identity near the same place, then same label/role near the same place
     * with different flags ([Diff.changed], e.g. a submit button becoming enabled), then a uniform scroll shift.
     * Whatever is left is added/removed. Duplicates pair off nearest-first, so identical row buttons cannot steal
     * each other's match across rows.
     */
    fun diff(before: ScreenSnapshot, now: ScreenSnapshot): Diff {
        val old = before.observeItems
        val new = now.observeItems
        val oldUsed = BooleanArray(old.size)
        val newUsed = BooleanArray(new.size)

        // Phase 1+2: near matches. Exact identity first, then label/role with changed flags.
        val changed = mutableListOf<Indexed>()
        for (exact in listOf(true, false)) {
            val pairs = mutableListOf<Triple<Double, Int, Int>>()
            for (i in old.indices) if (!oldUsed[i]) for (j in new.indices) if (!newUsed[j]) {
                val a = old[i]
                val b = new[j]
                val same = if (exact) key(a) == key(b) else a.text == b.text && a.role == b.role && a.text.isNotEmpty()
                if (!same) continue
                val d = hypot(a.centerX - b.centerX, a.centerY - b.centerY)
                if (d <= MATCH_TOLERANCE_DP) pairs += Triple(d, i, j)
            }
            for ((_, i, j) in pairs.sortedBy { it.first }) {
                if (oldUsed[i] || newUsed[j]) continue
                oldUsed[i] = true
                newUsed[j] = true
                if (!exact) changed += Indexed(j, new[j])
            }
        }

        // Phase 3: a uniform vertical shift of the survivors is a scroll, not a remove+add of everything.
        var scrolledDy: Int? = null
        val dyVotes = mutableMapOf<Int, Int>()
        for (i in old.indices) if (!oldUsed[i]) for (j in new.indices) if (!newUsed[j]) {
            val a = old[i]
            val b = new[j]
            if (key(a) != key(b) || abs(a.centerX - b.centerX) > MATCH_TOLERANCE_DP) continue
            val dy = (b.centerY - a.centerY).roundToInt()
            if (abs(dy) > MATCH_TOLERANCE_DP) dyVotes[dy] = (dyVotes[dy] ?: 0) + 1
        }
        val bestDy = dyVotes.entries.maxByOrNull { it.value }?.takeIf { it.value >= 2 }?.key
        if (bestDy != null) {
            val pairs = mutableListOf<Triple<Double, Int, Int>>()
            for (i in old.indices) if (!oldUsed[i]) for (j in new.indices) if (!newUsed[j]) {
                val a = old[i]
                val b = new[j]
                if (key(a) != key(b)) continue
                val dy = b.centerY - a.centerY
                if (abs(dy - bestDy) <= SCROLL_TOLERANCE_DP && abs(a.centerX - b.centerX) <= MATCH_TOLERANCE_DP) {
                    pairs += Triple(abs(dy - bestDy), i, j)
                }
            }
            var matched = 0
            for ((_, i, j) in pairs.sortedBy { it.first }) {
                if (oldUsed[i] || newUsed[j]) continue
                oldUsed[i] = true
                newUsed[j] = true
                matched++
            }
            if (matched >= 2) scrolledDy = bestDy
        }

        val added = new.indices.filter { !newUsed[it] }.map { Indexed(it, new[it]) }
        val removed = old.indices.filter { !oldUsed[it] }
        return Diff(added, changed.sortedBy { it.index }, removed, scrolledDy)
    }

    /**
     * The current element a reported one refers to: same identity, nearest centre within tolerance of where it was
     * reported. Null when it left the screen or moved too far — the caller must re-observe rather than guess.
     */
    fun relocate(reported: ScreenItem, current: List<ScreenItem>): ScreenItem? =
        current.filter { key(it) == key(reported) }
            .minByOrNull { hypot(it.centerX - reported.centerX, it.centerY - reported.centerY) }
            ?.takeIf { hypot(it.centerX - reported.centerX, it.centerY - reported.centerY) <= MATCH_TOLERANCE_DP }

    /** One element as the agent sees it: its index in the full list, label, centre to tap, size and flags. */
    fun entry(index: Int, item: ScreenItem): JsonObject = buildJsonObject {
        put("i", JsonPrimitive(index))
        if (item.text.isNotEmpty()) put("text", JsonPrimitive(item.text))
        item.role?.let { put("role", JsonPrimitive(it)) }
        put("x", JsonPrimitive(item.centerX.roundToInt()))
        put("y", JsonPrimitive(item.centerY.roundToInt()))
        put("w", JsonPrimitive(item.width.roundToInt()))
        put("h", JsonPrimitive(item.height.roundToInt()))
        if (item.clickable) put("clickable", JsonPrimitive(true))
        if (item.scrollable) put("scrollable", JsonPrimitive(true))
        if (item.editable) put("editable", JsonPrimitive(true))
        if (item.focused) put("focused", JsonPrimitive(true))
        if (item.checked) put("checked", JsonPrimitive(true))
        if (item.selected) put("selected", JsonPrimitive(true))
        if (!item.enabled) put("enabled", JsonPrimitive(false))
        if (item.hint) put("hint", JsonPrimitive(true))
        if (item.password) put("password", JsonPrimitive(true))
    }

    fun elements(items: List<ScreenItem>): JsonArray =
        JsonArray(items.mapIndexed { index, item -> entry(index, item) })

    fun indexed(items: List<Indexed>): JsonArray =
        JsonArray(items.map { entry(it.index, it.item) })

    /** Same identity this close (dp) is the same element; farther is a different row or a stale report. */
    const val MATCH_TOLERANCE_DP = 48.0
    private const val SCROLL_TOLERANCE_DP = 6.0
    private const val FINGERPRINT_BYTES = 8
}

/**
 * The last state reported to the agent (observe, screen, or an action result), kept so the next call can diff
 * against it and `phone.tap` can resolve an `element_index` from that report. One immutable holder swapped
 * atomically; node refs are stripped before storing so old accessibility nodes are never retained. Owned by the
 * dispatcher, so sessions and tests do not share state. In memory only; a restart means the next report is full.
 */
class ScreenStateStore {
    data class Held(val snapshot: ScreenSnapshot, val fingerprint: String)

    @Volatile var held: Held? = null
        private set

    val last: ScreenSnapshot? get() = held?.snapshot
    val lastFingerprint: String? get() = held?.fingerprint

    fun remember(snapshot: ScreenSnapshot, fingerprint: String) {
        val stripped = snapshot.copy(
            items = snapshot.items.map { if (it.ref == null) it else it.copy(ref = null) },
            elements = snapshot.elements?.map { if (it.ref == null) it else it.copy(ref = null) },
        )
        held = Held(stripped, fingerprint)
    }
}
