// SPDX-License-Identifier: AGPL-3.0-only
package app.shootbox.adapters.inbound.http

import io.kotest.matchers.shouldBe
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpMethod
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import org.junit.jupiter.api.Test
import java.time.Duration

class ReviewApiTest {
    private val put = HttpMethod.Put
    private val get = HttpMethod.Get
    private val post = HttpMethod.Post

    private class Fixture(
        val t: String,
        val shoot: String,
        val a1: String,
        val a2: String,
    )

    private suspend fun Api.fixture(): Fixture {
        val t = token("han")
        val s = newShoot(t)
        return Fixture(
            t,
            s,
            uploadFile(t, s, "IMG_1.jpg", TestFiles.jpeg(100, 100)),
            uploadFile(t, s, "IMG_2.jpg", TestFiles.jpeg(100, 100)),
        )
    }

    private suspend fun Api.key(
        t: String,
        scopes: String,
        shoot: String? = null,
    ): String {
        val shoots = shoot?.let { ""","shootIds":["$it"]""" }.orEmpty()
        return parse(
            call(post, "/api-keys", """{"name":"k","scopes":$scopes$shoots}""", cookie = t).bodyAsText(),
        ).str("secret")!!
    }

    private fun JsonElement.field(name: String) = jsonObject[name]!!

    // ---- single marks ----

    @Test
    fun `each mark returns the state, bumps the version once, and a repeat is a no-op`() =
        apiTest {
            val f = fixture()
            val r = call(put, "/assets/${f.a1}/rating", """{"stars":4}""", cookie = f.t)
            r.status.value shouldBe 200
            conforms("/assets/{assetId}/rating", "put", r, "ReviewState")
            val s = parse(r.bodyAsText())
            s.str("assetId") shouldBe f.a1
            s.str("stars") shouldBe "4"
            s.labels("labels") shouldBe emptyList()
            s.str("flag") shouldBe "null"
            s.str("liked") shouldBe "false"
            s.str("version") shouldBe "1"
            s.str("updatedBy") shouldBe "Han Solo"

            parse(
                call(put, "/assets/${f.a1}/rating", """{"stars":4}""", cookie = f.t).bodyAsText(),
            ).str("version") shouldBe
                "1"

            val l = call(put, "/assets/${f.a1}/labels", """{"labels":["green"]}""", cookie = f.t)
            conforms("/assets/{assetId}/labels", "put", l, "ReviewState")
            parse(l.bodyAsText()).let {
                it.labels("labels") shouldBe listOf("green")
                it.str("stars") shouldBe "4"
                it.str("version") shouldBe "2"
            }
            val fl = call(put, "/assets/${f.a1}/flag", """{"flag":"maybe"}""", cookie = f.t)
            conforms("/assets/{assetId}/flag", "put", fl, "ReviewState")
            parse(fl.bodyAsText()).str("flag") shouldBe "maybe"
            val li = call(put, "/assets/${f.a1}/like", """{"liked":true}""", cookie = f.t)
            conforms("/assets/{assetId}/like", "put", li, "ReviewState")
            parse(li.bodyAsText()).let {
                it.str("liked") shouldBe "true"
                it.str("version") shouldBe "4"
            }
        }

    @Test
    fun `null clears a label or a flag and 0 stars clears the rating`() =
        apiTest {
            val f = fixture()
            call(put, "/assets/${f.a1}/rating", """{"stars":3}""", cookie = f.t)
            call(put, "/assets/${f.a1}/labels", """{"labels":["red"]}""", cookie = f.t)
            call(put, "/assets/${f.a1}/flag", """{"flag":"no"}""", cookie = f.t)
            parse(
                call(put, "/assets/${f.a1}/labels", """{"labels":[]}""", cookie = f.t).bodyAsText(),
            ).labels("labels") shouldBe
                emptyList()
            parse(
                call(put, "/assets/${f.a1}/flag", """{"flag":null}""", cookie = f.t).bodyAsText(),
            ).str("flag") shouldBe
                "null"
            val last = call(put, "/assets/${f.a1}/rating", """{"stars":0}""", cookie = f.t)
            parse(last.bodyAsText()).let {
                it.str("stars") shouldBe "0"
                it.str("version") shouldBe "6"
            }
        }

