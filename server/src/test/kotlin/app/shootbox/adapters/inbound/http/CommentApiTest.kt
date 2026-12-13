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

class CommentApiTest {
    private val get = HttpMethod.Get
    private val post = HttpMethod.Post
    private val patch = HttpMethod.Patch
    private val delete = HttpMethod.Delete

    private class World(
        val t: String,
        val shoot: String,
        val photo: String,
        val clip: String,
        val pending: String,
    )

    private suspend fun Api.world(tools: String = "{}"): World {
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
        val photo = uploadFile(t, s, "IMG_1.jpg", TestFiles.jpeg(300, 200))
        val clip = uploadFile(t, s, "CLIP.mp4", TestFiles.mp4(), "video/mp4")
        harness.drainJobs()
        val pending = uploadFile(t, s, "IMG_2.jpg", TestFiles.jpeg(300, 200))
        return World(t, s, photo, clip, pending)
    }

    private suspend fun Api.join(
        w: World,
        name: String,
        body: String = """{"role":"client"}""",
    ): String {
        val link = parse(call(post, "/shoots/${w.shoot}/shares", body, cookie = w.t).bodyAsText())
        val token = link.str("url")!!.substringAfter("/s/")
        return parse(
            call(post, "/share/$token/session", """{"displayName":"$name"}""").bodyAsText(),
        ).str("sessionToken")!!
    }

    private fun guest(session: String) = mapOf("X-Share-Session" to session)

    private fun JsonElement.field(name: String) = jsonObject[name]!!

    private suspend fun Api.comment(
        w: World,
        text: String,
        asset: String = w.photo,
        headers: Map<String, String> = emptyMap(),
    ): JsonElement =
        parse(
            call(
                post,
                "/assets/$asset/comments",
                """{"body":"$text"}""",
                cookie = if (headers.isEmpty()) w.t else null,
                headers = headers,
            ).bodyAsText(),
        )

    // ---- comments ----

    @Test
    fun `a team member comments, lists, edits, resolves and deletes`() =
        apiTest {
            val w = world()
            val r = call(post, "/assets/${w.photo}/comments", """{"body":"  Lovely light  "}""", cookie = w.t)
            r.status.value shouldBe 201
            conforms("/assets/{assetId}/comments", "post", r, "Comment")
            val c = parse(r.bodyAsText())
            c.str("body") shouldBe "Lovely light"
            c.str("author") shouldBe "Han Solo"
            c.str("authorIsClient") shouldBe "false"
            c.str("resolved") shouldBe "false"
            c.str("revision") shouldBe "1"
            c.str("assetId") shouldBe w.photo
            c.jsonObject.containsKey("editedAt") shouldBe false

            harness.clock.advance(Duration.ofMinutes(1))
            val list = call(get, "/assets/${w.photo}/comments", cookie = w.t)
            list.status.value shouldBe 200
            conforms("/assets/{assetId}/comments", "get", list, null)
            parse(list.bodyAsText()).items().single().str("id") shouldBe c.str("id")

            val id = c.str("id")!!
            val edit = call(patch, "/comments/$id", """{"body":"Great light"}""", cookie = w.t)
            conforms("/comments/{commentId}", "patch", edit, "Comment")
            parse(edit.bodyAsText()).let {
                it.str("body") shouldBe "Great light"
                it.str("editedAt")!!.startsWith("20") shouldBe true
            }
            parse(
                call(patch, "/comments/$id", """{"resolved":true}""", cookie = w.t).bodyAsText(),
            ).str("resolved") shouldBe
                "true"
            val del = call(delete, "/comments/$id", cookie = w.t)
            del.status.value shouldBe 204
            conforms("/comments/{commentId}", "delete", del, null)
            call(delete, "/comments/$id", cookie = w.t).status.value shouldBe 404
            parse(call(get, "/assets/${w.photo}/comments", cookie = w.t).bodyAsText()).items().size shouldBe 0
        }

