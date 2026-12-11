// SPDX-License-Identifier: AGPL-3.0-only
package app.shootbox.application

/** Why a use case did not succeed. The HTTP adapter maps each kind to a status code. */
enum class FailureKind { UNAUTHORIZED, FORBIDDEN, NOT_FOUND, CONFLICT, TOO_MANY_REQUESTS }

class AppException(
    val kind: FailureKind,
    val code: String,
) : RuntimeException("$kind:$code")

fun unauthorized(code: String = "auth.required"): Nothing = throw AppException(FailureKind.UNAUTHORIZED, code)

fun forbidden(code: String = "auth.forbidden"): Nothing = throw AppException(FailureKind.FORBIDDEN, code)

fun notFound(code: String): Nothing = throw AppException(FailureKind.NOT_FOUND, code)

fun tooManyRequests(code: String): Nothing = throw AppException(FailureKind.TOO_MANY_REQUESTS, code)
