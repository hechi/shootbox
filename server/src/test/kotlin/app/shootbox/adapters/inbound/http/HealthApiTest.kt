// SPDX-License-Identifier: AGPL-3.0-only
package app.shootbox.adapters.inbound.http

import app.shootbox.application.CheckHealth
import app.shootbox.application.HealthProbe
import app.shootbox.application.Status
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.server.testing.ApplicationTestBuilder
import io.ktor.server.testing.testApplication
import org.junit.jupiter.api.Test

class HealthApiTest {
    private fun probe(
        n: String,
        s: Status,
    ) = object : HealthProbe {
        override val name = n

        override fun check() = s
    }

    private fun app(
        vararg probes: HealthProbe,
        block: suspend ApplicationTestBuilder.() -> Unit,
    ) = testApplication {
        ApiHarness().use { h ->
            application {
                shootboxModule(
                    Dependencies(CheckHealth(probes.toList()), h.deps.auth, h.deps.shoots, "test"),
                )
            }
            block()
        }
    }

    @Test
    fun `GET health matches the Health schema`() =
        app {
            val r = client.get("/v1/health")
            r.status shouldBe HttpStatusCode.OK
            OpenApiContract.validate("Health", r.bodyAsText()).shouldBeEmpty()
            r.bodyAsText() shouldContain """"status":"up""""
        }

    @Test
    fun `GET health ready is 200 with checks when all probes are up`() =
        app(probe("storage", Status.UP)) {
            val r = client.get("/v1/health/ready")
            r.status shouldBe HttpStatusCode.OK
            OpenApiContract.validate("Health", r.bodyAsText()).shouldBeEmpty()
            r.bodyAsText() shouldContain """"storage":"up""""
        }

    @Test
    fun `GET health ready is 503 problem+json when a probe is down`() =
        app(probe("storage", Status.DOWN)) {
            val r = client.get("/v1/health/ready")
            r.status shouldBe HttpStatusCode.ServiceUnavailable
            r.contentType()?.withoutParameters() shouldBe ContentType.parse("application/problem+json")
            OpenApiContract.validate("Problem", r.bodyAsText()).shouldBeEmpty()
            r.bodyAsText() shouldContain "health.not_ready"
        }

    @Test
    fun `the spec declares the status codes the endpoint returns`() {
        OpenApiContract.responseCodes("/health/ready", "get") shouldBe setOf("200", "503", "4XX")
    }
}