    @Test
    fun `bad comments and bad edits are refused with field errors`() =
        apiTest {
            val w = world()

            suspend fun bad(
                path: String,
                body: String,
                vararg expected: Pair<String, String>,
            ) {
                val r = call(post, path, body, cookie = w.t)
                r.status.value shouldBe 422
                conforms("/assets/{assetId}/comments", "post", r, "Problem")
                parse(r.bodyAsText()).field("errors").jsonArray.map { it.str("field")!! to it.str("code")!! } shouldBe
                    expected.toList()
            }
            val p = "/assets/${w.photo}/comments"
            bad(p, "{}", "body" to "comment.body.required")
            bad(p, """{"body":""}""", "body" to "comment.body.required")
            bad(p, """{"body":"   "}""", "body" to "comment.body.required")
            bad(p, """{"body":7}""", "body" to "comment.body.invalid")
            bad(p, """{"body":"${"x".repeat(4001)}"}""", "body" to "comment.body.too_long")
            bad(p, """{"body":"x","revision":2}""", "revision" to "revision.invalid")
            bad(p, """{"body":"x","revision":"1"}""", "revision" to "revision.invalid")
            bad(p, """{"body":"x","timecode":{"startMs":5}}""", "timecode" to "timecode.not_video")
            bad(
                "/assets/${w.clip}/comments",
                """{"body":"x","timecode":{"startMs":"5"}}""",
                "timecode" to "timecode.invalid",
            )
            bad("/assets/${w.clip}/comments", """{"body":"x","timecode":{}}""", "timecode" to "timecode.invalid")
            bad(
                "/assets/${w.clip}/comments",
                """{"body":"x","timecode":{"startMs":9,"endMs":3}}""",
                "timecode" to "timecode.invalid",
            )
            bad(
                "/assets/${w.clip}/comments",
                """{"body":"x","timecode":{"startMs":99999}}""",
                "timecode" to "timecode.out_of_range",
            )
            bad(
                p,
                """{"body":"","revision":9,"timecode":{"startMs":1}}""",
                "body" to "comment.body.required",
                "revision" to "revision.invalid",
                "timecode" to "timecode.not_video",
            )
            call(post, p, "[]", cookie = w.t).status.value shouldBe 400
            call(post, p, "not json", cookie = w.t).status.value shouldBe 400

            val id = parse(call(post, p, """{"body":"ok"}""", cookie = w.t).bodyAsText()).str("id")!!
            for ((body, field, code) in listOf(
                Triple("{}", "body", "comment.update.empty"),
                Triple("""{"body":""}""", "body", "comment.body.required"),
                Triple("""{"body":3}""", "body", "comment.body.invalid"),
                Triple("""{"resolved":"yes"}""", "resolved", "comment.resolved.invalid"),
            )) {
                val r = call(patch, "/comments/$id", body, cookie = w.t)
                r.status.value shouldBe 422
                parse(r.bodyAsText()).field("errors").jsonArray.single().let {
                    it.str("field") shouldBe field
                    it.str("code") shouldBe code
                }
            }
            parse(call(get, p, cookie = w.t).bodyAsText()).items().size shouldBe 1
        }

    @Test
    fun `a clip comment carries its timecode`() =
        apiTest {
            val w = world()
            val r =
                call(
                    post,
                    "/assets/${w.clip}/comments",
                    """{"body":"Cut here","timecode":{"startMs":300,"endMs":600}}""",
                    cookie = w.t,
                )
            r.status.value shouldBe 201
            conforms("/assets/{assetId}/comments", "post", r, "Comment")
            parse(r.bodyAsText()).let {
                it.str("timecode", "startMs") shouldBe "300"
                it.str("timecode", "endMs") shouldBe "600"
            }
            val point =
                parse(
                    call(
                        post,
                        "/assets/${w.clip}/comments",
                        """{"body":"Here","timecode":{"startMs":0}}""",
                        cookie = w.t,
                    ).bodyAsText(),
                )
            point.field("timecode").jsonObject.containsKey("endMs") shouldBe false
        }