    @Test
    fun `bad values are refused with a field and a message key`() =
        apiTest {
            val f = fixture()

            suspend fun bad(
                what: String,
                body: String,
                field: String,
                code: String,
            ) {
                val r = call(put, "/assets/${f.a1}/$what", body, cookie = f.t)
                r.status.value shouldBe 422
                conforms("/assets/{assetId}/$what", "put", r, "Problem")
                val e = parse(r.bodyAsText()).field("errors").jsonArray.single()
                e.str("field") shouldBe field
                e.str("code") shouldBe code
            }
            bad("rating", """{"stars":6}""", "stars", "review.stars.invalid")
            bad("rating", """{"stars":-1}""", "stars", "review.stars.invalid")
            bad("rating", """{"stars":"3"}""", "stars", "review.stars.invalid")
            bad("rating", """{"stars":2.5}""", "stars", "review.stars.invalid")
            bad("rating", """{"stars":null}""", "stars", "review.stars.invalid")
            bad("rating", "{}", "stars", "review.stars.required")
            bad("labels", """{"labels":["orange"]}""", "labels", "review.labels.invalid")
            bad("labels", """{"labels":["RED"]}""", "labels", "review.labels.invalid")
            bad("labels", """{"labels":["red","red"]}""", "labels", "review.labels.invalid")
            bad("labels", """{"labels":[1]}""", "labels", "review.labels.invalid")
            bad("labels", """{"labels":"red"}""", "labels", "review.labels.invalid")
            bad("labels", """{"labels":null}""", "labels", "review.labels.invalid")
            bad("labels", """{"label":"red"}""", "labels", "review.labels.required")
            bad("labels", "{}", "labels", "review.labels.required")
            bad("flag", """{"flag":"pick"}""", "flag", "review.flag.invalid")
            bad("like", """{"liked":"yes"}""", "liked", "review.liked.invalid")
            bad("like", """{"liked":null}""", "liked", "review.liked.invalid")
            bad("like", "{}", "liked", "review.liked.required")
            call(put, "/assets/${f.a1}/rating", "[1]", cookie = f.t).status.value shouldBe 400
            call(put, "/assets/${f.a1}/rating", "not json", cookie = f.t).status.value shouldBe 400
            // nothing was stored
            parse(call(get, "/shoots/${f.shoot}/reviews", cookie = f.t).bodyAsText()).items().size shouldBe 0
        }

    @Test
    fun `only signed-in staff of the organization may mark`() =
        apiTest {
            val f = fixture()
            val body = """{"stars":2}"""
            call(put, "/assets/${f.a1}/rating", body).status.value shouldBe 401
            call(put, "/assets/${f.a1}/rating", body, cookie = token("leia")).status.value shouldBe 403
            call(put, "/assets/${f.a1}/rating", body, cookie = token("lando")).status.value shouldBe 404
            call(put, "/assets/00000000-0000-4000-8000-0000000000ff/rating", body, cookie = f.t).status.value shouldBe
                404
            call(put, "/assets/nope/rating", body, cookie = f.t).status.value shouldBe 404
            call(put, "/assets/${f.a1}/rating", body, cookie = token("rey")).status.value shouldBe 200
        }

    @Test
    fun `marks need a write or labels scope and respect the shoots of the key`() =
        apiTest {
            val f = fixture()
            val other = newShoot(f.t, "Other")
            val inOther = uploadFile(f.t, other, "O.jpg", TestFiles.jpeg(100, 100))
            val body = """{"stars":5}"""
            val readOnly = key(f.t, """["read"]""")
            call(put, "/assets/${f.a1}/rating", body, bearer = readOnly).let {
                it.status.value shouldBe 403
                parse(it.bodyAsText()).str("code") shouldBe "auth.scope_missing"
            }
            val labels = key(f.t, """["labels"]""", f.shoot)
            call(put, "/assets/${f.a1}/rating", body, bearer = labels).status.value shouldBe 200
            call(put, "/assets/$inOther/rating", body, bearer = labels).status.value shouldBe 404
            parse(
                call(get, "/shoots/${f.shoot}/reviews", cookie = f.t).bodyAsText(),
            ).items().single().str("state", "updatedBy") shouldBe
                "Han Solo"
            call(put, "/assets/${f.a2}/rating", body, bearer = key(f.t, """["write"]""")).status.value shouldBe 200
        }

