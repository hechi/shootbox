// SPDX-License-Identifier: AGPL-3.0-only
package app.shootbox.application

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

class CheckHealthTest {
    private fun probe(
        n: String,
        result: () -> Status,
    ) = object : HealthProbe {
        override val name = n

        override fun check() = result()
    }

    @Test
    fun `live is up and runs no probes`() {
        val r = CheckHealth(listOf(probe("db") { error("must not run") })).live()
        r.status shouldBe Status.UP
        r.checks shouldBe emptyMap()
    }

    @Test
    fun `ready is up when all probes are up`() {
        val r = CheckHealth(listOf(probe("db") { Status.UP }, probe("storage") { Status.UP })).ready()
        r.status shouldBe Status.UP
        r.checks shouldBe mapOf("db" to Status.UP, "storage" to Status.UP)
    }

    @Test
    fun `ready is down when one probe is down`() {
        val r = CheckHealth(listOf(probe("db") { Status.UP }, probe("storage") { Status.DOWN })).ready()
        r.status shouldBe Status.DOWN
        r.checks["storage"] shouldBe Status.DOWN
    }

    @Test
    fun `a probe that throws counts as down`() {
        val r = CheckHealth(listOf(probe("db") { error("boom") })).ready()
        r.status shouldBe Status.DOWN
    }
}
