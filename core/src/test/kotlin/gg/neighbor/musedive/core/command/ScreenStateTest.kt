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
    private fun item(text: String, x: Double, y: Double, clickable: Boolean = false) =
        ScreenItem(text, x - 40, y - 10, x + 40, y + 10, clickable = clickable, role = if (clickable) "Button" else "TextView")

    private fun snap(vararg items: ScreenItem) = ScreenSnapshot(411.0, 914.0, items.toList(), "com.example.app")

    @Test
    fun fingerprintIsStableAndChangesWithTheScreen() {
        val a = snap(item("Hello", 100.0, 100.0), item("Next", 200.0, 500.0, clickable = true))
        assertEquals(ScreenState.fingerprint(a), ScreenState.fingerprint(a.copy()))
        // A few dp of layout shift is the same screen.
        val shifted = snap(item("Hello", 103.0, 102.0), item("Next", 200.0, 500.0, clickable = true))
        assertEquals(ScreenState.fingerprint(a), ScreenState.fingerprint(shifted))
        val changed = snap(item("Hello", 100.0, 100.0), item("Done", 200.0, 500.0, clickable = true))
        assertNotEquals(ScreenState.fingerprint(a), ScreenState.fingerprint(changed))
    }

    @Test
    fun diffReportsOnlyAddedAndRemoved() {
        val before = snap(item("Hello", 100.0, 100.0), item("Next", 200.0, 500.0, clickable = true))
        val now = snap(item("Hello", 100.0, 100.0), item("Done", 200.0, 500.0, clickable = true), item("Extra", 200.0, 600.0))
        val diff = ScreenState.diff(before, now)
        assertEquals(listOf("Done", "Extra"), diff.added.map { it.text })
        assertEquals(listOf("Next"), diff.removed.map { it.text })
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

        phone.items = mutableListOf(item("Hello", 100.0, 100.0), item("Next", 200.0, 500.0, clickable = true))
        val full = dispatcher.handle("phone.observe", JsonObject(emptyMap())).payload()
        assertEquals(true, full["changed"]!!.jsonPrimitive.boolean)
        assertEquals(2, full["elements"]!!.jsonArray.size)
        val next = full["elements"]!!.jsonArray[1].jsonObject
        assertEquals(1, next["i"]!!.jsonPrimitive.int)
        assertEquals(true, next["clickable"]!!.jsonPrimitive.boolean)
        assertEquals("Button", next["role"]!!.jsonPrimitive.content)
        val fingerprint = full["fingerprint"]!!.jsonPrimitive.content

        val unchanged = dispatcher.handle("phone.observe", params("since" to fingerprint)).payload()
        assertEquals(false, unchanged["changed"]!!.jsonPrimitive.boolean)
        assertTrue("elements" !in unchanged && "added" !in unchanged, unchanged.toString())

        phone.items = mutableListOf(item("Hello", 100.0, 100.0), item("Done", 200.0, 500.0, clickable = true))
        phone.changed()
        val diff = dispatcher.handle("phone.observe", params("since" to fingerprint)).payload()
        assertEquals(true, diff["diff"]!!.jsonPrimitive.boolean)
        assertEquals(listOf("Done"), diff["added"]!!.jsonArray.map { it.jsonObject["text"]!!.jsonPrimitive.content })
        assertEquals(listOf("Next"), diff["removed"]!!.jsonArray.map { it.jsonObject["text"]!!.jsonPrimitive.content })

        // element_index resolves against the last full report; a stale index fails instead of tapping blindly.
        dispatcher.handle("phone.observe", params("full" to true))
        val tapped = dispatcher.handle("phone.tap", params("element_index" to 1))
        assertEquals(true, tapped["ok"]!!.jsonPrimitive.boolean, tapped.toString())
        assertEquals(listOf(200.0 to 500.0), phone.taps)
        phone.items = mutableListOf(item("Hello", 100.0, 100.0))
        val stale = dispatcher.handle("phone.tap", params("element_index" to 1))
        assertEquals(false, stale["ok"]!!.jsonPrimitive.boolean)
    }
}
