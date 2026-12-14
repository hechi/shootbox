// SPDX-License-Identifier: AGPL-3.0-only
package app.shootbox.adapters.inbound.http

import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpMethod
import org.junit.jupiter.api.Test
import java.time.Duration

class ShootApiTest {
    private val post = HttpMethod.Post
    private val get = HttpMethod.Get
    private val patch = HttpMethod.Patch
    private val delete = HttpMethod.Delete

    private suspend fun Api.create(
        t: String,
        name: String,
        extra: String = "",
    ): String {
        harness.clock.advance(Duration.ofSeconds(1))
        val r = call(post, "/shoots", """{"name":"$name","mode":"collaboration"$extra}""", cookie = t)
        r.status.value shouldBe 201
        return parse(r.bodyAsText()).str("id")!!
    }

    @Test
    fun `create returns a draft shoot with default tools that matches the schema`() =
        apiTest {
            val t = token("han")
            val r =
                call(
                    post,
                    "/shoots",
                    """{"name":"  Summer campaign ","clientName":"Tatooine Sports","mode":"collaboration","tags":["summer"]}""",
                    cookie = t,
                )
            r.status.value shouldBe 201
            conforms("/shoots", "post", r, "Shoot")
            val s = parse(r.bodyAsText())
            s.str("name") shouldBe "Summer campaign"
            s.str("status") shouldBe "draft"
            s.str("assetCount") shouldBe "0"
            s.str("enabledTools", "stars") shouldBe "true"
            s.str("enabledTools", "colorLabels") shouldBe "true"
            s.str("enabledTools", "downloads") shouldBe "false"
            s.str("enabledTools", "coloredFlags") shouldBe "true"
        }

    @Test
    fun `colored flags can be switched off and on again per shoot and the setting stays`() =
        apiTest {
            val t = token("han")
            val id = create(t, "Flags")
            val off = call(patch, "/shoots/$id", """{"enabledTools":{"coloredFlags":false}}""", cookie = t)
            off.status.value shouldBe 200
            conforms("/shoots/{shootId}", "patch", off, "Shoot")
            parse(off.bodyAsText()).str("enabledTools", "coloredFlags") shouldBe "false"
            parse(off.bodyAsText()).str("enabledTools", "stars") shouldBe "true"
            parse(call(get, "/shoots/$id", cookie = t).bodyAsText()).str("enabledTools", "coloredFlags") shouldBe
                "false"
            call(patch, "/shoots/$id", """{"name":"Renamed"}""", cookie = t)
            parse(call(get, "/shoots/$id", cookie = t).bodyAsText()).str("enabledTools", "coloredFlags") shouldBe
                "false"
            parse(call(patch, "/shoots/$id", """{"enabledTools":{"coloredFlags":true}}""", cookie = t).bodyAsText())
                .str("enabledTools", "coloredFlags") shouldBe "true"
        }

    @Test
    fun `color labels can be switched off per shoot`() =
        apiTest {
            val t = token("han")
            val r =
                call(
                    post,
                    "/shoots",
                    """{"name":"No colors","mode":"presentation","enabledTools":{"colorLabels":false,"downloads":true}}""",
                    cookie = t,
                )
            val s = parse(r.bodyAsText())
            s.str("enabledTools", "colorLabels") shouldBe "false"
            s.str("enabledTools", "downloads") shouldBe "true"
            s.str("enabledTools", "stars") shouldBe "true"
        }

    @Test
    fun `invalid input is a 422 with field codes`() =
        apiTest {
            val t = token("han")
            val empty = call(post, "/shoots", """{"name":"   ","mode":"collaboration"}""", cookie = t)
            empty.status.value shouldBe 422
            conforms("/shoots", "post", empty, "Problem")
            empty.bodyAsText() shouldContain "shoot.name.required"

            val missing = call(post, "/shoots", "{}", cookie = t)
            missing.status.value shouldBe 422
            missing.bodyAsText() shouldContain "mode.required"

            val badMode = call(post, "/shoots", """{"name":"x","mode":"party"}""", cookie = t)
            badMode.status.value shouldBe 422
            badMode.bodyAsText() shouldContain "mode.invalid"

            call(post, "/shoots", """{"name":"${"a".repeat(201)}","mode":"collaboration"}""", cookie = t)
                .bodyAsText() shouldContain "shoot.name.too_long"
        }

