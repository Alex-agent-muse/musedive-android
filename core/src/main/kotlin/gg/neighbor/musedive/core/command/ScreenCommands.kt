// Copyright 2026 notef
// SPDX-License-Identifier: Apache-2.0

package gg.neighbor.musedive.core.command

import gg.neighbor.musedive.core.command.ActionResults.Companion.fail
import gg.neighbor.musedive.core.link.LinkResult
import java.util.Base64
import kotlin.math.roundToInt
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** `phone.screen`, `phone.observe`, `camera.capture` and `device.health`. */
internal class ScreenCommands(
    private val phone: PhoneActions,
    private val clock: Clock,
    private val results: ActionResults,
    private val store: ScreenStateStore,
    private val owner: () -> OwnerPolicy,
    private val museConnected: () -> Boolean,
    /** Stores a JPEG in the owner's Muse VM; returns its path there, or null. */
    private val upload: suspend (ByteArray) -> String?,
) {
    suspend fun screen(p: Params): JsonObject {
        val snap = results.readable() ?: return fail("could not read the screen")
        // Remembered like an observe report, so its fingerprint works as `since` / tap `fingerprint`.
        store.remember(snap, ScreenState.fingerprint(snap))
        val payload = linkedMapOf<String, JsonElement>(
            "width" to JsonPrimitive(snap.width.roundToInt()),
            "height" to JsonPrimitive(snap.height.roundToInt()),
            "texts" to ScreenItems.toJson(snap.items),
            "fingerprint" to JsonPrimitive(ScreenState.fingerprint(snap)),
        )
        if (snap.keyboardVisible) payload["keyboard_visible"] = JsonPrimitive(true)
        val inline = p.flag("include_image") != false
        val toVm = p.flag("upload") != false
        if (inline || toVm) {
            when (val shot = shot(SCREEN_SIDE, SCREEN_QUALITY)) {
                is Screenshot.Jpeg -> {
                    if (inline) {
                        payload["format"] = JsonPrimitive("jpeg-base64")
                        payload["data_base64"] = JsonPrimitive(Base64.getEncoder().encodeToString(shot.bytes))
                    }
                    if (toVm) upload(shot.bytes)?.let { payload["vm_image_path"] = JsonPrimitive(it) }
                }
                is Screenshot.Unavailable -> payload["image_unavailable"] = JsonPrimitive(shot.reason)
            }
        }
        return LinkResult.ok(JsonObject(payload))
    }

    /**
     * `phone.observe`: the locally preprocessed screen state, never an image. With `since` set to the fingerprint
     * of the last report, an unchanged screen answers with no element list, and a changed one with only the
     * added/removed elements when that report is still the one held locally; otherwise the full indexed list.
     * `full=true` forces the full list. The report is remembered for the next diff and for `phone.tap`
     * `element_index`.
     */
    suspend fun observe(p: Params): JsonObject {
        // Do not read mid-animation: if events arrived within the quiet window, wait for it to pass (bounded).
        val deadline = clock.nowMs() + OBSERVE_SETTLE_CAP_MS
        while (clock.nowMs() - phone.lastEventMs() < Settle.QUIET_MS && clock.nowMs() < deadline) {
            clock.sleep(Settle.POLL_MS)
        }
        val settled = clock.nowMs() - phone.lastEventMs() >= Settle.QUIET_MS
        val snap = results.readable() ?: return fail("could not read the screen")
        val fingerprint = ScreenState.fingerprint(snap)
        val since = p.string("since")?.trim()?.ifEmpty { null }
        val payload = linkedMapOf<String, JsonElement>(
            "width" to JsonPrimitive(snap.width.roundToInt()),
            "height" to JsonPrimitive(snap.height.roundToInt()),
            "fingerprint" to JsonPrimitive(fingerprint),
            "changed" to JsonPrimitive(since == null || since != fingerprint),
            "settled" to JsonPrimitive(settled),
        )
        snap.packageName?.let { payload["package"] = JsonPrimitive(it) }
        if (snap.keyboardVisible) payload["keyboard_visible"] = JsonPrimitive(true)
        val previous = store.held
        val diff = if (p.flag("full") != true && since != null && since != fingerprint &&
            previous != null && previous.fingerprint == since
        ) ScreenState.diff(previous.snapshot, snap) else null
        when {
            since != null && since == fingerprint && p.flag("full") != true ->
                Unit // Unchanged: the fingerprint alone is the whole report.
            // A diff bigger than half the screen costs more than the full list; send the full list.
            diff != null && diff.entries * 2 <= snap.observeItems.size -> {
                payload["diff"] = JsonPrimitive(true)
                payload["added"] = ScreenState.indexed(diff.added)
                if (diff.changed.isNotEmpty()) payload["changed_elements"] = ScreenState.indexed(diff.changed)
                payload["removed"] = kotlinx.serialization.json.JsonArray(diff.removed.map { JsonPrimitive(it) })
                diff.scrolledDy?.let { payload["scrolled"] = JsonObject(mapOf("dy" to JsonPrimitive(it))) }
            }
            else -> payload["elements"] = ScreenState.elements(snap.observeItems)
        }
        store.remember(snap, fingerprint)
        return LinkResult.ok(JsonObject(payload))
    }

    suspend fun capture(p: Params): JsonObject {
        val quality = p.number("quality")?.coerceIn(0.3, 0.85) ?: 0.65
        return when (val shot = fittedShot(quality)) {
            is Screenshot.Jpeg -> LinkResult.ok(JsonObject(mapOf(
                "format" to JsonPrimitive("jpeg-base64"),
                "data_base64" to JsonPrimitive(Base64.getEncoder().encodeToString(shot.bytes)),
                "width" to JsonPrimitive(shot.width),
                "height" to JsonPrimitive(shot.height),
            )))
            is Screenshot.Unavailable -> fail("camera.capture unavailable: ${shot.reason}")
        }
    }

    fun health(): JsonObject {
        val r = phone.readiness()
        val size = phone.displaySizeDp()
        val paused = owner().paused
        return LinkResult.ok(JsonObject(mapOf(
            "ready" to JsonPrimitive(r.accessibility && !paused),
            "platform" to JsonPrimitive("android"),
            "sdk_int" to JsonPrimitive(r.sdkInt),
            "accessibility_enabled" to JsonPrimitive(r.accessibility),
            "screen_sharing" to JsonPrimitive(r.accessibility),
            "screenshot_supported" to JsonPrimitive(r.screenshotSupported),
            "ime_access" to JsonPrimitive(r.imeAccess),
            "muse_connected" to JsonPrimitive(museConnected()),
            "paused" to JsonPrimitive(paused),
            "screen_width" to JsonPrimitive(size.x.roundToInt()),
            "screen_height" to JsonPrimitive(size.y.roundToInt()),
        )))
    }

    /** A screenshot while any window of a blocked app is on screen is never taken. */
    private suspend fun shot(side: Int, quality: Double): Screenshot =
        if (owner().blocksAny(phone.visiblePackages())) Screenshot.Unavailable("blocked_app") else phone.screenshot(side, quality)

    /** Lower quality, then a smaller side, until the inline JPEG fits Muse's control budget. */
    private suspend fun fittedShot(quality: Double): Screenshot {
        val tries = listOf(CAPTURE_SIDE to quality) +
            FALLBACK_QUALITIES.filter { it < quality }.map { CAPTURE_SIDE to it } +
            (FALLBACK_SIDE to FALLBACK_QUALITIES.last())
        var last: Screenshot = Screenshot.Unavailable("failed")
        for ((side, q) in tries) {
            last = shot(side, q)
            if (last !is Screenshot.Jpeg || last.bytes.size <= INLINE_JPEG_BUDGET) return last
        }
        return last
    }

    companion object {
        /** Longest side and quality of `phone.screen`'s JPEG (the iPhone's 768 px at 0.62: about 60–120 KB). */
        const val SCREEN_SIDE = 768
        const val SCREEN_QUALITY = 0.62
        /** `camera.capture`'s longest side, as the iPhone's. */
        const val CAPTURE_SIDE = 768
        /**
         * Largest JPEG sent inline: base64 makes it about 253 KB, which leaves room for the JSON around it inside
         * the 256 KiB `link.result` budget (LinkResult.fitted).
         */
        const val INLINE_JPEG_BUDGET = 190_000
        private val FALLBACK_QUALITIES = listOf(0.5, 0.35)
        private const val FALLBACK_SIDE = 512
        /** Observe waits at most this long for a quiet screen before reading anyway (settled=false). */
        private const val OBSERVE_SETTLE_CAP_MS = 1_000L
    }
}
