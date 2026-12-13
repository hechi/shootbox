// SPDX-License-Identifier: AGPL-3.0-only
package app.shootbox.adapters.inbound.http

import app.shootbox.application.Actor
import app.shootbox.application.ApiKeyService
import app.shootbox.application.AuthService
import app.shootbox.application.GuestPrincipal
import app.shootbox.application.GuestService
import app.shootbox.application.Principal
import app.shootbox.application.forbidden
import app.shootbox.application.unauthorized
import app.shootbox.domain.ApiScope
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
    /** The public address, for example `https://pics.example.com`. Used in signed links. */
    val publicUrl: String? = null,
    val sessionMaxAgeSeconds: Int = SESSION_SECONDS,
)

const val SHARE_SESSION_HEADER = "X-Share-Session"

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

/**
 * Resolves the caller from a bearer API key or the session cookie, and checks the key's scope.
 * A bearer header always wins over a cookie.
 */
class Authn(
    private val auth: AuthService,
    private val keys: ApiKeyService,
    private val guests: GuestService,
) {
    /**
     * For routes that guests may call too. A guest sends `X-Share-Session`. A bearer key wins over it, and it wins
     * over the cookie. Routes that call [principal] never accept a guest.
     */
    fun actor(
        call: ApplicationCall,
        needs: Set<ApiScope>? = null,
    ): Actor {
        val token =
            call.request
                .header(SHARE_SESSION_HEADER)
                ?.trim()
                ?.takeIf { it.isNotEmpty() }
        if (token != null && call.bearer() == null) {
            return Actor.Guest(guests.authenticate(token) ?: unauthorized("share.session_invalid"))
        }
        return Actor.Staff(principal(call, needs))
    }

    /** The signed-in account of the browser, if there is one. A bearer key does not count. */
    fun optionalSession(call: ApplicationCall): Principal? = call.sessionToken()?.let(auth::authenticate)

    /** A guest of a link, from `X-Share-Session`. */
    fun guest(call: ApplicationCall): GuestPrincipal {
        val token =
            call.request
                .header(SHARE_SESSION_HEADER)
                ?.trim()
                ?.takeIf { it.isNotEmpty() }
        return token?.let(guests::authenticate) ?: unauthorized("share.session_invalid")
    }

    fun principal(
        call: ApplicationCall,
        needs: Set<ApiScope>? = null,
    ): Principal {
        val bearer = call.bearer()
        val p =
            if (bearer != null) {
                keys.authenticate(bearer) ?: unauthorized("auth.invalid_key")
            } else {
                call.sessionToken()?.let(auth::authenticate) ?: unauthorized()
            }
        p.scopes?.let { granted ->
            val allowed = needs ?: if (call.request.local.method in safeMethods) READ_OK else setOf(ApiScope.WRITE)
            if (granted.none { it in allowed }) forbidden("auth.scope_missing")
        }
        return p
    }

    /** For actions that only a signed-in browser may do, such as managing API keys. */
    fun session(call: ApplicationCall): Principal {
        if (call.bearer() != null) forbidden("auth.session_required")
        return principal(call)
    }

    private fun ApplicationCall.bearer(): String? =
        request
            .header(HttpHeaders.Authorization)
            ?.takeIf { it.startsWith("Bearer ", ignoreCase = true) }
            ?.substring("Bearer ".length)
            ?.trim()
            ?.takeIf { it.isNotEmpty() }

    private companion object {
        val READ_OK = setOf(ApiScope.READ, ApiScope.WRITE)
    }
}