    @Test
    fun `every shoot endpoint needs a session`() =
        apiTest {
            listOf(get to "/shoots", post to "/shoots", get to "/shoots/00000000-0000-4000-8000-000000000001")
                .forEach { (m, p) -> call(m, p, "{}").status.value shouldBe 401 }
        }

    @Test
    fun `a client user is forbidden and a collaborator may create`() =
        apiTest {
            call(get, "/shoots", cookie = token("leia")).status.value shouldBe 403
            call(
                post,
                "/shoots",
                """{"name":"x","mode":"collaboration"}""",
                cookie = token("leia"),
            ).status.value shouldBe
                403
            call(
                post,
                "/shoots",
                """{"name":"x","mode":"collaboration"}""",
                cookie = token("rey"),
            ).status.value shouldBe
                201
        }

    @Test
    fun `get returns the shoot and unknown ids are 404`() =
        apiTest {
            val t = token("han")
            val id = create(t, "A")
            val r = call(get, "/shoots/$id", cookie = t)
            r.status.value shouldBe 200
            conforms("/shoots/{shootId}", "get", r, "Shoot")
            val missing = call(get, "/shoots/00000000-0000-4000-8000-0000000000ff", cookie = t)
            missing.status.value shouldBe 404
            conforms("/shoots/{shootId}", "get", missing, "Problem")
            parse(missing.bodyAsText()).str("code") shouldBe "shoot.not_found"
            call(get, "/shoots/not-a-uuid", cookie = t).status.value shouldBe 404
        }

    @Test
    fun `shoots of another organization are invisible`() =
        apiTest {
            val id = create(token("han"), "Secret")
            val other = token("lando")
            call(get, "/shoots/$id", cookie = other).status.value shouldBe 404
            call(patch, "/shoots/$id", """{"name":"x"}""", cookie = other).status.value shouldBe 404
            call(delete, "/shoots/$id", cookie = other).status.value shouldBe 404
            call(get, "/shoots", cookie = other).bodyAsText().let { parse(it).items().size } shouldBe 0
        }

    @Test
    fun `patch changes only the given fields`() =
        apiTest {
            val t = token("han")
            val id = create(t, "Old", ""","clientName":"Naboo Couture","tags":["a"]""")
            val r =
                call(
                    patch,
                    "/shoots/$id",
                    """{"name":"New","status":"collaborating","enabledTools":{"likes":false}}""",
                    cookie = t,
                )
            r.status.value shouldBe 200
            conforms("/shoots/{shootId}", "patch", r, "Shoot")
            val s = parse(r.bodyAsText())
            s.str("name") shouldBe "New"
            s.str("status") shouldBe "collaborating"
            s.str("clientName") shouldBe "Naboo Couture"
            s.str("enabledTools", "likes") shouldBe "false"
            s.str("enabledTools", "stars") shouldBe "true"
            call(patch, "/shoots/$id", """{"status":"nonsense"}""", cookie = t).status.value shouldBe 422
        }

    @Test
    fun `a collaborator cannot archive or purge, an owner can`() =
        apiTest {
            val owner = token("han")
            val rey = token("rey")
            val id = create(owner, "A")
            call(patch, "/shoots/$id", """{"status":"archived"}""", cookie = rey).status.value shouldBe 403
            call(delete, "/shoots/$id", cookie = rey).status.value shouldBe 403
            val del = call(delete, "/shoots/$id", cookie = owner)
            del.status.value shouldBe 204
            conforms("/shoots/{shootId}", "delete", del, null)
            parse(call(get, "/shoots/$id", cookie = owner).bodyAsText()).str("status") shouldBe "archived"
        }

