// Copyright 2026 notef
// SPDX-License-Identifier: Apache-2.0

package gg.neighbor.musedive.core.command

import java.security.MessageDigest
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject

/**
 * Local screen preprocessing for `phone.observe`: instead of a screenshot (or the full text list on every call),
 * the phone reports a compact structured state — elements with roles and flags — plus a fingerprint of that
 * state. Passing the fingerprint back as `since` lets the phone answer "unchanged" with no element list at all,
 * or a diff against the last reported state. This keeps the cloud side's per-observation cost at a few hundred
 * tokens for a changed screen and near zero for an unchanged one.
 *
 * Identity rules:
 * - Every element carries a stable `id`, handed out by [ScreenStateStore] and kept for as long as [diff] can
 *   follow the element from one report to the next. Ids are never reused, so an old id can only fail, never
 *   point at a different element. Diffs speak ids only: `added`/`changed_elements` entries, `removed` ids,
 *   `scrolled.ids`, `moved` entries.
 * - The fingerprint covers package, keyboard and the ordered [ScreenItem.key] sequence — no coordinates, so
 *   layout drift cannot flip it, and no [volatile] elements (status bar, clocks), so a ticking clock cannot
 *   either. A pure displacement (same fingerprint, elements somewhere else) is reported as `moved`/`scrolled`.
 * - `phone.tap` by `element_id` must present the fingerprint of the report the id came from, and the screen must
 *   still have that fingerprint when the tap is made; then the same ordered sequence is on screen and the element
 *   is tapped where it is now.
 */
object ScreenState {
    /** Stable identity of one element across reads; see [ScreenItem.key]. */
    fun key(item: ScreenItem): String = item.key

    /**
     * High-frequency elements that change without the screen meaning anything else: whatever System UI draws in
     * the status bar band (clock, battery, signal, notification icons) and any text that is only a clock or a
     * running time (`12:34`, `1:02:03`, `0:15 / 3:20`, `9:41 AM`). They stay in the element list and can be tapped,
     * but they are left out of the fingerprint.
     */
    fun volatile(item: ScreenItem): Boolean =
        (item.app == SYSTEM_UI && item.bottom <= STATUS_BAR_BAND_DP) || timeLike(item.text)

    fun timeLike(text: String): Boolean = text.length <= MAX_TIME_CHARS && TIME.matches(text)

    /** Short hex fingerprint of the visible state (package, keyboard, keys of the non-volatile elements in order). */
    fun fingerprint(snapshot: ScreenSnapshot): String {
        val digest = MessageDigest.getInstance("SHA-256")
        digest.update((snapshot.packageName.orEmpty() + "\n" + snapshot.keyboardVisible + "\n").toByteArray())
        for (item in snapshot.observeItems) if (!volatile(item)) digest.update((item.key + "\n").toByteArray())
        return digest.digest().take(FINGERPRINT_BYTES).joinToString("") { "%02x".format(it) }
    }

    /**
     * How the new element list relates to the old one. [oldOf] gives, for every new index, the old index of the
     * same element (-1 for a new one). The lists hold new-list indices, except [removed] (old-list indices):
     * [added] has no old element; [changed] is the same element with other flags or text; [scrolled] moved by
     * [scrolledDy] with the list and is otherwise the same; [moved] is the same but somewhere else (or resized).
     * An element is in at most one list; one in none is where and what it was.
     */
    class Diff(
        val oldOf: IntArray,
        val added: List<Int>,
        val changed: List<Int>,
        val removed: List<Int>,
        val moved: List<Int>,
        val scrolled: List<Int>,
        val scrolledDy: Int?,
        private val volatileOnly: Boolean,
    ) {
        /** What a diff report has to spell out; ids that only scrolled cost one number each and are not counted. */
        val entries: Int get() = added.size + changed.size + removed.size + moved.size

        /** Nothing an agent has to hear about: no displacement, and only volatile elements came, went or changed. */
        val quiet: Boolean get() = volatileOnly && moved.isEmpty() && scrolledDy == null
    }

