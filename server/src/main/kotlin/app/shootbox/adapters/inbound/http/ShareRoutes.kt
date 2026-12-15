// SPDX-License-Identifier: AGPL-3.0-only
package app.shootbox.adapters.inbound.http

import app.shootbox.application.Change
import app.shootbox.application.GuestAccountService
import app.shootbox.application.GuestInfo
import app.shootbox.application.GuestService
import app.shootbox.application.ShareCreate
import app.shootbox.application.ShareLink
import app.shootbox.application.ShareService
import app.shootbox.application.ShareUpdate
import app.shootbox.domain.FieldError
import app.shootbox.domain.ReviewToolsPatch
import app.shootbox.domain.ShareRole
import app.shootbox.domain.ShootId
import app.shootbox.domain.ShootMode
import app.shootbox.domain.ValidationException
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.ApplicationCall
import io.ktor.server.request.receive
import io.ktor.server.response.header
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.delete
import io.ktor.server.routing.get
import io.ktor.server.routing.patch
import io.ktor.server.routing.post
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import java.time.Instant
import java.time.format.DateTimeParseException

/** The page a person with a link opens. The web app serves it. */
private fun ShareLink.url(base: String) = "$base/s/$token"

@Serializable
data class ShareLinkDto(
    val id: String,
    val shootId: String,
    val label: String,
    val mode: String,
    val role: String,
    val url: String,
    val permissions: ReviewToolsDto,
    val passwordProtected: Boolean,
    val watermark: Boolean,
    val useBranding: Boolean,
    val notifyOnActivity: Boolean,
    val guestsMayRegister: Boolean,
    val expiresAt: String? = null,
    val revokedAt: String? = null,
    val createdAt: String,
    val peopleCount: Int? = null,
)

private fun ShareLink.toDto(
    base: String,
    people: Int? = null,
) = ShareLinkDto(
    id,
    shootId.value,
    label,
    mode.name.lowercase(),
    role.name.lowercase(),
    url(base),
    permissions.toDto(),
    passwordHash != null,
    watermark,
    useBranding,
    notifyOnActivity,
    guestsMayRegister,
    expiresAt?.toString(),
    revokedAt?.toString(),
    createdAt.toString(),
    people,
)

@Serializable
data class SharePublicDto(
    val shootName: String,
    val mode: String,
    val passwordRequired: Boolean,
    val guestsMayRegister: Boolean,
    val theme: String,
    val studioName: String? = null,
    val accentColor: String? = null,
)

@Serializable
data class ShareGuestDto(
    val displayName: String,
    val shootId: String,
    val shootName: String,
    val studioName: String? = null,
    val clientName: String? = null,
    val coverAssetId: String? = null,
    val shootDate: String? = null,
    val hasAccount: Boolean = false,
    val guestsMayRegister: Boolean = false,
    val branding: LinkBrandingDto,
    val role: String,
    val permissions: ReviewToolsDto,
)

@Serializable
data class ShareSessionDto(
    val sessionToken: String,
    val shootId: String,
    val role: String,
    val permissions: ReviewToolsDto,
    val expiresAt: String,
    val displayName: String,
)

fun Route.shareRoutes(
    authn: Authn,
    shares: ShareService,
    guests: GuestService,
    accounts: GuestAccountService,
    settings: HttpSettings,
) {
    get("/shoots/{shootId}/shares") {
        val p = authn.principal(call)
        val base = call.baseUrl(settings)
        val items = shares.list(p, ShootId(uuidOr404(call.parameters["shootId"], "shoot.not_found")))
        call.response.header("Cache-Control", "no-store")
        val people = shares.peopleCounts(items)
        call.respond(mapOf("items" to items.map { it.toDto(base, people[it.id] ?: 0) }))
    }
    post("/shoots/{shootId}/shares") {
        val p = authn.principal(call)
        val input = parseCreate(call.receive<JsonObject>())
        val link = shares.create(p, ShootId(uuidOr404(call.parameters["shootId"], "shoot.not_found")), input)
        call.respond(HttpStatusCode.Created, link.toDto(call.baseUrl(settings), 0))
    }
    patch("/shares/{shareId}") {
        val p = authn.principal(call)
        val update = parseUpdate(call.receive<JsonObject>())
        val link = shares.update(p, uuidOr404(call.parameters["shareId"], "share.not_found"), update)
        call.respond(link.toDto(call.baseUrl(settings), shares.peopleCounts(listOf(link))[link.id] ?: 0))
    }
    delete("/shares/{shareId}") {
        val p = authn.principal(call)
        shares.revoke(p, uuidOr404(call.parameters["shareId"], "share.not_found"))
        call.respond(HttpStatusCode.NoContent)
    }
    publicShareRoutes(authn, guests, accounts, settings)
}

