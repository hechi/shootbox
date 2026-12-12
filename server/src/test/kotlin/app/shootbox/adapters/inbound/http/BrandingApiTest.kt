// SPDX-License-Identifier: AGPL-3.0-only
package app.shootbox.adapters.inbound.http

import io.kotest.matchers.shouldBe
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpMethod
import kotlinx.serialization.json.jsonArray
import org.junit.jupiter.api.Test

class BrandingApiTest {
    private val get = HttpMethod.Get
    private val put = HttpMethod.Put
    private val post = HttpMethod.Post
    private val patch = HttpMethod.Patch

    private suspend fun Api.newLink(
        t: String,
        body: String = """{"role":"client"}""",
    ): String {
        val shoot = newShoot(t, "Summer")
        return parse(
            call(post, "/shoots/$shoot/shares", body, cookie = t).bodyAsText(),
        ).str("url")!!.substringAfter("/s/")
    }

    @Test
    fun `an organization that saved nothing has the default look and its own name`() =
        apiTest {
            val r = call(get, "/org/branding", cookie = token("han"))
            r.status.value shouldBe 200
            conforms("/org/branding", "get", r, "Branding")
            r.headers["Cache-Control"] shouldBe "no-store"
            parse(r.bodyAsText()).let {
                it.str("theme") shouldBe "dark"
                it.str("studioName") shouldBe "Rebel Photo"
                it.str("accentColor") shouldBe null
                it.str("proofingCanvasBrightness") shouldBe "50"
                it.str("showColorProfile") shouldBe "true"
                it.str("softProof") shouldBe "false"
                it.str("clientsMayChangeTheme") shouldBe "false"
            }
        }

    @Test
    fun `the fields that are sent change and the others stay, and null takes the accent and the name back`() =
        apiTest {
            val t = token("han")
            val r =
                call(
                    put,
                    "/org/branding",
                    """{"theme":"light-gray","accentColor":"#abcdef","studioName":"  Solo Studio ","proofingCanvasBrightness":56}""",
                    cookie = t,
                )
            r.status.value shouldBe 200
            conforms("/org/branding", "put", r, "Branding")
            parse(r.bodyAsText()).let {
                it.str("theme") shouldBe "light-gray"
                it.str("accentColor") shouldBe "#ABCDEF"
                it.str("studioName") shouldBe "Solo Studio"
            }
            // only the ICC toggle: the rest stays
            call(put, "/org/branding", """{"showColorProfile":false}""", cookie = t).status.value shouldBe 200
            parse(call(get, "/org/branding", cookie = t).bodyAsText()).let {
                it.str("theme") shouldBe "light-gray"
                it.str("accentColor") shouldBe "#ABCDEF"
                it.str("proofingCanvasBrightness") shouldBe "56"
                it.str("showColorProfile") shouldBe "false"
            }
            call(put, "/org/branding", """{"accentColor":null,"studioName":null}""", cookie = t)
            parse(call(get, "/org/branding", cookie = t).bodyAsText()).let {
                it.str("accentColor") shouldBe null
                it.str("studioName") shouldBe "Rebel Photo"
            }
            // the other organization is not touched
            parse(call(get, "/org/branding", cookie = token("lando")).bodyAsText()).str("theme") shouldBe "dark"
        }

    @Test
    fun `wrong values are refused with the field named, and nothing is saved`() =
        apiTest {
            val t = token("han")

            suspend fun refused(body: String): List<String> {
                val r = call(put, "/org/branding", body, cookie = t)
                r.status.value shouldBe 422
                return parse(r.bodyAsText()).field("errors").jsonArray.map { it.str("code")!! }
            }
            refused("""{"accentColor":"yellow"}""") shouldBe listOf("branding.accent.invalid")
            refused("""{"accentColor":"#FFF"}""") shouldBe listOf("branding.accent.invalid")
            refused("""{"proofingCanvasBrightness":101}""") shouldBe listOf("branding.brightness.range")
            refused("""{"proofingCanvasBrightness":-1}""") shouldBe listOf("branding.brightness.range")
            refused("""{"proofingCanvasBrightness":"bright"}""") shouldBe listOf("branding.brightness.range")
            refused("""{"theme":"neon"}""") shouldBe listOf("branding.theme.invalid")
            refused("""{"theme":5}""") shouldBe listOf("branding.theme.invalid")
            refused("""{"studioName":"${"x".repeat(81)}"}""") shouldBe listOf("branding.name.too_long")
            refused("""{"softProof":"yes"}""") shouldBe listOf("branding.softProof.invalid")
            refused("""{"theme":"light","accentColor":"nope"}""") shouldBe listOf("branding.accent.invalid")
            parse(call(get, "/org/branding", cookie = t).bodyAsText()).str("theme") shouldBe "dark"
        }