    // ---- pull ----

    @Test
    fun `pull returns marked files with name, hash and state, filtered, and a cursor`() =
        apiTest {
            val f = fixture()
            call(put, "/assets/${f.a1}/rating", """{"stars":5}""", cookie = f.t)
            harness.clock.advance(Duration.ofSeconds(10))
            call(put, "/assets/${f.a2}/rating", """{"stars":2}""", cookie = f.t)
            call(put, "/assets/${f.a2}/labels", """{"labels":["blue"]}""", cookie = f.t)

            val r = call(get, "/shoots/${f.shoot}/reviews", cookie = f.t)
            r.status.value shouldBe 200
            conforms("/shoots/{shootId}/reviews", "get", r, "ReviewDelta")
            val body = parse(r.bodyAsText())
            body.items().map { it.str("filename") } shouldBe listOf("IMG_1.jpg", "IMG_2.jpg")
            body.items()[0].str("contentHash")!!.length shouldBe 64
            body.items()[1].labels("state", "labels") shouldBe listOf("blue")
            val cursor = body.str("nextCursor")!!

            suspend fun names(query: String) =
                parse(
                    call(get, "/shoots/${f.shoot}/reviews?$query", cookie = f.t).bodyAsText(),
                ).items().map { it.str("filename") }
            names("minStars=3") shouldBe listOf("IMG_1.jpg")
            names("labels=blue") shouldBe listOf("IMG_2.jpg")
            names("flag=yes") shouldBe emptyList()
            names("since=$cursor") shouldBe listOf("IMG_2.jpg") // the newest item may come again

            harness.clock.advance(Duration.ofSeconds(1))
            call(put, "/assets/${f.a1}/like", """{"liked":true}""", cookie = f.t)
            names("since=$cursor") shouldBe listOf("IMG_2.jpg", "IMG_1.jpg")
            val empty =
                parse(call(get, "/shoots/${f.shoot}/reviews?since=r1-99999999999999", cookie = f.t).bodyAsText())
            empty.items().size shouldBe 0
            empty.str("nextCursor") shouldBe "r1-99999999999999"
        }

    @Test
    fun `pull refuses bad parameters and unknown shoots`() =
        apiTest {
            val f = fixture()

            suspend fun bad(
                query: String,
                field: String,
            ) {
                val r = call(get, "/shoots/${f.shoot}/reviews?$query", cookie = f.t)
                r.status.value shouldBe 422
                parse(r.bodyAsText())
                    .field("errors")
                    .jsonArray
                    .single()
                    .str("field") shouldBe field
            }
            bad("since=abc", "since")
            bad("since=r1--5", "since")
            bad("minStars=0", "minStars")
            bad("minStars=6", "minStars")
            bad("labels=pink", "labels")
            bad("labels=red,red", "labels")
            bad("labels=red,", "labels")
            bad("labels=", "labels")
            bad("flag=pick", "flag")
            call(get, "/shoots/00000000-0000-4000-8000-0000000000ff/reviews", cookie = f.t).status.value shouldBe 404
            call(get, "/shoots/x/reviews", cookie = f.t).status.value shouldBe 404
            call(get, "/shoots/${f.shoot}/reviews", cookie = token("lando")).status.value shouldBe 404
            call(get, "/shoots/${f.shoot}/reviews", cookie = token("leia")).status.value shouldBe 403
            call(get, "/shoots/${f.shoot}/reviews").status.value shouldBe 401
        }

