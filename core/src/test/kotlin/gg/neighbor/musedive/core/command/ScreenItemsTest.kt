// Copyright 2026 notef
// SPDX-License-Identifier: Apache-2.0

package gg.neighbor.musedive.core.command

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonPrimitive

class ScreenItemsTest {
    private fun box(text: String, l: Double, t: Double, r: Double, b: Double, password: Boolean = false) =
        ScreenItem(text, l, t, r, b, password = password)

    @Test
    fun entriesKeepTheIphoneShape() {
        val entry = ScreenItems.entry(box("OK", 10.0, 20.0, 50.0, 40.0))
        assertEquals(setOf("text", "x", "y", "w", "h"), entry.keys)
        assertEquals(30, entry["x"]!!.jsonPrimitive.int)
        assertEquals(30, entry["y"]!!.jsonPrimitive.int)
        assertEquals(40, entry["w"]!!.jsonPrimitive.int)
        assertEquals(20, entry["h"]!!.jsonPrimitive.int)
    }

    @Test
    fun rowsReadTopToBottomThenLeftToRight() {
        // 914 dp tall: texts within 13.7 dp of the row's first one share its row.
        val items = listOf(
            box("right", 300.0, 100.0, 340.0, 120.0),
            box("below", 10.0, 200.0, 50.0, 220.0),
            box("left", 10.0, 105.0, 50.0, 125.0),
        )
        assertEquals(listOf("left", "right", "below"), ScreenItems.arrange(items, 411.0, 914.0).map { it.text })
    }

    @Test
    fun passwordFieldsNeverShowTheirText() {
        val out = ScreenItems.arrange(listOf(box("hunter2", 0.0, 0.0, 100.0, 40.0, password = true)), 411.0, 914.0)
        assertEquals(ScreenItems.PASSWORD_TEXT, out.single().text)
        assertEquals(true, ScreenItems.entry(out.single())["password"]!!.jsonPrimitive.content.toBoolean())
    }

    @Test
    fun offscreenEmptyAndRepeatedTextsAreDropped() {
        val items = listOf(
            box("gone", 500.0, 10.0, 600.0, 30.0),
            box("   ", 0.0, 0.0, 50.0, 50.0),
            box("Send", 0.0, 800.0, 200.0, 860.0),
            box("Send", 20.0, 810.0, 80.0, 850.0),
        )
        val out = ScreenItems.arrange(items, 411.0, 914.0)
        assertEquals(1, out.size)
        assertEquals(20.0, out.single().left)
    }

    @Test
    fun longTextsAndLongListsAreCapped() {
        val long = box("x".repeat(500), 0.0, 0.0, 100.0, 20.0)
        assertEquals(ScreenItems.MAX_CHARS, ScreenItems.arrange(listOf(long), 411.0, 914.0).single().text.length)
        val many = (0 until 400).map { box("row $it", 0.0, it * 2.0, 100.0, it * 2.0 + 2) }
        assertEquals(ScreenItems.MAX_ITEMS, ScreenItems.arrange(many, 411.0, 2000.0).size)
    }

    @Test
    fun labelsMatchExactlyBeforePartially() {
        val items = listOf(box("Wi-Fi settings", 0.0, 0.0, 10.0, 10.0), box("ＷＩ－ＦＩ", 0.0, 20.0, 10.0, 30.0))
        assertEquals("ＷＩ－ＦＩ", ScreenText.matches(items, "wi-fi").single().text)
        assertEquals("Wi-Fi settings", ScreenText.matches(items, "settings").single().text)
        assertEquals(emptyList(), ScreenText.exactMatches(items, listOf("settings")))
        assertEquals("a b", ScreenText.fold("  A　 B "))
    }

    @Test
    fun signatureNoticesChangedTextsAndStates() {
        val a = ScreenSnapshot(411.0, 914.0, listOf(box("On", 0.0, 0.0, 10.0, 10.0)), "p")
        val b = a.copy(items = listOf(a.items.single().copy(checked = true)))
        assertFalse(TreeSignature.of(a) == TreeSignature.of(b))
        assertEquals(TreeSignature.of(a), TreeSignature.of(a.copy()))
    }

