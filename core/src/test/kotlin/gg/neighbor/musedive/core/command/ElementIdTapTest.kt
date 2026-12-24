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

/** `phone.tap` by `element_id` when the screen moved between the report and the tap. */
class ElementIdTapTest : ObserveTestBase() {
    @Test
    fun oldHandleStillTapsItsElementAfterAnInsertAtTheTop() = runTest {
        val rig = Rig()
        val phone = rig.phone
        val dispatcher = rig.dispatcher
        val page = listOf(item("Alpha", 100.0, 100.0), item("Beta", 100.0, 200.0), item("Next", 200.0, 500.0, clickable = true))
        phone.items = page.toMutableList()
        val first = dispatcher.handle("phone.observe", JsonObject(emptyMap())).payload()
        val ids = first.list("elements").associate { it.text()!! to it.id() }

        // A banner appears above everything: every list index shifts by one and the page moves down 60 dp.
        phone.items = (listOf(item("Promo", 200.0, 40.0, clickable = true)) + page.shifted(60.0)).toMutableList()
        phone.changed()

        // The old fingerprint is refused: the screen is not the one that report described.
        val early = dispatcher.handle("phone.tap", params("element_id" to ids.getValue("Next"), "fingerprint" to first.fingerprint()))
        assertFalse(early.ok())
        assertEquals(emptyList(), phone.taps)

        val second = dispatcher.handle("phone.observe", params("since" to first.fingerprint())).payload()
        assertEquals(true, second["diff"]!!.jsonPrimitive.boolean, second.toString())
        val promo = second.list("added").single()
        assertEquals("Promo", promo.text())
        assertTrue(promo.id() !in ids.values)
        assertEquals(emptyList(), second.ids("removed"))
        // The old elements keep their ids and are reported as shifted.
        val scrolled = second["scrolled"]!!.jsonObject
        assertEquals(60, scrolled["dy"]!!.jsonPrimitive.int)
        assertEquals(ids.values.sorted(), scrolled.ids("ids").sorted())

        // The old handle with the new fingerprint taps Next where it is now — not Beta, which has Next's old index.
        val tapped = dispatcher.handle("phone.tap", params("element_id" to ids.getValue("Next"), "fingerprint" to second.fingerprint()))
        assertTrue(tapped.ok(), tapped.toString())
        assertEquals(listOf(200.0 to 560.0), phone.taps)
    }

    @Test
    fun rowButtonsFollowTheirRowsWhenTheListScrollsOneRow() = runTest {
        val rig = Rig()
        val phone = rig.phone
        val dispatcher = rig.dispatcher
        fun list(firstRow: Int) = (listOf(item("Shop", 200.0, 40.0)) + (0 until 6).flatMap { slot ->
            val y = 120.0 + slot * 80
            listOf(item("Item ${firstRow + slot}", 100.0, y), item("Buy", 300.0, y, clickable = true))
        }).toMutableList()
        phone.items = list(0)
        val first = dispatcher.handle("phone.observe", JsonObject(emptyMap())).payload()
        val buyOfItem0 = first.idOf("Buy", 120)
        val buyOfItem2 = first.idOf("Buy", 280)

        // Scrolled by exactly one row: every Buy button now sits where the next row's button was.
        phone.items = list(1)
        phone.changed()
        val second = dispatcher.handle("phone.observe", params("since" to first.fingerprint())).payload()
        assertEquals(true, second["diff"]!!.jsonPrimitive.boolean, second.toString())
        val scrolled = second["scrolled"]!!.jsonObject
        assertEquals(-80, scrolled["dy"]!!.jsonPrimitive.int)
        assertTrue(buyOfItem2 in scrolled.ids("ids"))
        assertTrue(first.idOf("Shop") !in scrolled.ids("ids"), "the header did not scroll")
        // The first row left with its button; the new last row brought its own.
        assertEquals(setOf(first.idOf("Item 0"), buyOfItem0), second.ids("removed").toSet())
        assertEquals(setOf("Item 6", "Buy"), second.list("added").map { it.text() }.toSet())
        assertTrue(second.list("added").none { it.id() in first.list("elements").map { e -> e.id() } })

        // Item 2's button is tapped on Item 2's row, one row higher than before.
        val tapped = dispatcher.handle("phone.tap", params("element_id" to buyOfItem2, "fingerprint" to second.fingerprint()))
        assertTrue(tapped.ok(), tapped.toString())
        assertEquals(listOf(300.0 to 200.0), phone.taps)
    }

