// SPDX-License-Identifier: AGPL-3.0-only
package app.shootbox.adapters.inbound.http

import app.shootbox.application.AppException
import app.shootbox.application.FailureKind
import app.shootbox.domain.ValidationException
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.Application
import io.ktor.server.application.ApplicationCall
import io.ktor.server.application.install
import io.ktor.server.plugins.BadRequestException
import io.ktor.server.plugins.statuspages.StatusPages
import io.ktor.server.response.respondText
import kotlinx.serialization.SerializationException
import kotlinx.serialization.encodeToString
import org.slf4j.LoggerFactory

private val log = LoggerFactory.getLogger("app.shootbox.http")

val problemContentType: ContentType = ContentType.parse("application/problem+json")

suspend fun ApplicationCall.respondProblem(
    status: HttpStatusCode,
    title: String,
    code: String,
    errors: List<FieldErrorDto>? = null,
) {
    val body = ProblemDto(title = title, status = status.value, code = code, errors = errors)
    respondText(apiJson.encodeToString(body), problemContentType, status)
}

private fun FailureKind.status() =
    when (this) {
        FailureKind.UNAUTHORIZED -> HttpStatusCode.Unauthorized
        FailureKind.FORBIDDEN -> HttpStatusCode.Forbidden
        FailureKind.NOT_FOUND -> HttpStatusCode.NotFound
        FailureKind.CONFLICT -> HttpStatusCode.Conflict
        FailureKind.PAYLOAD_TOO_LARGE -> HttpStatusCode.PayloadTooLarge
        FailureKind.UNSUPPORTED_MEDIA -> HttpStatusCode.UnsupportedMediaType
        FailureKind.TOO_MANY_REQUESTS -> HttpStatusCode.TooManyRequests
        FailureKind.GONE -> HttpStatusCode.Gone
    }

/** Maps every failure to RFC 9457 problem+json with a stable message code. Internal details are only logged. */
fun Application.installErrorHandling() {
    install(StatusPages) {
        exception<AppException> { call, e ->
            val status = e.kind.status()
            call.respondProblem(status, status.description, e.code)
        }
        exception<ValidationException> { call, e ->
            call.respondProblem(
                HttpStatusCode.UnprocessableEntity,
                "Validation failed",
                "request.validation_failed",
                e.errors.map { FieldErrorDto(it.field, it.code) },
            )
        }
        exception<BadRequestException> { call, _ ->
            call.respondProblem(HttpStatusCode.BadRequest, "Bad request", "request.invalid")
        }
        exception<SerializationException> { call, _ ->
            call.respondProblem(HttpStatusCode.BadRequest, "Bad request", "request.invalid")
        }
        exception<Throwable> { call, e ->
            log.error("Unhandled error on {} {}", call.request.local.method.value, call.request.local.uri, e)
            call.respondProblem(HttpStatusCode.InternalServerError, "Internal error", "server.error")
        }
        status(HttpStatusCode.NotFound) { call, _ ->
            call.respondProblem(HttpStatusCode.NotFound, "Not found", "route.not_found")
        }
        status(HttpStatusCode.MethodNotAllowed) { call, _ ->
            call.respondProblem(HttpStatusCode.MethodNotAllowed, "Method not allowed", "route.method_not_allowed")
        }
    }
}
