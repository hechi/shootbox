// SPDX-License-Identifier: AGPL-3.0-only
package app.shootbox.adapters.outbound.jobs

import app.shootbox.application.MediaProcessing
import org.slf4j.LoggerFactory
import java.util.concurrent.locks.LockSupport

/** One background thread that works through queued media jobs. [wake] makes it look at once. */
class WorkerLoop(
    private val processing: MediaProcessing,
    private val idleMillis: Long = DEFAULT_IDLE_MS,
) : AutoCloseable {
    private val log = LoggerFactory.getLogger(WorkerLoop::class.java)

    @Volatile private var running = false
    private val thread = Thread(::loop, "media-worker").apply { isDaemon = true }

    fun start() {
        running = true
        processing.recover()
        thread.start()
    }

    fun wake() = LockSupport.unpark(thread)

    private fun loop() {
        while (running) {
            val worked =
                try {
                    processing.runNext()
                } catch (e: Exception) {
                    log.error("Media worker error", e)
                    false
                }
            if (!worked) LockSupport.parkNanos(idleMillis * NANOS_PER_MILLI)
        }
    }

    override fun close() {
        running = false
        LockSupport.unpark(thread)
        thread.join(JOIN_MS)
    }

    private companion object {
        const val DEFAULT_IDLE_MS = 1000L
        const val NANOS_PER_MILLI = 1_000_000L
        const val JOIN_MS = 5000L
    }
}