    @Test
    fun `an editor key with read and labels scopes can sync, a labels-only key can too`() =
        apiTest {
            val f = fixture()
            val editor = key(f.t, """["read","labels"]""", f.shoot)
            call(put, "/assets/${f.a1}/rating", """{"stars":3}""", bearer = editor).status.value shouldBe 200
            call(get, "/shoots/${f.shoot}/reviews", bearer = editor).status.value shouldBe 200
            call(get, "/shoots/${f.shoot}/reviews", bearer = key(f.t, """["labels"]""")).status.value shouldBe 200
            val other = newShoot(f.t, "Other")
            call(get, "/shoots/$other/reviews", bearer = editor).status.value shouldBe 404
        }

    // ---- apply ----

    private fun change(
        asset: String,
        base: Long,
        extra: String,
    ) = """{"assetId":"$asset","baseVersion":$base,$extra}"""

    private fun apply(
        resolution: String?,
        vararg changes: String,
    ) = """{${resolution?.let { """"resolution":"$it",""" }.orEmpty()}"changes":[${changes.joinToString(",")}]}"""

    @Test
    fun `an editor pulls, pushes with the version it saw, and a second push with the old version conflicts`() =
        apiTest {
            val f = fixture()
            val first =
                call(
                    post,
                    "/shoots/${f.shoot}/reviews:apply",
                    apply(
                        null,
                        change(f.a1, 0, """"stars":4,"labels":["green"]"""),
                        change(f.a2, 0, """"flag":"yes","liked":true"""),
                    ),
                    cookie = f.t,
                )
            first.status.value shouldBe 200
            conforms("/shoots/{shootId}/reviews:apply", "post", first, "ReviewApplyResult")
            val applied = parse(first.bodyAsText()).field("applied").jsonArray
            applied.map { it.str("version") } shouldBe listOf("1", "1")
            applied[0].labels("labels") shouldBe listOf("green")
            applied[1].str("liked") shouldBe "true"
            parse(first.bodyAsText()).field("conflicts").jsonArray.size shouldBe 0

            // the photographer changes IMG_1 on the web while the editor still has version 1
            call(put, "/assets/${f.a1}/rating", """{"stars":2}""", cookie = f.t)

            val stale =
                call(
                    post,
                    "/shoots/${f.shoot}/reviews:apply",
                    apply("report", change(f.a1, 1, """"stars":5,"labels":[]"""), change(f.a2, 1, """"stars":3""")),
                    cookie = f.t,
                )
            conforms("/shoots/{shootId}/reviews:apply", "post", stale, "ReviewApplyResult")
            val out = parse(stale.bodyAsText())
            val c = out.field("conflicts").jsonArray.single()
            c.str("assetId") shouldBe f.a1
            c.str("local", "stars") shouldBe "5"
            c.labels("local", "labels") shouldBe emptyList()
            c.str("local", "baseVersion") shouldBe "1"
            c.str("remote", "stars") shouldBe "2"
            c.str("remote", "version") shouldBe "2"
            out
                .field("applied")
                .jsonArray
                .single()
                .str("assetId") shouldBe f.a2
            parse(
                call(get, "/shoots/${f.shoot}/reviews?minStars=2&labels=green", cookie = f.t).bodyAsText(),
            ).items().single().str("state", "stars") shouldBe
                "2"
        }

    @Test
    fun `prefer-local overwrites and prefer-remote keeps the server state`() =
        apiTest {
            val f = fixture()
            call(put, "/assets/${f.a1}/rating", """{"stars":2}""", cookie = f.t)
            call(put, "/assets/${f.a2}/rating", """{"stars":2}""", cookie = f.t)

            val local =
                parse(
                    call(
                        post,
                        "/shoots/${f.shoot}/reviews:apply",
                        apply("prefer-local", change(f.a1, 0, """"stars":5""")),
                        cookie = f.t,
                    ).bodyAsText(),
                )
            local.field("conflicts").jsonArray.size shouldBe 0
            local
                .field("applied")
                .jsonArray
                .single()
                .str("stars") shouldBe "5"
            local
                .field("applied")
                .jsonArray
                .single()
                .str("version") shouldBe "2"

            val remote =
                call(
                    post,
                    "/shoots/${f.shoot}/reviews:apply",
                    apply("prefer-remote", change(f.a2, 0, """"stars":5""")),
                    cookie = f.t,
                )
            conforms("/shoots/{shootId}/reviews:apply", "post", remote, "ReviewApplyResult")
            val r = parse(remote.bodyAsText())
            r.field("conflicts").jsonArray.size shouldBe 0
            r
                .field("applied")
                .jsonArray
                .single()
                .str("stars") shouldBe "2"
            parse(call(get, "/shoots/${f.shoot}/reviews?minStars=5", cookie = f.t).bodyAsText()).items().map {
                it.str("assetId")
            } shouldBe
                listOf(f.a1)
        }

