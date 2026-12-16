// SPDX-License-Identifier: AGPL-3.0-only
package app.shootbox.adapters.inbound.http

import io.kotest.matchers.shouldBe
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpMethod
import kotlinx.serialization.json.jsonArray
import org.junit.jupiter.api.Test

class ShootLookApiTest {
    private val get = HttpMethod.Get
    private val put = HttpMethod.Put
    private val post = HttpMethod.Post
    private val patch = HttpMethod.Patch
    private val delete = HttpMethod.Delete

    private suspend fun Api.link(
        t: String,
        shoot: String,
        body: String = """{"role":"client"}""",
    ): String =
        parse(call(post, "/shoots/$shoot/shares", body, cookie = t).bodyAsText()).str("url")!!.substringAfter("/s/")

    @Test
    fun `a gallery that set nothing follows the studio and has its shoot name`() =
        apiTest {
            val t = token("han")
            val shoot = newShoot(t, "Summer")
            call(put, "/org/branding", """{"theme":"light","accentColor":"#00ff00"}""", cookie = t)
            val r = call(get, "/shoots/$shoot/look", cookie = t)
            r.status.value shouldBe 200
            conforms("/shoots/{shootId}/look", "get", r, "ShootLookView")
            r.headers["Cache-Control"] shouldBe "no-store"
            parse(r.bodyAsText()).let {
                it.str("shootName") shouldBe "Summer"
                it.str("look", "theme") shouldBe null
                it.str("look", "galleryTitle") shouldBe null
                it.str("studio", "theme") shouldBe "light"
                it.str("studio", "accentColor") shouldBe "#00FF00"
                it.str("studio", "studioName") shouldBe "Rebel Photo"
            }
        }

    @Test
    fun `the fields that are sent change, the others stay, and null takes a field back`() =
        apiTest {
            val t = token("han")
            val shoot = newShoot(t, "Summer")
            val r =
                call(
                    put,
                    "/shoots/$shoot/look",
                    """{"galleryTitle":"  The Millers  ","theme":"maritime","accentColor":"#abcdef",""" +
                        """"proofingCanvasBrightness":70}""",
                    cookie = t,
                )
            r.status.value shouldBe 200
            conforms("/shoots/{shootId}/look", "put", r, "ShootLookView")
            parse(r.bodyAsText()).let {
                it.str("look", "galleryTitle") shouldBe "The Millers"
                it.str("look", "theme") shouldBe "maritime"
                it.str("look", "accentColor") shouldBe "#ABCDEF"
                it.str("look", "proofingCanvasBrightness") shouldBe "70"
            }
            call(put, "/shoots/$shoot/look", """{"showColorProfile":false}""", cookie = t).status.value shouldBe 200
            parse(call(get, "/shoots/$shoot/look", cookie = t).bodyAsText()).let {
                it.str("look", "theme") shouldBe "maritime"
                it.str("look", "showColorProfile") shouldBe "false"
            }
            call(put, "/shoots/$shoot/look", """{"theme":null,"galleryTitle":null}""", cookie = t)
            parse(call(get, "/shoots/$shoot/look", cookie = t).bodyAsText()).let {
                it.str("look", "theme") shouldBe null
                it.str("look", "galleryTitle") shouldBe null
                it.str("look", "accentColor") shouldBe "#ABCDEF"
            }
        }

    @Test
    fun `a value equal to the studio's is stored as not set, so it keeps following`() =
        apiTest {
            val t = token("han")
            val shoot = newShoot(t, "Summer")
            call(put, "/org/branding", """{"theme":"dark","studioName":"Solo Studio"}""", cookie = t)
            call(
                put,
                "/shoots/$shoot/look",
                """{"theme":"dark","studioName":"Solo Studio","galleryTitle":"Summer","showColorProfile":true}""",
                cookie = t,
            ).status.value shouldBe 200
            parse(call(get, "/shoots/$shoot/look", cookie = t).bodyAsText()).let {
                it.str("look", "theme") shouldBe null
                it.str("look", "studioName") shouldBe null
                it.str("look", "galleryTitle") shouldBe null
                it.str("look", "showColorProfile") shouldBe null
            }
            // so a later change of the studio shows on the gallery
            val token = link(t, shoot)
            call(put, "/org/branding", """{"theme":"light"}""", cookie = t)
            parse(call(get, "/share/$token").bodyAsText()).str("theme") shouldBe "light"
        }

