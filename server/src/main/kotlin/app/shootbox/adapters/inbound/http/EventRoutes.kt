// SPDX-License-Identifier: AGPL-3.0-only
package app.shootbox.adapters.inbound.http

import app.shootbox.application.ActivityItem
import app.shootbox.application.ActivityRow
import app.shootbox.application.LiveService
import app.shootbox.domain.ShootId
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.server.request.header
import io.ktor.server.response.header
import io.ktor.server.response.respondTextWriter
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private const val QUEUE = 256
private const val RETRY_MS = 3000
private const val MAX_ID = 64

private sealed interface Out {
    data class News(
        val row: ActivityRow,
    ) : Out

    data object Ping : Out
}

/** One event as Server-Sent Events text. The data is a single line of JSON. */
internal fun sseFrame(row: ActivityRow): String {
    val event = ActivityItem(row, 1, row.assetId, false).toDto()
    val json = apiJson.encodeToString(EventDto.serializer(), event)
    return listOf(
        "id: ${row.id}",
        "event: ${event.type}",
        "data: $json",
    ).joinToString(separator = "\n", postfix = "\n\n")
}

/**
 * `GET /shoots/{id}/events`: the connection stays open and news arrives as it happens. Access is checked before
 * anything is sent, so a wrong session gets a normal error response. A slow reader loses the oldest queued events
 * and can ask for them again with `Last-Event-ID` when it reconnects.
 */
fun Route.eventRoutes(
    authn: Authn,
    live: LiveService,
) {
    get("/shoots/{shootId}/events") {
        val actor = authn.actor(call)
        val shootId = ShootId(uuidOr404(call.parameters["shootId"], "shoot.not_found"))
        val last =
            call.request
                .header("Last-Event-ID")
                ?.trim()
                ?.takeIf { it.isNotEmpty() && it.length <= MAX_ID }
        val queue = Channel<Out>(QUEUE, BufferOverflow.DROP_OLDEST)
        val subscription = live.open(actor, shootId, last) { queue.trySend(Out.News(it)) }
        call.response.header(HttpHeaders.CacheControl, "no-cache, no-transform")
        call.response.header("X-Accel-Buffering", "no") // keep nginx from holding the stream back
        // The writer runs on its own after the response has been started, so it cleans up when it ends. The catch
        // below covers a response that never starts.
        val cleanup = {
            subscription.close()
            queue.close()
        }
        try {
            call.respondTextWriter(ContentType.Text.EventStream) {
                try {
                    write("retry: $RETRY_MS\n\n")
                    flush()
                    // The sign of life comes through the same queue. Waiting on the queue with a timeout could drop an
                    // event that arrives at the moment the timeout fires.
                    coroutineScope {
                        val ticker =
                            launch {
                                while (true) {
                                    delay(live.heartbeat.toMillis())
                                    queue.trySend(Out.Ping)
                                }
                            }
                        try {
                            while (true) {
                                write(
                                    when (val out = queue.receive()) {
                                        is Out.News -> sseFrame(out.row)
                                        Out.Ping -> ": ping\n\n"
                                    },
                                )
                                flush()
                            }
                        } finally {
                            ticker.cancel()
                        }
                    }
                } finally {
                    cleanup()
                }
            }
        } catch (
            @Suppress("TooGenericExceptionCaught") e: Throwable,
        ) {
            cleanup()
            throw e
        }
    }
}