    @Test
    fun `an unchanged push does not change versions or conflict`() =
        apiTest {
            val f = fixture()
            call(post, "/shoots/${f.shoot}/reviews:apply", apply(null, change(f.a1, 0, """"stars":4""")), cookie = f.t)
            val again =
                parse(
                    call(
                        post,
                        "/shoots/${f.shoot}/reviews:apply",
                        apply(null, change(f.a1, 1, """"stars":4""")),
                        cookie = f.t,
                    ).bodyAsText(),
                )
            again
                .field("applied")
                .jsonArray
                .single()
                .str("version") shouldBe "1"
            parse(
                call(post, "/shoots/${f.shoot}/reviews:apply", apply(null), cookie = f.t).bodyAsText(),
            ).field("applied").jsonArray.size shouldBe
                0
        }

    @Test
    fun `apply refuses the whole request when something is wrong, and applies nothing`() =
        apiTest {
            val f = fixture()
            val other = newShoot(f.t, "Other")
            val inOther = uploadFile(f.t, other, "O.jpg", TestFiles.jpeg(100, 100))

            suspend fun bad(
                body: String,
                vararg expected: Pair<String, String>,
            ) {
                val r = call(post, "/shoots/${f.shoot}/reviews:apply", body, cookie = f.t)
                r.status.value shouldBe 422
                conforms("/shoots/{shootId}/reviews:apply", "post", r, "Problem")
                parse(r.bodyAsText()).field("errors").jsonArray.map { it.str("field")!! to it.str("code")!! } shouldBe
                    expected.toList()
            }
            bad(
                """{"changes":[${change(f.a1, 0, """"stars":3""")},${change(inOther, 0, """"stars":3""")}]}""",
                "changes[1].assetId" to "review.asset.unknown",
            )
            bad(
                """{"changes":[${change(f.a1, 0, """"stars":3""")},${change(f.a1, 0, """"stars":4""")}]}""",
                "changes[1].assetId" to "review.asset.duplicate",
            )
            bad("""{"changes":[{"assetId":"nope","baseVersion":0}]}""", "changes[0].assetId" to "review.asset.unknown")
            bad("""{"changes":[{"assetId":"${f.a1}"}]}""", "changes[0].baseVersion" to "review.base_version.invalid")
            bad(
                """{"changes":[{"assetId":"${f.a1}","baseVersion":-1}]}""",
                "changes[0].baseVersion" to "review.base_version.invalid",
            )
            bad(
                """{"changes":[${change(f.a1, 0, """"stars":9,"labels":["x"],"flag":1,"liked":"y"""")}]}""",
                "changes[0].stars" to "review.stars.invalid",
                "changes[0].labels" to "review.labels.invalid",
                "changes[0].flag" to "review.flag.invalid",
                "changes[0].liked" to "review.liked.invalid",
            )
            bad("""{"changes":[3]}""", "changes[0]" to "review.change.invalid")
            bad("{}", "changes" to "review.changes.required")
            bad("""{"resolution":"overwrite","changes":[]}""", "resolution" to "review.resolution.invalid")
            val many = List(1001) { change(f.a1, 0, """"stars":1""") }
            call(
                post,
                "/shoots/${f.shoot}/reviews:apply",
                """{"changes":[${many.joinToString(",")}]}""",
                cookie = f.t,
            ).let {
                it.status.value shouldBe 422
                parse(it.bodyAsText())
                    .field("errors")
                    .jsonArray
                    .single()
                    .str("code") shouldBe "review.changes.too_many"
            }
            parse(call(get, "/shoots/${f.shoot}/reviews", cookie = f.t).bodyAsText()).items().size shouldBe 0
        }

