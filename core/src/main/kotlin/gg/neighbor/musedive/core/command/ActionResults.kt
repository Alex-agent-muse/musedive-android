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
     * With [since] (the fingerprint of the last report), the result describes the screen as `phone.observe` does:
     * `changed: false`, a diff, or — when that report is not the one held, carried no ids, or the diff would be
     * larger than the list — the full `elements`. Never `texts`: an agent that passes `since` works with element
     * ids. This is the biggest token saving, since every action otherwise re-reports the whole screen. Without
     * [since] the iPhone shape is unchanged (full `texts`), plus the `fingerprint` to pass as `since` next time.
     * Either way the post-action state becomes the remembered report.
     */
    suspend fun finish(
        startMs: Long,
        before: Int?,
        fields: Map<String, JsonElement> = emptyMap(),
        fixedMs: Long? = null,
        verified: Boolean = false,
        error: String? = null,
        since: String? = null,
        image: Boolean = false,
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
            store.report(payload, snap, since, textsWithoutSince = true)
        } else {
            payload["texts"] = ScreenItems.toJson(emptyList())
        }
        payload["settled"] = JsonPrimitive(settled)
        if (before != null && snap != null) payload["screen_changed"] = JsonPrimitive(TreeSignature.of(snap) != before)
        if (snap?.keyboardVisible == true) payload["keyboard_visible"] = JsonPrimitive(true)
        // The post-action frame in the same result saves a whole phone.screen round trip,
        // which is the closest this pull-based protocol gets to a video feed.
        if (image && !owner().blocksAny(phone.visiblePackages())) {
            when (val shot = phone.screenshot(ScreenCommands.SCREEN_SIDE, ScreenCommands.SCREEN_QUALITY)) {
                is Screenshot.Jpeg -> {
                    payload["image_width"] = JsonPrimitive(shot.width)
                    payload["image_height"] = JsonPrimitive(shot.height)
                    payload["format"] = JsonPrimitive("jpeg-base64")
                    payload["data_base64"] = JsonPrimitive(java.util.Base64.getEncoder().encodeToString(shot.bytes))
                }
                is Screenshot.Unavailable -> payload["image_unavailable"] = JsonPrimitive(shot.reason)
            }
        }
        val body = JsonObject(payload)
        return if (error == null) LinkResult.ok(body) else LinkResult.error(error, body)
    }

    companion object {
        fun fail(message: String, payload: Map<String, JsonElement>? = null): JsonObject =
            LinkResult.error(message, payload?.let(::JsonObject))
    }
}
