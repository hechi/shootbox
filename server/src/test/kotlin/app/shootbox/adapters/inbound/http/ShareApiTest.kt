// SPDX-License-Identifier: AGPL-3.0-only
package app.shootbox.adapters.inbound.http

import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldStartWith
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsBytes
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpMethod
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import org.junit.jupiter.api.Test
import java.time.Duration

class ShareApiTest {
    private val get = HttpMethod.Get
    private val post = HttpMethod.Post
    private val put = HttpMethod.Put
    private val patch = HttpMethod.Patch
    private val delete = HttpMethod.Delete

    private fun JsonElement.field(name: String) = jsonObject[name]!!

    private class World(
        val t: String,
        val shoot: String,
        val ready: String,
        val pending: String,
    )

    /** A shoot with one finished and one unprocessed photo. Likes and comments are on, downloads off. */
    private suspend fun Api.world(tools: String = """{"colorLabels":true}"""): World {
        val t = token("han")
        val s =
            parse(
                call(
                    post,
                    "/shoots",
                    """{"name":"Summer","mode":"collaboration","enabledTools":$tools}""",
                    cookie = t,
                ).bodyAsText(),
            ).str("id")!!
        val ready = uploadFile(t, s, "IMG_1.jpg", TestFiles.jpeg(300, 200))
        harness.drainJobs()
        val pending = uploadFile(t, s, "IMG_2.jpg", TestFiles.jpeg(300, 200))
        return World(t, s, ready, pending)
    }

    private fun tokenOf(link: JsonElement) = link.str("url")!!.substringAfter("/s/")

    private suspend fun Api.link(
        w: World,
        body: String = """{"role":"client"}""",
    ): JsonElement = parse(call(post, "/shoots/${w.shoot}/shares", body, cookie = w.t).bodyAsText())

