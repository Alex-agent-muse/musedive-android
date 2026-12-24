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

/** `phone.observe` reports and element ids, through the dispatcher. */
class ObserveReportTest : ObserveTestBase() {
    @Test
    fun observeFullThenUnchangedThenDiffAndTapById() = runTest {
        val rig = Rig()
        val phone = rig.phone
        val dispatcher = rig.dispatcher
        phone.items = mutableListOf(
            item("Hello", 100.0, 100.0), item("Alpha", 100.0, 200.0), item("Beta", 100.0, 300.0),
            item("Gamma", 100.0, 400.0), item("Next", 200.0, 500.0, clickable = true),
        )
        val full = dispatcher.handle("phone.observe", JsonObject(emptyMap())).payload()
        assertEquals(true, full["changed"]!!.jsonPrimitive.boolean)
        assertEquals(5, full["elements"]!!.jsonArray.size)
        val next = full.list("elements")[4]
        assertEquals(true, next["clickable"]!!.jsonPrimitive.boolean)
        assertEquals("Button", next["role"]!!.jsonPrimitive.content)
        assertTrue("i" !in next, "elements carry id, not a list index")
        assertEquals(5, full.list("elements").map { it.id() }.distinct().size)
        val fingerprint = full.fingerprint()
        val nextId = next.id()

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
        // The new element gets a new id; the removed one is named by the id it had.
        val done = diff.list("added").single()
        assertEquals("Done", done.text())
        assertTrue(done.id() !in full.list("elements").map { it.id() })
        assertEquals(listOf(nextId), diff.ids("removed"))
        val diffFingerprint = diff.fingerprint()

        // Tap by id from the diff report.
        val tapped = dispatcher.handle("phone.tap", params("element_id" to done.id(), "fingerprint" to diffFingerprint))
        assertTrue(tapped.ok(), tapped.toString())
        assertEquals(listOf(200.0 to 500.0), phone.taps)

        // The pre-diff fingerprint is stale now, with either id.
        assertFalse(dispatcher.handle("phone.tap", params("element_id" to nextId, "fingerprint" to fingerprint)).ok())
        assertFalse(dispatcher.handle("phone.tap", params("element_id" to done.id(), "fingerprint" to fingerprint)).ok())
        // No fingerprint at all also fails, and so does the retired element_index.
        assertFalse(dispatcher.handle("phone.tap", params("element_id" to done.id())).ok())
        assertFalse(dispatcher.handle("phone.tap", params("element_index" to 4, "fingerprint" to diffFingerprint)).ok())
        assertEquals(1, phone.taps.size)

        // A removed id never comes back to mean something else.
        val current = dispatcher.handle("phone.observe", params("full" to true)).payload()
        assertEquals(done.id(), current.idOf("Done"))
        val gone = dispatcher.handle("phone.tap", params("element_id" to nextId, "fingerprint" to current.fingerprint()))
        assertEquals("element_id $nextId is not in the last phone.observe report", gone.error())

        // The screen changed after the report: the tap computes the current fingerprint and refuses.
        phone.items = mutableListOf(item("Hello", 100.0, 100.0))
        val stale = dispatcher.handle("phone.tap", params("element_id" to done.id(), "fingerprint" to current.fingerprint()))
        assertEquals("stale element_id: the screen changed since that report; call phone.observe again", stale.error())
        assertEquals(1, phone.taps.size)
    }

    @Test
    fun reportsWithoutIdsCannotBeTappedOrDiffedById() = runTest {
        val rig = Rig()
        val phone = rig.phone
        val dispatcher = rig.dispatcher
        phone.items = mutableListOf(item("Hello", 100.0, 100.0), item("Next", 200.0, 500.0, clickable = true))
        val textOnly = params("include_image" to false, "upload" to false)

        // phone.screen gives texts and a fingerprint, no ids: nothing to tap by id, even with a guessed one.
        val screen = dispatcher.handle("phone.screen", textOnly).payload()
        for (id in 1..3) {
            val tap = dispatcher.handle("phone.tap", params("element_id" to id, "fingerprint" to screen.fingerprint()))
            assertEquals("element_id needs a report that listed element ids; call phone.observe first", tap.error())
        }
        assertEquals(emptyList(), phone.taps)

        // Its fingerprint still works as since: unchanged is unchanged, a change comes as the full list, not a diff.
        val same = dispatcher.handle("phone.observe", params("since" to screen.fingerprint())).payload()
        assertEquals(false, same["changed"]!!.jsonPrimitive.boolean)
        assertFalse(dispatcher.handle("phone.tap", params("element_id" to 1, "fingerprint" to same.fingerprint())).ok())
        phone.items = mutableListOf(item("Hello", 100.0, 100.0), item("Done", 200.0, 500.0, clickable = true))
        phone.changed()
        val changed = dispatcher.handle("phone.observe", params("since" to screen.fingerprint())).payload()
        assertTrue("diff" !in changed && "removed" !in changed, changed.toString())
        assertEquals(2, changed.list("elements").size)

        // An action without since answers with texts: after it, ids need a new observe.
        val doneId = changed.idOf("Done")
        val plain = dispatcher.handle("phone.tap", params("x" to 10, "y" to 10)).payload()
        assertTrue("texts" in plain && "elements" !in plain)
        val afterTexts = dispatcher.handle("phone.tap", params("element_id" to doneId, "fingerprint" to plain.fingerprint()))
        assertEquals("element_id needs a report that listed element ids; call phone.observe first", afterTexts.error())
        // The element kept its id through the texts report.
        val again = dispatcher.handle("phone.observe", params("since" to plain.fingerprint())).payload()
        assertEquals(false, again["changed"]!!.jsonPrimitive.boolean)
        assertEquals(doneId, dispatcher.handle("phone.observe", params("full" to true)).payload().idOf("Done"))
    }