    @Test
    fun `access to comments follows access to the asset`() =
        apiTest {
            val w = world()
            val c = comment(w, "hi")
            val id = c.str("id")!!
            val p = "/assets/${w.photo}/comments"
            call(get, p).status.value shouldBe 401
            call(post, p, """{"body":"x"}""").status.value shouldBe 401
            call(get, p, cookie = token("leia")).status.value shouldBe 403
            call(post, p, """{"body":"x"}""", cookie = token("leia")).status.value shouldBe 403
            call(get, p, cookie = token("lando")).status.value shouldBe 404
            call(post, p, """{"body":"x"}""", cookie = token("lando")).status.value shouldBe 404
            call(patch, "/comments/$id", """{"resolved":true}""", cookie = token("lando")).status.value shouldBe 404
            call(delete, "/comments/$id", cookie = token("lando")).status.value shouldBe 404
            call(get, "/assets/00000000-0000-4000-8000-0000000000ff/comments", cookie = w.t).status.value shouldBe 404
            call(get, "/assets/nope/comments", cookie = w.t).status.value shouldBe 404
            call(patch, "/comments/nope", """{"resolved":true}""", cookie = w.t).status.value shouldBe 404
            call(post, p, """{"body":"from rey"}""", cookie = token("rey")).status.value shouldBe 201

            val read =
                parse(
                    call(post, "/api-keys", """{"name":"k","scopes":["read"]}""", cookie = w.t).bodyAsText(),
                ).str("secret")!!
            call(get, p, bearer = read).status.value shouldBe 200
            call(post, p, """{"body":"x"}""", bearer = read).status.value shouldBe 403
            val write =
                parse(
                    call(post, "/api-keys", """{"name":"k","scopes":["write"]}""", cookie = w.t).bodyAsText(),
                ).str("secret")!!
            call(post, p, """{"body":"from the CLI"}""", bearer = write).status.value shouldBe 201
        }

    private suspend fun Api.comment(
        w: World,
        text: String,
    ) = comment(w, text, w.photo)

    // ---- guests ----

    @Test
    fun `guests and the team talk on the same asset and guests only manage their own words`() =
        apiTest {
            val w = world()
            val lando = join(w, "Lando C.")
            val leia = join(w, "Leia O.", """{"role":"collaborator"}""")
            val team = comment(w, "From the photographer")
            harness.clock.advance(Duration.ofSeconds(1))

            val mine =
                call(post, "/assets/${w.photo}/comments", """{"body":"Please brighten"}""", headers = guest(lando))
            mine.status.value shouldBe 201
            conforms("/assets/{assetId}/comments", "post", mine, "Comment")
            val c = parse(mine.bodyAsText())
            c.str("author") shouldBe "Lando C."
            c.str("authorIsClient") shouldBe "true"
            val id = c.str("id")!!
            harness.clock.advance(Duration.ofSeconds(1))
            parse(
                call(
                    post,
                    "/assets/${w.photo}/comments",
                    """{"body":"Same here"}""",
                    headers = guest(leia),
                ).bodyAsText(),
            ).str("authorIsClient") shouldBe
                "false"

            parse(call(get, "/assets/${w.photo}/comments", headers = guest(leia)).bodyAsText()).items().map {
                it.str("author")
            } shouldBe
                listOf("Han Solo", "Lando C.", "Leia O.")

            // another guest may not touch it, the author may
            call(patch, "/comments/$id", """{"body":"Hijacked"}""", headers = guest(leia)).status.value shouldBe 403
            call(patch, "/comments/$id", """{"resolved":true}""", headers = guest(leia)).let {
                it.status.value shouldBe 403
                parse(it.bodyAsText()).str("code") shouldBe "comment.not_author"
            }
            call(delete, "/comments/$id", headers = guest(leia)).status.value shouldBe 403
            parse(
                call(
                    patch,
                    "/comments/$id",
                    """{"body":"Please brighten a bit"}""",
                    headers = guest(lando),
                ).bodyAsText(),
            ).str("editedAt")!!.startsWith("20") shouldBe
                true
            // nor may a guest touch the team's comment
            call(patch, "/comments/${team.str("id")}", """{"body":"x"}""", headers = guest(lando)).status.value shouldBe
                403
            call(delete, "/comments/${team.str("id")}", headers = guest(lando)).status.value shouldBe 403

            // the team resolves and deletes a guest's comment but cannot rewrite it
            call(patch, "/comments/$id", """{"body":"Rewritten"}""", cookie = w.t).status.value shouldBe 403
            parse(
                call(patch, "/comments/$id", """{"resolved":true}""", cookie = w.t).bodyAsText(),
            ).str("resolved") shouldBe
                "true"
            call(delete, "/comments/$id", cookie = w.t).status.value shouldBe 204
            call(delete, "/comments/${team.str("id")}", headers = guest(lando)).status.value shouldBe 403
            val own =
                parse(
                    call(
                        post,
                        "/assets/${w.photo}/comments",
                        """{"body":"gone soon"}""",
                        headers = guest(lando),
                    ).bodyAsText(),
                ).str("id")
            call(delete, "/comments/$own", headers = guest(lando)).status.value shouldBe 204
        }

