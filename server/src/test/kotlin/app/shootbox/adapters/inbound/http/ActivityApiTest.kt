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

class ActivityApiTest {
    private val get = HttpMethod.Get
    private val post = HttpMethod.Post
    private val put = HttpMethod.Put

    private class World(
        val t: String,
        val shoot: String,
        val photos: List<String>,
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
        val photos = (1..3).map { uploadFile(t, s, "IMG_$it.jpg", TestFiles.jpeg(100, 100)) }
        harness.drainJobs()
        tick()
        return World(t, s, photos)
    }

    private fun Api.tick(minutes: Long = 20) = harness.clock.advance(Duration.ofMinutes(minutes))

    private suspend fun Api.join(
        w: World,
        name: String,
        body: String = """{"role":"client"}""",
    ): Map<String, String> {
        val link = parse(call(post, "/shoots/${w.shoot}/shares", body, cookie = w.t).bodyAsText())
        val token = link.str("url")!!.substringAfter("/s/")
        harness.clock.advance(Duration.ofSeconds(1)) // the link first, then the visit
        val session =
            parse(
                call(post, "/share/$token/session", """{"displayName":"$name"}""").bodyAsText(),
            ).str("sessionToken")!!
        return mapOf("X-Share-Session" to session)
    }

    private suspend fun Api.feed(
        t: String,
        query: String = "",
        path: String = "/activity",
    ): JsonElement {
        val r = call(get, "$path$query", cookie = t)
        r.status.value shouldBe 200
        conforms(if (path == "/activity") "/activity" else "/shoots/{shootId}/activity", "get", r, "EventPage")
        return parse(r.bodyAsText())
    }

    private fun JsonElement.types() = items().map { it.str("type") }

    // ---- the team feed ----

    @Test
    fun `what clients do shows up for the team with who, where and what`() =
        apiTest {
            val w = world()
            val leia = join(w, "Leia O.")
            tick()
            call(
                post,
                "/assets/${w.photos[0]}/comments",
                """{"body":"Can we crop tighter on the left?"}""",
                headers = leia,
            ).status.value shouldBe
                201
            tick()
            val page = feed(w.t)
            page.types() shouldBe listOf("comment.created", "gallery.visited", "share.created", "asset.uploaded")
            page.str("unread") shouldBe "2"
            page.items().first().let {
                it.str("actor") shouldBe "Leia O."
                it.str("actorKind") shouldBe "client"
                it.str("shootName") shouldBe "Summer"
                it.str("shootId") shouldBe w.shoot
                it.str("assetId") shouldBe w.photos[0]
                it.str("message") shouldBe "activity.comment.created"
                it.str("count") shouldBe "1"
                it.str("read") shouldBe "false"
                it.str("data", "asset") shouldBe "IMG_1.jpg"
                it.str("at")!!.startsWith("20") shouldBe true
                it.jsonObject["data"]!!.jsonObject.containsKey("group") shouldBe false
            }
            page.items().first { it.str("type") == "gallery.visited" }.let {
                it.str("message") shouldBe "activity.gallery.visited"
                it.jsonObject.containsKey("assetId") shouldBe false
            }
            call(get, "/activity", cookie = w.t).headers["Cache-Control"] shouldBe "no-store"
        }

    @Test
    fun `many marks of one kind become one line with a count`() =
        apiTest {
            val w = world()
            val leia = join(w, "Leia O.")
            tick()
            w.photos.forEach {
                call(put, "/assets/$it/labels", """{"labels":["green"]}""", headers = leia).status.value shouldBe 200
                harness.clock.advance(Duration.ofSeconds(30))
            }
            call(put, "/assets/${w.photos[0]}/labels", """{"labels":["red"]}""", headers = leia)
            harness.clock.advance(Duration.ofSeconds(30))
            call(put, "/assets/${w.photos[0]}/rating", """{"stars":4}""", headers = leia)
            val page = feed(w.t, "?actor=clients")
            page.items().map { it.str("type") to it.str("count") } shouldBe
                listOf(
                    "review.changed" to "1",
                    "review.changed" to "1",
                    "review.changed" to "3",
                    "gallery.visited" to "1",
                )
            page.items()[2].let {
                it.str("data", "fields") shouldBe "labels:green"
                it.jsonObject.containsKey("assetId") shouldBe false
            }
            page.items()[0].str("data", "fields") shouldBe "stars"
            page.items()[0].str("data", "stars") shouldBe "4"
            page.str("unread") shouldBe "4"
        }