    private suspend fun Api.join(
        link: JsonElement,
        name: String = "Lando C.",
        password: String? = null,
    ): String {
        val pw = password?.let { ""","password":"$it"""" }.orEmpty()
        val r = call(post, "/share/${tokenOf(link)}/session", """{"displayName":"$name"$pw}""")
        r.status.value shouldBe 200
        return parse(r.bodyAsText()).str("sessionToken")!!
    }

    private fun guest(session: String) = mapOf("X-Share-Session" to session)

    // ---- the photographer manages links ----

    @Test
    fun `a link is created, listed, changed and revoked`() =
        apiTest {
            val w = world()
            val r =
                call(
                    post,
                    "/shoots/${w.shoot}/shares",
                    """{"role":"client","password":"secret1","watermark":true,"permissions":{"downloads":false,"likes":false}}""",
                    cookie = w.t,
                )
            r.status.value shouldBe 201
            conforms("/shoots/{shootId}/shares", "post", r, "ShareLink")
            val link = parse(r.bodyAsText())
            link.str("url")!! shouldStartWith "http://localhost/s/"
            tokenOf(link).length shouldBe 43
            link.str("role") shouldBe "client"
            link.str("passwordProtected") shouldBe "true"
            link.str("watermark") shouldBe "true"
            link.str("permissions", "likes") shouldBe "false"
            link.str("permissions", "colorLabels") shouldBe "true"
            link.str("shootId") shouldBe w.shoot
            link.jsonObject.containsKey("password") shouldBe false
            link.jsonObject.containsKey("passwordHash") shouldBe false

            val list = call(get, "/shoots/${w.shoot}/shares", cookie = w.t)
            conforms("/shoots/{shootId}/shares", "get", list, null)
            parse(list.bodyAsText()).items().single().str("id") shouldBe link.str("id")

            val id = link.str("id")!!
            val changed =
                call(
                    patch,
                    "/shares/$id",
                    """{"password":null,"watermark":false,"permissions":{"likes":true},"expiresAt":"2099-01-01T00:00:00Z"}""",
                    cookie = w.t,
                )
            changed.status.value shouldBe 200
            conforms("/shares/{shareId}", "patch", changed, "ShareLink")
            parse(changed.bodyAsText()).let {
                it.str("passwordProtected") shouldBe "false"
                it.str("watermark") shouldBe "false"
                it.str("permissions", "likes") shouldBe "true"
                it.str("expiresAt") shouldBe "2099-01-01T00:00:00Z"
            }

            val del = call(delete, "/shares/$id", cookie = w.t)
            del.status.value shouldBe 204
            conforms("/shares/{shareId}", "delete", del, null)
            call(delete, "/shares/$id", cookie = w.t).status.value shouldBe 204
            parse(
                call(get, "/shoots/${w.shoot}/shares", cookie = w.t).bodyAsText(),
            ).items().single().str("revokedAt")!! shouldStartWith
                "20"
            val back = parse(call(patch, "/shares/$id", """{"revoked":false}""", cookie = w.t).bodyAsText())
            back.jsonObject.containsKey("revokedAt") shouldBe false
        }

    @Test
    fun `creating a link refuses bad input and writes nothing`() =
        apiTest {
            val w = world()

            suspend fun bad(
                body: String,
                field: String,
                code: String,
            ) {
                val r = call(post, "/shoots/${w.shoot}/shares", body, cookie = w.t)
                r.status.value shouldBe 422
                conforms("/shoots/{shootId}/shares", "post", r, "Problem")
                val e = parse(r.bodyAsText()).field("errors").jsonArray.first()
                e.str("field") shouldBe field
                e.str("code") shouldBe code
            }
            bad("{}", "role", "share.role.required")
            bad("""{"role":"owner"}""", "role", "share.role.invalid")
            bad("""{"role":5}""", "role", "share.role.invalid")
            bad("""{"role":"client","password":"short"}""", "password", "share.password.length")
            bad("""{"role":"client","expiresAt":"2001-01-01T00:00:00Z"}""", "expiresAt", "share.expires_at.past")
            bad("""{"role":"client","expiresAt":"tomorrow"}""", "expiresAt", "share.expires_at.invalid")
            bad("""{"role":"client","watermark":"yes"}""", "watermark", "share.watermark.invalid")
            bad("""{"role":"client","permissions":{"stars":"yes"}}""", "permissions.stars", "share.stars.invalid")
            bad("""{"role":"client","permissions":3}""", "permissions", "share.permissions.invalid")
            call(post, "/shoots/${w.shoot}/shares", "[]", cookie = w.t).status.value shouldBe 400
            parse(call(get, "/shoots/${w.shoot}/shares", cookie = w.t).bodyAsText()).items().size shouldBe 0
            val upd =
                call(
                    patch,
                    "/shares/${parse(
                        call(post, "/shoots/${w.shoot}/shares", """{"role":"client"}""", cookie = w.t).bodyAsText(),
                    ).str("id")}",
                    """{"password":"x"}""",
                    cookie = w.t,
                )
            upd.status.value shouldBe 422
        }

    @Test
    fun `only staff of the organization manage links`() =
        apiTest {
            val w = world()
            val link = link(w)
            val id = link.str("id")!!
            val path = "/shoots/${w.shoot}/shares"
            call(get, path).status.value shouldBe 401
            call(post, path, """{"role":"client"}""").status.value shouldBe 401
            call(get, path, cookie = token("leia")).status.value shouldBe 403
            call(post, path, """{"role":"client"}""", cookie = token("leia")).status.value shouldBe 403
            call(get, path, cookie = token("lando")).status.value shouldBe 404
            call(post, path, """{"role":"client"}""", cookie = token("lando")).status.value shouldBe 404
            call(patch, "/shares/$id", """{"watermark":true}""", cookie = token("lando")).status.value shouldBe 404
            call(delete, "/shares/$id", cookie = token("lando")).status.value shouldBe 404
            call(delete, "/shares/$id", cookie = token("leia")).status.value shouldBe 403
            call(delete, "/shares/00000000-0000-4000-8000-0000000000ff", cookie = w.t).status.value shouldBe 404
            call(delete, "/shares/nope", cookie = w.t).status.value shouldBe 404
            call(post, path, """{"role":"client"}""", cookie = token("rey")).status.value shouldBe 201
            val read =
                parse(
                    call(post, "/api-keys", """{"name":"k","scopes":["read"]}""", cookie = w.t).bodyAsText(),
                ).str("secret")!!
            call(get, path, bearer = read).status.value shouldBe 200
            call(post, path, """{"role":"client"}""", bearer = read).status.value shouldBe 403
        }

    // ---- public side ----

    @Test
    fun `public info needs no sign-in and shows no assets`() =
        apiTest {
            val w = world()
            val open = link(w)
            val locked = link(w, """{"role":"client","password":"secret1"}""")
            val r = call(get, "/share/${tokenOf(open)}")
            r.status.value shouldBe 200
            conforms("/share/{token}", "get", r, "SharePublic")
            parse(r.bodyAsText()).let {
                it.str("shootName") shouldBe "Summer"
                it.str("mode") shouldBe "collaboration"
                it.str("passwordRequired") shouldBe "false"
                it.str("theme") shouldBe "dark"
            }
            r.bodyAsText().contains("IMG_1") shouldBe false
            parse(call(get, "/share/${tokenOf(locked)}").bodyAsText()).str("passwordRequired") shouldBe "true"
            call(get, "/share/${"z".repeat(43)}").let {
                it.status.value shouldBe 404
                parse(it.bodyAsText()).str("code") shouldBe "share.not_found"
            }
        }

    @Test
    fun `a revoked, expired or archived link answers 410`() =
        apiTest {
            val w = world()
            val revoked = link(w)
            call(delete, "/shares/${revoked.str("id")}", cookie = w.t)
            call(get, "/share/${tokenOf(revoked)}").let {
                it.status.value shouldBe 410
                conforms("/share/{token}", "get", it, "Problem")
                parse(it.bodyAsText()).str("code") shouldBe "share.revoked"
            }
            val timed = link(w, """{"role":"client","expiresAt":"${harness.clock.now.plus(Duration.ofHours(1))}"}""")
            call(get, "/share/${tokenOf(timed)}").status.value shouldBe 200
            harness.clock.advance(Duration.ofHours(2))
            call(get, "/share/${tokenOf(timed)}").let {
                it.status.value shouldBe 410
                parse(it.bodyAsText()).str("code") shouldBe "share.expired"
            }
            val live = link(w)
            call(patch, "/shoots/${w.shoot}", """{"status":"archived"}""", cookie = w.t).status.value shouldBe 200
            call(get, "/share/${tokenOf(live)}").let {
                it.status.value shouldBe 410
                parse(it.bodyAsText()).str("code") shouldBe "share.unavailable"
            }
        }

    @Test
    fun `a guest joins with a name and gets the tools both the link and the shoot allow`() =
        apiTest {
            val w = world()
            val link = link(w, """{"role":"collaborator","permissions":{"downloads":true,"likes":false}}""")
            val r = call(post, "/share/${tokenOf(link)}/session", """{"displayName":"  Lando C. "}""")
            r.status.value shouldBe 200
            conforms("/share/{token}/session", "post", r, "ShareSession")
            val s = parse(r.bodyAsText())
            s.str("displayName") shouldBe "Lando C."
            s.str("role") shouldBe "collaborator"
            s.str("shootId") shouldBe w.shoot
            s.str("permissions", "downloads") shouldBe "false" // the shoot has downloads off
            s.str("permissions", "likes") shouldBe "false" // the link switched likes off
            s.str("permissions", "stars") shouldBe "true"
            s.str("permissions", "colorLabels") shouldBe "true"
            s.str("sessionToken")!!.length shouldBe 43
            r.headers["Set-Cookie"] shouldBe null
            r.headers["Cache-Control"] shouldBe "no-store"
        }

    @Test
    fun `guests see the flags in color unless the shoot or the link turns it off`() =
        apiTest {
            val w = world()

            suspend fun flags(link: JsonElement) =
                parse(call(post, "/share/${tokenOf(link)}/session", """{"displayName":"Lando"}""").bodyAsText())
                    .str("permissions", "coloredFlags")
            flags(link(w)) shouldBe "true"
            flags(link(w, """{"role":"client","permissions":{"coloredFlags":false}}""")) shouldBe "false"
            call(patch, "/shoots/${w.shoot}", """{"enabledTools":{"coloredFlags":false}}""", cookie = w.t)
            flags(link(w)) shouldBe "false"
        }

    @Test
    fun `joining checks the name, the password, and throttles wrong passwords`() =
        apiTest {
            val w = world()
            val open = link(w)
            val locked = link(w, """{"role":"client","password":"secret1"}""")

            suspend fun join(
                l: JsonElement,
                body: String,
            ): HttpResponse = call(post, "/share/${tokenOf(l)}/session", body)
            join(open, "{}").let {
                it.status.value shouldBe 422
                conforms("/share/{token}/session", "post", it, "Problem")
                parse(it.bodyAsText())
                    .field("errors")
                    .jsonArray
                    .single()
                    .str("code") shouldBe
                    "share.display_name.invalid"
            }
            join(open, """{"displayName":""}""").status.value shouldBe 422
            join(open, """{"displayName":"${"x".repeat(81)}"}""").status.value shouldBe 422
            join(open, """{"displayName":"Rey","password":5}""").status.value shouldBe 422
            join(open, "[]").status.value shouldBe 400
            join(open, """{"displayName":"Rey","password":"ignored"}""").status.value shouldBe 200

            join(locked, """{"displayName":"Rey"}""").let {
                it.status.value shouldBe 401
                parse(it.bodyAsText()).str("code") shouldBe "share.password_required"
            }
            join(locked, """{"displayName":"Rey","password":"nope"}""").let {
                it.status.value shouldBe 401
                parse(it.bodyAsText()).str("code") shouldBe "share.password_invalid"
            }
            join(locked, """{"displayName":"Rey","password":"nope"}""").status.value shouldBe 401
            join(locked, """{"displayName":"Rey","password":"nope"}""").status.value shouldBe 401
            join(locked, """{"displayName":"Rey","password":"nope"}""").let {
                it.status.value shouldBe 429
                conforms("/share/{token}/session", "post", it, "Problem")
                parse(it.bodyAsText()).str("code") shouldBe "share.too_many_attempts"
            }
            join(locked, """{"displayName":"Rey","password":"secret1"}""").status.value shouldBe 429
            harness.clock.advance(Duration.ofMinutes(16))
            join(locked, """{"displayName":"Rey","password":"secret1"}""").status.value shouldBe 200
            // the other link was not affected
            join(open, """{"displayName":"Rey"}""").status.value shouldBe 200
        }

    // ---- guests at work ----

    @Test
    fun `a guest sees the gallery of their shoot, with finished photos only`() =
        apiTest {
            val w = world()
            val s = join(link(w))
            val list = call(get, "/shoots/${w.shoot}/assets", headers = guest(s))
            list.status.value shouldBe 200
            conforms("/shoots/{shootId}/assets", "get", list, "AssetPage")
            val page = parse(list.bodyAsText())
            page.items().map { it.str("filename") } shouldBe listOf("IMG_1.jpg")
            page.str("counts", "all") shouldBe "1"
            page
                .items()
                .single()
                .jsonObject
                .containsKey("originalKey") shouldBe false

            val one = call(get, "/assets/${w.ready}", headers = guest(s))
            one.status.value shouldBe 200
            conforms("/assets/{assetId}", "get", one, "Asset")
            call(get, "/assets/${w.pending}", headers = guest(s)).status.value shouldBe 404
            call(get, "/assets/${w.pending}/renditions", headers = guest(s)).status.value shouldBe 404

            val renditions = call(get, "/assets/${w.ready}/renditions", headers = guest(s))
            renditions.status.value shouldBe 200
            val thumb = parse(renditions.bodyAsText()).items().first { it.str("kind") == "thumb" }.str("url")!!
            call(
                get,
                thumb
                    .substringAfter("://")
                    .substringAfter('/')
                    .let { "/$it" }
                    .removePrefix("/v1"),
            ).status.value shouldBe
                200
        }

    @Test
    fun `a guest cannot reach another shoot, staff endpoints, reviews sync or other organizations`() =
        apiTest {
            val w = world()
            val otherShoot =
                parse(
                    call(post, "/shoots", """{"name":"Other","mode":"collaboration"}""", cookie = w.t).bodyAsText(),
                ).str("id")!!
            val otherAsset = uploadFile(w.t, otherShoot, "X.jpg", TestFiles.jpeg(100, 100))
            harness.drainJobs()
            val s = join(link(w))
            val g = guest(s)
            call(get, "/shoots/$otherShoot/assets", headers = g).status.value shouldBe 404
            call(get, "/assets/$otherAsset", headers = g).status.value shouldBe 404
            call(get, "/assets/$otherAsset/renditions", headers = g).status.value shouldBe 404
            call(put, "/assets/$otherAsset/rating", """{"stars":5}""", headers = g).status.value shouldBe 404
            call(get, "/assets/$otherAsset/download", headers = g).status.value shouldBe 404

            // staff-only endpoints do not know guests
            call(get, "/shoots", headers = g).status.value shouldBe 401
            call(get, "/me", headers = g).status.value shouldBe 401
            call(get, "/shoots/${w.shoot}", headers = g).status.value shouldBe 401
            call(get, "/shoots/${w.shoot}/shares", headers = g).status.value shouldBe 401
            call(post, "/shoots/${w.shoot}/shares", """{"role":"client"}""", headers = g).status.value shouldBe 401
            call(get, "/shoots/${w.shoot}/reviews", headers = g).status.value shouldBe 401
            call(post, "/shoots/${w.shoot}/reviews:apply", """{"changes":[]}""", headers = g).status.value shouldBe 401
            call(delete, "/assets/${w.ready}", headers = g).status.value shouldBe 401
            call(get, "/api-keys", headers = g).status.value shouldBe 401
        }

    @Test
    fun `an unknown, expired, revoked or archived session is refused with 401`() =
        apiTest {
            val w = world()
            val l = link(w)
            val s = join(l)
            val path = "/shoots/${w.shoot}/assets"
            call(get, path, headers = guest("nonsense")).let {
                it.status.value shouldBe 401
                parse(it.bodyAsText()).str("code") shouldBe "share.session_invalid"
            }
            call(get, path, headers = guest(" ")).status.value shouldBe 401 // blank header counts as none
            call(get, path, headers = guest(s)).status.value shouldBe 200
            call(delete, "/shares/${l.str("id")}", cookie = w.t)
            call(get, path, headers = guest(s)).status.value shouldBe 401
            call(patch, "/shares/${l.str("id")}", """{"revoked":false}""", cookie = w.t)
            call(get, path, headers = guest(s)).status.value shouldBe 200
            call(patch, "/shoots/${w.shoot}", """{"status":"archived"}""", cookie = w.t)
            call(get, path, headers = guest(s)).status.value shouldBe 401
            call(patch, "/shoots/${w.shoot}", """{"status":"collaborating"}""", cookie = w.t)
            harness.clock.advance(Duration.ofDays(31))
            call(get, path, headers = guest(s)).status.value shouldBe 401
        }

    @Test
    fun `a bearer key wins over a share session and a bad key is not rescued by it`() =
        apiTest {
            val w = world()
            val s = join(link(w))
            call(get, "/shoots/${w.shoot}/assets", headers = guest(s), bearer = "sbk_wrong").status.value shouldBe 401
            val key =
                parse(
                    call(post, "/api-keys", """{"name":"k","scopes":["read"]}""", cookie = w.t).bodyAsText(),
                ).str("secret")!!
            val r = call(get, "/shoots/${w.shoot}/assets", headers = guest(s), bearer = key)
            parse(r.bodyAsText()).items().map {
                it.str("filename")
            } shouldBe listOf("IMG_1.jpg", "IMG_2.jpg") // staff view, not the guest view
        }

    @Test
    fun `guests mark with their own state and the tools the link allows`() =
        apiTest {
            val w = world()
            val l = link(w, """{"role":"client","permissions":{"likes":false}}""")
            val rey = join(l, "Rey P.")
            val han = join(l, "Han S.")

            val r = call(put, "/assets/${w.ready}/rating", """{"stars":4}""", headers = guest(rey))
            r.status.value shouldBe 200
            conforms("/assets/{assetId}/rating", "put", r, "ReviewState")
            parse(r.bodyAsText()).let {
                it.str("stars") shouldBe "4"
                it.str("version") shouldBe "1"
                it.str("updatedBy") shouldBe "Rey P."
            }
            call(
                put,
                "/assets/${w.ready}/labels",
                """{"labels":["green"]}""",
                headers = guest(rey),
            ).status.value shouldBe
                200
            call(put, "/assets/${w.ready}/flag", """{"flag":"yes"}""", headers = guest(rey)).status.value shouldBe 200
            call(put, "/assets/${w.ready}/rating", """{"stars":4}""", headers = guest(rey)).let {
                parse(it.bodyAsText()).str("version") shouldBe "3" // the repeat changed nothing
            }

            // likes are off for this link
            call(put, "/assets/${w.ready}/like", """{"liked":true}""", headers = guest(rey)).let {
                it.status.value shouldBe 403
                parse(it.bodyAsText()).str("code") shouldBe "share.tool_disabled"
            }
            call(put, "/assets/${w.pending}/rating", """{"stars":1}""", headers = guest(rey)).status.value shouldBe 404
            call(put, "/assets/${w.ready}/rating", """{"stars":9}""", headers = guest(rey)).status.value shouldBe 422

            // the other guest and the photographer have their own state
            val mine = parse(call(get, "/shoots/${w.shoot}/assets", headers = guest(rey)).bodyAsText()).items().single()
            mine.str("review", "stars") shouldBe "4.0"
            mine.labels("review", "labels") shouldBe listOf("green")
            mine.str("review", "mine", "version") shouldBe "3"
            val theirs =
                parse(
                    call(get, "/shoots/${w.shoot}/assets", headers = guest(han)).bodyAsText(),
                ).items().single()
            theirs.str("review", "stars") shouldBe "0.0"
            theirs.str("review", "mine") shouldBe null
            parse(
                call(get, "/shoots/${w.shoot}/assets?minStars=4", headers = guest(rey)).bodyAsText(),
            ).items().size shouldBe
                1
            parse(
                call(get, "/shoots/${w.shoot}/assets?minStars=4", headers = guest(han)).bodyAsText(),
            ).items().size shouldBe
                0
            // the photographer sees what the clients chose, but the team's own marks stay untouched
            val pulled = parse(call(get, "/shoots/${w.shoot}/reviews", cookie = w.t).bodyAsText()).items().single()
            pulled.str("state", "stars") shouldBe "4"
            pulled.labels("state", "labels") shouldBe listOf("green")
            pulled.str("state", "version") shouldBe "0"
            val staffView = parse(call(get, "/shoots/${w.shoot}/assets", cookie = w.t).bodyAsText()).items().first()
            staffView.str("review", "stars") shouldBe "4.0"
            staffView.str("review", "mine") shouldBe null
            parse(
                call(get, "/shoots/${w.shoot}/assets", headers = guest(rey)).bodyAsText(),
            ).str("counts", "starsFourUp") shouldBe
                "1"
        }

    @Test
    fun `switching a tool off on the shoot stops guests at once`() =
        apiTest {
            val w = world()
            val s = join(link(w))
            call(put, "/assets/${w.ready}/rating", """{"stars":2}""", headers = guest(s)).status.value shouldBe 200
            call(
                patch,
                "/shoots/${w.shoot}",
                """{"enabledTools":{"stars":false}}""",
                cookie = w.t,
            ).status.value shouldBe
                200
            call(put, "/assets/${w.ready}/rating", """{"stars":3}""", headers = guest(s)).status.value shouldBe 403
            call(put, "/assets/${w.ready}/like", """{"liked":true}""", headers = guest(s)).status.value shouldBe 200
            // a mark that changes nothing still needs the tool when it names the field
            call(put, "/assets/${w.ready}/rating", """{"stars":2}""", headers = guest(s)).status.value shouldBe 403
        }

    @Test
    fun `downloads need the tool on the shoot and on the link and are audited with the guest's name`() =
        apiTest {
            val w = world(tools = """{"downloads":true}""")
            val off = join(link(w, """{"role":"client","permissions":{"downloads":false}}"""), "Rey P.")
            val on = join(link(w, """{"role":"client","permissions":{"downloads":true}}"""), "Lando C.")
            call(get, "/assets/${w.ready}/download", headers = guest(off)).let {
                it.status.value shouldBe 403
                parse(it.bodyAsText()).str("code") shouldBe "share.downloads_disabled"
            }
            val ok = call(get, "/assets/${w.ready}/download", headers = guest(on))
            ok.status.value shouldBe 302
            ok.headers["Location"]!! shouldStartWith "http://localhost/v1/media/${w.ready}/original?"
            val who =
                harness.persistence.dataSource.connection.use { c ->
                    c
                        .createStatement()
                        .executeQuery(
                            "SELECT actor FROM audit_log WHERE action = 'asset.downloaded'",
                        ).use { rs ->
                            generateSequence { if (rs.next()) rs.getString(1) else null }.toList()
                        }
                }
            who shouldBe listOf("Lando C.")
            // the shoot switches downloads off: the link cannot override it
            call(patch, "/shoots/${w.shoot}", """{"enabledTools":{"downloads":false}}""", cookie = w.t)
            call(get, "/assets/${w.ready}/download", headers = guest(on)).status.value shouldBe 403
        }

    @Test
    fun `joins, marks and link changes are in the audit log and the link secret is not`() =
        apiTest {
            val w = world()
            val l = link(w, """{"role":"client","password":"secret1"}""")
            val s = join(l, "Rey P.", "secret1")
            call(put, "/assets/${w.ready}/rating", """{"stars":5}""", headers = guest(s))
            call(patch, "/shares/${l.str("id")}", """{"watermark":true}""", cookie = w.t)
            call(delete, "/shares/${l.str("id")}", cookie = w.t)
            val rows =
                harness.persistence.dataSource.connection.use { c ->
                    c
                        .createStatement()
                        .executeQuery(
                            "SELECT actor, action, data FROM audit_log WHERE action LIKE 'share.%' OR action LIKE 'guest.%' OR action LIKE 'review.%' ORDER BY at, rowid",
                        ).use { rs ->
                            generateSequence {
                                if (rs.next()) {
                                    Triple(
                                        rs.getString(1),
                                        rs.getString(2),
                                        rs.getString(3),
                                    )
                                } else {
                                    null
                                }
                            }.toList()
                        }
                }
            rows.map { it.second } shouldBe
                listOf("share.created", "guest.joined", "review.changed", "share.updated", "share.revoked")
            rows[1].first shouldBe "Rey P."
            rows[2].first shouldBe "Rey P."
            rows.any { (_, _, data) -> data.contains("secret1") || data.contains(tokenOf(l)) } shouldBe false
        }

    // ---- the client gallery ----

    @Test
    fun `links have a name, their own mode and the number of people who opened them`() =
        apiTest {
            val w = world()
            val first = link(w)
            first.str("label") shouldBe "Link 1"
            first.str("mode") shouldBe "collaboration"
            val second =
                parse(
                    call(
                        post,
                        "/shoots/${w.shoot}/shares",
                        """{"role":"client","label":"  Leia & family ","mode":"presentation"}""",
                        cookie = w.t,
                    ).also {
                        it.status.value shouldBe 201
                        conforms("/shoots/{shootId}/shares", "post", it, "ShareLink")
                    }.bodyAsText(),
                )
            second.str("label") shouldBe "Leia & family"
            second.str("mode") shouldBe "presentation"
            link(w).str("label") shouldBe "Link 3"

            // each link opens the gallery in its own mode
            parse(call(get, "/share/${tokenOf(first)}").bodyAsText()).str("mode") shouldBe "collaboration"
            parse(call(get, "/share/${tokenOf(second)}").bodyAsText()).str("mode") shouldBe "presentation"

            join(second, "Leia O.")
            join(second, "Bail O.")
            join(first, "Lando C.")
            val list = call(get, "/shoots/${w.shoot}/shares", cookie = w.t)
            val counts = parse(list.bodyAsText()).items().associate { it.str("label")!! to it.str("peopleCount") }
            counts shouldBe mapOf("Link 1" to "1", "Leia & family" to "2", "Link 3" to "0")
            // the people list says which link a guest came through
            val people = parse(call(get, "/shoots/${w.shoot}/members", cookie = w.t).bodyAsText()).items()
            people.first { it.str("displayName") == "Lando C." }.str("linkLabel") shouldBe "Link 1"

            // renamed and switched to presentation
            val id = first.str("id")
            val r = call(patch, "/shares/$id", """{"label":"Client review","mode":"presentation"}""", cookie = w.t)
            r.status.value shouldBe 200
            conforms("/shares/{shareId}", "patch", r, "ShareLink")
            parse(r.bodyAsText()).let {
                it.str("label") shouldBe "Client review"
                it.str("mode") shouldBe "presentation"
                it.str("peopleCount") shouldBe "1"
            }
            parse(call(get, "/share/${tokenOf(first)}").bodyAsText()).str("mode") shouldBe "presentation"
            for (bad in listOf("""{"label":"   "}""", """{"label":7}""", """{"label":"${"x".repeat(81)}"}""")) {
                call(patch, "/shares/$id", bad, cookie = w.t).let {
                    it.status.value shouldBe 422
                    it.bodyAsText() shouldContain "share.label.invalid"
                }
            }
            call(patch, "/shares/$id", """{"mode":"party"}""", cookie = w.t).bodyAsText() shouldContain
                "share.mode.invalid"
            // the role can change too: new people of the link are collaborators
            parse(
                call(patch, "/shares/$id", """{"role":"collaborator"}""", cookie = w.t).bodyAsText(),
            ).str("role") shouldBe
                "collaborator"
            call(patch, "/shares/$id", """{"role":"boss"}""", cookie = w.t).bodyAsText() shouldContain
                "share.role.invalid"
        }

    @Test
    fun `a guest changes their name, and their comments and marks follow`() =
        apiTest {
            val w = world()
            val link = link(w)
            val token = tokenOf(link)
            val s = join(link, "Leia O.")
            val other = join(link, "Luke S.")
            call(
                post,
                "/assets/${w.ready}/comments",
                """{"body":"Love it"}""",
                headers = guest(s),
            ).status.value shouldBe
                201
            call(post, "/assets/${w.ready}/comments", """{"body":"Me too"}""", headers = guest(other))
            call(put, "/assets/${w.ready}/rating", """{"stars":4}""", headers = guest(s))

            val r = call(patch, "/share/$token/me", """{"displayName":"  Leia Organa "}""", headers = guest(s))
            r.status.value shouldBe 200
            conforms("/share/{token}/me", "patch", r, "ShareGuest")
            parse(r.bodyAsText()).str("displayName") shouldBe "Leia Organa"
            parse(call(get, "/share/$token/me", headers = guest(s)).bodyAsText()).str("displayName") shouldBe
                "Leia Organa"
            // the photographer sees the new name on the comment and on the marks; the other guest keeps theirs
            val comments = parse(call(get, "/assets/${w.ready}/comments", cookie = w.t).bodyAsText()).items()
            comments.map { it.str("author") }.toSet() shouldBe setOf("Leia Organa", "Luke S.")
            call(get, "/assets/${w.ready}/picks", cookie = w.t).bodyAsText() shouldContain "Leia Organa"

            // the same name again writes nothing; a wrong name or another link is refused
            call(
                patch,
                "/share/$token/me",
                """{"displayName":"Leia Organa"}""",
                headers = guest(s),
            ).status.value shouldBe
                200
            for (bad in listOf("""{"displayName":"   "}""", """{"displayName":7}""", "{}")) {
                val e = call(patch, "/share/$token/me", bad, headers = guest(s))
                e.status.value shouldBe 422
                e.bodyAsText() shouldContain "share.display_name.invalid"
            }
            val second = tokenOf(link(w))
            call(patch, "/share/$second/me", """{"displayName":"X"}""", headers = guest(s)).status.value shouldBe 401
            call(patch, "/share/$token/me", """{"displayName":"X"}""").status.value shouldBe 401
            call(patch, "/share/$token/me", """{"displayName":"X"}""", cookie = w.t).status.value shouldBe 401

            val renamed =
                harness.persistence.dataSource.connection.use { c ->
                    c
                        .createStatement()
                        .executeQuery(
                            "SELECT actor, data FROM audit_log WHERE action = 'guest.renamed'",
                        ).use {
                            generateSequence { if (it.next()) it.getString(1) to it.getString(2) else null }.toList()
                        }
                }
            renamed.size shouldBe 1
            renamed.single().first shouldBe "Leia Organa"
            renamed.single().second shouldContain "Leia O."
        }

    @Test
    fun `the link names the studio and a guest can ask who they are`() =
        apiTest {
            val w = world()
            val link = link(w)
            val token = tokenOf(link)
            parse(call(get, "/share/$token").bodyAsText()).str("studioName") shouldBe "Rebel Photo"
            val s = join(link, "Leia O.")
            val me = call(get, "/share/$token/me", headers = guest(s))
            conforms("/share/{token}/me", "get", me, "ShareGuest")
            me.headers["Cache-Control"] shouldBe "no-store"
            parse(me.bodyAsText()).let {
                it.str("displayName") shouldBe "Leia O."
                it.str("shootId") shouldBe w.shoot
                it.str("shootName") shouldBe "Summer"
                it.str("studioName") shouldBe "Rebel Photo"
                // what the first screen of a presentation shows
                it.str("coverAssetId") shouldBe w.ready
                (it.str("shootDate") ?: "").shouldStartWith(
                    java.time.LocalDate
                        .now()
                        .toString()
                        .take(4),
                )
                it.str("clientName") shouldBe null
                it.str("role") shouldBe "client"
                it.str("permissions", "colorLabels") shouldBe "true"
            }
            // no session, a session of another link, or the photographer: not a guest of this link
            call(get, "/share/$token/me").status.value shouldBe 401
            val other = join(link(w))
            call(get, "/share/$token/me", headers = guest(other)).status.value shouldBe 401
            call(get, "/share/$token/me", cookie = w.t).status.value shouldBe 401
            call(get, "/share/nope/me", headers = guest(s)).status.value shouldBe 404
        }

    @Test
    fun `a client sends their selection and the photographer hears it`() =
        apiTest {
            val w = world()
            val s = join(link(w), "Leia O.")
            val g = guest(s)
            call(put, "/assets/${w.ready}/like", """{"liked":true}""", headers = g).status.value shouldBe 200
            // a guest's counts are their own marks
            parse(call(get, "/shoots/${w.shoot}/assets", headers = g).bodyAsText())
                .field("counts")
                .str("marked") shouldBe "1"
            val r = call(post, "/shoots/${w.shoot}/selection:send", headers = g)
            r.status.value shouldBe 200
            parse(r.bodyAsText()).str("files") shouldBe "1"
            val feed = parse(call(get, "/shoots/${w.shoot}/activity", cookie = w.t).bodyAsText())
            val sent = feed.field("items").jsonArray.first { it.str("type") == "selection.sent" }
            sent.str("actor") shouldBe "Leia O."
            sent.str("data", "files") shouldBe "1"
            // only guests send a selection
            call(post, "/shoots/${w.shoot}/selection:send", cookie = w.t).status.value shouldBe 403
            call(post, "/shoots/${w.shoot}/selection:send").status.value shouldBe 401
        }

    @Test
    fun `sending the selection is rate limited per guest`() =
        apiTest {
            val w = world()
            val g = guest(join(link(w)))
            repeat(5) { call(post, "/shoots/${w.shoot}/selection:send", headers = g).status.value shouldBe 200 }
            call(post, "/shoots/${w.shoot}/selection:send", headers = g).status.value shouldBe 429
        }

    @Test
    fun `the first link takes a draft shoot out of draft, by its mode`() =
        apiTest {
            val t = token("han")

            suspend fun status(id: String) = parse(call(get, "/shoots/$id", cookie = t).bodyAsText()).str("status")
            val collab = newShoot(t, "Collab")
            val pres =
                parse(
                    call(post, "/shoots", """{"name":"Pres","mode":"presentation"}""", cookie = t).bodyAsText(),
                ).str("id")!!
            status(collab) shouldBe "draft"
            call(post, "/shoots/$collab/shares", """{"role":"client"}""", cookie = t).status.value shouldBe 201
            call(post, "/shoots/$pres/shares", """{"role":"client"}""", cookie = t).status.value shouldBe 201
            status(collab) shouldBe "collaborating"
            status(pres) shouldBe "presenting"
            // a shoot that is delivered stays delivered
            call(patch, "/shoots/$pres", """{"status":"delivered"}""", cookie = t).status.value shouldBe 200
            call(post, "/shoots/$pres/shares", """{"role":"client"}""", cookie = t).status.value shouldBe 201
            status(pres) shouldBe "delivered"
        }

    // ---- all files as one ZIP ----

    private fun zipOf(r: HttpResponse): Map<String, ByteArray> =
        kotlinx.coroutines.runBlocking { r.bodyAsBytes() }.let { bytes ->
            java.util.zip
                .ZipInputStream(bytes.inputStream())
                .use { zin ->
                    generateSequence { zin.nextEntry }.associate { it.name to zin.readBytes() }
                }
        }

    @Test
    fun `the team downloads the finished originals of a shoot as one ZIP, and it is counted and audited`() =
        apiTest {
            val w = world()
            // a second file with the same name, finished too
            val again = uploadFile(w.t, w.shoot, "IMG_1.jpg", TestFiles.jpeg(120, 80))
            harness.drainJobs()
            // one more that is still being processed
            uploadFile(w.t, w.shoot, "IMG_3.jpg", TestFiles.jpeg(100, 70))
            val r = call(get, "/shoots/${w.shoot}/download", cookie = w.t)
            r.status.value shouldBe 200
            r.headers["Content-Type"] shouldBe "application/zip"
            r.headers["Content-Disposition"]!! shouldBe "attachment; filename=Summer.zip"
            r.headers["Cache-Control"] shouldBe "no-store"
            val files = zipOf(r)
            // the file that is still being processed is left out; the same name is told apart
            files.keys.sorted() shouldBe listOf("IMG_1 (2).jpg", "IMG_1.jpg", "IMG_2.jpg")
            // the bytes are the originals (which of the two same-named files comes first is not fixed)
            val sizes =
                listOf(
                    w.ready,
                    again,
                ).map { parse(call(get, "/assets/$it", cookie = w.t).bodyAsText()).str("size") }
            listOf("IMG_1.jpg", "IMG_1 (2).jpg").map { files.getValue(it).size.toString() }.toSet() shouldBe
                sizes.toSet()

            // the audit log, the activity feed and the shoot's download count know
            val rows =
                harness.persistence.dataSource.connection.use { c ->
                    c
                        .createStatement()
                        .executeQuery(
                            "SELECT actor, data FROM audit_log WHERE action = 'shoot.downloaded'",
                        ).use { rs ->
                            generateSequence { if (rs.next()) rs.getString(1) to rs.getString(2) else null }.toList()
                        }
                }
            rows.size shouldBe 1
            rows[0].second.replace(" ", "") shouldBe """{"files":"3"}"""
            val feed = call(get, "/activity", cookie = w.t)
            conforms("/activity", "get", feed, null)
            parse(feed.bodyAsText()).items().map { it.str("type") } shouldContain "shoot.downloaded"
            parse(call(get, "/shoots/${w.shoot}", cookie = w.t).bodyAsText()).str("stats", "downloads") shouldBe "1"
        }

    @Test
    fun `a guest downloads the ZIP only with the downloads tool, and only what the link shows`() =
        apiTest {
            val w = world(tools = """{"downloads":true}""")
            val off = join(link(w, """{"role":"client","permissions":{"downloads":false}}"""), "Rey P.")
            val on = join(link(w, """{"role":"client","permissions":{"downloads":true}}"""), "Lando C.")
            call(get, "/shoots/${w.shoot}/download", headers = guest(off)).let {
                it.status.value shouldBe 403
                parse(it.bodyAsText()).str("code") shouldBe "share.downloads_disabled"
            }
            call(get, "/shoots/${w.shoot}/download").status.value shouldBe 401
            val ok = call(get, "/shoots/${w.shoot}/download", headers = guest(on))
            ok.status.value shouldBe 200
            zipOf(ok).keys shouldBe setOf("IMG_1.jpg")
            val who =
                harness.persistence.dataSource.connection.use { c ->
                    c
                        .createStatement()
                        .executeQuery(
                            "SELECT actor FROM audit_log WHERE action = 'shoot.downloaded'",
                        ).use { rs ->
                            generateSequence { if (rs.next()) rs.getString(1) else null }.toList()
                        }
                }
            who shouldBe listOf("Lando C.")
            // a guest of another shoot has nothing here
            val other = newShoot(w.t, "Other")
            call(get, "/shoots/$other/download", headers = guest(on)).status.value shouldBe 404
            // the shoot switches downloads off: the link cannot override it
            call(patch, "/shoots/${w.shoot}", """{"enabledTools":{"downloads":false}}""", cookie = w.t)
            call(get, "/shoots/${w.shoot}/download", headers = guest(on)).status.value shouldBe 403
        }

    @Test
    fun `a guest gets the version shown to clients, not a hidden newer one`() =
        apiTest {
            val w = world(tools = """{"downloads":true}""")
            val on = join(link(w, """{"role":"client","permissions":{"downloads":true}}"""), "Lando C.")
            val before = zipOf(call(get, "/shoots/${w.shoot}/download", headers = guest(on))).getValue("IMG_1.jpg")
            val newer = TestFiles.jpeg(90, 60)
            addRevision(w.t, w.ready, newer, extra = ""","visibleToClient":false""", name = "IMG_1.jpg")
            // the team gets the newest version, the guest the one shown to clients
            zipOf(
                call(get, "/shoots/${w.shoot}/download", cookie = w.t),
            ).getValue("IMG_1.jpg").contentEquals(newer) shouldBe
                true
            zipOf(
                call(get, "/shoots/${w.shoot}/download", headers = guest(on)),
            ).getValue("IMG_1.jpg").contentEquals(before) shouldBe
                true
        }

    @Test
    fun `a shoot without finished files, or without a shoot, has no ZIP`() =
        apiTest {
            val t = token("han")
            val empty = newShoot(t, "Empty")
            call(get, "/shoots/$empty/download", cookie = t).let {
                it.status.value shouldBe 404
                parse(it.bodyAsText()).str("code") shouldBe "shoot.no_files"
            }
            call(get, "/shoots/00000000-0000-4000-8000-000000000000/download", cookie = t).status.value shouldBe 404
            call(get, "/shoots/nope/download", cookie = t).status.value shouldBe 404
        }

    @Test
    fun `only two ZIP files are written at a time, the rest are told to come back`() =
        apiTest {
            val w = world()
            archiveSlots.acquire(2)
            try {
                val r = call(get, "/shoots/${w.shoot}/download", cookie = w.t)
                r.status.value shouldBe 429
                r.headers["Retry-After"] shouldBe "30"
                parse(r.bodyAsText()).str("code") shouldBe "download.busy"
            } finally {
                archiveSlots.release(2)
            }
            // a free slot is given back after each ZIP, also when it failed
            call(get, "/shoots/${w.shoot}/download", cookie = w.t).status.value shouldBe 200
            call(get, "/shoots/nope/download", cookie = w.t).status.value shouldBe 404
            archiveSlots.availablePermits() shouldBe 2
        }
}
