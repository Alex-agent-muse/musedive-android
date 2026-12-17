// Copyright 2026 notef
// SPDX-License-Identifier: Apache-2.0

package gg.neighbor.musedive.pairing

import android.content.Context
import gg.neighbor.musedive.BuildConfig
import gg.neighbor.musedive.core.pairing.MacRelay
import gg.neighbor.musedive.core.pairing.PairingCheck
import gg.neighbor.musedive.core.pairing.PairingResponder
import gg.neighbor.musedive.link.MuseLinkService
import gg.neighbor.musedive.link.MuseClient
import gg.neighbor.musedive.link.OkHttpMuseHttp
import java.util.concurrent.TimeUnit
import gg.neighbor.musedive.museDive
import kotlinx.coroutines.*

class MacPairing(context: Context) {
    private val app = context.applicationContext.museDive
    sealed class State {
        data object Waiting : State()
        data object Advertising : State()
        data object Checking : State()
        data class Paired(val vm: String) : State()
        data object Failed : State()
        data object Rejected : State()
        data class Offline(val reason: String) : State()
        data object Storage : State()
    }

    suspend fun run(token: String, update: (State) -> Unit) {
        try {
            var reason = "HTTP"
            withTimeout(300_000) {
                MacPipe().use { pipe ->
                    // Closing the socket unblocks accept/read even when the owner leaves or cancels.
                    val closer = launch(start = CoroutineStart.UNDISPATCHED) {
                        try { awaitCancellation() } finally { pipe.close() }
                    }
                    try {
                        val result = withContext(Dispatchers.IO) {
                            while (!pipe.acceptShell()) ensureActive()
                            val peer = PairingResponder(PairingResponder.newSession(token, BuildConfig.VERSION_NAME), token)
                            val socket = pipe.socket
                            MacRelay(peer).serve(socket.inputStream, socket.outputStream, {
                                update(State.Advertising)
                            }) { record ->
                                update(State.Checking)
                                val client = MuseClient.okHttp.newBuilder()
                                    .callTimeout(8, TimeUnit.SECONDS)
                                    .followRedirects(false)
                                    .build()
                                val http = OkHttpMuseHttp(client) { error ->
                                    // Only fixed categories reach the UI. Never display request values.
                                    reason = when (error) {
                                        is java.net.UnknownHostException -> "DNS"
                                        is javax.net.ssl.SSLException -> "TLS"
                                        is java.io.InterruptedIOException -> "timeout"
                                        is java.net.ConnectException -> "TCP"
                                        else -> "I/O"
                                    }
                                }
                                when (val checked = PairingCheck.verify(record, BuildConfig.VERSION_NAME, PairingCheck.retryReads(http))) {
                                    is PairingCheck.Result.NoNetwork -> MacRelay.Result.OFFLINE
                                    is PairingCheck.Result.AuthFailed -> MacRelay.Result.REJECTED
                                    is PairingCheck.Result.Ok -> {
                                        ensureActive()
                                        if (!runCatching { app.pairing.saveNew(checked.record) }.getOrDefault(false)) {
                                            MacRelay.Result.STORAGE_ERROR
                                        } else {
                                            update(State.Paired(checked.vmName))
                                            MuseLinkService.instance?.restartLink()
                                            MacRelay.Result.SAVED
                                        }
                                    }
                                }
                            }
                        }
                        when (result) {
                            MacRelay.Result.SAVED -> Unit
                            MacRelay.Result.REJECTED -> update(State.Rejected)
                            MacRelay.Result.OFFLINE -> update(State.Offline(reason))
                            MacRelay.Result.STORAGE_ERROR -> update(State.Storage)
                        }
                    } finally {
                        closer.cancel()
                    }
                }
            }
        } catch (_: TimeoutCancellationException) {
            update(State.Failed)
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            currentCoroutineContext().ensureActive()
            update(State.Failed)
        }
    }
}