    @Test
    fun `the feed can be limited to me, the team or the clients`() =
        apiTest {
            val w = world()
            val leia = join(w, "Leia O.")
            tick()
            call(post, "/assets/${w.photos[0]}/comments", """{"body":"mine"}""", cookie = w.t)
            tick()
            call(post, "/assets/${w.photos[1]}/comments", """{"body":"hers"}""", headers = leia)
            tick()
            call(post, "/assets/${w.photos[1]}/comments", """{"body":"Rey's"}""", cookie = token("rey"))

            fun who(p: JsonElement) = p.items().map { it.str("actor") }
            who(feed(w.t)) shouldBe listOf("Rey P.", "Leia O.", "Han Solo", "Leia O.", "Han Solo", "Han Solo")
            who(feed(w.t, "?actor=me")) shouldBe listOf("Han Solo", "Han Solo", "Han Solo")
            who(feed(w.t, "?actor=team")) shouldBe listOf("Rey P.", "Han Solo", "Han Solo", "Han Solo")
            who(feed(w.t, "?actor=clients")) shouldBe listOf("Leia O.", "Leia O.")
            feed(w.t, "?actor=clients").items().map { it.str("type") } shouldBe
                listOf("comment.created", "gallery.visited")
        }

    @Test
    fun `uploads, downloads, links and revisions of the team are in the feed but not marked unread for the author`() =
        apiTest {
            val w = world(tools = """{"downloads":true}""")
            val page = feed(w.t)
            page.types() shouldBe listOf("asset.uploaded")
            page.items().single().str("count") shouldBe "3"
            page.items().single().str("read") shouldBe "true" // my own
            page.str("unread") shouldBe "0"
            tick()
            call(post, "/shoots/${w.shoot}/shares", """{"role":"client"}""", cookie = w.t)
            tick()
            call(get, "/assets/${w.photos[0]}/download", cookie = w.t)
            tick()
            tick()
            addRevision(w.t, w.photos[0])
            feed(w.t).types() shouldBe listOf("revision.created", "asset.downloaded", "share.created", "asset.uploaded")
            feed(w.t, "?actor=me").items().size shouldBe 4
            feed(w.t).str("unread") shouldBe "0"
            // a colleague sees them as unread
            val rey = token("rey")
            feed(rey).str("unread") shouldBe "3" // the upload is older than Rey's account
            feed(rey).items().dropLast(1).all { it.str("read") == "false" } shouldBe true
        }

    @Test
    fun `reading clears the badge until something new happens`() =
        apiTest {
            val w = world()
            val leia = join(w, "Leia O.")
            tick()
            call(post, "/assets/${w.photos[0]}/comments", """{"body":"a"}""", headers = leia)
            feed(w.t).str("unread") shouldBe "2"
            tick()
            val done = call(post, "/activity/read", cookie = w.t)
            done.status.value shouldBe 204
            conforms("/activity/read", "post", done, null)
            feed(w.t).let {
                it.str("unread") shouldBe "0"
                it.items().all { e -> e.str("read") == "true" } shouldBe true
            }
            tick()
            call(post, "/assets/${w.photos[1]}/comments", """{"body":"b"}""", headers = leia)
            feed(w.t).let {
                it.str("unread") shouldBe "1"
                it.items().map { e -> e.str("read") }.let { reads -> reads.first() to reads.drop(1).toSet() } shouldBe
                    ("false" to setOf("true"))
            }
            // Rey has not read anything
            feed(token("rey")).str("unread") shouldBe "4"
        }

