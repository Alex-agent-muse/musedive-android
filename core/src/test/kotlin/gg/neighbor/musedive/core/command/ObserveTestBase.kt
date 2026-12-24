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

/** What the observe tests share: screens, parameters and reading reports. */
abstract class ObserveTestBase {
    protected fun item(text: String, x: Double, y: Double, clickable: Boolean = false, enabled: Boolean = true) =
        ScreenItem(
            text, x - 40, y - 10, x + 40, y + 10,
            clickable = clickable, enabled = enabled, role = if (clickable) "Button" else "TextView",
        )

    protected fun snap(vararg items: ScreenItem) = ScreenSnapshot(411.0, 914.0, items.toList(), "com.example.app")

    protected fun List<ScreenItem>.shifted(dy: Double) = map { it.copy(top = it.top + dy, bottom = it.bottom + dy) }.toMutableList()

    protected fun params(vararg pairs: Pair<String, Any>) = JsonObject(pairs.associate { (k, v) ->
        k to when (v) {
            is String -> JsonPrimitive(v)
            is Number -> JsonPrimitive(v)
            is Boolean -> JsonPrimitive(v)
            else -> error("unsupported")
        }
    })

    protected fun JsonObject.payload() = this["payload"]!!.jsonObject
    protected fun JsonObject.ok() = this["ok"]!!.jsonPrimitive.boolean
    protected fun JsonObject.error() = this["error"]!!.jsonPrimitive.content
    protected fun JsonObject.fingerprint() = this["fingerprint"]!!.jsonPrimitive.content
    protected fun JsonObject.list(name: String) = this[name]!!.jsonArray.map { it.jsonObject }
    protected fun JsonObject.ids(name: String) = this[name]!!.jsonArray.map { it.jsonPrimitive.int }
    protected fun JsonObject.id() = this["id"]!!.jsonPrimitive.int
    protected fun JsonObject.text() = this["text"]?.jsonPrimitive?.content
    protected fun JsonObject.y() = this["y"]!!.jsonPrimitive.int

    /** The id the report gave the element with [text] at height [y]. */
    protected fun JsonObject.idOf(text: String, y: Int? = null) =
        list("elements").single { it.text() == text && (y == null || it.y() == y) }.id()

    protected class Rig {
        val clock = FakeClock()
        val phone = FakePhone(clock)
        val dispatcher = PhoneDispatcher(phone, clock)
    }
}
