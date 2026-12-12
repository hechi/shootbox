// SPDX-License-Identifier: AGPL-3.0-only
package app.shootbox.adapters.inbound.http

import app.shootbox.application.ApiKeyService
import app.shootbox.application.AppException
import app.shootbox.application.AuthService
import app.shootbox.application.FailureKind
import app.shootbox.application.PageKey
import app.shootbox.application.Principal
import app.shootbox.application.ShootFilter
import app.shootbox.application.ShootService
import app.shootbox.domain.FieldError
import app.shootbox.domain.ShootId
import app.shootbox.domain.ValidationException
import io.ktor.http.HttpStatusCode
import io.ktor.server.request.receive
import io.ktor.server.response.header
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.delete
import io.ktor.server.routing.get
import io.ktor.server.routing.patch
import io.ktor.server.routing.post
import java.time.Instant
import java.util.Base64
import java.util.UUID

private fun invalid(
    field: String,
    code: String,
): Nothing = throw ValidationException(listOf(FieldError(field, code)))

private fun notFoundShoot(): Nothing = throw AppException(FailureKind.NOT_FOUND, "shoot.not_found")

/** Path ids that are not UUIDs cannot exist, so they are plain 404s. */
private fun shootIdParam(raw: String?): ShootId =
    runCatching { UUID.fromString(raw) }.getOrNull()?.let { ShootId(it.toString()) } ?: notFoundShoot()

private fun encodeCursor(k: PageKey) =
    Base64.getUrlEncoder().withoutPadding().encodeToString("${k.createdAt.toEpochMilli()}:${k.id}".toByteArray())

private fun decodeCursor(raw: String): PageKey {
    val bad = { invalid("cursor", "request.cursor.invalid") }
    val text = runCatching { String(Base64.getUrlDecoder().decode(raw)) }.getOrNull() ?: bad()
    val ms = text.substringBefore(':').toLongOrNull() ?: bad()
    val id = text.substringAfter(':', "").takeIf { it.isNotEmpty() } ?: bad()
    return PageKey(Instant.ofEpochMilli(ms), id)
}

fun Route.authRoutes(
    auth: AuthService,
    authn: Authn,
    settings: HttpSettings,
) {
    post("/auth/login") {
        val body = call.receive<LoginRequest>()
        val errors =
            buildList {
                if (body.email.isNullOrBlank()) add(FieldError("email", "user.email.required"))
                if (body.password.isNullOrEmpty()) add(FieldError("password", "user.password.required"))
            }
        if (errors.isNotEmpty()) throw ValidationException(errors)
        val result = auth.login(body.email!!, body.password!!, call.remoteAddress(settings))
        call.response.cookies.append(sessionCookie(result.token, settings))
        call.response.header("Cache-Control", "no-store")
        call.respond(result.user.toDto())
    }
    post("/auth/logout") {
        call.sessionToken()?.let(auth::logout)
        call.response.cookies.append(expiredSessionCookie(settings))
        call.respond(HttpStatusCode.NoContent)
    }
    get("/me") {
        call.respond(authn.principal(call).user.toDto())
    }
}

fun Route.shootRoutes(
    authn: Authn,
    shoots: ShootService,
) {
    fun io.ktor.server.application.ApplicationCall.principal(): Principal = authn.principal(this)

    get("/shoots") {
        val p = call.principal()
        val q = call.request.queryParameters
        val limit =
            q["limit"]?.let {
                it.toIntOrNull()?.takeIf { n -> n in 1..ShootService.MAX_LIMIT }
                    ?: invalid("limit", "request.limit.invalid")
            }
        val filter =
            ShootFilter(
                query = q["q"]?.take(200),
                mode = q["mode"]?.let(::parseMode),
                status = q["status"]?.let(::parseStatus),
                needsReview = q.boolParam("needsReview"),
            )
        val cursor = q["cursor"]?.let(::decodeCursor)
        val page = shoots.list(p, filter, cursor, limit ?: DEFAULT_LIMIT)
        val counts = if (cursor == null) shoots.counts(p).toDto() else null
        call.respond(ShootPageDto(page.items.map { it.toDto() }, page.next?.let(::encodeCursor), counts))
    }
    post("/shoots") {
        val p = call.principal()
        val created = shoots.create(p, call.receive<ShootCreateRequest>().toCommand())
        call.respond(HttpStatusCode.Created, created.toDto())
    }
    get("/shoots/{shootId}") {
        val p = call.principal()
        call.respond(shoots.get(p, shootIdParam(call.parameters["shootId"])).toDto())
    }
    patch("/shoots/{shootId}") {
        val p = call.principal()
        val id = shootIdParam(call.parameters["shootId"])
        call.respond(shoots.update(p, id, call.receive<ShootUpdateRequest>().toCommand()).toDto())
    }
    delete("/shoots/{shootId}") {
        val p = call.principal()
        val id = shootIdParam(call.parameters["shootId"])
        val purge =
            when (call.request.queryParameters["purge"]) {
                null, "false" -> false
                "true" -> true
                else -> invalid("purge", "request.purge.invalid")
            }
        shoots.archive(p, id, purge)
        call.respond(HttpStatusCode.NoContent)
    }
}

private const val DEFAULT_LIMIT = 50

private fun apiKeyIdParam(raw: String?): String =
    runCatching { UUID.fromString(raw) }.getOrNull()?.toString()
        ?: throw AppException(FailureKind.NOT_FOUND, "apikey.not_found")

fun Route.apiKeyRoutes(
    authn: Authn,
    keys: ApiKeyService,
) {
    get("/api-keys") {
        val p = authn.session(call)
        call.respond(ApiKeyListDto(keys.list(p).map { it.toDto() }))
    }
    post("/api-keys") {
        val p = authn.session(call)
        val created = keys.create(p, call.receive<ApiKeyCreateRequest>().toCommand())
        call.response.header("Cache-Control", "no-store")
        call.respond(HttpStatusCode.Created, created.toDto())
    }
    delete("/api-keys/{apiKeyId}") {
        val p = authn.session(call)
        keys.revoke(p, apiKeyIdParam(call.parameters["apiKeyId"]))
        call.respond(HttpStatusCode.NoContent)
    }
}
