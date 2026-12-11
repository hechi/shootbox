// SPDX-License-Identifier: AGPL-3.0-only
package app.shootbox.adapters.inbound.http

import app.shootbox.application.CheckHealth
import io.ktor.serialization.kotlinx.json.json
import io.ktor.server.application.Application
import io.ktor.server.application.install
import io.ktor.server.plugins.contentnegotiation.ContentNegotiation
import io.ktor.server.routing.route
import io.ktor.server.routing.routing

/** The HTTP adapter. All routes live under /v1, as declared in api/openapi.yaml. */
fun Application.shootboxModule(
    health: CheckHealth,
    version: String,
) {
    install(ContentNegotiation) { json() }
    routing {
        route("/v1") {
            healthRoutes(health, version)
        }
    }
}