    @Test
    fun `pages follow a cursor and bad parameters are refused`() =
        apiTest {
            val w = world()
            repeat(5) {
                val g = join(w, "Guest $it")
                tick()
                call(post, "/assets/${w.photos[0]}/comments", """{"body":"hi"}""", headers = g)
                tick()
            }
            val ids = mutableListOf<String>()
            var cursor: String? = null
            var pages = 0
            do {
                val page = feed(w.t, "?limit=4" + (cursor?.let { "&cursor=$it" } ?: ""))
                ids += page.items().map { it.str("id")!! }
                cursor = page.str("nextCursor")?.takeIf { it != "null" }
                pages++
            } while (cursor != null)
            ids.size shouldBe 16 // per guest a link, a visit and a comment, and the upload
            ids.toSet().size shouldBe 16
            pages shouldBe 4

            for ((q, field) in listOf(
                "?cursor=nope" to "cursor",
                "?limit=0" to "limit",
                "?limit=101" to "limit",
                "?actor=robots" to "actor",
            )) {
                val r = call(get, "/activity$q", cookie = w.t)
                r.status.value shouldBe 422
                parse(r.bodyAsText())
                    .field("errors")
                    .jsonArray
                    .single()
                    .str("field") shouldBe field
            }
        }

    @Test
    fun `a shoot has its own feed and nobody sees another organization or another key's shoots`() =
        apiTest {
            val w = world()
            val other = newShoot(w.t, "Other")
            val g1 = join(w, "Leia O.")
            tick()
            call(post, "/assets/${w.photos[0]}/comments", """{"body":"x"}""", headers = g1)
            val shootFeed = feed(w.t, path = "/shoots/${w.shoot}/activity")
            shootFeed.types() shouldBe listOf("comment.created", "gallery.visited", "share.created", "asset.uploaded")
            feed(w.t, path = "/shoots/$other/activity").items().size shouldBe 0
            feed(token("lando")).items().size shouldBe 0
            feed(token("lando"), path = "/shoots/${w.shoot}/activity").items().size shouldBe 0

            val key =
                parse(
                    call(
                        post,
                        "/api-keys",
                        """{"name":"k","scopes":["read"],"shootIds":["$other"]}""",
                        cookie = w.t,
                    ).bodyAsText(),
                ).str("secret")!!
            parse(call(get, "/activity", bearer = key).bodyAsText()).items().size shouldBe 0
            call(get, "/shoots/${w.shoot}/activity", bearer = key).status.value shouldBe 404
            call(get, "/shoots/nope/activity", cookie = w.t).status.value shouldBe 404
            call(get, "/activity").status.value shouldBe 401
            call(post, "/activity/read").status.value shouldBe 401
            call(get, "/activity", cookie = token("leia")).status.value shouldBe 403
        }

    // ---- clients ----