    @Test
    fun `guests reach only finished assets of their own shoot`() =
        apiTest {
            val w = world()
            val other =
                parse(
                    call(post, "/shoots", """{"name":"Other","mode":"collaboration"}""", cookie = w.t).bodyAsText(),
                ).str("id")!!
            val foreign = uploadFile(w.t, other, "X.jpg", TestFiles.jpeg(100, 100))
            val s = join(w, "Lando C.")
            val staffComment = comment(w, "x", foreign).str("id")!!
            call(get, "/assets/${w.pending}/comments", headers = guest(s)).status.value shouldBe 404
            call(post, "/assets/${w.pending}/comments", """{"body":"x"}""", headers = guest(s)).status.value shouldBe
                404
            call(get, "/assets/$foreign/comments", headers = guest(s)).status.value shouldBe 404
            call(post, "/assets/$foreign/comments", """{"body":"x"}""", headers = guest(s)).status.value shouldBe 404
            call(delete, "/comments/$staffComment", headers = guest(s)).status.value shouldBe 404
            call(get, "/assets/${w.photo}/comments", headers = guest("nonsense")).status.value shouldBe 401
        }

    @Test
    fun `the comments tool must be on for the shoot and the link`() =
        apiTest {
            val w = world(tools = """{"comments":false}""")
            val s = join(w, "Lando C.")
            call(get, "/assets/${w.photo}/comments", headers = guest(s)).let {
                it.status.value shouldBe 403
                parse(it.bodyAsText()).str("code") shouldBe "share.tool_disabled"
            }
            call(post, "/assets/${w.photo}/comments", """{"body":"x"}""", headers = guest(s)).status.value shouldBe 403
            call(post, "/assets/${w.photo}/comments", """{"body":"x"}""", cookie = w.t).status.value shouldBe 201

            val v = world(tools = "{}")
            val off = join(v, "Rey P.", """{"role":"client","permissions":{"comments":false}}""")
            call(post, "/assets/${v.photo}/comments", """{"body":"x"}""", headers = guest(off)).status.value shouldBe
                403
            val on = join(v, "Leia O.")
            call(post, "/assets/${v.photo}/comments", """{"body":"x"}""", headers = guest(on)).status.value shouldBe 201
            call(
                patch,
                "/shoots/${v.shoot}",
                """{"enabledTools":{"comments":false}}""",
                cookie = v.t,
            ).status.value shouldBe
                200
            call(post, "/assets/${v.photo}/comments", """{"body":"y"}""", headers = guest(on)).status.value shouldBe 403
        }

    @Test
    fun `a guest who writes too fast is slowed down, and the team is not`() =
        apiTest {
            val w = world()
            val s = join(w, "Lando C.")
            repeat(5) {
                call(
                    post,
                    "/assets/${w.photo}/comments",
                    """{"body":"c$it"}""",
                    headers = guest(s),
                ).status.value shouldBe
                    201
            }
            call(post, "/assets/${w.photo}/comments", """{"body":"six"}""", headers = guest(s)).let {
                it.status.value shouldBe 429
                conforms("/assets/{assetId}/comments", "post", it, "Problem")
                parse(it.bodyAsText()).str("code") shouldBe "comment.too_many"
            }
            call(
                post,
                "/assets/${w.photo}/annotations",
                """{"shape":{"type":"pin","points":[[0.5,0.5]]}}""",
                headers = guest(s),
            ).status.value shouldBe
                429
            repeat(8) {
                call(post, "/assets/${w.photo}/comments", """{"body":"t$it"}""", cookie = w.t).status.value shouldBe
                    201
            }
            harness.clock.advance(Duration.ofMinutes(11))
            call(post, "/assets/${w.photo}/comments", """{"body":"later"}""", headers = guest(s)).status.value shouldBe
                201
        }

