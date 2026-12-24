// Copyright 2026 notef
// SPDX-License-Identifier: Apache-2.0

package gg.neighbor.musedive.core.command

import java.security.MessageDigest
import kotlin.math.roundToInt
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject

/**
 * Local screen preprocessing for `phone.observe`: instead of a screenshot (or the full text list on every call),
 * the phone reports a compact structured state — indexed elements with roles and flags — plus a fingerprint of
 * that state. Passing the fingerprint back as `since` lets the phone answer "unchanged" with no element list at
 * all, or a diff (added/removed) against the last reported state. This keeps the cloud side's per-observation
 * cost at a few hundred tokens for a changed screen and near zero for an unchanged one.
 */
object ScreenState {
    /** Stable identity of one element across reads: label, coarse position and state flags. */
    fun key(item: ScreenItem): String = listOf(
        item.text, item.role.orEmpty(),
        (item.centerX / BUCKET_DP).roundToInt(), (item.centerY / BUCKET_DP).roundToInt(),
        item.clickable, item.scrollable, item.editable, item.checked, item.selected, item.focused,
    ).joinToString("|")

    /** Short hex fingerprint of the whole visible state (package, keyboard, element keys in order). */
    fun fingerprint(snapshot: ScreenSnapshot): String {
        val digest = MessageDigest.getInstance("SHA-256")
        digest.update((snapshot.packageName.orEmpty() + "\n" + snapshot.keyboardVisible + "\n").toByteArray())
        for (item in snapshot.items) digest.update((key(item) + "\n").toByteArray())
        return digest.digest().take(FINGERPRINT_BYTES).joinToString("") { "%02x".format(it) }
    }

    data class Diff(val added: List<ScreenItem>, val removed: List<ScreenItem>)

    /** Elements in [now] that were not in [before] and vice versa, by [key]; duplicates pair off one for one. */
    fun diff(before: ScreenSnapshot, now: ScreenSnapshot): Diff {
        val beforeKeys = before.items.groupingBy(::key).eachCount().toMutableMap()
        val added = now.items.filter { item ->
            val k = key(item)
            val left = beforeKeys[k] ?: 0
            if (left > 0) beforeKeys[k] = left - 1
            left == 0
        }
        val nowKeys = now.items.groupingBy(::key).eachCount().toMutableMap()
        val removed = before.items.filter { item ->
            val k = key(item)
            val left = nowKeys[k] ?: 0
            if (left > 0) nowKeys[k] = left - 1
            left == 0
        }
        return Diff(added, removed)
    }

    /** One element as the agent sees it: its index in this report, label, centre to tap, size and flags. */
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

    /** Positions closer than this count as the same element, so small layout shifts do not churn the diff. */
    private const val BUCKET_DP = 24.0
    private const val FINGERPRINT_BYTES = 8
}

/**
 * The last state `phone.observe` reported, kept so the next call can diff against it and `phone.tap` can resolve
 * an `element_index` from that report. In memory only; a process restart simply means the next observe is full.
 */
object ScreenStateStore {
    @Volatile var last: ScreenSnapshot? = null
        private set
    @Volatile var lastFingerprint: String? = null
        private set

    fun remember(snapshot: ScreenSnapshot, fingerprint: String) {
        last = snapshot
        lastFingerprint = fingerprint
    }
}
