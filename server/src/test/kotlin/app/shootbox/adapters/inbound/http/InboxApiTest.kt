// SPDX-License-Identifier: AGPL-3.0-only
package app.shootbox.adapters.inbound.http

import io.kotest.matchers.shouldBe
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.jsonArray
import org.junit.jupiter.api.Test
import java.time.Duration

class InboxApiTest {
    private val get = HttpMethod.Get
    private val post = HttpMethod.Post
    private val put = HttpMethod.Put
    private val patch = HttpMethod.Patch

    private class World(
        val t: String,
        val shoot: String,
        val photos: List<String>,
    )

    private suspend fun Api.world(
        owner: String? = null,
        name: String = "Summer",
    ): World {
        val t = owner ?: token("han")
        val s = newShoot(t, name)
        val photos = (1..2).map { uploadFile(t, s, "IMG_$it.jpg", TestFiles.jpeg(100, 100)) }
        harness.drainJobs()
        tick()
        return World(t, s, photos)
    }

    private fun Api.tick(seconds: Long = 30) = harness.clock.advance(Duration.ofSeconds(seconds))

    private suspend fun Api.join(
        w: World,
        name: String,
    ): Map<String, String> {
        val link = parse(call(post, "/shoots/${w.shoot}/shares", """{"role":"client"}""", cookie = w.t).bodyAsText())
        val token = link.str("url")!!.substringAfter("/s/")
        tick(1)
        val session =
            parse(
                call(post, "/share/$token/session", """{"displayName":"$name"}""").bodyAsText(),
            ).str("sessionToken")!!
        return mapOf("X-Share-Session" to session)
    }

    private suspend fun Api.comment(
        asset: String,
        text: String,
        headers: Map<String, String> = emptyMap(),
        cookie: String? = null,
    ): String {
        val r = call(post, "/assets/$asset/comments", """{"body":"$text"}""", headers = headers, cookie = cookie)
        r.status.value shouldBe 201
        tick()
        return parse(r.bodyAsText()).str("id")!!
    }

    private suspend fun Api.send(
        w: World,
        guest: Map<String, String>,
    ) {
        call(put, "/assets/${w.photos[0]}/like", """{"liked":true}""", headers = guest).status.value shouldBe 200
        call(post, "/shoots/${w.shoot}/selection:send", headers = guest).status.value shouldBe 200
        tick()
    }

    private suspend fun Api.inbox(
        t: String,
        query: String = "",
    ): JsonElement {
        val r = call(get, "/inbox$query", cookie = t)
        r.status.value shouldBe 200
        conforms("/inbox", "get", r, "Inbox")
        return parse(r.bodyAsText())
    }

    private fun JsonElement.counts() = listOf("all", "comments", "selections").map { field("counts").str(it) }

    @Test
    fun `an empty inbox says so`() =
        apiTest {
            val w = world()
            val r = call(get, "/inbox", cookie = w.t)
            r.status.value shouldBe 200
            r.headers[HttpHeaders.CacheControl] shouldBe "no-store"
            val page = parse(r.bodyAsText())
            page.items().size shouldBe 0
            page.counts() shouldBe listOf("0", "0", "0")
        }

    @Test
    fun `client comments and selections are listed, newest first, with what the screen shows`() =
        apiTest {
            val w = world()
            val leia = join(w, "Leia O.")
            comment(w.photos[0], "Can we crop tighter on the left?", leia)
            send(w, leia)
            comment(w.photos[1], "Love this one", leia)
            // the team's own comments are not waiting for an answer
            comment(w.photos[1], "Thanks", cookie = w.t)
            comment(w.photos[0], "Will do", cookie = token("rey"))
            val page = inbox(w.t)
            page.counts() shouldBe listOf("3", "2", "1")
            page.items().map { it.str("kind") } shouldBe listOf("comment", "selection", "comment")
            page.items()[0].let {
                it.str("actor") shouldBe "Leia O."
                it.str("text") shouldBe "Love this one"
                it.str("shootName") shouldBe "Summer"
                it.str("shootId") shouldBe w.shoot
                it.str("assetId") shouldBe w.photos[1]
                it.str("assetName") shouldBe "IMG_2.jpg"
                it.str("files") shouldBe null
            }
            page.items()[1].let {
                it.str("actor") shouldBe "Leia O."
                it.str("files") shouldBe "1"
                it.str("text") shouldBe null
                it.str("assetId") shouldBe null
            }
            // the kind narrows the list, not the counts
            val comments = inbox(w.t, "?kind=comment")
            comments.items().map { it.str("kind") } shouldBe listOf("comment", "comment")
            comments.counts() shouldBe listOf("3", "2", "1")
            inbox(w.t, "?kind=selection").items().size shouldBe 1
            // a limit cuts the list, not the counts
            inbox(w.t, "?limit=1").let {
                it.items().size shouldBe 1
                it.counts() shouldBe listOf("3", "2", "1")
            }
        }

    @Test
    fun `a resolved comment leaves the inbox and comes back when it is opened again`() =
        apiTest {
            val w = world()
            val leia = join(w, "Leia O.")
            val id = comment(w.photos[0], "Crop it", leia)
            inbox(w.t).counts() shouldBe listOf("1", "1", "0")
            call(patch, "/comments/$id", """{"resolved":true}""", cookie = w.t).status.value shouldBe 200
            inbox(w.t).let {
                it.items().size shouldBe 0
                it.counts() shouldBe listOf("0", "0", "0")
            }
            call(patch, "/comments/$id", """{"resolved":false}""", cookie = w.t).status.value shouldBe 200
            inbox(w.t).counts() shouldBe listOf("1", "1", "0")
        }