    // ---- annotations ----

    @Test
    fun `annotations are created in every shape, listed and deleted`() =
        apiTest {
            val w = world()
            val shapes =
                listOf(
                    """{"type":"pin","points":[[0.2,0.3]],"color":"#FFD84D"}""",
                    """{"type":"rect","points":[[0.1,0.1],[0.4,0.5]]}""",
                    """{"type":"ellipse","points":[[0.1,0.1],[0.4,0.5]],"color":"#3B82F6"}""",
                    """{"type":"arrow","points":[[0.1,0.1],[0.9,0.9]]}""",
                    """{"type":"freehand","points":[[0,0],[0.5,0.25],[1,1]]}""",
                )
            val ids =
                shapes.map { shape ->
                    harness.clock.advance(Duration.ofSeconds(1))
                    val r =
                        call(
                            post,
                            "/assets/${w.photo}/annotations",
                            """{"shape":$shape,"note":" retouch "}""",
                            cookie = w.t,
                        )
                    r.status.value shouldBe 201
                    conforms("/assets/{assetId}/annotations", "post", r, "Annotation")
                    parse(r.bodyAsText())
                        .also {
                            it.str("author") shouldBe "Han Solo"
                            it.str("note") shouldBe "retouch"
                            it.str("revision") shouldBe "1"
                        }.str("id")!!
                }
            val list = call(get, "/assets/${w.photo}/annotations", cookie = w.t)
            conforms("/assets/{assetId}/annotations", "get", list, null)
            val items = parse(list.bodyAsText()).items()
            items.map { it.str("id") } shouldBe ids
            items.map { it.str("shape", "type") } shouldBe listOf("pin", "rect", "ellipse", "arrow", "freehand")
            items[0].str("shape", "color") shouldBe "#FFD84D"
            items[4]
                .field("shape")
                .field("points")
                .jsonArray.size shouldBe 3
            items[0]
                .field("shape")
                .field("points")
                .jsonArray[0]
                .jsonArray
                .map { it.toString() } shouldBe
                listOf("0.2", "0.3")

            val del = call(delete, "/annotations/${ids[0]}", cookie = w.t)
            del.status.value shouldBe 204
            conforms("/annotations/{annotationId}", "delete", del, null)
            call(delete, "/annotations/${ids[0]}", cookie = w.t).status.value shouldBe 404
            call(delete, "/annotations/nope", cookie = w.t).status.value shouldBe 404
            parse(call(get, "/assets/${w.photo}/annotations", cookie = w.t).bodyAsText()).items().size shouldBe 4
        }