    @Test
    fun emptyControlsOnlyInObserveAndNeverDeduped() {
        val items = listOf(
            ScreenItem("", 0.0, 0.0, 411.0, 800.0, scrollable = true, role = "RecyclerView"),
            ScreenItem("", 350.0, 820.0, 400.0, 870.0, clickable = true, role = "ImageButton"),
            box("Hello", 10.0, 100.0, 100.0, 130.0),
        )
        // Shared texts: labelled only, iPhone shape.
        assertEquals(listOf("Hello"), ScreenItems.arrange(items, 411.0, 914.0).map { it.text })
        // Observe: the scrollable container survives next to the icon button (empty text is not a repeat).
        val observe = ScreenItems.arrange(items, 411.0, 914.0, forObserve = true)
        assertEquals(3, observe.size)
        assertTrue(observe.any { it.scrollable })
        assertTrue(observe.any { it.clickable && it.text.isEmpty() })
    }

    @Test
    fun labelsAggregateOntoClickableAncestor() {
        val items = listOf(
            ScreenItem("", 0.0, 800.0, 200.0, 860.0, clickable = true, role = "LinearLayout"),
            box("Send", 20.0, 810.0, 80.0, 850.0),
            box("Hello", 10.0, 100.0, 100.0, 130.0),
        )
        val observe = ScreenItems.arrange(items, 411.0, 914.0, forObserve = true)
        assertEquals(2, observe.size)
        val send = observe.single { it.text == "Send" }
        assertTrue(send.clickable)
        assertEquals(0.0, send.left)
    }

    @Test
    fun aggregatedLabelsPassTheirStateToTheContainer() {
        val items = listOf(
            ScreenItem("", 0.0, 200.0, 411.0, 260.0, clickable = true, role = "LinearLayout"),
            box("Dark theme", 20.0, 210.0, 200.0, 250.0).copy(checked = true),
            ScreenItem("", 0.0, 300.0, 411.0, 360.0, clickable = true, role = "LinearLayout"),
            box("Home", 20.0, 310.0, 200.0, 350.0).copy(selected = true),
            ScreenItem("", 0.0, 400.0, 411.0, 460.0, clickable = true, role = "LinearLayout"),
            box("Plain", 20.0, 410.0, 200.0, 450.0),
        )
        val observe = ScreenItems.arrange(items, 411.0, 914.0, forObserve = true)
        assertEquals(3, observe.size)
        assertTrue(observe.single { it.text == "Dark theme" }.let { it.clickable && it.checked && !it.selected })
        assertTrue(observe.single { it.text == "Home" }.let { it.clickable && it.selected && !it.checked })
        assertTrue(observe.single { it.text == "Plain" }.let { !it.checked && !it.selected })
    }

    @Test
    fun signatureNoticesAPureDisplacement() {
        // What the plan executor waits on: a list of identical rows scrolled by one row height moved, even though
        // the observe fingerprint (no coordinates) is the same.
        val rows = (0 until 4).map { box("Row", 0.0, 100.0 + it * 80, 100.0, 130.0 + it * 80) }
        val a = ScreenSnapshot(411.0, 914.0, rows, "p")
        val b = a.copy(items = rows.map { it.copy(top = it.top - 30, bottom = it.bottom - 30) })
        assertEquals(ScreenState.fingerprint(a), ScreenState.fingerprint(b))
        assertFalse(TreeSignature.of(a) == TreeSignature.of(b))
    }

    @Test
    fun capKeepsBottomNavigation() {
        val many = (0 until 400).map { box("row $it", 0.0, it * 2.0, 100.0, it * 2.0 + 2) }
        val out = ScreenItems.arrange(many, 411.0, 2000.0)
        assertEquals(ScreenItems.MAX_ITEMS, out.size)
        assertEquals("row 399", out.last().text)
    }

    @Test
    fun traceCodesKeepNoValues() {
        assertEquals("could not open", CommandTrace.code("could not open MyBank: appNotFound"))
        assertEquals("label not found", CommandTrace.code("label not found on screen: secret"))
        assertEquals("ok", CommandTrace.code(null))
    }
}