    @Test
    fun `an archived shoot is listed apart, and only an owner or admin brings it back`() =
        apiTest {
            val owner = token("han")
            val rey = token("rey")
            create(owner, "Kept")
            val old = create(owner, "Old job")
            call(delete, "/shoots/$old", cookie = owner).status.value shouldBe 204

            fun names(r: String) = parse(r).items().map { it.str("name") }
            names(call(get, "/shoots", cookie = owner).bodyAsText()) shouldContainExactly listOf("Kept")
            val archived = call(get, "/shoots?status=archived", cookie = owner)
            names(archived.bodyAsText()) shouldContainExactly listOf("Old job")
            parse(archived.bodyAsText())
                .items()
                .single()
                .str("updatedAt")!!
                .startsWith("20") shouldBe true
            // a collaborator may not bring it back, nor change its status in any other way
            call(patch, "/shoots/$old", """{"status":"collaborating"}""", cookie = rey).status.value shouldBe 403
            names(call(get, "/shoots?status=archived", cookie = owner).bodyAsText()) shouldContainExactly
                listOf("Old job")
            // the owner restores it: it is back in the list and out of the archive
            val back = call(patch, "/shoots/$old", """{"status":"collaborating"}""", cookie = owner)
            back.status.value shouldBe 200
            parse(back.bodyAsText()).str("status") shouldBe "collaborating"
            names(call(get, "/shoots", cookie = owner).bodyAsText()) shouldContainExactly listOf("Old job", "Kept")
            names(call(get, "/shoots?status=archived", cookie = owner).bodyAsText()) shouldBe emptyList()
        }

    @Test
    fun `purge deletes the shoot for good and needs an explicit true`() =
        apiTest {
            val owner = token("han")
            val id = create(owner, "A")
            call(delete, "/shoots/$id?purge=maybe", cookie = owner).status.value shouldBe 422
            call(delete, "/shoots/$id?purge=true", cookie = owner).status.value shouldBe 204
            call(get, "/shoots/$id", cookie = owner).status.value shouldBe 404
            call(get, "/shoots?status=archived", cookie = owner).bodyAsText().let { parse(it).items().size } shouldBe 0
        }

    @Test
    fun `list pages newest first through an opaque cursor`() =
        apiTest {
            val t = token("han")
            val names = (1..5).map { "S$it" }
            names.forEach { create(t, it) }
            val seen = mutableListOf<String>()
            var cursor: String? = null
            var pages = 0
            do {
                val r = call(get, "/shoots?limit=2" + (cursor?.let { "&cursor=$it" } ?: ""), cookie = t)
                r.status.value shouldBe 200
                conforms("/shoots", "get", r, "ShootPage")
                val body = parse(r.bodyAsText())
                seen += body.items().map { it.str("name")!! }
                cursor = body.str("nextCursor")
                pages++
            } while (cursor != null)
            seen shouldContainExactly names.reversed()
            pages shouldBe 3
        }

    @Test
    fun `list filters by search, mode and status, and hides archived by default`() =
        apiTest {
            val t = token("han")
            create(t, "Autumn lookbook", ""","clientName":"Naboo Couture"""")
            val b = create(t, "Hartmann wedding")
            call(patch, "/shoots/$b", """{"mode":"presentation"}""", cookie = t)
            val c = create(t, "Old job")
            call(delete, "/shoots/$c", cookie = t)

            suspend fun names(q: String) =
                parse(call(get, "/shoots$q", cookie = t).bodyAsText()).items().map { it.str("name")!! }
            names("") shouldContainExactly listOf("Hartmann wedding", "Autumn lookbook")
            names("?q=naboo") shouldContainExactly listOf("Autumn lookbook")
            names("?mode=presentation") shouldContainExactly listOf("Hartmann wedding")
            names("?status=archived") shouldContainExactly listOf("Old job")
            names("?q=%25") shouldContainExactly emptyList()
        }

    @Test
    fun `bad query parameters are 422`() =
        apiTest {
            val t = token("han")
            call(get, "/shoots?limit=0", cookie = t).status.value shouldBe 422
            call(get, "/shoots?limit=999", cookie = t).status.value shouldBe 422
            call(get, "/shoots?limit=abc", cookie = t).status.value shouldBe 422
            call(get, "/shoots?mode=party", cookie = t).status.value shouldBe 422
            call(get, "/shoots?cursor=@@@", cookie = t).status.value shouldBe 422
        }

    @Test
    fun `state changes are written to the audit log`() =
        apiTest {
            val t = token("han")
            val id = create(t, "A")
            call(patch, "/shoots/$id", """{"name":"B"}""", cookie = t)
            call(delete, "/shoots/$id", cookie = t)
            val actions =
                harness.persistence.dataSource.connection.use { c ->
                    c.createStatement().executeQuery("SELECT action FROM audit_log ORDER BY at, rowid").use { rs ->
                        generateSequence { if (rs.next()) rs.getString(1) else null }.toList()
                    }
                }
            actions shouldContainExactly listOf("auth.login", "shoot.created", "shoot.updated", "shoot.archived")
        }
}