private fun Route.publicShareRoutes(
    authn: Authn,
    guests: GuestService,
    accounts: GuestAccountService,
    settings: HttpSettings,
) {
    guestAccountRoutes(authn, accounts, settings)
    get("/share/{token}") {
        val info = guests.publicInfo(call.token(), call.remoteAddress(settings))
        call.response.header("Cache-Control", "no-store")
        call.respond(
            SharePublicDto(
                info.shootName,
                info.mode.name.lowercase(),
                info.passwordRequired,
                info.guestsMayRegister,
                info.branding.theme.wire,
                info.studioName,
                info.branding.forLink().accentColor,
            ),
        )
    }
    get("/share/{token}/me") {
        call.respondGuest(guests.me(call.token(), call.remoteAddress(settings), authn.actor(call)))
    }
    patch("/share/{token}/me") {
        val body = call.receive<JsonObject>()
        val name =
            (body["displayName"] as? JsonPrimitive)?.takeIf { it.isString }?.content
                ?: invalid("displayName", "share.display_name.invalid")
        call.respondGuest(guests.rename(call.token(), call.remoteAddress(settings), authn.actor(call), name))
    }
    post("/share/{token}/session") {
        val body = call.receive<JsonObject>()
        val name = (body["displayName"] as? JsonPrimitive)?.takeIf { it.isString }?.content
        val password =
            when (val el = body["password"]) {
                null, JsonNull -> null
                is JsonPrimitive -> el.takeIf { it.isString }?.content ?: invalid("password", "share.password.invalid")
                else -> invalid("password", "share.password.invalid")
            }
        val r =
            guests.openSession(
                call.token(),
                call.remoteAddress(settings),
                name,
                password,
                authn.optionalSession(call),
            )
        call.response.header("Cache-Control", "no-store")
        call.respond(
            ShareSessionDto(
                r.token,
                r.principal.shootId.value,
                r.principal.role.name
                    .lowercase(),
                r.principal.tools.toDto(),
                r.session.expiresAt.toString(),
                r.session.displayName,
            ),
        )
    }
}

/** A guest becomes an account: a signed-in client claims the session, or the guest makes an account. */
private fun Route.guestAccountRoutes(
    authn: Authn,
    accounts: GuestAccountService,
    settings: HttpSettings,
) {
    post("/share/{token}/claim") {
        val account = authn.principal(call)
        val guest = authn.guest(call)
        val user = accounts.claim(call.token(), call.remoteAddress(settings), guest, account)
        call.response.header("Cache-Control", "no-store")
        call.respond(user.toDto())
    }
    post("/share/{token}/register") {
        val body = call.receive<JsonObject>()
        val guest = authn.guest(call)
        val text = { name: String -> (body[name] as? JsonPrimitive)?.takeIf { it.isString }?.content }
        val (user, login) =
            accounts.register(
                call.token(),
                call.remoteAddress(settings),
                guest,
                text("email"),
                text("password"),
                text("displayName"),
            )
        call.response.cookies.append(sessionCookie(login.token, settings))
        call.response.header("Cache-Control", "no-store")
        call.respond(HttpStatusCode.Created, user.toDto())
    }
}

private fun ApplicationCall.token() = parameters["token"].orEmpty().take(MAX_TOKEN)

private const val MAX_TOKEN = 128

private fun invalid(
    field: String,
    code: String,
): Nothing = throw ValidationException(listOf(FieldError(field, code)))

private fun JsonObject.string(
    name: String,
    errors: MutableList<FieldError>,
): String? =
    (this[name] as? JsonPrimitive)?.takeIf { it.isString }?.content
        ?: if (this[name] == null ||
            this[name] == JsonNull
        ) {
            null
        } else {
            null.also { errors += FieldError(name, "share.$name.invalid") }
        }

private fun JsonObject.bool(
    name: String,
    errors: MutableList<FieldError>,
): Boolean? =
    (this[name] as? JsonPrimitive)?.takeIf { !it.isString }?.booleanOrNull
        ?: if (this[name] == null) null else null.also { errors += FieldError(name, "share.$name.invalid") }

private fun parseInstant(
    el: JsonElement,
    errors: MutableList<FieldError>,
): Instant? =
    (el as? JsonPrimitive)?.takeIf { it.isString }?.let {
        try {
            Instant.parse(it.content)
        } catch (_: DateTimeParseException) {
            null
        }
    } ?: null.also { errors += FieldError("expiresAt", "share.expires_at.invalid") }