    @Test
    fun actionResultWithSinceReturnsDiffOrElementsNeverTexts() = runTest {
        val rig = Rig()
        val phone = rig.phone
        val dispatcher = rig.dispatcher
        val start = listOf(
            item("Hello", 100.0, 100.0), item("Alpha", 100.0, 200.0), item("Beta", 100.0, 300.0),
            item("Gamma", 100.0, 400.0), item("Next", 200.0, 500.0, clickable = true),
        )
        phone.items = start.toMutableList()
        val full = dispatcher.handle("phone.observe", JsonObject(emptyMap())).payload()
        val fingerprint = full.fingerprint()
        phone.onTap = { _, _ ->
            phone.items = (start.take(4) + item("Done", 200.0, 500.0, clickable = true)).toMutableList()
            phone.changed()
        }
        val result = dispatcher.handle(
            "phone.tap", params("element_id" to full.idOf("Next"), "fingerprint" to fingerprint, "since" to fingerprint),
        ).payload()
        assertTrue("texts" !in result, result.toString())
        assertEquals(true, result["diff"]!!.jsonPrimitive.boolean)
        val done = result.list("added").single()
        assertEquals("Done", done.text())
        assertEquals(listOf(full.idOf("Next")), result.ids("removed"))
        assertTrue(result.fingerprint() != fingerprint)

        // The diff was a report with ids: its fingerprint taps the element it added.
        phone.onTap = { _, _ -> }
        assertTrue(dispatcher.handle("phone.tap", params("element_id" to done.id(), "fingerprint" to result.fingerprint())).ok())
        // That tap passed no since, so it answered with texts. The next since names a report without ids: the
        // answer is the full element list, not texts and not a diff against ids the agent was never given.
        val plain = dispatcher.handle("phone.tap", params("x" to 10, "y" to 10)).payload()
        phone.onTap = { _, _ ->
            phone.items = start.toMutableList()
            phone.changed()
        }
        val fallback = dispatcher.handle("phone.tap", params("x" to 10, "y" to 10, "since" to plain.fingerprint())).payload()
        assertTrue("texts" !in fallback && "diff" !in fallback, fallback.toString())
        assertEquals(true, fallback["changed"]!!.jsonPrimitive.boolean)
        assertEquals(5, fallback.list("elements").size)
        // An unknown since is answered the same way.
        phone.onTap = { _, _ -> }
        val unknown = dispatcher.handle("phone.tap", params("x" to 10, "y" to 10, "since" to "0000000000000000")).payload()
        assertEquals(5, unknown.list("elements").size)
        // And an unchanged screen with a since the phone holds is just that.
        val quiet = dispatcher.handle("phone.tap", params("x" to 10, "y" to 10, "since" to unknown.fingerprint())).payload()
        assertEquals(false, quiet["changed"]!!.jsonPrimitive.boolean)
        assertTrue("elements" !in quiet && "texts" !in quiet)
    }

    @Test
    fun observeDoesNotNameABlockedApp() = runTest {
        val clock = FakeClock()
        val phone = FakePhone(clock)
        var policy = OwnerPolicy()
        val dispatcher = PhoneDispatcher(phone, clock, owner = { policy })
        phone.items = mutableListOf(item("Balance", 100.0, 100.0))
        phone.pkg = "com.bank"
        assertEquals("com.bank", dispatcher.handle("phone.observe", JsonObject(emptyMap())).payload()["package"]!!.jsonPrimitive.content)
        // The gate normally stops the command; if the app comes to the front between the gate and the read,
        // neither its contents nor its name are reported.
        phone.visible = emptySet()
        policy = OwnerPolicy(blockedPackages = setOf("com.bank"))
        val hidden = dispatcher.handle("phone.observe", JsonObject(emptyMap())).payload()
        assertTrue("package" !in hidden, hidden.toString())
        assertEquals(0, hidden.list("elements").size)
    }
}
