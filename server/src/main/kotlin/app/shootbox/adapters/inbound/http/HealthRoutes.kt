// SPDX-License-Identifier: AGPL-3.0-only
package app.shootbox.adapters.inbound.http

import app.shootbox.application.CheckHealth
import app.shootbox.application.HealthReport
import app.shootbox.application.Status
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.server.response.respond
import io.ktor.server.response.respondText
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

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

@Serializable
data class ProblemDto(
    val type: String,
    val title: String,
    val status: Int,
    val code: String,
    val detail: String? = null,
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
            val down =
                report.checks
                    .filterValues { it == Status.DOWN }
                    .keys
                    .joinToString()
            val problem =
                ProblemDto(
                    type = "about:blank",
                    title = "Service not ready",
                    status = HttpStatusCode.ServiceUnavailable.value,
                    code = "health.not_ready",
                    detail = "Failing checks: $down",
                )
            call.respondText(
                Json.encodeToString(problem),
                ContentType.parse("application/problem+json"),
                HttpStatusCode.ServiceUnavailable,
            )
        }
    }
}