    @Test
    fun `apply needs staff, a scope, and a shoot the key may use`() =
        apiTest {
            val f = fixture()
            val body = apply(null, change(f.a1, 0, """"stars":1"""))
            val path = "/shoots/${f.shoot}/reviews:apply"
            call(post, path, body).status.value shouldBe 401
            call(post, path, body, cookie = token("leia")).status.value shouldBe 403
            call(post, path, body, cookie = token("lando")).status.value shouldBe 404
            call(post, path, body, bearer = key(f.t, """["read"]""")).status.value shouldBe 403
            call(post, path, body, bearer = key(f.t, """["labels"]""", newShoot(f.t, "Other"))).status.value shouldBe
                404
            call(post, path, body, bearer = key(f.t, """["labels"]""", f.shoot)).status.value shouldBe 200
            call(
                post,
                "/shoots/00000000-0000-4000-8000-0000000000ff/reviews:apply",
                body,
                cookie = f.t,
            ).status.value shouldBe
                404
        }

    @Test
    fun `marks are removed with the asset and show in the audit log`() =
        apiTest {
            val f = fixture()
            call(put, "/assets/${f.a1}/rating", """{"stars":4}""", cookie = f.t)
            call(post, "/shoots/${f.shoot}/reviews:apply", apply(null, change(f.a2, 0, """"stars":1""")), cookie = f.t)
            val actions =
                harness.persistence.dataSource.connection.use { c ->
                    c
                        .createStatement()
                        .executeQuery(
                            "SELECT action FROM audit_log WHERE action LIKE 'review.%' ORDER BY at",
                        ).use { rs ->
                            generateSequence { if (rs.next()) rs.getString(1) else null }.toList()
                        }
                }
            actions shouldBe listOf("review.changed", "review.applied")
            call(HttpMethod.Delete, "/assets/${f.a1}", cookie = f.t).status.value shouldBe 204
            parse(
                call(get, "/shoots/${f.shoot}/reviews", cookie = f.t).bodyAsText(),
            ).items().map { it.str("filename") } shouldBe
                listOf("IMG_2.jpg")
        }

    // ---- asset list ----

