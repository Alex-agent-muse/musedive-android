// Copyright 2026 notef
// SPDX-License-Identifier: Apache-2.0

package gg.neighbor.musedive.core.command

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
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

    private fun List<ScreenItem>.shifted(dy: Double) = map { it.copy(top = it.top + dy, bottom = it.bottom + dy) }.toMutableList()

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
    fun fingerprintLeavesOutClocksAndTheStatusBar() {
        fun screen(clock: String, timer: String, battery: String) = snap(
            item(clock, 40.0, 14.0).copy(app = ScreenState.SYSTEM_UI),
            item(battery, 380.0, 14.0).copy(app = ScreenState.SYSTEM_UI),
            item("Now playing", 200.0, 300.0),
            item(timer, 200.0, 400.0),
        )
        val before = screen("12:30", "0:15 / 3:20", "81%")
        assertEquals(ScreenState.fingerprint(before), ScreenState.fingerprint(screen("12:31", "0:16 / 3:20", "80%")))
        // The same texts inside the app are content, unless they are a time.
        assertNotEquals(
            ScreenState.fingerprint(snap(item("81%", 200.0, 300.0))), ScreenState.fingerprint(snap(item("80%", 200.0, 300.0))),
        )
        for (time in listOf("9:41", "09:41:07", "9:41 AM", "9:41pm", "上午 9:41", "午後9:41", "1:02:03 / 2:00:00")) {
            assertTrue(ScreenState.timeLike(time), time)
        }
        for (text in listOf("Meeting 9:41", "9:41 - 10:00 Standup", "1:2", "12:345", "Score 3:2 final", "")) {
            assertFalse(ScreenState.timeLike(text), text)
        }
    }

    @Test
    fun resourceIdTellsUnlabelledControlsApart() {
        fun icon(viewId: String?, x: Double) =
            ScreenItem("", x - 20, 80.0, x + 20, 120.0, clickable = true, role = "ImageButton", viewId = viewId)
        assertNotEquals(icon("search", 300.0).key, icon("more", 300.0).key)
        assertEquals(icon(null, 300.0).key, icon(null, 350.0).key)
        // Swapping two icon buttons is a change only when they can be told apart.
        val before = snap(icon("search", 300.0), icon("more", 350.0))
        val swapped = snap(icon("more", 300.0), icon("search", 350.0))
        assertNotEquals(ScreenState.fingerprint(before), ScreenState.fingerprint(swapped))
        val diff = ScreenState.diff(before, swapped)
        assertEquals(listOf(1, 0), diff.oldOf.toList())
        assertEquals(listOf(0, 1), diff.moved)
        // The resource id is reported for an unlabelled control only.
        assertEquals("search", ScreenState.entry(7, icon("search", 300.0))["res"]!!.jsonPrimitive.content)
        assertTrue("res" !in ScreenState.entry(8, item("Search", 300.0, 100.0).copy(viewId = "search")))
    }

    @Test
    fun diffSeparatesAddedRemovedAndChanged() {
        val before = snap(item("Hello", 100.0, 100.0), item("Next", 200.0, 500.0, clickable = true))
        val now = snap(item("Hello", 100.0, 100.0), item("Done", 200.0, 500.0, clickable = true), item("Extra", 200.0, 600.0))
        val diff = ScreenState.diff(before, now)
        assertEquals(listOf(1, 2), diff.added)
        assertEquals(listOf(1), diff.removed)
        assertEquals(listOf(0, -1, -1), diff.oldOf.toList())
        assertTrue(diff.changed.isEmpty() && diff.moved.isEmpty() && diff.scrolledDy == null)
        assertFalse(diff.quiet)

        // A flag flip keeps the element: changed, not removed and added.
        val flipped = ScreenState.diff(
            snap(item("Submit", 200.0, 500.0, clickable = true, enabled = false)),
            snap(item("Submit", 200.0, 500.0, clickable = true, enabled = true)),
        )
        assertEquals(listOf(0), flipped.changed)
        assertTrue(flipped.added.isEmpty() && flipped.removed.isEmpty())

        // So does a text change of a control with a resource id, or of a clock.
        val counter = ScreenState.diff(
            snap(item("Likes 10", 200.0, 500.0).copy(viewId = "likes"), item("12:30", 200.0, 600.0)),
            snap(item("Likes 11", 200.0, 500.0).copy(viewId = "likes"), item("12:31", 200.0, 600.0)),
        )
        assertEquals(listOf(0, 1), counter.changed)
        assertTrue(counter.added.isEmpty() && counter.removed.isEmpty())
        assertFalse(counter.quiet)
        // Only the clock ticking is nothing to report.
        assertTrue(ScreenState.diff(snap(item("12:30", 200.0, 600.0)), snap(item("12:31", 200.0, 600.0))).quiet)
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
        assertEquals(listOf(0, 1, 2, 3, 4), diff.scrolled)
        assertEquals(listOf(5), diff.added)
        assertEquals(listOf(0), diff.removed)
        assertTrue(diff.moved.isEmpty())
    }

    @Test
    fun smallScrollsAndSingleMovesAreVisible() {
        val rows = (0 until 5).map { item("Row $it", 200.0, 100.0 + it * 80) }
        // 20 dp is far below the matching tolerance, and still a scroll the agent's coordinates must follow.
        val nudged = ScreenState.diff(snap(*rows.toTypedArray()), snap(*rows.shifted(-20.0).toTypedArray()))
        assertEquals(-20, nudged.scrolledDy)
        assertEquals(listOf(0, 1, 2, 3, 4), nudged.scrolled)
        assertFalse(nudged.quiet)
        // Layout drift under the move tolerance is not reported at all.
        assertTrue(ScreenState.diff(snap(*rows.toTypedArray()), snap(*rows.shifted(5.0).toTypedArray())).quiet)
        // One element somewhere else is a move, not a scroll.
        val one = ScreenState.diff(
            snap(*rows.toTypedArray()),
            snap(*(rows.take(4) + item("Row 4", 200.0, 500.0)).toTypedArray()),
        )
        assertEquals(null, one.scrolledDy)
        assertEquals(listOf(4), one.moved)
    }
}
