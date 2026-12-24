// Copyright 2026 notef
// SPDX-License-Identifier: Apache-2.0

package gg.neighbor.musedive.core.command

import kotlin.math.roundToInt
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject

/** One text on the screen, its box in dp (origin top-left of the whole display). [ref] is the app's node handle. */
data class ScreenItem(
    val text: String,
    val left: Double,
    val top: Double,
    val right: Double,
    val bottom: Double,
    val editable: Boolean = false,
    val focused: Boolean = false,
    val checked: Boolean = false,
    val selected: Boolean = false,
    val hint: Boolean = false,
    val password: Boolean = false,
    val clickable: Boolean = false,
    val scrollable: Boolean = false,
    val enabled: Boolean = true,
    /** Short widget class (Button, EditText, RecyclerView…), when known. */
    val role: String? = null,
    val ref: Any? = null,
    /** The package of the window the text is in, when known. */
    val app: String? = null,
    /** The view's resource id without its package (`search_button`), when the app exposes one. */
    val viewId: String? = null,
) {
    val centerX get() = (left + right) / 2
    val centerY get() = (top + bottom) / 2
    val width get() = right - left
    val height get() = bottom - top

    /**
     * What makes this the same element across reads: label, role, resource id and state flags, never coordinates.
     * The resource id tells unlabelled controls apart (two icon buttons are otherwise the same "|ImageButton").
     * Computed once per item: fingerprint, diff and tap all compare it.
     */
    val key: String by lazy(LazyThreadSafetyMode.PUBLICATION) {
        listOf(
            text, role.orEmpty(), viewId.orEmpty(),
            clickable, scrollable, editable, checked, selected, focused, enabled, hint, password,
        ).joinToString("|")
    }
}

/** What the screen shows right now, in dp. [packageName] is the active window's app; [visiblePackages] every window's. */
data class ScreenSnapshot(
    val width: Double,
    val height: Double,
    /** The iPhone-shaped texts: labelled items only, never empty-text controls. */
    val items: List<ScreenItem>,
    val packageName: String? = null,
    val keyboardVisible: Boolean = false,
    val visiblePackages: Set<String> = setOfNotNull(packageName),
    /** The observe list when the reader built one; null means [items] (see [observeItems]). */
    val elements: List<ScreenItem>? = null,
) {
    /** [items] plus unlabelled clickable/scrollable controls, labels aggregated onto ancestors. */
    val observeItems: List<ScreenItem> get() = elements ?: items
}

/** Turns the reader's raw nodes into the `texts` Muse gets: the iPhone's `{text, x, y, w, h}` shape and order. */
object ScreenItems {
    const val MAX_ITEMS = 300
    const val MAX_CHARS = 200
    const val PASSWORD_TEXT = "[password field]"
    /** Texts whose centres are within this share of the screen height count as one row (the iPhone's 0.015). */
    const val ROW_SHARE = 0.015
    /** Items kept from the end of an over-long list, so truncation never drops the bottom navigation. */
    const val TAIL_ITEMS = 24
    /** A clickable box covering more than this share of the screen is a page, not a label host. */
    const val MAX_HOST_SHARE = 0.5

    /**
     * [forObserve] keeps unlabelled clickable/scrollable controls (icon buttons, lists) and aggregates descendant
     * labels onto their clickable ancestor; the shared `texts` path keeps labelled items only, as on iPhone.
     */
    fun arrange(raw: List<ScreenItem>, width: Double, height: Double, forObserve: Boolean = false): List<ScreenItem> {
        val cleaned = raw.mapNotNull { clip(it, width, height) }
            .map { if (it.password) it.copy(text = PASSWORD_TEXT) else it }
            .map { it.copy(text = shortened(it.text.trim())) }
            .filter { it.text.isNotEmpty() || (forObserve && (it.clickable || it.scrollable)) }
        val aggregated = if (forObserve) aggregateLabels(cleaned, width, height) else cleaned
        return capped(ordered(withoutRepeats(aggregated), height))
    }

