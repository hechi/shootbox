// SPDX-License-Identifier: AGPL-3.0-only
package app.shootbox.adapters.inbound.http

import io.kotest.matchers.shouldBe
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpMethod
import kotlinx.serialization.json.jsonArray
import org.junit.jupiter.api.Test

class UserAppearanceApiTest {
    private val get = HttpMethod.Get
    private val put = HttpMethod.Put
    private val post = HttpMethod.Post

    @Test
    fun `a user who saved nothing has the default look`() =
        apiTest {
            val r = call(get, "/me/appearance", cookie = token("han"))
            r.status.value shouldBe 200
            conforms("/me/appearance", "get", r, "UserAppearance")
            r.headers["Cache-Control"] shouldBe "no-store"
            parse(r.bodyAsText()).let {
                it.str("theme") shouldBe "dark"
                it.str("accentColor") shouldBe null
            }
        }

    @Test
    fun `the fields that are sent change and the others stay, and null takes the accent back`() =
        apiTest {
            val t = token("han")
            val r = call(put, "/me/appearance", """{"theme":"maritime","accentColor":"#abcdef"}""", cookie = t)
            r.status.value shouldBe 200
            conforms("/me/appearance", "put", r, "UserAppearance")
            parse(r.bodyAsText()).let {
                it.str("theme") shouldBe "maritime"
                it.str("accentColor") shouldBe "#ABCDEF"
            }
            // only the theme: the accent stays
            call(put, "/me/appearance", """{"theme":"light"}""", cookie = t).status.value shouldBe 200
            parse(call(get, "/me/appearance", cookie = t).bodyAsText()).let {
                it.str("theme") shouldBe "light"
                it.str("accentColor") shouldBe "#ABCDEF"
            }
            call(put, "/me/appearance", """{"accentColor":null}""", cookie = t)
            parse(call(get, "/me/appearance", cookie = t).bodyAsText()).str("accentColor") shouldBe null
        }

    @Test
    fun `the look is the user's own, and the look of the galleries for clients is not touched`() =
        apiTest {
            val han = token("han")
            val rey = token("rey")
            call(put, "/me/appearance", """{"theme":"light-gray","accentColor":"#112233"}""", cookie = han)
            // a colleague in the same organization still has the default
            parse(call(get, "/me/appearance", cookie = rey).bodyAsText()).str("theme") shouldBe "dark"
            // and what clients see is the branding of the organization
            parse(call(get, "/org/branding", cookie = han).bodyAsText()).let {
                it.str("theme") shouldBe "dark"
                it.str("accentColor") shouldBe null
            }
            // any member of the team, not only an owner, changes their own
            call(put, "/me/appearance", """{"theme":"maritime"}""", cookie = rey).status.value shouldBe 200
            parse(call(get, "/me/appearance", cookie = han).bodyAsText()).str("theme") shouldBe "light-gray"
        }

    @Test
    fun `wrong values are refused with the field named, and nothing is saved`() =
        apiTest {
            val t = token("han")

            suspend fun bad(
                body: String,
                field: String,
                code: String,
            ) {
                val r = call(put, "/me/appearance", body, cookie = t)
                r.status.value shouldBe 422
                conforms("/me/appearance", "put", r, "Problem")
                parse(r.bodyAsText()).field("errors").jsonArray.map { it.str("field") to it.str("code") } shouldBe
                    listOf(field to code)
            }
            bad("""{"theme":"neon"}""", "theme", "appearance.theme.invalid")
            bad("""{"theme":3}""", "theme", "appearance.theme.invalid")
            bad("""{"accentColor":"yellow"}""", "accentColor", "appearance.accent.invalid")
            bad("""{"accentColor":12}""", "accentColor", "appearance.accent.invalid")
            parse(call(get, "/me/appearance", cookie = t).bodyAsText()).str("theme") shouldBe "dark"
        }

    @Test
    fun `a visitor without a session is refused and an API key has no look`() =
        apiTest {
            call(get, "/me/appearance").status.value shouldBe 401
            call(put, "/me/appearance", """{"theme":"light"}""").status.value shouldBe 401
            val r = call(post, "/api-keys", """{"name":"cli","scopes":["read","write"]}""", cookie = token("han"))
            val key = parse(r.bodyAsText()).str("secret")!!
            listOf(
                call(get, "/me/appearance", bearer = key),
                call(put, "/me/appearance", """{"theme":"light"}""", bearer = key),
            ).forEach {
                it.status.value shouldBe 403
                parse(it.bodyAsText()).str("code") shouldBe "auth.session_required"
            }
        }

    @Test
    fun `a change is audited with the fields, and no change writes nothing`() =
        apiTest {
            val t = token("han")
            call(put, "/me/appearance", """{"theme":"maritime","accentColor":"#112233"}""", cookie = t)
            call(put, "/me/appearance", """{"theme":"maritime"}""", cookie = t)
            val rows =
                harness.persistence.dataSource.connection.use { c ->
                    c
                        .createStatement()
                        .executeQuery(
                            "SELECT actor, data FROM audit_log WHERE action = 'profile.appearance_changed'",
                        ).use { rs ->
                            generateSequence { if (rs.next()) rs.getString(1) to rs.getString(2) else null }.toList()
                        }
                }
            rows.size shouldBe 1
            rows[0].first shouldBe "Han Solo"
            rows[0].second.replace(" ", "") shouldBe """{"fields":"theme,accentColor"}"""
        }
}
