// SPDX-License-Identifier: AGPL-3.0-only
package app.shootbox.adapters.inbound.http

import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.contentType
import org.junit.jupiter.api.Test
import java.time.Duration

class AuthApiTest {
    @Test
    fun `login returns the user and sets a hardened session cookie`() =
        apiTest {
            val r = login("han")
            r.status.value shouldBe 200
            conforms("/auth/login", "post", r, "User")
            val user = parse(r.bodyAsText())
            user.str("displayName") shouldBe "Han Solo"
            user.str("role") shouldBe "owner"
            r.bodyAsText() shouldNotContain "password"
            val cookie = r.headers[HttpHeaders.SetCookie]!!
            cookie shouldContain "sb_session="
            cookie shouldContain "HttpOnly"
            cookie shouldContain "Secure"
            cookie shouldContain "SameSite=Lax"
            cookie shouldContain "Path=/"
            r.headers[HttpHeaders.CacheControl] shouldBe "no-store"
        }

    @Test
    fun `me needs a session and returns the user with one`() =
        apiTest {
            val anon = call(HttpMethod.Get, "/me")
            anon.status.value shouldBe 401
            conforms("/me", "get", anon, "Problem")
            parse(anon.bodyAsText()).str("code") shouldBe "auth.required"
            anon.contentType()?.withoutParameters() shouldBe ContentType.parse("application/problem+json")

            val t = token("rey")
            val me = call(HttpMethod.Get, "/me", cookie = t)
            me.status.value shouldBe 200
            conforms("/me", "get", me, "User")
            parse(me.bodyAsText()).str("role") shouldBe "collaborator"
        }

    @Test
    fun `a garbage cookie is unauthorized`() =
        apiTest {
            call(HttpMethod.Get, "/me", cookie = "not-a-token").status.value shouldBe 401
        }

    @Test
    fun `wrong password and unknown user return the same problem`() =
        apiTest {
            val a = login("han", "wrong password")
            val b = call(HttpMethod.Post, "/auth/login", """{"email":"ghost@rebels.example","password":"x"}""")
            a.status.value shouldBe 401
            b.status.value shouldBe 401
            conforms("/auth/login", "post", a, "Problem")
            parse(a.bodyAsText()).str("code") shouldBe "auth.invalid_credentials"
            parse(b.bodyAsText()).str("code") shouldBe "auth.invalid_credentials"
            a.headers[HttpHeaders.SetCookie] shouldBe null
        }

    @Test
    fun `missing fields are a 422 with field codes`() =
        apiTest {
            val r = call(HttpMethod.Post, "/auth/login", "{}")
            r.status.value shouldBe 422
            conforms("/auth/login", "post", r, "Problem")
            parse(r.bodyAsText()).str("code") shouldBe "request.validation_failed"
            r.bodyAsText() shouldContain "user.email.required"
            r.bodyAsText() shouldContain "user.password.required"
        }

    @Test
    fun `malformed json is a 400 problem`() =
        apiTest {
            val r = call(HttpMethod.Post, "/auth/login", "{not json")
            r.status.value shouldBe 400
            conforms("/auth/login", "post", r, "Problem")
            parse(r.bodyAsText()).str("code") shouldBe "request.invalid"
        }

    @Test
    fun `five wrong passwords lock the account for a while, even for the right password`() =
        apiTest {
            repeat(5) { login("han", "wrong $it").status.value shouldBe 401 }
            val locked = login("han")
            locked.status.value shouldBe 429
            conforms("/auth/login", "post", locked, "Problem")
            parse(locked.bodyAsText()).str("code") shouldBe "auth.too_many_attempts"
            harness.clock.advance(Duration.ofMinutes(16))
            login("han").status.value shouldBe 200
        }

    @Test
    fun `logout ends the session and clears the cookie`() =
        apiTest {
            val t = token("han")
            val out = call(HttpMethod.Post, "/auth/logout", cookie = t)
            out.status.value shouldBe 204
            conforms("/auth/logout", "post", out, null)
            out.headers[HttpHeaders.SetCookie]!! shouldContain "Max-Age=0"
            call(HttpMethod.Get, "/me", cookie = t).status.value shouldBe 401
        }

    @Test
    fun `logout without a session is still 204`() =
        apiTest {
            call(HttpMethod.Post, "/auth/logout").status.value shouldBe 204
        }

    @Test
    fun `sessions expire after 14 days`() =
        apiTest {
            val t = token("han")
            harness.clock.advance(Duration.ofDays(13))
            call(HttpMethod.Get, "/me", cookie = t).status.value shouldBe 200
            harness.clock.advance(Duration.ofDays(2))
            call(HttpMethod.Get, "/me", cookie = t).status.value shouldBe 401
        }

    @Test
    fun `a write from another origin is refused even with a valid cookie`() =
        apiTest {
            val t = token("han")
            val r =
                call(
                    HttpMethod.Post,
                    "/shoots",
                    """{"name":"x","mode":"collaboration"}""",
                    cookie = t,
                    headers =
                        mapOf(
                            "Origin" to "https://evil.example",
                        ),
                )
            r.status.value shouldBe 403
            parse(r.bodyAsText()).str("code") shouldBe "auth.cross_origin"
            // same origin is fine
            val ok =
                call(
                    HttpMethod.Post,
                    "/shoots",
                    """{"name":"x","mode":"collaboration"}""",
                    cookie = t,
                    headers =
                        mapOf(
                            "Origin" to "http://localhost",
                        ),
                )
            ok.status.value shouldBe 201
        }

    @Test
    fun `responses carry security headers and unknown routes are problem json`() =
        apiTest {
            val r = call(HttpMethod.Get, "/nope")
            r.status.value shouldBe 404
            parse(r.bodyAsText()).str("code") shouldBe "route.not_found"
            call(HttpMethod.Get, "/health").headers["X-Content-Type-Options"] shouldBe "nosniff"
        }
}