    @Test
    fun `a selection is dealt with once, for the whole team, and stays in the activity feed`() =
        apiTest {
            val w = world()
            val leia = join(w, "Leia O.")
            send(w, leia)
            val entry = inbox(w.t).items().single().str("id")!!
            val done = call(post, "/inbox/$entry/done", cookie = token("rey"))
            done.status.value shouldBe 204
            inbox(w.t).let {
                it.items().size shouldBe 0
                it.counts() shouldBe listOf("0", "0", "0")
            }
            call(post, "/inbox/$entry/done", cookie = w.t).status.value shouldBe 204
            val feed = parse(call(get, "/shoots/${w.shoot}/activity", cookie = w.t).bodyAsText())
            feed.field("items").jsonArray.any { it.str("type") == "selection.sent" } shouldBe true
            // a second selection of the same client is a new item
            send(w, leia)
            inbox(w.t).items().size shouldBe 1
            // it was written to the audit log
            val sql = "SELECT action FROM audit_log WHERE action LIKE 'inbox.%'"
            val actions =
                harness.persistence.dataSource.connection.use { c ->
                    c.createStatement().executeQuery(sql).use { rs ->
                        generateSequence { if (rs.next()) rs.getString(1) else null }.toList()
                    }
                }
            actions shouldBe listOf("inbox.selection_done")
        }

    @Test
    fun `only a selection of this organization can be dealt with`() =
        apiTest {
            val w = world()
            val leia = join(w, "Leia O.")
            val id = comment(w.photos[0], "Crop it", leia)
            send(w, leia)
            val entry = inbox(w.t, "?kind=selection").items().single().str("id")!!
            // a comment, an unknown entry and a word are not selections
            call(post, "/inbox/$id/done", cookie = w.t).status.value shouldBe 404
            call(post, "/inbox/00000000-0000-4000-8000-0000000000ff/done", cookie = w.t).status.value shouldBe 404
            call(post, "/inbox/nope/done", cookie = w.t).status.value shouldBe 404
            // the other organization neither sees it nor can finish it
            val lando = token("lando")
            call(post, "/inbox/$entry/done", cookie = lando).status.value shouldBe 404
            inbox(lando).counts() shouldBe listOf("0", "0", "0")
            inbox(w.t).counts() shouldBe listOf("2", "1", "1")
        }

    @Test
    fun `who may read and change the inbox`() =
        apiTest {
            val w = world()
            val leia = join(w, "Leia O.")
            send(w, leia)
            val entry = inbox(w.t).items().single().str("id")!!
            call(get, "/inbox").status.value shouldBe 401
            call(post, "/inbox/$entry/done").status.value shouldBe 401
            call(get, "/inbox", headers = leia).status.value shouldBe 401
            // a client account has no staff access
            call(get, "/inbox", cookie = token("leia")).status.value shouldBe 403
            call(post, "/inbox/$entry/done", cookie = token("leia")).status.value shouldBe 403
            // a collaborator on the whole team reads and changes it
            call(get, "/inbox", cookie = token("rey")).status.value shouldBe 200
            // a key that may only read cannot finish a selection
            val key =
                parse(
                    call(post, "/api-keys", """{"name":"k","scopes":["read"]}""", cookie = w.t).bodyAsText(),
                ).str("secret")!!
            call(get, "/inbox", bearer = key).status.value shouldBe 200
            call(post, "/inbox/$entry/done", bearer = key).status.value shouldBe 403
            inbox(w.t).counts() shouldBe listOf("1", "0", "1")
        }

    @Test
    fun `a collaborator on single shoots sees and finishes those only`() =
        apiTest {
            val owner = token("han")
            val a = world(owner, "Summer")
            val b = world(owner, "Autumn")
            comment(a.photos[0], "A is fine", join(a, "Leia O."))
            val lando = join(b, "Lando C.")
            comment(b.photos[0], "B needs work", lando)
            send(b, lando)
            // an invitation makes Ren a collaborator on Summer only
            call(
                post,
                "/shoots/${a.shoot}/members",
                """{"email":"ren@example.org","role":"collaborator"}""",
                cookie = owner,
            )
            val link =
                harness.mail.sent
                    .last()
                    .body
                    .substringAfter("/invite/")
                    .substringBefore("\n")
                    .trim()
            val join =
                call(post, "/invitations/$link/accept", """{"displayName":"Ren","password":"a long passphrase here"}""")
            val ren = join.headers[HttpHeaders.SetCookie]!!.substringAfter("$SESSION_COOKIE=").substringBefore(';')
            inbox(ren).let {
                it.counts() shouldBe listOf("1", "1", "0")
                it.items().single().str("text") shouldBe "A is fine"
            }
            val entry = inbox(owner, "?kind=selection").items().single().str("id")!!
            call(post, "/inbox/$entry/done", cookie = ren).status.value shouldBe 404
            inbox(owner).counts() shouldBe listOf("3", "2", "1")
        }

    @Test
    fun `a bad kind or limit is refused`() =
        apiTest {
            val w = world()
            call(get, "/inbox?kind=bogus", cookie = w.t).status.value shouldBe 422
            call(get, "/inbox?limit=0", cookie = w.t).status.value shouldBe 422
            call(get, "/inbox?limit=201", cookie = w.t).status.value shouldBe 422
            call(get, "/inbox?limit=x", cookie = w.t).status.value shouldBe 422
        }
}
