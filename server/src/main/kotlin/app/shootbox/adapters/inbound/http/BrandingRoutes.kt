// SPDX-License-Identifier: AGPL-3.0-only
package app.shootbox.adapters.inbound.http

import app.shootbox.application.BrandingService
import app.shootbox.application.BrandingUpdate
import app.shootbox.application.Change
import app.shootbox.domain.Branding
import app.shootbox.domain.FieldError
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

/** The accent of the default theme, for a gallery whose organization has not chosen one. */
private const val DEFAULT_ACCENT = "#FFD84D"

@Serializable
data class BrandingDto(
    val theme: String,
    val accentColor: String? = null,
    val studioName: String? = null,
    val proofingCanvasBrightness: Int,
    val showColorProfile: Boolean,
    val softProof: Boolean,
    val clientsMayChangeTheme: Boolean,
)

/** [studioName] is the name of the organization when it has set none of its own. */
internal fun Branding.toDto(studioName: String?) =
    BrandingDto(
        theme.wire,
        accentColor,
        studioName ?: this.studioName,
        proofingCanvasBrightness,
        showColorProfile,
        softProof,
        clientsMayChangeTheme,
    )

fun Route.brandingRoutes(
    authn: Authn,
    branding: BrandingService,
    organizationName: (app.shootbox.domain.OrgId) -> String?,
) {
    get("/org/branding") {
        val p = authn.principal(call)
        val b = branding.get(p)
        call.response.header("Cache-Control", "no-store")
        call.respond(b.toDto(b.studioName ?: organizationName(p.user.orgId)))
    }
    put("/org/branding") {
        val p = authn.principal(call)
        val b = branding.update(p, parseBranding(call.receive<JsonObject>()))
        call.respond(b.toDto(b.studioName ?: organizationName(p.user.orgId)))
    }
}

private fun parseBranding(body: JsonObject): BrandingUpdate {
    val errors = mutableListOf<FieldError>()
    val update =
        BrandingUpdate(
            theme = body.themeField(errors),
            accentColor = body.textField("accentColor", errors),
            studioName = body.textField("studioName", errors),
            proofingCanvasBrightness = body.brightnessField(errors),
            showColorProfile = body.flagField("showColorProfile", errors),
            softProof = body.flagField("softProof", errors),
            clientsMayChangeTheme = body.flagField("clientsMayChangeTheme", errors),
        )
    if (errors.isNotEmpty()) throw ValidationException(errors)
    return update
}

private fun invalid(
    name: String,
    code: String,
    errors: MutableList<FieldError>,
) = errors.add(FieldError(name, code))

/** A string, or `null` to take the value back. A field that is not there stays as it is. */
private fun JsonObject.textField(
    name: String,
    errors: MutableList<FieldError>,
): Change<String> {
    val el = this[name] ?: return Change.Absent
    if (el == JsonNull) return Change.Value<String>(null)
    val text = (el as? JsonPrimitive)?.takeIf { it.isString }?.content
    if (text == null) invalid(name, "branding.$name.invalid", errors)
    return text?.let { Change.Value(it) } ?: Change.Absent
}

private fun JsonObject.flagField(
    name: String,
    errors: MutableList<FieldError>,
): Boolean? {
    val el = this[name] ?: return null
    val flag = (el as? JsonPrimitive)?.takeIf { !it.isString }?.booleanOrNull
    if (flag == null) invalid(name, "branding.$name.invalid", errors)
    return flag
}

private fun JsonObject.themeField(errors: MutableList<FieldError>): Theme? {
    val el = this["theme"] ?: return null
    val theme = (el as? JsonPrimitive)?.takeIf { it.isString }?.let { Theme.fromWire(it.content) }
    if (theme == null) invalid("theme", "branding.theme.invalid", errors)
    return theme
}

private fun JsonObject.brightnessField(errors: MutableList<FieldError>): Int? {
    val el = this["proofingCanvasBrightness"] ?: return null
    val n = (el as? JsonPrimitive)?.takeIf { !it.isString }?.intOrNull
    if (n == null) invalid("proofingCanvasBrightness", "branding.brightness.range", errors)
    return n
}

/** What a link shows of the organization's branding: the look of the gallery. */
@Serializable
data class LinkBrandingDto(
    val theme: String,
    val accentColor: String,
    val proofingCanvasBrightness: Int,
    val showColorProfile: Boolean,
    val softProof: Boolean,
    val clientsMayChangeTheme: Boolean,
)

internal fun Branding.forLink() =
    LinkBrandingDto(
        theme.wire,
        accentColor ?: if (theme == Theme.MARITIME) MARITIME_ACCENT else DEFAULT_ACCENT,
        proofingCanvasBrightness,
        showColorProfile,
        softProof,
        clientsMayChangeTheme,
    )

private const val MARITIME_ACCENT = "#4DB8FF"
