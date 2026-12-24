// Copyright 2026 notef
// SPDX-License-Identifier: Apache-2.0

package gg.neighbor.musedive.core.command

import gg.neighbor.musedive.core.link.LinkResult
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** What the owner allows right now. */
data class OwnerPolicy(val paused: Boolean = false, val blockedPackages: Set<String> = emptySet()) {
    fun blocksAny(packages: Collection<String?>): Boolean = packages.any { it != null && it in blockedPackages }

    /** [snap] without anything of a blocked app: nothing at all when the active window is one. */
    fun readable(snap: ScreenSnapshot): ScreenSnapshot = when {
        snap.packageName in blockedPackages -> snap.copy(items = emptyList(), elements = emptyList())
        snap.items.any { it.app in blockedPackages } || snap.observeItems.any { it.app in blockedPackages } -> snap.copy(
            items = snap.items.filter { it.app !in blockedPackages },
            elements = snap.elements?.filter { it.app !in blockedPackages },
        )
        else -> snap
    }
}

/**
 * The end of every action, as the iPhone's `actionResult`: wait for the screen to settle, then return its texts,
 * `settled` and, when known, `screen_changed`. A screen of a blocked app is never read.
 */
internal class ActionResults(
    private val phone: PhoneActions,
    private val clock: Clock,
    private val owner: () -> OwnerPolicy,
    private val store: ScreenStateStore,
) {
    /** The screen as Muse may see it: nothing of an app the owner blocked. */
    suspend fun readable(): ScreenSnapshot? = phone.snapshot()?.let(owner()::readable)

    suspend fun signature(): Int? = readable()?.let(TreeSignature::of)

    /**
     * With [since] matching the last reported fingerprint, the result carries the observe diff (added/changed with
     * new-list indices, removed old indices, scrolled dy) instead of the full `texts` — the biggest token saving,
     * since every action otherwise re-reports the whole screen. Without [since] the iPhone shape is unchanged
     * (full `texts`), plus the new `fingerprint` to pass as `since` next time. Either way the post-action state
     * becomes the remembered report.
     */
    suspend fun finish(
        startMs: Long,
        before: Int?,
        fields: Map<String, JsonElement> = emptyMap(),
        fixedMs: Long? = null,
        verified: Boolean = false,
        error: String? = null,
        since: String? = null,
    ): JsonObject {
        val settled = if (fixedMs != null) {
            clock.sleep(fixedMs)
            clock.nowMs() - phone.lastEventMs() >= Settle.QUIET_MS
        } else {
            Settle.waitForQuiet(phone, clock, startMs, verified)
        }
        val snap = readable()
        val payload = LinkedHashMap(fields)
        if (snap != null) {
            val fingerprint = ScreenState.fingerprint(snap)
            payload["fingerprint"] = JsonPrimitive(fingerprint)
            val previous = store.held
            val diff = if (since != null && previous != null && previous.fingerprint == since && since != fingerprint) {
                ScreenState.diff(previous.snapshot, snap).takeIf { it.entries * 2 <= snap.observeItems.size }
            } else null
            when {
                since != null && since == fingerprint -> payload["changed"] = JsonPrimitive(false)
                diff != null -> {
                    payload["changed"] = JsonPrimitive(true)
                    payload["diff"] = JsonPrimitive(true)
                    payload["added"] = ScreenState.indexed(diff.added)
                    if (diff.changed.isNotEmpty()) payload["changed_elements"] = ScreenState.indexed(diff.changed)
                    payload["removed"] = kotlinx.serialization.json.JsonArray(diff.removed.map { JsonPrimitive(it) })
                    diff.scrolledDy?.let {
                        payload["scrolled"] = JsonObject(mapOf("dy" to JsonPrimitive(it)))
                    }
                }
                else -> payload["texts"] = ScreenItems.toJson(snap.items)
            }
            store.remember(snap, fingerprint)
        } else {
            payload["texts"] = ScreenItems.toJson(emptyList())
        }
        payload["settled"] = JsonPrimitive(settled)
        if (before != null && snap != null) payload["screen_changed"] = JsonPrimitive(TreeSignature.of(snap) != before)
        if (snap?.keyboardVisible == true) payload["keyboard_visible"] = JsonPrimitive(true)
        val body = JsonObject(payload)
        return if (error == null) LinkResult.ok(body) else LinkResult.error(error, body)
    }

    companion object {
        fun fail(message: String, payload: Map<String, JsonElement>? = null): JsonObject =
            LinkResult.error(message, payload?.let(::JsonObject))
    }
}
