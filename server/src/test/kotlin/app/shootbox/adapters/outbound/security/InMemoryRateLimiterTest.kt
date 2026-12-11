// SPDX-License-Identifier: AGPL-3.0-only
package app.shootbox.adapters.outbound.security

import app.shootbox.application.MutableClock
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import java.time.Duration

class InMemoryRateLimiterTest {
    private val clock = MutableClock()
    private val limiter = InMemoryRateLimiter(max = 3, window = Duration.ofMinutes(10), clock = clock)

    @Test
    fun `allows up to the limit then refuses`() {
        repeat(3) { limiter.tryAcquire("k") shouldBe true }
        limiter.tryAcquire("k") shouldBe false
    }

    @Test
    fun `keys are independent`() {
        repeat(3) { limiter.tryAcquire("a") }
        limiter.tryAcquire("a") shouldBe false
        limiter.tryAcquire("b") shouldBe true
    }

    @Test
    fun `attempts expire after the window`() {
        repeat(3) { limiter.tryAcquire("k") }
        clock.advance(Duration.ofMinutes(10))
        limiter.tryAcquire("k") shouldBe true
    }

    @Test
    fun `refused attempts do not extend the lock`() {
        repeat(3) { limiter.tryAcquire("k") }
        clock.advance(Duration.ofMinutes(9))
        limiter.tryAcquire("k") shouldBe false
        clock.advance(Duration.ofMinutes(1))
        limiter.tryAcquire("k") shouldBe true
    }

    @Test
    fun `reset forgets attempts`() {
        repeat(3) { limiter.tryAcquire("k") }
        limiter.reset("k")
        limiter.tryAcquire("k") shouldBe true
    }
}