    @Test
    fun aShiftOfTheWholePageIsReportedAndTapsFollowIt() = runTest {
        val page = listOf(
            item("Title", 200.0, 100.0), item("Alpha", 100.0, 200.0), item("Beta", 100.0, 300.0),
            item("Next", 200.0, 500.0, clickable = true),
        )
        // Observed again: same fingerprint, but not "unchanged" — the coordinates the agent holds are 30 dp off.
        Rig().run {
            phone.items = page.toMutableList()
            val first = dispatcher.handle("phone.observe", JsonObject(emptyMap())).payload()
            phone.items = page.shifted(30.0)
            phone.changed()
            val second = dispatcher.handle("phone.observe", params("since" to first.fingerprint())).payload()
            assertEquals(first.fingerprint(), second.fingerprint())
            assertEquals(true, second["changed"]!!.jsonPrimitive.boolean)
            assertEquals(true, second["diff"]!!.jsonPrimitive.boolean)
            assertTrue(second.list("added").isEmpty() && second.ids("removed").isEmpty())
            val scrolled = second["scrolled"]!!.jsonObject
            assertEquals(30, scrolled["dy"]!!.jsonPrimitive.int)
            assertEquals(first.list("elements").map { it.id() }.sorted(), scrolled.ids("ids").sorted())
            // Nothing moved since: now it is unchanged.
            val third = dispatcher.handle("phone.observe", params("since" to second.fingerprint())).payload()
            assertEquals(false, third["changed"]!!.jsonPrimitive.boolean)
            assertTrue("scrolled" !in third && "moved" !in third)
        }
        // Tapped without observing again: the handle is still good and the tap lands where the element is now.
        Rig().run {
            phone.items = page.toMutableList()
            val first = dispatcher.handle("phone.observe", JsonObject(emptyMap())).payload()
            phone.items = page.shifted(30.0)
            val tapped = dispatcher.handle(
                "phone.tap", params("element_id" to first.idOf("Next"), "fingerprint" to first.fingerprint()),
            )
            assertTrue(tapped.ok(), tapped.toString())
            assertEquals(listOf(200.0 to 530.0), phone.taps)
        }
        // One element alone somewhere else comes as moved, with its new place.
        Rig().run {
            phone.items = page.toMutableList()
            val first = dispatcher.handle("phone.observe", JsonObject(emptyMap())).payload()
            phone.items = (page.take(3) + item("Next", 200.0, 530.0, clickable = true)).toMutableList()
            phone.changed()
            val second = dispatcher.handle("phone.observe", params("since" to first.fingerprint())).payload()
            val moved = second.list("moved").single()
            assertEquals(first.idOf("Next"), moved.id())
            assertEquals(530, moved.y())
            assertTrue("scrolled" !in second)
        }
        // A texts report holds coordinates too: after a shift its since is answered with the full list.
        Rig().run {
            phone.items = page.toMutableList()
            val screen = dispatcher.handle("phone.screen", params("include_image" to false, "upload" to false)).payload()
            phone.items = page.shifted(30.0)
            phone.changed()
            val second = dispatcher.handle("phone.observe", params("since" to screen.fingerprint())).payload()
            assertEquals(true, second["changed"]!!.jsonPrimitive.boolean)
            assertEquals(530, second.list("elements").single { it.text() == "Next" }.y())
        }
    }

    @Test
    fun aTickingClockIsNotAChangeAndDoesNotStaleHandles() = runTest {
        val rig = Rig()
        val phone = rig.phone
        val dispatcher = rig.dispatcher
        fun screen(time: String) = mutableListOf(
            item(time, 40.0, 14.0).copy(app = ScreenState.SYSTEM_UI),
            item("Hello", 100.0, 100.0), item("Next", 200.0, 500.0, clickable = true),
        )
        phone.items = screen("12:30")
        val first = dispatcher.handle("phone.observe", JsonObject(emptyMap())).payload()
        phone.items = screen("12:31")
        val second = dispatcher.handle("phone.observe", params("since" to first.fingerprint())).payload()
        assertEquals(false, second["changed"]!!.jsonPrimitive.boolean, second.toString())
        phone.items = screen("12:32")
        val tapped = dispatcher.handle("phone.tap", params("element_id" to first.idOf("Next"), "fingerprint" to first.fingerprint()))
        assertTrue(tapped.ok(), tapped.toString())
        assertEquals(listOf(200.0 to 500.0), phone.taps)
        // The clock itself can still be tapped by its id.
        val clockId = first.idOf("12:30")
        val latest = dispatcher.handle("phone.observe", params("full" to true)).payload()
        assertEquals(clockId, latest.idOf("12:32"))
        assertTrue(dispatcher.handle("phone.tap", params("element_id" to clockId, "fingerprint" to latest.fingerprint())).ok())
        assertEquals(40.0 to 14.0, phone.taps.last())
    }
}
