// SPDX-License-Identifier: AGPL-3.0-only
package app.shootbox.adapters.outbound.security

import app.shootbox.application.RateLimiter
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.util.concurrent.ConcurrentHashMap

/**
 * Sliding-window limiter: at most [max] attempts per [window] and key. Lives in process memory, which is enough for
 * one instance. A shared store can replace it behind the same port.
 */
class InMemoryRateLimiter(
    private val max: Int,
    private val maxByPrefix: Map<String, Int> = emptyMap(),
    private val window: Duration,
    private val clock: Clock = Clock.systemUTC(),
) : RateLimiter {
    private val attempts = ConcurrentHashMap<String, ArrayDeque<Instant>>()

    override fun tryAcquire(key: String): Boolean {
        val now = clock.instant()
        val queue = attempts.computeIfAbsent(key) { ArrayDeque() }
        synchronized(queue) {
            while (queue.isNotEmpty() && !queue.first().plus(window).isAfter(now)) queue.removeFirst()
            if (queue.size >= limitFor(key)) return false
            queue.addLast(now)
            return true
        }
    }

    private fun limitFor(key: String): Int = maxByPrefix.entries.firstOrNull { key.startsWith(it.key) }?.value ?: max

    override fun reset(key: String) {
        attempts.remove(key)
    }

    /** Drops idle keys so the map does not grow without bound. */
    fun sweep() {
        val now = clock.instant()
        attempts.entries.removeIf { (_, q) -> synchronized(q) { q.isEmpty() || !q.last().plus(window).isAfter(now) } }
    }
}
