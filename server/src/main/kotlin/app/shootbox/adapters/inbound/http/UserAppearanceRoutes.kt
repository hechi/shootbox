// SPDX-License-Identifier: AGPL-3.0-only
package app.shootbox.adapters.inbound.http

import app.shootbox.application.Change
import app.shootbox.application.UserAppearanceService
import app.shootbox.application.UserAppearanceUpdate
import app.shootbox.domain.FieldError
import app.shootbox.domain.Theme
import app.shootbox.domain.UserAppearance
import app.shootbox.domain.ValidationException
import io.ktor.server.request.receive
import io.ktor.server.response.header
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import io.ktor.server.routing.put
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

@Serializable
private data class UserAppearanceDto(
    val theme: String,
    val accentColor: String? = null,
)

private fun UserAppearance.toDto() = UserAppearanceDto(theme.wire, accentColor)

fun Route.userAppearanceRoutes(
    authn: Authn,
    appearance: UserAppearanceService,
) {
    get("/me/appearance") {
        val a = appearance.get(authn.principal(call))
        call.response.header("Cache-Control", "no-store")
        call.respond(a.toDto())
    }
    put("/me/appearance") {
        val a = appearance.update(authn.principal(call), parseAppearance(call.receive<JsonObject>()))
        call.respond(a.toDto())
    }
}

private fun parseAppearance(body: JsonObject): UserAppearanceUpdate {
    val errors = mutableListOf<FieldError>()
    val theme =
        body["theme"]?.let { el ->
            ((el as? JsonPrimitive)?.takeIf { it.isString }?.let { Theme.fromWire(it.content) })
                .also { if (it == null) errors += FieldError("theme", "appearance.theme.invalid") }
        }
    val accent: Change<String> =
        when (val el = body["accentColor"]) {
            null -> Change.Absent
            JsonNull -> Change.Value<String>(null)
            else -> {
                val text = (el as? JsonPrimitive)?.takeIf { it.isString }?.content
                if (text == null) errors += FieldError("accentColor", "appearance.accent.invalid")
                text?.let { Change.Value(it) } ?: Change.Absent
            }
        }
    if (errors.isNotEmpty()) throw ValidationException(errors)
    return UserAppearanceUpdate(theme, accent)
}