    /**
     * The common Android shape is a clickable container wrapping a non-clickable label: report one item (the
     * container, now labelled) instead of two. A label is absorbed by the smallest unlabelled clickable box that
     * contains it, unless that box covers most of the screen (a page, not a button). Labels that are themselves
     * interactive are never absorbed. The container takes over its labels' checked/selected state too: the row is
     * what the agent taps, and the tick usually sits on the inner CheckedTextView.
     */
    private fun aggregateLabels(items: List<ScreenItem>, width: Double, height: Double): List<ScreenItem> {
        val hosts = items.indices.filter { i ->
            val it = items[i]
            it.text.isEmpty() && it.clickable && it.width * it.height < width * height * MAX_HOST_SHARE
        }
        if (hosts.isEmpty()) return items
        val absorbed = mutableSetOf<Int>()
        val labels = mutableMapOf<Int, MutableList<ScreenItem>>()
        for ((index, label) in items.withIndex()) {
            if (label.text.isEmpty() || label.clickable || label.scrollable || label.editable) continue
            val host = hosts.filter { h ->
                val box = items[h]
                h != index && box.left <= label.left && box.top <= label.top &&
                    box.right >= label.right && box.bottom >= label.bottom
            }.minByOrNull { items[it].width * items[it].height } ?: continue
            absorbed += index
            labels.getOrPut(host) { mutableListOf() } += label
        }
        if (absorbed.isEmpty()) return items
        return items.withIndex().filter { it.index !in absorbed }.map { (index, item) ->
            labels[index]?.let { parts ->
                item.copy(
                    text = shortened(parts.sortedBy { it.top }.joinToString(" ") { it.text }),
                    checked = item.checked || parts.any { it.checked },
                    selected = item.selected || parts.any { it.selected },
                )
            } ?: item
        }
    }

    /** Cap the list without losing the bottom navigation: keep the head and the tail. */
    private fun capped(items: List<ScreenItem>): List<ScreenItem> =
        if (items.size <= MAX_ITEMS) items
        else items.take(MAX_ITEMS - TAIL_ITEMS) + items.takeLast(TAIL_ITEMS)

    fun toJson(items: List<ScreenItem>): JsonArray = JsonArray(items.map(::entry))

    fun entry(item: ScreenItem): JsonObject = buildJsonObject {
        put("text", JsonPrimitive(item.text))
        put("x", JsonPrimitive(item.centerX.roundToInt()))
        put("y", JsonPrimitive(item.centerY.roundToInt()))
        put("w", JsonPrimitive(item.width.roundToInt()))
        put("h", JsonPrimitive(item.height.roundToInt()))
        if (item.editable) put("editable", JsonPrimitive(true))
        if (item.focused) put("focused", JsonPrimitive(true))
        if (item.checked) put("checked", JsonPrimitive(true))
        if (item.selected) put("selected", JsonPrimitive(true))
        if (item.hint) put("hint", JsonPrimitive(true))
        if (item.password) put("password", JsonPrimitive(true))
    }

    private fun shortened(text: String) = if (text.length > MAX_CHARS) text.take(MAX_CHARS - 1) + "…" else text

    private fun clip(item: ScreenItem, width: Double, height: Double): ScreenItem? {
        val l = item.left.coerceIn(0.0, width)
        val r = item.right.coerceIn(0.0, width)
        val t = item.top.coerceIn(0.0, height)
        val b = item.bottom.coerceIn(0.0, height)
        if (r - l < 1 || b - t < 1) return null
        return item.copy(left = l, top = t, right = r, bottom = b)
    }

    /** A container repeating a text inside its own box adds nothing: the innermost box stays (first one on a tie). */
    private fun withoutRepeats(items: List<ScreenItem>): List<ScreenItem> = items.filterIndexed { i, outer ->
        outer.text.isEmpty() || items.withIndex().none { (j, inner) ->
            j != i && inner.text == outer.text &&
                outer.left <= inner.left && outer.top <= inner.top && outer.right >= inner.right && outer.bottom >= inner.bottom &&
                (inner.width < outer.width || inner.height < outer.height || j < i)
        }
    }

    /**
     * Top to bottom, then left to right within a row. Rows are formed by walking down from the topmost text, so
     * the order is total (a pairwise "close enough" comparison is not transitive and breaks sorting).
     */
    private fun ordered(items: List<ScreenItem>, height: Double): List<ScreenItem> {
        val band = height * ROW_SHARE
        val byY = items.sortedWith(compareBy<ScreenItem> { it.centerY }.thenBy { it.centerX })
        val rows = mutableListOf<MutableList<ScreenItem>>()
        for (item in byY) {
            val row = rows.lastOrNull()
            if (row != null && item.centerY - row.first().centerY <= band) row += item else rows += mutableListOf(item)
        }
        return rows.flatMap { row -> row.sortedBy { it.centerX } }
    }
}

/**
 * Whether an action changed what the screen shows, positions included: a list that scrolled by exactly one row of
 * identical entries, or a page that only shifted, did change. Used for `screen_changed` and by the plan executor's
 * wait conditions. [ScreenState.fingerprint] is deliberately coarser (no coordinates), so the two differ on a pure
 * displacement; observe reports that case as `moved`/`scrolled`.
 */
object TreeSignature {
    fun of(snapshot: ScreenSnapshot): Int = snapshot.items.map {
        listOf(it.text, it.left.roundToInt(), it.top.roundToInt(), it.right.roundToInt(), it.bottom.roundToInt(),
            it.checked, it.selected, it.focused)
    }.hashCode() * 31 + (snapshot.packageName?.hashCode() ?: 0)
}