    @Test
    fun `a drawing says whether the caller drew it, so it can be taken back in a later visit`() =
        apiTest {
            val w = world()
            val lando = join(w, "Lando C.")
            val leia = join(w, "Leia O.")
            val shape = """{"type":"freehand","points":[[0,0],[0.5,0.25],[1,1]]}"""
            val made =
                call(
                    post,
                    "/assets/${w.photo}/annotations",
                    """{"shape":$shape,"revision":1}""",
                    headers = guest(lando),
                )
            made.status.value shouldBe 201
            conforms("/assets/{assetId}/annotations", "post", made, "Annotation")
            parse(made.bodyAsText()).also {
                it.str("mine") shouldBe "true"
                it.str("revision") shouldBe "1"
            }
            harness.clock.advance(Duration.ofSeconds(1))
            val teams = call(post, "/assets/${w.photo}/annotations", """{"shape":$shape}""", cookie = w.t)
            parse(teams.bodyAsText()).str("mine") shouldBe "true"

            // a new visit: each person finds their own drawing marked, and not the other's
            suspend fun marks(
                headers: Map<String, String> = emptyMap(),
                cookie: String? = null,
            ): List<Pair<String?, String?>> {
                val r = call(get, "/assets/${w.photo}/annotations", headers = headers, cookie = cookie)
                conforms("/assets/{assetId}/annotations", "get", r, null)
                return parse(r.bodyAsText()).items().map { it.str("author") to it.str("mine") }
            }
            marks(guest(lando)) shouldBe listOf("Lando C." to "true", "Han Solo" to "false")
            marks(guest(leia)) shouldBe listOf("Lando C." to "false", "Han Solo" to "false")
            marks(cookie = w.t) shouldBe listOf("Lando C." to "false", "Han Solo" to "true")

            // the author takes the drawing back, another guest cannot
            val id = parse(made.bodyAsText()).str("id")!!
            call(delete, "/annotations/$id", headers = guest(leia)).status.value shouldBe 403
            call(delete, "/annotations/$id", headers = guest(lando)).status.value shouldBe 204
            marks(guest(lando)) shouldBe listOf("Han Solo" to "false")
        }

    @Test
    fun `a drawing on a version that does not exist is refused`() =
        apiTest {
            val w = world()
            val shape = """{"type":"pin","points":[[0.2,0.3]]}"""
            val r = call(post, "/assets/${w.photo}/annotations", """{"shape":$shape,"revision":9}""", cookie = w.t)
            r.status.value shouldBe 422
            conforms("/assets/{assetId}/annotations", "post", r, "Problem")
        }

    @Test
    fun `an annotation on a clip may carry a timecode`() =
        apiTest {
            val w = world()
            val r =
                call(
                    post,
                    "/assets/${w.clip}/annotations",
                    """{"shape":{"type":"pin","points":[[0.5,0.5]]},"timecode":{"startMs":400}}""",
                    cookie = w.t,
                )
            r.status.value shouldBe 201
            conforms("/assets/{assetId}/annotations", "post", r, "Annotation")
            parse(r.bodyAsText()).str("timecode", "startMs") shouldBe "400"
        }

    @Test
    fun `bad annotations are refused and nothing is stored`() =
        apiTest {
            val w = world()

            suspend fun bad(
                body: String,
                vararg expected: Pair<String, String>,
            ) {
                val r = call(post, "/assets/${w.photo}/annotations", body, cookie = w.t)
                r.status.value shouldBe 422
                conforms("/assets/{assetId}/annotations", "post", r, "Problem")
                parse(r.bodyAsText()).field("errors").jsonArray.map { it.str("field")!! to it.str("code")!! } shouldBe
                    expected.toList()
            }
            bad("{}", "shape" to "annotation.shape.required")
            bad("""{"shape":"pin"}""", "shape" to "annotation.shape.required")
            bad("""{"shape":{"type":"star","points":[[0.5,0.5]]}}""", "shape.type" to "annotation.type.invalid")
            bad("""{"shape":{"type":"pin"}}""", "shape.points" to "annotation.points.invalid")
            bad("""{"shape":{"type":"pin","points":[[0.5]]}}""", "shape.points" to "annotation.points.invalid")
            bad("""{"shape":{"type":"pin","points":[["a","b"]]}}""", "shape.points" to "annotation.points.invalid")
            bad(
                """{"shape":{"type":"pin","points":[[0.5,0.5],[0.1,0.1]]}}""",
                "shape.points" to "annotation.points.count",
            )
            bad("""{"shape":{"type":"rect","points":[[0.5,0.5]]}}""", "shape.points" to "annotation.points.count")
            bad("""{"shape":{"type":"pin","points":[[1.5,0.5]]}}""", "shape.points" to "annotation.points.range")
            bad("""{"shape":{"type":"pin","points":[[-0.1,0.5]]}}""", "shape.points" to "annotation.points.range")
            bad(
                """{"shape":{"type":"pin","points":[[0.5,0.5]],"color":"red"}}""",
                "shape.color" to "annotation.color.invalid",
            )
            bad(
                """{"shape":{"type":"pin","points":[[0.5,0.5]],"color":5}}""",
                "shape.color" to "annotation.color.invalid",
            )
            bad(
                """{"shape":{"type":"pin","points":[[0.5,0.5]]},"note":"${"x".repeat(1001)}"}""",
                "note" to "annotation.note.too_long",
            )
            bad("""{"shape":{"type":"pin","points":[[0.5,0.5]]},"note":4}""", "note" to "annotation.note.invalid")
            bad(
                """{"shape":{"type":"pin","points":[[0.5,0.5]]},"timecode":{"startMs":1}}""",
                "timecode" to "timecode.not_video",
            )
            bad("""{"shape":{"type":"pin","points":[[0.5,0.5]]},"revision":3}""", "revision" to "revision.invalid")
            val many = List(2001) { "[0.5,0.5]" }.joinToString(",")
            bad("""{"shape":{"type":"freehand","points":[$many]}}""", "shape.points" to "annotation.points.count")
            call(post, "/assets/${w.photo}/annotations", "[]", cookie = w.t).status.value shouldBe 400
            parse(call(get, "/assets/${w.photo}/annotations", cookie = w.t).bodyAsText()).items().size shouldBe 0
        }

