// SPDX-License-Identifier: AGPL-3.0-only
package app.shootbox.adapters.inbound.http

import app.shootbox.application.AuthService
import app.shootbox.application.Principal
import app.shootbox.application.unauthorized
import io.ktor.http.Cookie
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.server.application.ApplicationCall
import io.ktor.server.plugins.origin
import io.ktor.server.request.header

const val SESSION_COOKIE = "sb_session"

private const val SESSION_SECONDS = 14 * 24 * 3600

data class HttpSettings(
    /** Send the session cookie only over HTTPS. Browsers still accept it on http://localhost. */
    val cookieSecure: Boolean = true,
    /** Trust `X-Forwarded-For` for the client address. Only enable behind a reverse proxy you control. */
    val trustProxy: Boolean = false,
    val sessionMaxAgeSeconds: Int = SESSION_SECONDS,
)

private val safeMethods = setOf(HttpMethod.Get, HttpMethod.Head, HttpMethod.Options)

fun ApplicationCall.sessionToken(): String? = request.cookies[SESSION_COOKIE]?.takeIf { it.isNotBlank() }

fun ApplicationCall.remoteAddress(settings: HttpSettings): String {
    if (settings.trustProxy) {
        request
            .header("X-Forwarded-For")
            ?.substringBefore(',')
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?.let { return it }
    }
    return request.origin.remoteAddress
}

fun sessionCookie(
    token: String,
    settings: HttpSettings,
) = Cookie(
    name = SESSION_COOKIE,
    value = token,
    maxAge = settings.sessionMaxAgeSeconds,
    path = "/",
    secure = settings.cookieSecure,
    httpOnly = true,
    extensions = mapOf("SameSite" to "Lax"),
)

fun expiredSessionCookie(settings: HttpSettings) =
    Cookie(
        name = SESSION_COOKIE,
        value = "",
        maxAge = 0,
        path = "/",
        secure = settings.cookieSecure,
        httpOnly = true,
        extensions = mapOf("SameSite" to "Lax"),
    )

/**
 * Cookie sessions are protected twice: SameSite=Lax keeps the cookie off cross-site POSTs, and a state-changing
 * request whose Origin does not match the Host is refused here.
 */
fun ApplicationCall.isCrossOriginWrite(): Boolean {
    if (request.local.method in safeMethods) return false
    val origin = request.header(HttpHeaders.Origin) ?: return false
    val host = request.header(HttpHeaders.Host) ?: request.local.serverHost
    val originHost = origin.substringAfter("://", "").substringBefore('/')
    return withoutDefaultPort(originHost) != withoutDefaultPort(host)
}

private fun withoutDefaultPort(host: String) = host.removeSuffix(":80").removeSuffix(":443")

/** Resolves the caller or fails with 401. */
fun ApplicationCall.requirePrincipal(auth: AuthService): Principal {
    val token = sessionToken() ?: unauthorized()
    return auth.authenticate(token) ?: unauthorized()
}