    @Test
    fun `the team reads, owners and admins change, and an API key cannot`() =
        apiTest {
            call(get, "/org/branding").status.value shouldBe 401
            call(get, "/org/branding", cookie = token("rey")).status.value shouldBe 200
            call(get, "/org/branding", cookie = token("leia")).status.value shouldBe 403
            call(put, "/org/branding", """{"theme":"light"}""", cookie = token("rey")).status.value shouldBe 403
            call(put, "/org/branding", """{"theme":"light"}""", cookie = token("leia")).status.value shouldBe 403
            call(put, "/org/branding", """{"theme":"light"}""").status.value shouldBe 401
            val key =
                parse(
                    call(
                        post,
                        "/api-keys",
                        """{"name":"k","scopes":["read","write"]}""",
                        cookie = token("han"),
                    ).bodyAsText(),
                ).str("secret")!!
            call(get, "/org/branding", bearer = key).status.value shouldBe 200
            call(put, "/org/branding", """{"theme":"light"}""", bearer = key).status.value shouldBe 403
            parse(call(get, "/org/branding", cookie = token("han")).bodyAsText()).str("theme") shouldBe "dark"
        }

    @Test
    fun `a change is audited with the fields, and no change writes nothing`() =
        apiTest {
            val t = token("han")
            call(put, "/org/branding", """{"theme":"maritime","softProof":true}""", cookie = t)
            call(put, "/org/branding", """{"theme":"maritime"}""", cookie = t)
            val rows =
                harness.persistence.dataSource.connection.use { c ->
                    c
                        .createStatement()
                        .executeQuery(
                            "SELECT actor, data FROM audit_log WHERE action = 'branding.changed'",
                        ).use { rs ->
                            generateSequence { if (rs.next()) rs.getString(1) to rs.getString(2) else null }.toList()
                        }
                }
            rows.size shouldBe 1
            rows[0].first shouldBe "Han Solo"
            rows[0].second.replace(" ", "") shouldBe """{"fields":"theme,softProof"}"""
        }

    @Test
    fun `a link shows the look of the organization, with the accent of the theme when none was chosen`() =
        apiTest {
            val t = token("han")
            val token = newLink(t)
            // before anything is saved: dark, yellow, the name of the organization
            parse(call(get, "/share/$token").bodyAsText()).let {
                it.str("theme") shouldBe "dark"
                it.str("accentColor") shouldBe "#FFD84D"
                it.str("studioName") shouldBe "Rebel Photo"
            }
            call(
                put,
                "/org/branding",
                """{"theme":"maritime","studioName":"Solo Studio","proofingCanvasBrightness":70}""",
                cookie = t,
            )
            val pub = call(get, "/share/$token")
            conforms("/share/{token}", "get", pub, "SharePublic")
            parse(pub.bodyAsText()).let {
                it.str("theme") shouldBe "maritime"
                it.str("accentColor") shouldBe "#4DB8FF"
                it.str("studioName") shouldBe "Solo Studio"
            }
            // a chosen accent wins over the theme's own
            call(put, "/org/branding", """{"accentColor":"#e5483b"}""", cookie = t)
            parse(call(get, "/share/$token").bodyAsText()).str("accentColor") shouldBe "#E5483B"
            // a guest asks who they are and gets the look too
            val session =
                parse(
                    call(post, "/share/$token/session", """{"displayName":"Leia O."}""").bodyAsText(),
                ).str("sessionToken")!!
            val me = call(get, "/share/$token/me", headers = mapOf("X-Share-Session" to session))
            conforms("/share/{token}/me", "get", me, "ShareGuest")
            parse(me.bodyAsText()).let {
                it.str("studioName") shouldBe "Solo Studio"
                it.str("branding", "theme") shouldBe "maritime"
                it.str("branding", "accentColor") shouldBe "#E5483B"
                it.str("branding", "proofingCanvasBrightness") shouldBe "70"
                it.str("branding", "showColorProfile") shouldBe "true"
            }
        }

    @Test
    fun `a link with your branding off has the default look and the name of the organization`() =
        apiTest {
            val t = token("han")
            call(
                put,
                "/org/branding",
                """{"theme":"light","accentColor":"#00ff00","studioName":"Solo Studio"}""",
                cookie = t,
            )
            val shoot = newShoot(t, "Plain")
            val link =
                parse(
                    call(
                        post,
                        "/shoots/$shoot/shares",
                        """{"role":"client","useBranding":false}""",
                        cookie = t,
                    ).bodyAsText(),
                )
            val token = link.str("url")!!.substringAfter("/s/")
            parse(call(get, "/share/$token").bodyAsText()).let {
                it.str("theme") shouldBe "dark"
                it.str("accentColor") shouldBe "#FFD84D"
                it.str("studioName") shouldBe "Rebel Photo"
            }
            // switching it on shows the branding at once
            call(patch, "/shares/${link.str("id")}", """{"useBranding":true}""", cookie = t)
            parse(call(get, "/share/$token").bodyAsText()).str("theme") shouldBe "light"
        }
}