private fun JsonObject.tools(errors: MutableList<FieldError>): ReviewToolsPatch? {
    val el = this["permissions"] ?: return null
    val o = el as? JsonObject ?: return null.also { errors += FieldError("permissions", "share.permissions.invalid") }
    val sub = mutableListOf<FieldError>()
    val patch =
        ReviewToolsPatch(
            o.bool("stars", sub),
            o.bool("colorLabels", sub),
            o.bool("flags", sub),
            o.bool("likes", sub),
            o.bool("comments", sub),
            o.bool("annotations", sub),
            o.bool("clientUploads", sub),
            o.bool("downloads", sub),
            o.bool("approvals", sub),
            o.bool("coloredFlags", sub),
        )
    errors += sub.map { FieldError("permissions.${it.field}", it.code) }
    return patch
}

private fun parseCreate(body: JsonObject): ShareCreate {
    val errors = mutableListOf<FieldError>()
    val role =
        when (body.string("role", errors)) {
            null -> null
            "collaborator" -> ShareRole.COLLABORATOR
            "client" -> ShareRole.CLIENT
            else -> null.also { errors += FieldError("role", "share.role.invalid") }
        }
    val expires = body["expiresAt"]?.takeIf { it != JsonNull }?.let { parseInstant(it, errors) }
    val input =
        ShareCreate(
            role,
            body.tools(errors),
            body.string("password", errors),
            body.bool("watermark", errors),
            body.bool("useBranding", errors),
            body.bool("notifyOnActivity", errors),
            expires,
            body.bool("guestsMayRegister", errors),
            label = body.label(errors),
            mode = body.mode(errors),
        )
    if (errors.isNotEmpty()) throw ValidationException(errors)
    return input
}

private fun parseUpdate(body: JsonObject): ShareUpdate {
    val errors = mutableListOf<FieldError>()
    val password =
        if ("password" in body) Change.Value(body.string("password", errors)) else Change.Absent
    val expires =
        when (val el = body["expiresAt"]) {
            null -> Change.Absent
            JsonNull -> Change.Value<Instant>(null)
            else -> Change.Value(parseInstant(el, errors))
        }
    val update =
        ShareUpdate(
            permissions = body.tools(errors),
            password = password,
            watermark = body.bool("watermark", errors),
            useBranding = body.bool("useBranding", errors),
            notifyOnActivity = body.bool("notifyOnActivity", errors),
            expiresAt = expires,
            revoked = body.bool("revoked", errors),
            guestsMayRegister = body.bool("guestsMayRegister", errors),
            label = body.label(errors),
            mode = body.mode(errors),
            role =
                when (body.string("role", errors)) {
                    null -> null
                    "collaborator" -> ShareRole.COLLABORATOR
                    "client" -> ShareRole.CLIENT
                    else -> null.also { errors += FieldError("role", "share.role.invalid") }
                },
        )
    if (errors.isNotEmpty()) throw ValidationException(errors)
    return update
}

/** The name of a link, when it was sent: a text, checked by the service. */
private fun JsonObject.label(errors: MutableList<FieldError>): String? =
    when (val el = this["label"]) {
        null -> null
        is JsonPrimitive ->
            el.takeIf { it.isString }?.content
                ?: null.also { errors += FieldError("label", "share.label.invalid") }
        else -> null.also { errors += FieldError("label", "share.label.invalid") }
    }

private fun JsonObject.mode(errors: MutableList<FieldError>): ShootMode? =
    when (val el = this["mode"]) {
        null -> null
        else ->
            (el as? JsonPrimitive)?.takeIf { it.isString }?.content?.let { m ->
                ShootMode.entries.firstOrNull { it.name.equals(m, ignoreCase = true) }
            } ?: null.also { errors += FieldError("mode", "share.mode.invalid") }
    }

/** The guest of a link as `GET` and `PATCH /share/{token}/me` answer. */
private suspend fun ApplicationCall.respondGuest(me: GuestInfo) {
    val g = me.principal
    response.header("Cache-Control", "no-store")
    respond(
        ShareGuestDto(
            g.displayName,
            g.shootId.value,
            me.shootName,
            me.studioName,
            me.clientName,
            me.coverAssetId,
            me.shootDate?.toString(),
            me.hasAccount,
            me.guestsMayRegister,
            me.branding.forLink(),
            g.role.name.lowercase(),
            g.tools.toDto(),
        ),
    )
}
