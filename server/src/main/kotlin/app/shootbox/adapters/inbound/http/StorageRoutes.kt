// SPDX-License-Identifier: AGPL-3.0-only
package app.shootbox.adapters.inbound.http

import app.shootbox.application.StorageUsageService
import io.ktor.server.response.header
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.get

fun Route.orgRoutes(
    authn: Authn,
    storage: StorageUsageService,
) {
    get("/org/storage") {
        val usage = storage.get(authn.principal(call))
        call.response.header("Cache-Control", "no-store")
        call.respond(StorageUsageDto(usage.usedBytes, usage.quotaBytes))
    }
}