    /**
     * Match [before] to [now], in this order:
     * 1. The same ordered key sequence on both sides (equal fingerprints): elements pair off by rank.
     *    Otherwise keys that occur exactly once on both sides pair off, wherever they are.
     * 2. Those sure pairs vote for a common vertical shift. Two agreeing votes beyond [MOVE_TOLERANCE_DP] are a
     *    scroll, and the remaining elements pair with their twin at that shift first — so in a list of rows that
     *    each carry the same button, a button follows its row instead of being taken for the next row's button
     *    that now sits where it was.
     * 3. What is left pairs with the nearest element of the same key within [MATCH_TOLERANCE_DP].
     * 4. Then with the nearest same widget whose flags or text differ ([Diff.changed]): a submit button
     *    becoming enabled, a ticking clock, a counter with a resource id.
     * Whatever is still unpaired was removed or added.
     */
    fun diff(before: ScreenSnapshot, now: ScreenSnapshot): Diff {
        val old = before.observeItems
        val new = now.observeItems
        val oldOf = IntArray(new.size) { -1 }
        val newOf = IntArray(old.size) { -1 }
        fun pair(i: Int, j: Int) {
            newOf[i] = j
            oldOf[j] = i
        }

        // Phase 1: sure pairs.
        val anchors = mutableListOf<Pair<Int, Int>>()
        val oldSteady = old.indices.filter { !volatile(old[it]) }
        val newSteady = new.indices.filter { !volatile(new[it]) }
        if (oldSteady.size == newSteady.size && oldSteady.indices.all { old[oldSteady[it]].key == new[newSteady[it]].key }) {
            for (rank in oldSteady.indices) anchors += oldSteady[rank] to newSteady[rank]
        } else {
            val oldByKey = old.indices.groupBy { old[it].key }
            for ((key, js) in new.indices.groupBy { new[it].key }) {
                val twins = oldByKey[key] ?: continue
                if (twins.size == 1 && js.size == 1) anchors += twins[0] to js[0]
            }
        }
        for ((i, j) in anchors) pair(i, j)

        // Phase 2: the sure pairs vote for a scroll; the rest follows it.
        val votes = anchors.mapNotNull { (i, j) ->
            val dy = (new[j].centerY - old[i].centerY).roundToInt()
            dy.takeIf { abs(it) > MOVE_TOLERANCE_DP && abs(new[j].centerX - old[i].centerX) <= MOVE_TOLERANCE_DP }
        }
        val bestDy = votes.distinct()
            .map { dy -> dy to votes.count { abs(it - dy) <= SCROLL_TOLERANCE_DP } }
            .filter { it.second >= MIN_SCROLL_VOTES }
            .maxWithOrNull(compareBy<Pair<Int, Int>> { it.second }.thenBy { dy -> votes.count { it == dy.first } }.thenBy { -abs(it.first) })
            ?.first
        fun follows(a: ScreenItem, b: ScreenItem, dy: Int) =
            abs(b.centerY - a.centerY - dy) <= SCROLL_TOLERANCE_DP && abs(b.centerX - a.centerX) <= MOVE_TOLERANCE_DP

        fun pairNearest(distance: (ScreenItem, ScreenItem) -> Double?) {
            val candidates = mutableListOf<Triple<Double, Int, Int>>()
            for (i in old.indices) if (newOf[i] < 0) for (j in new.indices) if (oldOf[j] < 0) {
                distance(old[i], new[j])?.let { candidates += Triple(it, i, j) }
            }
            for ((_, i, j) in candidates.sortedBy { it.first }) if (newOf[i] < 0 && oldOf[j] < 0) pair(i, j)
        }
        if (bestDy != null) pairNearest { a, b ->
            if (a.key == b.key && follows(a, b, bestDy)) abs(b.centerY - a.centerY - bestDy) else null
        }

        // Phase 3: the same element near the same place.
        pairNearest { a, b -> if (a.key == b.key) near(a, b, 0) else null }

        // Phase 4: the same widget with other flags or text, where it was or where the scroll took it.
        pairNearest { a, b ->
            if (a.key != b.key && sameWidget(a, b)) listOfNotNull(near(a, b, 0), bestDy?.let { near(a, b, it) }).minOrNull() else null
        }

        val added = mutableListOf<Int>()
        val changed = mutableListOf<Int>()
        val moved = mutableListOf<Int>()
        val scrolled = mutableListOf<Int>()
        for (j in new.indices) {
            val i = oldOf[j]
            if (i < 0) {
                added += j
                continue
            }
            val a = old[i]
            val b = new[j]
            val resized = abs(b.width - a.width) > MOVE_TOLERANCE_DP || abs(b.height - a.height) > MOVE_TOLERANCE_DP
            when {
                a.key != b.key -> changed += j
                bestDy != null && !resized && follows(a, b, bestDy) -> scrolled += j
                resized || hypot(b.centerX - a.centerX, b.centerY - a.centerY) > MOVE_TOLERANCE_DP -> moved += j
            }
        }
        // One element at the scroll's offset is a move, not a scroll.
        val isScroll = scrolled.size >= MIN_SCROLL_VOTES
        if (!isScroll) {
            moved += scrolled
            moved.sort()
            scrolled.clear()
        }
        val removed = old.indices.filter { newOf[it] < 0 }
        val volatileOnly = added.all { volatile(new[it]) } && changed.all { volatile(new[it]) } &&
            removed.all { volatile(old[it]) }
        return Diff(oldOf, added, changed, removed, moved, scrolled, bestDy.takeIf { isScroll }, volatileOnly)
    }

