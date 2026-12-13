// SPDX-License-Identifier: AGPL-3.0-only
package app.shootbox.adapters.inbound.http

import app.shootbox.application.TeamChange
import app.shootbox.application.TeamInvitationDetails
import app.shootbox.application.TeamInvitationService
import app.shootbox.application.TeamMemberView
import app.shootbox.application.TeamService
import app.shootbox.domain.FieldError
import app.shootbox.domain.Role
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
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull

@Serializable
data class TeamMemberDto(
    val id: String,
    val displayName: String,
    val email: String,
    val role: String,
    val status: String,
    val isYou: Boolean,
    val createdAt: String,
    val expiresAt: String? = null,
)

private fun TeamMemberView.toDto() =
    TeamMemberDto(
        id,
        displayName,
        email,
        role.name.lowercase(),
        status.name.lowercase(),
        isYou,
        createdAt.toString(),
        expiresAt?.toString(),
    )

@Serializable
data class TeamInviteResultDto(
    val member: TeamMemberDto,
    val emailSent: Boolean,
    val acceptUrl: String? = null,
)

@Serializable
data class TeamInvitationInfoDto(
    val role: String,
    val email: String,
    val studioName: String? = null,
    val invitedBy: String? = null,
)

private fun TeamInvitationDetails.toDto() = TeamInvitationInfoDto(role.name.lowercase(), email, studioName, invitedBy)

private fun roleOf(el: kotlinx.serialization.json.JsonElement?): Role? =
    when ((el as? JsonPrimitive)?.takeIf { it.isString }?.content) {
        "admin" -> Role.ADMIN
        "collaborator" -> Role.COLLABORATOR
        else -> null
    }

fun Route.teamRoutes(
    authn: Authn,
    team: TeamService,
    invitations: TeamInvitationService,
    settings: HttpSettings,
) {
    get("/org/members") {
        val list = team.list(authn.principal(call))
        call.response.header("Cache-Control", "no-store")
        call.respond(mapOf("items" to list.map { it.toDto() }))
    }
    post("/org/members") {
        val p = authn.principal(call)
        val body = call.receive<JsonObject>()
        val email = (body["email"] as? JsonPrimitive)?.takeIf { it.isString }?.content
        val base = call.baseUrl(settings)
        val out = team.invite(p, email, roleOf(body["role"]), "$base/join/")
        call.response.header("Cache-Control", "no-store")
        call.respond(
            HttpStatusCode.Created,
            TeamInviteResultDto(out.member.toDto(), out.emailSent, out.token?.let { "$base/join/$it" }),
        )
    }
    patch("/org/members/{memberId}") {
        val p = authn.principal(call)
        call.respond(
            team.update(p, call.parameters["memberId"].orEmpty(), parseChange(call.receive<JsonObject>())).toDto(),
        )
    }
    delete("/org/members/{memberId}") {
        team.withdraw(authn.principal(call), call.parameters["memberId"].orEmpty())
        call.respond(HttpStatusCode.NoContent)
    }
    get("/team-invitations/{token}") {
        call.response.header("Cache-Control", "no-store")
        call.respond(invitations.details(call.teamToken(), call.remoteAddress(settings)).toDto())
    }
    post("/team-invitations/{token}/accept") {
        val body = call.receive<JsonObject>()
        val text = { name: String -> (body[name] as? JsonPrimitive)?.takeIf { it.isString }?.content }
        val (user, login) =
            invitations.accept(call.teamToken(), call.remoteAddress(settings), text("displayName"), text("password"))
        call.response.cookies.append(sessionCookie(login.token, settings))
        call.response.header("Cache-Control", "no-store")
        call.respond(user.toDto())
    }
}

private fun ApplicationCall.teamToken() = parameters["token"].orEmpty().take(MAX_TOKEN)

private const val MAX_TOKEN = 128

private fun parseChange(body: JsonObject): TeamChange {
    val errors = mutableListOf<FieldError>()
    val role =
        body["role"]?.let { el -> roleOf(el) ?: null.also { errors += FieldError("role", "team.role.invalid") } }
    val disabled =
        body["disabled"]?.let { el ->
            (el as? JsonPrimitive)?.takeIf { !it.isString }?.booleanOrNull
                ?: null.also { errors += FieldError("disabled", "team.disabled.invalid") }
        }
    if (errors.isNotEmpty()) throw ValidationException(errors)
    return TeamChange(role, disabled)
}