    @Test
    fun `assets carry a review summary and the list filters, sorts and counts by it`() =
        apiTest {
            val f = fixture()
            val a3 = uploadFile(f.t, f.shoot, "IMG_3.jpg", TestFiles.jpeg(100, 100))
            uploadFile(f.t, f.shoot, "CLIP.mp4", TestFiles.mp4(), "video/mp4")
            call(put, "/assets/${f.a1}/rating", """{"stars":5}""", cookie = f.t)
            call(put, "/assets/${f.a1}/like", """{"liked":true}""", cookie = f.t)
            call(put, "/assets/${f.a2}/rating", """{"stars":3}""", cookie = f.t)
            call(put, "/assets/${f.a2}/labels", """{"labels":["red"]}""", cookie = f.t)
            call(put, "/assets/$a3/flag", """{"flag":"yes"}""", cookie = f.t)

            val r = call(get, "/shoots/${f.shoot}/assets", cookie = f.t)
            r.status.value shouldBe 200
            conforms("/shoots/{shootId}/assets", "get", r, "AssetPage")
            val page = parse(r.bodyAsText())
            page.items().map { it.str("filename") } shouldBe listOf("CLIP.mp4", "IMG_1.jpg", "IMG_2.jpg", "IMG_3.jpg")
            val byName = page.items().associateBy { it.str("filename")!! }
            byName.getValue("IMG_1.jpg").let {
                it.str("review", "stars") shouldBe "5.0"
                it.str("review", "likes") shouldBe "1"
                it.str("review", "comments") shouldBe "0"
                it.str("review", "mine", "version") shouldBe "2"
                it.str("review", "mine", "liked") shouldBe "true"
            }
            byName.getValue("IMG_2.jpg").labels("review", "labels") shouldBe listOf("red")
            byName.getValue("IMG_3.jpg").str("review", "flag") shouldBe "yes"
            byName.getValue("CLIP.mp4").let {
                it.str("review", "stars") shouldBe "0.0"
                it.str("review", "mine") shouldBe null
            }
            page.field("counts").let {
                it.str("all") shouldBe "4"
                it.str("starsFourUp") shouldBe "1"
                it.str("liked") shouldBe "1"
                it.str("video") shouldBe "1"
                it.str("withComments") shouldBe "0"
                it.str("labels", "red") shouldBe "1"
                it.str("labels", "blue") shouldBe "0"
                it.str("labelled") shouldBe "1"
                it.str("flags", "yes") shouldBe "1"
            }

            suspend fun names(query: String) =
                parse(call(get, "/shoots/${f.shoot}/assets?$query", cookie = f.t).bodyAsText()).items().map {
                    it.str("filename")
                }
            names("minStars=3") shouldBe listOf("IMG_1.jpg", "IMG_2.jpg")
            names("minStars=4") shouldBe listOf("IMG_1.jpg")
            names("labels=red") shouldBe listOf("IMG_2.jpg")
            names("hasLabel=true") shouldBe listOf("IMG_2.jpg")
            names("hasLabel=false") shouldBe listOf("CLIP.mp4", "IMG_1.jpg", "IMG_3.jpg")
            names("flag=yes") shouldBe listOf("IMG_3.jpg")
            names("liked=true") shouldBe listOf("IMG_1.jpg")
            names("liked=false") shouldBe listOf("CLIP.mp4", "IMG_2.jpg", "IMG_3.jpg")
            names("hasComments=true") shouldBe emptyList()
            names("kind=video&hasComments=false") shouldBe listOf("CLIP.mp4")
            names("sort=stars") shouldBe listOf("IMG_1.jpg", "IMG_2.jpg", "CLIP.mp4", "IMG_3.jpg")
            names("sort=likes") shouldBe listOf("IMG_1.jpg", "CLIP.mp4", "IMG_2.jpg", "IMG_3.jpg")
        }

    @Test
    fun `an asset can have several labels, which are listed, counted and filtered by any of them`() =
        apiTest {
            val f = fixture()
            val third = uploadFile(f.t, f.shoot, "IMG_3.jpg", TestFiles.jpeg(100, 100))
            uploadFile(f.t, f.shoot, "IMG_4.jpg", TestFiles.jpeg(100, 100)) // nobody marks this one
            // the order in the request does not matter, the answer is red, yellow, green, blue, purple
            val r = call(put, "/assets/${f.a1}/labels", """{"labels":["purple","red","green"]}""", cookie = f.t)
            r.status.value shouldBe 200
            conforms("/assets/{assetId}/labels", "put", r, "ReviewState")
            parse(r.bodyAsText()).labels("labels") shouldBe listOf("red", "green", "purple")
            call(put, "/assets/${f.a2}/labels", """{"labels":["green"]}""", cookie = f.t)
            call(put, "/assets/$third/labels", """{"labels":["blue"]}""", cookie = f.t)
            // the same set again is no change
            parse(
                call(
                    put,
                    "/assets/${f.a1}/labels",
                    """{"labels":["green","purple","red"]}""",
                    cookie = f.t,
                ).bodyAsText(),
            ).str("version") shouldBe "1"

            val page = parse(call(get, "/shoots/${f.shoot}/assets", cookie = f.t).bodyAsText())
            val byName = page.items().associateBy { it.str("filename")!! }
            byName.getValue("IMG_1.jpg").labels("review", "labels") shouldBe listOf("red", "green", "purple")
            byName.getValue("IMG_1.jpg").labels("review", "mine", "labels") shouldBe listOf("red", "green", "purple")
            byName.getValue("IMG_4.jpg").labels("review", "labels") shouldBe emptyList()
            // a photo counts under each of its colors
            page.field("counts").let {
                it.str("labels", "red") shouldBe "1"
                it.str("labels", "green") shouldBe "2"
                it.str("labels", "purple") shouldBe "1"
                it.str("labels", "blue") shouldBe "1"
                it.str("labels", "yellow") shouldBe "0"
                it.str("labelled") shouldBe "3" // not the 5 of the colors above
            }

            suspend fun names(query: String) =
                parse(call(get, "/shoots/${f.shoot}/assets?$query", cookie = f.t).bodyAsText()).items().map {
                    it.str("filename")
                }
            names("labels=purple") shouldBe listOf("IMG_1.jpg")
            names("labels=green") shouldBe listOf("IMG_1.jpg", "IMG_2.jpg")
            names("labels=red,blue") shouldBe listOf("IMG_1.jpg", "IMG_3.jpg") // any of them
            names("labels=yellow,blue") shouldBe listOf("IMG_3.jpg")
            names("labels=yellow") shouldBe emptyList()
            names("hasLabel=true") shouldBe listOf("IMG_1.jpg", "IMG_2.jpg", "IMG_3.jpg")
            names("hasLabel=false") shouldBe listOf("IMG_4.jpg")

            // an empty list clears them
            parse(call(put, "/assets/${f.a1}/labels", """{"labels":[]}""", cookie = f.t).bodyAsText())
                .labels("labels") shouldBe emptyList()
            names("labels=red,purple") shouldBe emptyList()
        }