    /** Distance from where [a] would be after a shift of [dy] to [b], when within [MATCH_TOLERANCE_DP]. */
    private fun near(a: ScreenItem, b: ScreenItem, dy: Int): Double? =
        hypot(b.centerX - a.centerX, b.centerY - a.centerY - dy).takeIf { it <= MATCH_TOLERANCE_DP }

    /** The same control showing something else: same role and resource id, and a reason to believe it. */
    private fun sameWidget(a: ScreenItem, b: ScreenItem): Boolean =
        a.role == b.role && a.viewId == b.viewId && when {
            a.text == b.text -> a.text.isNotEmpty() || a.viewId != null
            else -> a.viewId != null || (timeLike(a.text) && timeLike(b.text))
        }

    /**
     * The current element a reported one refers to: same identity, nearest centre within tolerance of where it was
     * reported. Only for volatile elements; the others are found by their rank in the unchanged sequence.
     */
    fun relocate(reported: ScreenItem, current: List<ScreenItem>): ScreenItem? =
        current.filter { it.key == reported.key }
            .minByOrNull { hypot(it.centerX - reported.centerX, it.centerY - reported.centerY) }
            ?.takeIf { hypot(it.centerX - reported.centerX, it.centerY - reported.centerY) <= MATCH_TOLERANCE_DP }

    /** One element as the agent sees it: its stable id, label, centre to tap, size and flags. */
    fun entry(id: Int, item: ScreenItem): JsonObject = buildJsonObject {
        put("id", JsonPrimitive(id))
        if (item.text.isNotEmpty()) put("text", JsonPrimitive(item.text))
        item.role?.let { put("role", JsonPrimitive(it)) }
        // An unlabelled control is only told apart by its resource id; a labelled one does not need it.
        if (item.text.isEmpty()) item.viewId?.let { put("res", JsonPrimitive(it)) }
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

    /** Where a moved element is now. */
    fun place(id: Int, item: ScreenItem): JsonObject = buildJsonObject {
        put("id", JsonPrimitive(id))
        put("x", JsonPrimitive(item.centerX.roundToInt()))
        put("y", JsonPrimitive(item.centerY.roundToInt()))
        put("w", JsonPrimitive(item.width.roundToInt()))
        put("h", JsonPrimitive(item.height.roundToInt()))
    }

    const val SYSTEM_UI = "com.android.systemui"
    /** System UI elements ending above this line (dp) are the status bar. */
    const val STATUS_BAR_BAND_DP = 56.0
    /** Same identity this close (dp) is the same element; farther is a different row. */
    const val MATCH_TOLERANCE_DP = 48.0
    /** An element this far (dp) from where it was reported has moved: a tap at the old centre could miss it. */
    const val MOVE_TOLERANCE_DP = 8.0
    private const val SCROLL_TOLERANCE_DP = 6.0
    private const val MIN_SCROLL_VOTES = 2
    private const val FINGERPRINT_BYTES = 8
    private const val MAX_TIME_CHARS = 24
    private val TIME = run {
        val clock = """\d{1,2}:\d{2}(:\d{2})?"""
        val half = """([AaPp]\.?[Mm]\.?|上午|下午|午前|午後)"""
        Regex("""($half\s?)?$clock(\s?$half)?(\s?/\s?$clock)?""")
    }
}