    @Test
    fun `wrong values are refused with the field named, and nothing is saved`() =
        apiTest {
            val t = token("han")
            val shoot = newShoot(t, "Summer")

            suspend fun refused(body: String): List<String> {
                val r = call(put, "/shoots/$shoot/look", body, cookie = t)
                r.status.value shouldBe 422
                return parse(r.bodyAsText()).field("errors").jsonArray.map { it.str("code")!! }
            }
            refused("""{"accentColor":"yellow"}""") shouldBe listOf("branding.accent.invalid")
            refused("""{"proofingCanvasBrightness":101}""") shouldBe listOf("branding.brightness.range")
            refused("""{"proofingCanvasBrightness":"bright"}""") shouldBe listOf("branding.brightness.range")
            refused("""{"theme":"neon"}""") shouldBe listOf("branding.theme.invalid")
            refused("""{"studioName":"${"x".repeat(81)}"}""") shouldBe listOf("look.studioName.too_long")
            refused("""{"galleryTitle":"${"x".repeat(201)}"}""") shouldBe listOf("look.galleryTitle.too_long")
            refused("""{"galleryTitle":5}""") shouldBe listOf("look.galleryTitle.invalid")
            refused("""{"showColorProfile":"yes"}""") shouldBe listOf("branding.showColorProfile.invalid")
            refused("""{"theme":"light","accentColor":"nope"}""") shouldBe listOf("branding.accent.invalid")
            parse(call(get, "/shoots/$shoot/look", cookie = t).bodyAsText()).str("look", "theme") shouldBe null
        }

    @Test
    fun `those who may change the shoot change its look, the team reads, others and other organizations are refused`() =
        apiTest {
            val han = token("han")
            val shoot = newShoot(han, "Summer")
            call(get, "/shoots/$shoot/look").status.value shouldBe 401
            call(put, "/shoots/$shoot/look", """{"theme":"light"}""").status.value shouldBe 401
            call(get, "/shoots/$shoot/look", cookie = token("rey")).status.value shouldBe 200
            call(get, "/shoots/$shoot/look", cookie = token("leia")).status.value shouldBe 403
            call(put, "/shoots/$shoot/look", """{"theme":"light"}""", cookie = token("leia")).status.value shouldBe 403
            call(get, "/shoots/$shoot/look", cookie = token("lando")).status.value shouldBe 404
            call(put, "/shoots/$shoot/look", """{"theme":"light"}""", cookie = token("lando")).status.value shouldBe 404
            call(get, "/shoots/not-a-uuid/look", cookie = han).status.value shouldBe 404
        }

