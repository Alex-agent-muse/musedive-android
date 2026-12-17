// Copyright 2026 notef
// SPDX-License-Identifier: Apache-2.0

package gg.neighbor.musedive.core.link

import gg.neighbor.musedive.core.muse.MuseApplicationResponse
import gg.neighbor.musedive.core.muse.MuseBodyChunk
import gg.neighbor.musedive.core.muse.MuseServiceFrame
import gg.neighbor.musedive.core.muse.MuseServiceFrame.Payload
import gg.neighbor.musedive.core.muse.MuseVoiceNote
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject

@OptIn(ExperimentalCoroutinesApi::class)
class VoiceTurnTest {
    private suspend fun TestScope.connected(): Pair<FakeMuseVm, GadgetSession> {
        val vm = FakeMuseVm(backgroundScope)
        val session = GadgetSession(vm.socket, MuseApi.registerParams("gadget-abc123", "0.1.0"), { _, _ -> LinkResult.ok(JsonObject(emptyMap())) }, newId = { "reg" })
        backgroundScope.async { session.run() }
        vm.control.receive()
        vm.sendControl(buildJsonObject { put("id", JsonPrimitive("reg")); put("ok", JsonPrimitive(true)) })
        return vm to session
    }

    private fun row(json: String) = (json + "\n").encodeToByteArray()

    @Test
    fun aTurnSubscribesFirstSendsTheNoteAndCollectsReplies() = runTest {
        val (vm, session) = connected()
        val heard = mutableListOf<String>()
        val replies = mutableListOf<String>()
        val turn = VoiceTurn(session, { heard += it }, { replies += it }, nowMs = { testScheduler.currentTime })
        val outcome = async { turn.run(MuseVoiceNote.body("gadget-abc123", ShortArray(160))) }

        val subscribe = vm.requests.receive()
        assertEquals("/chat/subscribe", subscribe.request.path)
        assertEquals("application/x-ndjson", subscribe.request.headers.first { it.key == "accept" }.value)
        assertEquals("hatch-web", subscribe.request.headers.first { it.key == "x-app-id" }.value)
        val note = vm.requests.receive()
        assertEquals("/chat/stream", note.request.path)
        assertTrue("mcu-wearable" in note.request.body.decodeToString())

        val quick = row("""{"type":"event","payload":{"event":"message.assistant","message_id":"a0","reply_to_message_id":"m1","display_text":"はい。"}}""")
        val half = row("""{"type":"event","payload":{"event":"message.user","message_id":"m1","text":"メモを開いて"}}""")
        vm.sendFrame(MuseServiceFrame(subscribe.streamId, Payload.Response(MuseApplicationResponse(200, body = quick + half.copyOf(20)))))
        vm.sendFrame(MuseServiceFrame(subscribe.streamId, Payload.Body(MuseBodyChunk(half.copyOfRange(20, half.size), false))))
        vm.sendFrame(MuseServiceFrame(note.streamId, Payload.Response(MuseApplicationResponse(200,
            body = """{"result":{"message_id":"m1"}}""".encodeToByteArray(), endBody = true))))
        testScheduler.advanceTimeBy(1_000)
        vm.sendFrame(MuseServiceFrame(subscribe.streamId, Payload.Body(MuseBodyChunk(
            row("""{"type":"event","payload":{"event":"message.assistant","message_id":"a1","reply_to_message_id":"m1","display_text":"開きました。"}}"""), false))))

        assertEquals(VoiceTurn.Outcome.Replied(2), outcome.await())
        assertEquals(listOf("はい。", "開きました。"), replies, "a reply quicker than the acknowledgement is still said, first")
        assertEquals(listOf("メモを開いて"), heard)
        assertEquals(subscribe.streamId, vm.resets.receive(), "the subscription is closed when the turn is over")
        assertTrue(testScheduler.currentTime in 5_000L..5_400L, "ends about 4 s after the last reply (${testScheduler.currentTime})")
    }

    @Test
    fun noAnswerAndRefusalAreFailuresAndSilenceIsNoReply() = runTest {
        val (vm, session) = connected()
        val refused = async { VoiceTurn(session, {}, {}, nowMs = { testScheduler.currentTime }).run(ByteArray(0)) }
        vm.requests.receive()
        val note = vm.requests.receive()
        vm.sendFrame(MuseServiceFrame(note.streamId, Payload.Response(MuseApplicationResponse(429, endBody = true))))
        assertEquals(VoiceTurn.Outcome.Failed(VoiceTurn.Failure.REFUSED, 429), refused.await())

        val silent = async { VoiceTurn(session, {}, {}, nowMs = { testScheduler.currentTime }).run(ByteArray(0)) }
        vm.requests.receive()
        val note2 = vm.requests.receive()
        vm.sendFrame(MuseServiceFrame(note2.streamId, Payload.Response(MuseApplicationResponse(200,
            body = """{"message_id":"m9"}""".encodeToByteArray(), endBody = true))))
        assertEquals(VoiceTurn.Outcome.NoReply, silent.await())

        val unanswered = async { VoiceTurn(session, {}, {}, nowMs = { testScheduler.currentTime }).run(ByteArray(0)) }
        assertEquals(VoiceTurn.Outcome.Failed(VoiceTurn.Failure.NO_ANSWER), unanswered.await())
    }
}
