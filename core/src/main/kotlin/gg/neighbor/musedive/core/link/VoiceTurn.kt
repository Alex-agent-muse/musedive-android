// Copyright 2026 notef
// SPDX-License-Identifier: Apache-2.0

package gg.neighbor.musedive.core.link

import gg.neighbor.musedive.core.muse.MuseChatAck
import gg.neighbor.musedive.core.muse.MuseChatRow
import gg.neighbor.musedive.core.muse.MuseChatTurn
import gg.neighbor.musedive.core.muse.MuseHeader
import gg.neighbor.musedive.core.muse.MuseServiceFrame.Payload
import java.io.ByteArrayOutputStream
import java.util.UUID
import kotlinx.coroutines.delay

/**
 * A spoken turn over the gadget's own session (MuseVoice.kt has the formats): the reply subscription opens first,
 * then the note goes up; each finished reply goes to [onReply] as it arrives. Muse may call this phone's tools
 * while it works on the turn; those run as usual.
 */
class VoiceTurn(
    private val session: GadgetSession,
    private val onHeard: (String) -> Unit,
    private val onReply: (String) -> Unit,
    private val nowMs: () -> Long = { System.nanoTime() / 1_000_000 },
    private val newRequestId: () -> String = { "musedive-" + UUID.randomUUID() },
) {
    sealed class Outcome {
        data class Replied(val count: Int) : Outcome()
        data object NoReply : Outcome()
        data class Failed(val reason: Failure, val httpStatus: Int = 0) : Outcome()
    }

    enum class Failure { SUBSCRIBE, SEND, NO_ANSWER, REFUSED }

    private val turn = MuseChatTurn()
    private val pending = ByteArrayOutputStream()
    private var heardShown = ""
    @Volatile private var subscribed = true
    @Volatile private var lastReplyAt: Long? = null

    /** `body` is [gg.neighbor.musedive.core.muse.MuseVoiceNote.body]. */
    suspend fun run(body: ByteArray): Outcome {
        val subscription = session.openStream("POST", "/chat/subscribe", "{}".encodeToByteArray(), headers("application/x-ndjson")) { frame ->
            synchronized(this) {
                when (val p = frame.payload) {
                    is Payload.Response -> {
                        if (p.response.status !in 200..299) subscribed = false
                        take(p.response.body)
                        if (p.response.endBody) subscribed = false
                    }
                    is Payload.Body -> {
                        take(p.chunk.data)
                        if (p.chunk.endBody) subscribed = false
                    }
                    is Payload.Reset -> subscribed = false
                    is Payload.Request, null -> Unit
                }
            }
        } ?: return Outcome.Failed(Failure.SUBSCRIBE)
        try {
            val reply = session.request("POST", "/chat/stream", body, headers = headers("application/json"), timeoutMs = ACK_TIMEOUT_MS)
                ?: return Outcome.Failed(Failure.NO_ANSWER)
            val ack = MuseChatAck.parse(reply.body)
            if (reply.status !in 200..299 || ack == null) return Outcome.Failed(Failure.REFUSED, reply.status)
            synchronized(this) {
                val early = turn.acknowledged(ack)
                showHeard()
                early.forEach(::reply)
            }
            val began = nowMs()
            while (subscribed) {
                delay(POLL_MS)
                val last = lastReplyAt
                if (last != null) {
                    if (nowMs() - last >= SETTLE_AFTER_REPLY_MS) break
                } else if (nowMs() - began >= REPLY_TIMEOUT_MS) {
                    break
                }
            }
            val count = synchronized(this) { turn.replies.size }
            return if (count == 0) Outcome.NoReply else Outcome.Replied(count)
        } finally {
            session.closeStream(subscription, "turn over")
        }
    }

    private fun take(data: ByteArray) {
        pending.write(data)
        var bytes = pending.toByteArray()
        var newline = bytes.indexOf('\n'.code.toByte())
        while (newline >= 0) {
            val line = bytes.copyOfRange(0, newline).decodeToString()
            bytes = bytes.copyOfRange(newline + 1, bytes.size)
            MuseChatRow.parse(line)?.let { row -> turn.accept(row)?.let(::reply) }
            showHeard()
            newline = bytes.indexOf('\n'.code.toByte())
        }
        pending.reset()
        pending.write(bytes)
    }

    private fun reply(text: String) {
        lastReplyAt = nowMs()
        onReply(text)
    }

    private fun showHeard() {
        if (turn.heard.isNotEmpty() && turn.heard != heardShown) {
            heardShown = turn.heard
            onHeard(turn.heard)
        }
    }

    private fun headers(accept: String) = listOf(
        MuseHeader("x-request-id", newRequestId()),
        MuseHeader("x-app-id", "hatch-web"),
        MuseHeader("content-type", "application/json"),
        MuseHeader("accept", accept),
    )

    companion object {
        /** How long Muse may take to acknowledge the note. */
        const val ACK_TIMEOUT_MS = 20_000L
        /** How long Muse may take to start answering. */
        const val REPLY_TIMEOUT_MS = 60_000L
        /** Quiet after Muse's last reply that ends the turn (it may say more than once while it works the phone). */
        const val SETTLE_AFTER_REPLY_MS = 4_000L
        const val POLL_MS = 200L
    }
}