    @Test
    fun `a link shows the look of the gallery on top of the studio's, and the title`() =
        apiTest {
            val t = token("han")
            val shoot = newShoot(t, "Summer")
            val token = link(t, shoot)
            call(
                put,
                "/org/branding",
                """{"theme":"light","studioName":"Solo Studio","accentColor":"#00ff00"}""",
                cookie = t,
            )
            call(
                put,
                "/shoots/$shoot/look",
                """{"theme":"maritime","galleryTitle":"The Millers","studioName":"Solo Weddings","proofingCanvasBrightness":70}""",
                cookie = t,
            )
            val pub = call(get, "/share/$token")
            conforms("/share/{token}", "get", pub, "SharePublic")
            parse(pub.bodyAsText()).let {
                it.str("shootName") shouldBe "The Millers"
                it.str("theme") shouldBe "maritime"
                it.str("studioName") shouldBe "Solo Weddings"
                // the studio chose an accent: it replaces the theme's own, as it does for the studio
                it.str("accentColor") shouldBe "#00FF00"
            }
            val session =
                parse(
                    call(post, "/share/$token/session", """{"displayName":"Leia O."}""").bodyAsText(),
                ).str("sessionToken")!!
            val me = call(get, "/share/$token/me", headers = mapOf("X-Share-Session" to session))
            conforms("/share/{token}/me", "get", me, "ShareGuest")
            parse(me.bodyAsText()).let {
                it.str("shootName") shouldBe "The Millers"
                it.str("studioName") shouldBe "Solo Weddings"
                it.str("branding", "theme") shouldBe "maritime"
                it.str("branding", "proofingCanvasBrightness") shouldBe "70"
            }
            // the gallery's own accent beats the studio's
            call(put, "/shoots/$shoot/look", """{"accentColor":"#e5483b"}""", cookie = t)
            parse(call(get, "/share/$token").bodyAsText()).str("accentColor") shouldBe "#E5483B"
            // the other galleries of the studio are not touched
            val other = link(t, newShoot(t, "Winter"))
            parse(call(get, "/share/$other").bodyAsText()).let {
                it.str("shootName") shouldBe "Winter"
                it.str("theme") shouldBe "light"
            }
        }

    @Test
    fun `a link with your branding off has the default look, but the gallery title stays`() =
        apiTest {
            val t = token("han")
            val shoot = newShoot(t, "Summer")
            call(put, "/shoots/$shoot/look", """{"theme":"maritime","galleryTitle":"The Millers"}""", cookie = t)
            val plain = link(t, shoot, """{"role":"client","useBranding":false}""")
            parse(call(get, "/share/$plain").bodyAsText()).let {
                it.str("theme") shouldBe "dark"
                it.str("accentColor") shouldBe "#FFD84D"
                it.str("shootName") shouldBe "The Millers"
            }
            val shown = link(t, shoot)
            parse(call(get, "/share/$shown").bodyAsText()).str("theme") shouldBe "maritime"
        }

    @Test
    fun `a change is audited with the fields, no change writes nothing, and purging the shoot removes the look`() =
        apiTest {
            val t = token("han")
            val shoot = newShoot(t, "Summer")
            call(put, "/shoots/$shoot/look", """{"theme":"maritime","galleryTitle":"The Millers"}""", cookie = t)
            call(put, "/shoots/$shoot/look", """{"theme":"maritime"}""", cookie = t)

            fun <T> query(
                sql: String,
                read: (java.sql.ResultSet) -> T,
            ): List<T> =
                harness.persistence.dataSource.connection.use { c ->
                    c.createStatement().executeQuery(sql).use { rs ->
                        generateSequence { if (rs.next()) read(rs) else null }.toList()
                    }
                }
            val rows =
                query("SELECT actor, data FROM audit_log WHERE action = 'shoot.look_changed'") {
                    it.getString(1) to
                        it.getString(2)
                }
            rows.size shouldBe 1
            rows[0].first shouldBe "Han Solo"
            rows[0].second.replace(" ", "") shouldBe """{"fields":"galleryTitle,theme"}"""
            query("SELECT COUNT(*) FROM shoot_looks") { it.getInt(1) } shouldBe listOf(1)
            // emptying the look removes the row
            call(put, "/shoots/$shoot/look", """{"theme":null,"galleryTitle":null}""", cookie = t)
            query("SELECT COUNT(*) FROM shoot_looks") { it.getInt(1) } shouldBe listOf(0)
            call(put, "/shoots/$shoot/look", """{"theme":"light"}""", cookie = t)
            call(delete, "/shoots/$shoot?purge=true", cookie = t).status.value shouldBe 204
            query("SELECT COUNT(*) FROM shoot_looks") { it.getInt(1) } shouldBe listOf(0)
            call(patch, "/shoots/$shoot", """{"name":"x"}""", cookie = t).status.value shouldBe 404
        }
}
