// Copyright 2026 notef
// SPDX-License-Identifier: Apache-2.0

package gg.neighbor.musedive.core.command

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

class ScreenStateTest {
    private fun item(text: String, x: Double, y: Double, clickable: Boolean = false, enabled: Boolean = true) =
        ScreenItem(
            text, x - 40, y - 10, x + 40, y + 10,
            clickable = clickable, enabled = enabled, role = if (clickable) "Button" else "TextView",
        )

    private fun snap(vararg items: ScreenItem) = ScreenSnapshot(411.0, 914.0, items.toList(), "com.example.app")

    @Test
    fun fingerprintIgnoresCoordinatesButNotFlags() {
        val a = snap(item("Hello", 100.0, 100.0), item("Next", 200.0, 500.0, clickable = true))
        assertEquals(ScreenState.fingerprint(a), ScreenState.fingerprint(a.copy()))
        // Any layout shift, even across the old 24dp bucket boundary, is the same screen.
        val shifted = snap(item("Hello", 107.9, 100.0), item("Next", 200.0, 500.0, clickable = true))
        val shiftedMore = snap(item("Hello", 108.1, 100.0), item("Next", 200.0, 500.0, clickable = true))
        assertEquals(ScreenState.fingerprint(shifted), ScreenState.fingerprint(shiftedMore))
        val changed = snap(item("Hello", 100.0, 100.0), item("Done", 200.0, 500.0, clickable = true))
        assertNotEquals(ScreenState.fingerprint(a), ScreenState.fingerprint(changed))
        // A submit button becoming enabled is a change.
        val disabled = snap(item("Submit", 200.0, 500.0, clickable = true, enabled = false))
        val enabled = snap(item("Submit", 200.0, 500.0, clickable = true, enabled = true))
        assertNotEquals(ScreenState.fingerprint(disabled), ScreenState.fingerprint(enabled))
    }

    @Test
    fun diffUsesNewListIndicesAndOldRemovedIndices() {
        val before = snap(item("Hello", 100.0, 100.0), item("Next", 200.0, 500.0, clickable = true))
        val now = snap(item("Hello", 100.0, 100.0), item("Done", 200.0, 500.0, clickable = true), item("Extra", 200.0, 600.0))
        val diff = ScreenState.diff(before, now)
        assertEquals(listOf(1 to "Done", 2 to "Extra"), diff.added.map { it.index to it.item.text })
        assertEquals(listOf(1), diff.removed)
        assertEquals(emptyList(), diff.changed)
    }

    @Test
    fun diffReportsFlagFlipAsChanged() {
        val before = snap(item("Submit", 200.0, 500.0, clickable = true, enabled = false))
        val now = snap(item("Submit", 200.0, 500.0, clickable = true, enabled = true))
        val diff = ScreenState.diff(before, now)
        assertEquals(listOf(0), diff.changed.map { it.index })
        assertTrue(diff.added.isEmpty() && diff.removed.isEmpty())
    }

    @Test
    fun diffDetectsUniformScroll() {
        val rows = (0 until 6).map { item("Row $it", 200.0, 100.0 + it * 80) }
        val before = snap(*rows.toTypedArray())
        // Scrolled up one row: survivors shift -80, top row leaves, a new row appears at the bottom.
        val now = snap(
            *((1 until 6).map { item("Row $it", 200.0, 100.0 + (it - 1) * 80) } +
                item("Row 6", 200.0, 500.0)).toTypedArray(),
        )
        val diff = ScreenState.diff(before, now)
        assertEquals(-80, diff.scrolledDy)
        assertEquals(listOf("Row 6"), diff.added.map { it.item.text })
        assertEquals(listOf(0), diff.removed)
    }