    @Test
    fun `guests annotate with the tool and delete only their own`() =
        apiTest {
            val w = world()
            val lando = join(w, "Lando C.")
            val leia = join(w, "Leia O.")
            val pin = """{"shape":{"type":"pin","points":[[0.5,0.5]]},"note":"here"}"""
            val r = call(post, "/assets/${w.photo}/annotations", pin, headers = guest(lando))
            r.status.value shouldBe 201
            val a = parse(r.bodyAsText())
            a.str("author") shouldBe "Lando C."
            a.str("authorIsClient") shouldBe "true"
            val id = a.str("id")!!
            parse(
                call(get, "/assets/${w.photo}/annotations", headers = guest(leia)).bodyAsText(),
            ).items().single().str("id") shouldBe
                id
            call(delete, "/annotations/$id", headers = guest(leia)).let {
                it.status.value shouldBe 403
                parse(it.bodyAsText()).str("code") shouldBe "annotation.not_author"
            }
            call(post, "/assets/${w.pending}/annotations", pin, headers = guest(lando)).status.value shouldBe 404
            call(delete, "/annotations/$id", headers = guest(lando)).status.value shouldBe 204

            val teamPin = parse(call(post, "/assets/${w.photo}/annotations", pin, cookie = w.t).bodyAsText()).str("id")
            call(delete, "/annotations/$teamPin", headers = guest(lando)).status.value shouldBe 403
            call(delete, "/annotations/$teamPin", cookie = token("lando")).status.value shouldBe 404
            call(delete, "/annotations/$teamPin", cookie = w.t).status.value shouldBe 204

            val off = join(w, "Rey P.", """{"role":"client","permissions":{"annotations":false}}""")
            call(post, "/assets/${w.photo}/annotations", pin, headers = guest(off)).status.value shouldBe 403
            call(get, "/assets/${w.photo}/annotations", headers = guest(off)).status.value shouldBe 403
            call(get, "/assets/${w.photo}/comments", headers = guest(off)).status.value shouldBe 200
        }

    // ---- the rest of the API sees comments ----

