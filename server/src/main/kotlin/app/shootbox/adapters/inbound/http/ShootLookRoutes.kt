// SPDX-License-Identifier: AGPL-3.0-only
package app.shootbox.adapters.inbound.http

import app.shootbox.application.AppException
import app.shootbox.application.Change
import app.shootbox.application.FailureKind
import app.shootbox.application.ShootLookService
import app.shootbox.application.ShootLookUpdate
import app.shootbox.application.ShootLookView
import app.shootbox.domain.FieldError
import app.shootbox.domain.ShootId
import app.shootbox.domain.ShootLook
import app.shootbox.domain.Theme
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
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.intOrNull
import java.util.UUID

/** What a gallery sets for itself; a field that is null follows the studio (the title follows the shoot's name). */
@Serializable
data class ShootLookDto(
    val galleryTitle: String? = null,
    val studioName: String? = null,
    val theme: String? = null,
    val accentColor: String? = null,
    val proofingCanvasBrightness: Int? = null,
    val showColorProfile: Boolean? = null,
)

@Serializable
data class ShootLookViewDto(
    val shootName: String,
    val look: ShootLookDto,
    val studio: BrandingDto,
)

internal fun ShootLook.toDto() =
    ShootLookDto(galleryTitle, studioName, theme?.wire, accentColor, proofingCanvasBrightness, showColorProfile)

internal fun ShootLookView.toDto() = ShootLookViewDto(shootName, look.toDto(), studio.toDto(studio.studioName))

private fun shootIdParam(raw: String?): ShootId =
    runCatching { UUID.fromString(raw) }.getOrNull()?.let { ShootId(it.toString()) }
        ?: throw AppException(FailureKind.NOT_FOUND, "shoot.not_found")

fun Route.shootLookRoutes(
    authn: Authn,
    looks: ShootLookService,
) {
    get("/shoots/{shootId}/look") {
        val view = looks.get(authn.principal(call), shootIdParam(call.parameters["shootId"]))
        call.response.header("Cache-Control", "no-store")
        call.respond(view.toDto())
    }
    put("/shoots/{shootId}/look") {
        val p = authn.principal(call)
        val id = shootIdParam(call.parameters["shootId"])
        call.respond(looks.update(p, id, parseLook(call.receive<JsonObject>())).toDto())
    }
}

private fun parseLook(body: JsonObject): ShootLookUpdate {
    val errors = mutableListOf<FieldError>()
    val update =
        ShootLookUpdate(
            galleryTitle = body.look("galleryTitle", "look.galleryTitle.invalid", errors) { it.str() },
            studioName = body.look("studioName", "branding.studioName.invalid", errors) { it.str() },
            theme = body.look("theme", "branding.theme.invalid", errors) { p -> p.str()?.let(Theme::fromWire) },
            accentColor = body.look("accentColor", "branding.accentColor.invalid", errors) { it.str() },
            proofingCanvasBrightness =
                body.look("proofingCanvasBrightness", "branding.brightness.range", errors) { p ->
                    p.takeIf { !it.isString }?.intOrNull
                },
            showColorProfile =
                body.look("showColorProfile", "branding.showColorProfile.invalid", errors) { p ->
                    p.takeIf { !it.isString }?.booleanOrNull
                },
        )
    if (errors.isNotEmpty()) throw ValidationException(errors)
    return update
}

private fun JsonPrimitive.str(): String? = takeIf { it.isString }?.content

/** A value, or `null` to take it back to the studio. A field that is not there stays as it is. */
private fun <T> JsonObject.look(
    name: String,
    code: String,
    errors: MutableList<FieldError>,
    read: (JsonPrimitive) -> T?,
): Change<T> {
    val el = this[name] ?: return Change.Absent
    if (el == JsonNull) return Change.Value<T>(null)
    val value = (el as? JsonPrimitive)?.let(read)
    if (value == null) {
        errors += FieldError(name, code)
        return Change.Absent
    }
    return Change.Value(value)
}
