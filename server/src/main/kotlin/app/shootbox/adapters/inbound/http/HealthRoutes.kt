// SPDX-License-Identifier: AGPL-3.0-only
package app.shootbox.adapters.inbound.http

import app.shootbox.application.CheckHealth
import app.shootbox.application.HealthReport
import app.shootbox.application.Status
import io.ktor.http.HttpStatusCode
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
enum class StatusDto {
    @SerialName("up")
    UP,

    @SerialName("down")
    DOWN,
}

@Serializable
data class HealthDto(
    val status: StatusDto,
    val version: String,
    val checks: Map<String, StatusDto>,
)

private fun Status.toDto() = if (this == Status.UP) StatusDto.UP else StatusDto.DOWN

private fun HealthReport.toDto(version: String) =
    HealthDto(status.toDto(), version, checks.mapValues { it.value.toDto() })

fun Route.healthRoutes(
    health: CheckHealth,
    version: String,
) {
    get("/health") {
        call.respond(health.live().toDto(version))
    }
    get("/health/ready") {
        val report = health.ready()
        if (report.status == Status.UP) {
            call.respond(report.toDto(version))
        } else {
            // The failing check names are not sent to unauthenticated callers.
            call.respondProblem(HttpStatusCode.ServiceUnavailable, "Service not ready", "health.not_ready")
        }
    }
}