    @Test
    fun observeFullThenUnchangedThenDiffAndTapByIndex() = runTest {
        val clock = FakeClock()
        val phone = FakePhone(clock)
        val dispatcher = PhoneDispatcher(phone, clock)
        fun params(vararg pairs: Pair<String, Any>) = JsonObject(pairs.associate { (k, v) ->
            k to when (v) {
                is String -> JsonPrimitive(v)
                is Number -> JsonPrimitive(v)
                is Boolean -> JsonPrimitive(v)
                else -> error("unsupported")
            }
        })
        fun JsonObject.payload() = this["payload"]!!.jsonObject

        phone.items = mutableListOf(
            item("Hello", 100.0, 100.0), item("Alpha", 100.0, 200.0), item("Beta", 100.0, 300.0),
            item("Gamma", 100.0, 400.0), item("Next", 200.0, 500.0, clickable = true),
        )
        val full = dispatcher.handle("phone.observe", JsonObject(emptyMap())).payload()
        assertEquals(true, full["changed"]!!.jsonPrimitive.boolean)
        assertEquals(5, full["elements"]!!.jsonArray.size)
        val next = full["elements"]!!.jsonArray[4].jsonObject
        assertEquals(4, next["i"]!!.jsonPrimitive.int)
        assertEquals(true, next["clickable"]!!.jsonPrimitive.boolean)
        assertEquals("Button", next["role"]!!.jsonPrimitive.content)
        val fingerprint = full["fingerprint"]!!.jsonPrimitive.content

        val unchanged = dispatcher.handle("phone.observe", params("since" to fingerprint)).payload()
        assertEquals(false, unchanged["changed"]!!.jsonPrimitive.boolean)
        assertTrue("elements" !in unchanged && "added" !in unchanged, unchanged.toString())

        phone.items = mutableListOf(
            item("Hello", 100.0, 100.0), item("Alpha", 100.0, 200.0), item("Beta", 100.0, 300.0),
            item("Gamma", 100.0, 400.0), item("Done", 200.0, 500.0, clickable = true),
        )
        phone.changed()
        val diff = dispatcher.handle("phone.observe", params("since" to fingerprint)).payload()
        assertEquals(true, diff["diff"]!!.jsonPrimitive.boolean)
        // added i is the index in the new full list; removed is old indices only.
        assertEquals(4, diff["added"]!!.jsonArray.single().jsonObject["i"]!!.jsonPrimitive.int)
        assertEquals("Done", diff["added"]!!.jsonArray.single().jsonObject["text"]!!.jsonPrimitive.content)
        assertEquals(listOf(4), diff["removed"]!!.jsonArray.map { it.jsonPrimitive.int })
        val diffFingerprint = diff["fingerprint"]!!.jsonPrimitive.content

        // Tap by index from the diff report: new index + new fingerprint taps Done.
        val tapped = dispatcher.handle(
            "phone.tap", params("element_index" to 4, "fingerprint" to diffFingerprint),
        )
        assertEquals(true, tapped["ok"]!!.jsonPrimitive.boolean, tapped.toString())
        assertEquals(listOf(200.0 to 500.0), phone.taps)

        // The pre-diff fingerprint is stale now: same index must fail, never tap whatever sits there.
        val stale = dispatcher.handle(
            "phone.tap", params("element_index" to 4, "fingerprint" to fingerprint),
        )
        assertEquals(false, stale["ok"]!!.jsonPrimitive.boolean)
        // No fingerprint at all also fails.
        val bare = dispatcher.handle("phone.tap", params("element_index" to 4))
        assertEquals(false, bare["ok"]!!.jsonPrimitive.boolean)
        assertEquals(1, phone.taps.size)

        // Element left the screen: relocate fails even with the right fingerprint.
        val current = dispatcher.handle("phone.observe", params("full" to true)).payload()
        val currentFingerprint = current["fingerprint"]!!.jsonPrimitive.content
        phone.items = mutableListOf(item("Hello", 100.0, 100.0))
        val gone = dispatcher.handle(
            "phone.tap", params("element_index" to 4, "fingerprint" to currentFingerprint),
        )
        assertEquals(false, gone["ok"]!!.jsonPrimitive.boolean)
    }

    @Test
    fun actionResultWithSinceReturnsDiffInsteadOfTexts() = runTest {
        val clock = FakeClock()
        val phone = FakePhone(clock)
        val dispatcher = PhoneDispatcher(phone, clock)
        fun JsonObject.payload() = this["payload"]!!.jsonObject
        phone.items = mutableListOf(
            item("Hello", 100.0, 100.0), item("Alpha", 100.0, 200.0), item("Beta", 100.0, 300.0),
            item("Gamma", 100.0, 400.0), item("Next", 200.0, 500.0, clickable = true),
        )
        val full = dispatcher.handle("phone.observe", JsonObject(emptyMap())).payload()
        val fingerprint = full["fingerprint"]!!.jsonPrimitive.content
        phone.onTap = { _, _ ->
            phone.items = mutableListOf(
                item("Hello", 100.0, 100.0), item("Alpha", 100.0, 200.0), item("Beta", 100.0, 300.0),
                item("Gamma", 100.0, 400.0), item("Done", 200.0, 500.0, clickable = true),
            )
            phone.changed()
        }
        val result = dispatcher.handle(
            "phone.tap",
            JsonObject(mapOf(
                "element_index" to JsonPrimitive(4),
                "fingerprint" to JsonPrimitive(fingerprint),
                "since" to JsonPrimitive(fingerprint),
            )),
        ).payload()
        assertTrue("texts" !in result, result.toString())
        assertEquals(true, result["diff"]!!.jsonPrimitive.boolean)
        assertEquals("Done", result["added"]!!.jsonArray.single().jsonObject["text"]!!.jsonPrimitive.content)
        assertTrue(result["fingerprint"]!!.jsonPrimitive.content != fingerprint)
    }
}