    @Test
    fun `assets show comment counts, filter by them and count them for the filter panel`() =
        apiTest {
            val w = world()
            comment(w, "one")
            comment(w, "two")
            comment(w, "three", w.clip)
            call(
                post,
                "/assets/${w.clip}/annotations",
                """{"shape":{"type":"pin","points":[[0.5,0.5]]}}""",
                cookie = w.t,
            )

            val all = call(get, "/shoots/${w.shoot}/assets", cookie = w.t)
            conforms("/shoots/{shootId}/assets", "get", all, "AssetPage")
            val page = parse(all.bodyAsText())
            val byName = page.items().associateBy { it.str("filename")!! }
            byName.getValue("IMG_1.jpg").str("review", "comments") shouldBe "2"
            byName.getValue("CLIP.mp4").str("review", "comments") shouldBe "1"
            byName.getValue("IMG_2.jpg").str("review", "comments") shouldBe "0"
            page.str("counts", "withComments") shouldBe "2"

            suspend fun names(query: String) =
                parse(call(get, "/shoots/${w.shoot}/assets?$query", cookie = w.t).bodyAsText()).items().map {
                    it.str("filename")
                }
            names("hasComments=true") shouldBe listOf("CLIP.mp4", "IMG_1.jpg")
            names("hasComments=false") shouldBe listOf("IMG_2.jpg")
            parse(call(get, "/assets/${w.photo}", cookie = w.t).bodyAsText()).str("review", "comments") shouldBe "2"

            val s = join(w, "Lando C.")
            val seen = parse(call(get, "/shoots/${w.shoot}/assets", headers = guest(s)).bodyAsText())
            seen.items().map { it.str("filename") } shouldBe listOf("CLIP.mp4", "IMG_1.jpg")
            seen.str("counts", "withComments") shouldBe "2"
            call(get, "/shoots/${w.shoot}/assets?hasComments=true", headers = guest(s)).status.value shouldBe 200

            val hidden = join(w, "Rey P.", """{"role":"client","permissions":{"comments":false}}""")
            parse(call(get, "/shoots/${w.shoot}/assets", headers = guest(hidden)).bodyAsText())
                .items()
                .map {
                    it.str("review", "comments")
                }.toSet() shouldBe
                setOf("0")
        }

    @Test
    fun `deleting an asset or a shoot removes what was said about it`() =
        apiTest {
            val w = world()
            comment(w, "one")
            call(
                post,
                "/assets/${w.photo}/annotations",
                """{"shape":{"type":"pin","points":[[0.5,0.5]]}}""",
                cookie = w.t,
            )
            comment(w, "two", w.clip)
            call(delete, "/assets/${w.photo}", cookie = w.t).status.value shouldBe 204
            count("comments") shouldBe 1
            count("annotations") shouldBe 0
            call(delete, "/shoots/${w.shoot}?purge=true", cookie = w.t).status.value shouldBe 204
            count("comments") shouldBe 0
        }

    private fun Api.count(table: String): Int =
        harness.persistence.dataSource.connection.use { c ->
            c.createStatement().executeQuery("SELECT COUNT(*) FROM $table").use { rs ->
                rs.next()
                rs.getInt(1)
            }
        }

    @Test
    fun `every change is in the audit log with the name, and the text is not`() =
        apiTest {
            val w = world()
            val s = join(w, "Lando C.")
            val id =
                parse(
                    call(
                        post,
                        "/assets/${w.photo}/comments",
                        """{"body":"private words"}""",
                        headers = guest(s),
                    ).bodyAsText(),
                ).str("id")
            call(patch, "/comments/$id", """{"body":"more private words"}""", headers = guest(s))
            call(patch, "/comments/$id", """{"resolved":true}""", cookie = w.t)
            val note =
                parse(
                    call(
                        post,
                        "/assets/${w.photo}/annotations",
                        """{"shape":{"type":"pin","points":[[0.5,0.5]]},"note":"secret note"}""",
                        headers = guest(s),
                    ).bodyAsText(),
                ).str("id")
            call(delete, "/annotations/$note", headers = guest(s))
            call(delete, "/comments/$id", cookie = w.t)
            val rows =
                harness.persistence.dataSource.connection.use { c ->
                    c
                        .createStatement()
                        .executeQuery(
                            "SELECT actor, action, data FROM audit_log WHERE action LIKE 'comment.%' OR action LIKE 'annotation.%' ORDER BY at, rowid",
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
            rows.map { it.first to it.second } shouldBe
                listOf(
                    "Lando C." to "comment.created",
                    "Lando C." to "comment.edited",
                    "Han Solo" to "comment.resolved",
                    "Lando C." to "annotation.created",
                    "Lando C." to "annotation.deleted",
                    "Han Solo" to "comment.deleted",
                )
            rows.any { (_, _, data) -> data.contains("private") || data.contains("secret") } shouldBe false
        }
}
