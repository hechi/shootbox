// SPDX-License-Identifier: AGPL-3.0-only
package app.shootbox.adapters.inbound.http

import app.shootbox.application.InvitationDetails
import app.shootbox.application.InvitationService
import app.shootbox.application.InviteInput
import app.shootbox.application.MemberKind
import app.shootbox.application.MemberView
import app.shootbox.application.MembershipService
import app.shootbox.domain.FieldError
import app.shootbox.domain.ShareRole
import app.shootbox.domain.ShootId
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
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.util.UUID

@Serializable
data class MemberDto(
    val id: String,
    val role: String,
    val displayName: String,
    val kind: String,
    val isGuest: Boolean,
    val isYou: Boolean,
    val hasAccount: Boolean,
    val email: String? = null,
    val invitedAt: String? = null,
    val expiresAt: String? = null,
    val linkLabel: String? = null,
)

private fun MemberView.toDto() =
    MemberDto(
        id,
        role.name.lowercase(),
        displayName,
        kind.name.lowercase(),
        kind == MemberKind.GUEST,
        isYou,
        hasAccount,
        email,
        invitedAt?.toString(),
        expiresAt?.toString(),
        linkLabel,
    )

@Serializable
data class InviteResultDto(
    val member: MemberDto,
    val emailSent: Boolean,
    val acceptUrl: String? = null,
)

@Serializable
data class InvitationInfoDto(
    val shootName: String,
    val role: String,
    val email: String,
    val accountExists: Boolean,
    val studioName: String? = null,
    val invitedBy: String? = null,
    val message: String? = null,
)

private fun InvitationDetails.toDto() =
    InvitationInfoDto(shootName, role.name.lowercase(), email, accountExists, studioName, invitedBy, message)

@Serializable
data class InvitationAcceptedDto(
    val user: UserDto,
    val shootId: String,
    val shareUrl: String? = null,
)

private fun shootIdOr404(raw: String?) =
    runCatching { UUID.fromString(raw) }.getOrNull()?.let { ShootId(it.toString()) }
        ?: throw app.shootbox.application.AppException(
            app.shootbox.application.FailureKind.NOT_FOUND,
            "shoot.not_found",
        )

fun Route.memberRoutes(
    authn: Authn,
    members: MembershipService,
    invitations: InvitationService,
    settings: HttpSettings,
) {
    get("/shoots/{shootId}/members") {
        val list = members.list(authn.principal(call), shootIdOr404(call.parameters["shootId"]))
        call.response.header("Cache-Control", "no-store")
        call.respond(mapOf("items" to list.map { it.toDto() }))
    }
    post("/shoots/{shootId}/members") {
        val p = authn.principal(call)
        val input = parseInvite(call.receive<JsonObject>())
        val base = call.baseUrl(settings)
        val out = members.invite(p, shootIdOr404(call.parameters["shootId"]), input, "$base/invite/")
        call.response.header("Cache-Control", "no-store")
        call.respond(
            HttpStatusCode.Created,
            InviteResultDto(out.member.toDto(), out.emailSent, out.token?.let { "$base/invite/$it" }),
        )
    }
    patch("/shoots/{shootId}/members/{memberId}") {
        val p = authn.principal(call)
        val role = parseRole(call.receive<JsonObject>()["role"])
        val updated =
            members.update(
                p,
                shootIdOr404(call.parameters["shootId"]),
                call.parameters["memberId"].orEmpty(),
                role,
            )
        call.respond(updated.toDto())
    }
    delete("/shoots/{shootId}/members/{memberId}") {
        val p = authn.principal(call)
        members.remove(p, shootIdOr404(call.parameters["shootId"]), call.parameters["memberId"].orEmpty())
        call.respond(HttpStatusCode.NoContent)
    }
    invitationRoutes(authn, invitations, settings)
}

private fun Route.invitationRoutes(
    authn: Authn,
    members: InvitationService,
    settings: HttpSettings,
) {
    get("/invitations/{token}") {
        val details = members.details(call.invitationToken(), call.remoteAddress(settings))
        call.response.header("Cache-Control", "no-store")
        call.respond(details.toDto())
    }
    post("/invitations/{token}/accept") {
        val body = runCatching { call.receive<JsonObject>() }.getOrNull()
        val text = { name: String -> (body?.get(name) as? JsonPrimitive)?.takeIf { it.isString }?.content }
        val done =
            members.accept(
                call.invitationToken(),
                call.remoteAddress(settings),
                authn.optionalSession(call),
                text("displayName"),
                text("password"),
            )
        done.login?.let { call.response.cookies.append(sessionCookie(it.token, settings)) }
        call.response.header("Cache-Control", "no-store")
        call.respond(
            InvitationAcceptedDto(
                done.user.toDto(),
                done.shootId.value,
                done.clientLinkToken?.let { "${call.baseUrl(settings)}/s/$it" },
            ),
        )
    }
}

private fun ApplicationCall.invitationToken() = parameters["token"].orEmpty().take(MAX_TOKEN)

private const val MAX_TOKEN = 128

private fun parseRole(el: kotlinx.serialization.json.JsonElement?): ShareRole? =
    when ((el as? JsonPrimitive)?.takeIf { it.isString }?.content) {
        "collaborator" -> ShareRole.COLLABORATOR
        "client" -> ShareRole.CLIENT
        else -> null
    }

private fun parseInvite(body: JsonObject): InviteInput {
    val errors = mutableListOf<FieldError>()

    fun text(name: String): String? =
        when (val el = body[name]) {
            null, JsonNull -> null
            is JsonPrimitive ->
                el.takeIf { it.isString }?.content
                    ?: null.also { errors += FieldError(name, "member.$name.invalid") }
            else -> null.also { errors += FieldError(name, "member.$name.invalid") }
        }
    val input = InviteInput(text("email"), parseRole(body["role"]), text("message"), text("guestId"))
    if (errors.isNotEmpty()) throw ValidationException(errors)
    return input
}