    @Test
    fun `a new revision the photographer tells clients about is news for them`() =
        apiTest {
            val w = world()
            val leia = join(w, "Leia O.")
            val other = join(w, "Lando C.")
            tick()
            addRevision(w.t, w.photos[0], extra = ""","label":"Retouched","notifyClient":true""")
            tick()
            addRevision(w.t, w.photos[1], extra = ""","notifyClient":false""")
            tick()
            addRevision(w.t, w.photos[2], extra = ""","visibleToClient":false""")
            call(post, "/assets/${w.photos[0]}/comments", """{"body":"team talk"}""", cookie = w.t)

            val page = parse(call(get, "/activity", headers = leia).bodyAsText())
            OpenApiContract.validate("EventPage", page.toString()) shouldBe emptyList()
            page.items().size shouldBe 1
            page.items().single().let {
                it.str("type") shouldBe "revision.created"
                it.str("actor") shouldBe "Han Solo"
                it.str("assetId") shouldBe w.photos[0]
                it.str("data", "revision") shouldBe "2"
                it.str("data", "label") shouldBe "Retouched"
                it.str("read") shouldBe "false"
            }
            page.str("unread") shouldBe "1"
            call(get, "/shoots/${w.shoot}/activity", headers = leia).status.value shouldBe 200
            call(
                get,
                "/shoots/${parse(
                    call(post, "/shoots", """{"name":"Other","mode":"collaboration"}""", cookie = w.t).bodyAsText(),
                ).str("id")}/activity",
                headers = leia,
            ).status.value shouldBe 404

            call(post, "/activity/read", headers = leia).status.value shouldBe 204
            parse(call(get, "/activity", headers = leia).bodyAsText()).let {
                it.str("unread") shouldBe "0"
                it.items().single().str("read") shouldBe "true"
            }
            // everyone reads for themselves
            parse(call(get, "/activity", headers = other).bodyAsText()).str("unread") shouldBe "1"
            call(get, "/activity", headers = mapOf("X-Share-Session" to "nonsense")).status.value shouldBe 401
        }

    // ---- approval by clients ----

    @Test
    fun `a client approves a revision and the team hears about it`() =
        apiTest {
            val w = world()
            val leia = join(w, "Leia O.")
            val n = addRevision(w.t, w.photos[0], extra = ""","label":"Retouched"""")
            tick()
            val r = call(post, "/assets/${w.photos[0]}/revisions/$n/approve", headers = leia)
            r.status.value shouldBe 200
            conforms("/assets/{assetId}/revisions/{revisionNumber}/approve", "post", r, "Revision")
            parse(r.bodyAsText()).let {
                it.str("approved") shouldBe "true"
                it.str("status") shouldBe "approved"
                it.str("approvedBy") shouldBe "Leia O."
            }
            call(post, "/assets/${w.photos[0]}/revisions/$n/approve", headers = leia).status.value shouldBe 200
            val page = feed(w.t)
            page.items().first().let {
                it.str("type") shouldBe "revision.approved"
                it.str("actor") shouldBe "Leia O."
                it.str("actorKind") shouldBe "client"
                it.str("data", "revision") shouldBe "2"
                it.str("read") shouldBe "false"
            }
            page.types().count { it == "revision.approved" } shouldBe 1 // repeating changes nothing
            parse(
                call(get, "/assets/${w.photos[0]}/revisions", cookie = w.t).bodyAsText(),
            ).items().first().str("approvedBy") shouldBe
                "Leia O."
            call(get, "/assets/${w.photos[0]}/changelog", cookie = w.t).bodyAsText().contains("approved") shouldBe true
        }

    @Test
    fun `a client may approve only what they see, when the tool is on, and when the revision is ready`() =
        apiTest {
            val w = world()
            val leia = join(w, "Leia O.")
            val off = join(w, "Rey", """{"role":"client","permissions":{"approvals":false}}""")
            val hidden = addRevision(w.t, w.photos[0], extra = ""","visibleToClient":false""")
            val shown = addRevision(w.t, w.photos[1])
            val pending =
                startRevision(w.t, w.photos[2], TestFiles.jpeg(50, 50)).let {
                    parse(it.bodyAsText()).field("revision").str("number")
                }

            call(post, "/assets/${w.photos[0]}/revisions/$hidden/approve", headers = leia).status.value shouldBe 404
            // a revision that is not finished is not shown yet
            call(post, "/assets/${w.photos[2]}/revisions/$pending/approve", headers = leia).status.value shouldBe 404
            call(post, "/assets/${w.photos[1]}/revisions/$shown/approve", headers = off).let {
                it.status.value shouldBe 403
                parse(it.bodyAsText()).str("code") shouldBe "share.tool_disabled"
            }
            call(post, "/assets/${w.photos[1]}/revisions/9/approve", headers = leia).status.value shouldBe 404
            // the shoot can switch it off for everybody, the team can still approve
            call(
                HttpMethod.Patch,
                "/shoots/${w.shoot}",
                """{"enabledTools":{"approvals":false}}""",
                cookie = w.t,
            ).status.value shouldBe
                200
            call(post, "/assets/${w.photos[1]}/revisions/$shown/approve", headers = leia).status.value shouldBe 403
            call(post, "/assets/${w.photos[1]}/revisions/$shown/approve", cookie = w.t).status.value shouldBe 200
        }

    @Test
    fun `the audit log keeps who did what so the feed can tell people apart`() =
        apiTest {
            val w = world()
            val leia = join(w, "Leia O.", """{"role":"collaborator"}""")
            call(post, "/assets/${w.photos[0]}/comments", """{"body":"x"}""", headers = leia)
            call(post, "/assets/${w.photos[0]}/comments", """{"body":"y"}""", cookie = w.t)
            val rows =
                harness.persistence.dataSource.connection.use { c ->
                    c
                        .createStatement()
                        .executeQuery(
                            "SELECT actor, actor_kind, actor_id IS NOT NULL, asset_id FROM audit_log " +
                                "WHERE action IN ('comment.created', 'guest.joined') ORDER BY actor, action",
                        ).use { rs ->
                            generateSequence {
                                if (rs.next()) {
                                    listOf(
                                        rs.getString(1),
                                        rs.getString(2),
                                        rs.getBoolean(3),
                                        rs.getString(4),
                                    )
                                } else {
                                    null
                                }
                            }.toList()
                        }
                }
            rows shouldBe
                listOf(
                    listOf("Han Solo", "team", true, w.photos[0]),
                    listOf("Leia O.", "team", true, w.photos[0]),
                    listOf("Leia O.", "team", true, null), // a guest on a collaborator link counts as team
                )
        }

    @Test
    fun `a client takes their own approval back and the team can take back any`() =
        apiTest {
            val w = world()
            val leia = join(w, "Leia O.")
            val lando = join(w, "Lando C.")
            val n = addRevision(w.t, w.photos[0])
            val path = "/assets/${w.photos[0]}/revisions/$n/approve"
            tick()
            call(post, path, headers = leia).status.value shouldBe 200
            tick()
            call(HttpMethod.Delete, path, headers = lando).let {
                it.status.value shouldBe 403
                parse(it.bodyAsText()).str("code") shouldBe "revision.not_approver"
            }
            val back = call(HttpMethod.Delete, path, headers = leia)
            back.status.value shouldBe 200
            conforms("/assets/{assetId}/revisions/{revisionNumber}/approve", "delete", back, "Revision")
            parse(back.bodyAsText()).let {
                it.str("approved") shouldBe "false"
                it.str("status") shouldBe "awaiting-approval"
                it.jsonObject.containsKey("approvedBy") shouldBe false
                it.jsonObject.containsKey("approvedAt") shouldBe false
            }
            call(HttpMethod.Delete, path, headers = leia).status.value shouldBe 200 // repeating is fine
            feed(w.t, "?actor=clients").types().take(2) shouldBe
                listOf("revision.approval_withdrawn", "revision.approved")
            feed(w.t).items().first().str("message") shouldBe "activity.revision.approval_withdrawn"
            call(get, "/assets/${w.photos[0]}/changelog", cookie = w.t).bodyAsText().contains("approved") shouldBe false

            call(post, path, headers = lando)
            parse(call(HttpMethod.Delete, path, cookie = w.t).bodyAsText()).str("approved") shouldBe "false"
            call(HttpMethod.Delete, path).status.value shouldBe 401
            call(HttpMethod.Delete, path, cookie = token("leia")).status.value shouldBe 403
            call(HttpMethod.Delete, path, cookie = token("lando")).status.value shouldBe 404
            call(HttpMethod.Delete, "/assets/${w.photos[0]}/revisions/9/approve", cookie = w.t).status.value shouldBe
                404
            call(HttpMethod.Delete, "/assets/${w.photos[0]}/revisions/x/approve", cookie = w.t).status.value shouldBe
                404
        }
}