    @Test
    fun `sorted pages continue where they stopped and counts come only with the first page`() =
        apiTest {
            val f = fixture()
            val third = uploadFile(f.t, f.shoot, "IMG_3.jpg", TestFiles.jpeg(100, 100))
            call(put, "/assets/$third/rating", """{"stars":4}""", cookie = f.t)
            call(put, "/assets/${f.a2}/rating", """{"stars":4}""", cookie = f.t)

            val first = parse(call(get, "/shoots/${f.shoot}/assets?sort=stars&limit=2", cookie = f.t).bodyAsText())
            first.items().map { it.str("filename") } shouldBe listOf("IMG_2.jpg", "IMG_3.jpg")
            first.str("counts", "all") shouldBe "3"
            val cursor = first.str("nextCursor")!!
            val secondResponse = call(get, "/shoots/${f.shoot}/assets?sort=stars&limit=2&cursor=$cursor", cookie = f.t)
            conforms("/shoots/{shootId}/assets", "get", secondResponse, "AssetPage")
            val second = parse(secondResponse.bodyAsText())
            second.items().map { it.str("filename") } shouldBe listOf("IMG_1.jpg")
            second.jsonObject.containsKey("counts") shouldBe false
            second.jsonObject.containsKey("nextCursor") shouldBe false
        }

    @Test
    fun `a single asset has its review summary and bad list filters are refused`() =
        apiTest {
            val f = fixture()
            call(put, "/assets/${f.a1}/rating", """{"stars":2}""", cookie = f.t)
            val r = call(get, "/assets/${f.a1}", cookie = f.t)
            conforms("/assets/{assetId}", "get", r, "Asset")
            parse(r.bodyAsText()).str("review", "stars") shouldBe "2.0"
            parse(call(get, "/assets/${f.a2}", cookie = f.t).bodyAsText()).str("review", "stars") shouldBe "0.0"

            for ((query, field) in listOf(
                "minStars=0" to "minStars",
                "minStars=x" to "minStars",
                "labels=pink" to "labels",
                "flag=pick" to "flag",
                "liked=yes" to "liked",
                "hasComments=1" to "hasComments",
                "sort=best" to "sort",
            )) {
                val bad = call(get, "/shoots/${f.shoot}/assets?$query", cookie = f.t)
                bad.status.value shouldBe 422
                parse(bad.bodyAsText())
                    .field("errors")
                    .jsonArray
                    .single()
                    .str("field") shouldBe field
            }
        }
}
