// SPDX-License-Identifier: AGPL-3.0-only
package app.shootbox.adapters.inbound.http

import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldStartWith
import io.ktor.client.request.header
import io.ktor.client.request.prepareGet
import io.ktor.client.statement.bodyAsChannel
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.utils.io.ByteReadChannel
import io.ktor.utils.io.readUTF8Line
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonElement
import org.junit.jupiter.api.Test
import java.time.Duration

class EventApiTest {
    private val post = HttpMethod.Post
    private val put = HttpMethod.Put

    private class World(
        val t: String,
        val shoot: String,
        val photos: List<String>,
    )

    private suspend fun Api.world(): World {
        val t = token("han")
        val s =
            parse(
                call(post, "/shoots", """{"name":"Summer","mode":"collaboration"}""", cookie = t).bodyAsText(),
            ).str("id")!!
        val photos = (1..3).map { uploadFile(t, s, "IMG_$it.jpg", TestFiles.jpeg(100, 100)) }
        harness.drainJobs()
        harness.clock.advance(Duration.ofMinutes(20))
        return World(t, s, photos)
    }

    private suspend fun Api.join(
        w: World,
        name: String,
    ): Map<String, String> {
        val link = parse(call(post, "/shoots/${w.shoot}/shares", """{"role":"client"}""", cookie = w.t).bodyAsText())
        val token = link.str("url")!!.substringAfter("/s/")
        harness.clock.advance(Duration.ofSeconds(1))
        return mapOf(
            "X-Share-Session" to
                parse(
                    call(post, "/share/$token/session", """{"displayName":"$name"}""").bodyAsText(),
                ).str("sessionToken")!!,
        )
    }

    /** One message of the stream: its fields by name. Comment lines have the key `:`. */
    private suspend fun ByteReadChannel.frame(pings: Boolean = false): Map<String, String> =
        withTimeout(5000) {
            var fields = mutableMapOf<String, String>()
            while (true) {
                val line = readUTF8Line() ?: error("the stream ended")
                if (line.isNotEmpty()) {
                    fields[line.substringBefore(':').ifEmpty { ":" }] = line.substringAfter(':', "").trim()
                } else {
                    val onlyPing = fields.keys == setOf(":")
                    if (fields.isNotEmpty() && (pings || !onlyPing)) break
                    fields = mutableMapOf()
                }
            }
            fields
        }

    /** Opens the stream and runs [block] once the first message has arrived, which means the subscription is live. */
    private suspend fun Api.stream(
        shoot: String,
        cookie: String? = null,
        headers: Map<String, String> = emptyMap(),
        block: suspend (ByteReadChannel) -> Unit,
    ) {
        harnessClient()
            .prepareGet("/v1/shoots/$shoot/events") {
                cookie?.let { header(HttpHeaders.Cookie, "sb_session=$it") }
                headers.forEach { (k, v) -> header(k, v) }
            }.execute { response ->
                response.status.value shouldBe 200
                response.headers[HttpHeaders.ContentType]!! shouldStartWith "text/event-stream"
                response.headers[HttpHeaders.CacheControl]!! shouldStartWith "no-cache"
                response.headers["X-Accel-Buffering"] shouldBe "no"
                val channel = response.bodyAsChannel()
                channel.frame()["retry"] shouldBe "3000"
                block(channel)
            }
    }

    private fun Map<String, String>.json(): JsonElement = parse(getValue("data"))

    @Test
    fun `the team gets what happens in the shoot as it happens`() =
        apiTest {
            val w = world()
            val leia = join(w, "Leia O.")
            stream(w.shoot, w.t) { events ->
                call(
                    post,
                    "/assets/${w.photos[0]}/comments",
                    """{"body":"Can we crop tighter?"}""",
                    headers = leia,
                ).status.value shouldBe
                    201
                val f = events.frame()
                f["event"] shouldBe "comment.created"
                f["id"]!!.length shouldBe 36
                f.json().let {
                    OpenApiContract.validate("Event", it.toString()) shouldBe emptyList()
                    it.str("id") shouldBe f["id"]
                    it.str("type") shouldBe "comment.created"
                    it.str("actor") shouldBe "Leia O."
                    it.str("actorKind") shouldBe "client"
                    it.str("shootId") shouldBe w.shoot
                    it.str("assetId") shouldBe w.photos[0]
                    it.str("message") shouldBe "activity.comment.created"
                    it.str("data", "asset") shouldBe "IMG_1.jpg"
                }
                call(put, "/assets/${w.photos[1]}/rating", """{"stars":5}""", headers = leia)
                events.frame()["event"] shouldBe "review.changed"
            }
        }

    @Test
    fun `a file that is ready is announced`() =
        apiTest {
            val w = world()
            val fresh = uploadFile(w.t, w.shoot, "IMG_9.jpg", TestFiles.jpeg(100, 100))
            stream(w.shoot, w.t) { events ->
                harness.drainJobs()
                val f = events.frame()
                f["event"] shouldBe "asset.processed"
                f.json().str("actor") shouldBe "system"
                f.json().str("actorKind") shouldBe "system"
                f.json().str("data", "filename") shouldBe "IMG_9.jpg"
                fresh.isNotEmpty() shouldBe true
            }
        }

    @Test
    fun `a quiet connection gets a sign of life`() =
        apiTest {
            val w = world()
            stream(w.shoot, w.t) { events ->
                events.frame(pings = true)[":"] shouldBe "ping"
            }
        }

    @Test
    fun `news of other shoots and of other organizations does not arrive`() =
        apiTest {
            val w = world()
            val other = newShoot(w.t, "Other")
            val elsewhere = uploadFile(w.t, other, "X.jpg", TestFiles.jpeg(100, 100))
            harness.drainJobs()
            val g = join(w, "Leia O.")
            stream(w.shoot, w.t) { events ->
                call(post, "/assets/$elsewhere/comments", """{"body":"in the other shoot"}""", cookie = w.t)
                call(post, "/assets/${w.photos[0]}/comments", """{"body":"in this one"}""", headers = g)
                val f = events.frame()
                f["event"] shouldBe "comment.created"
                f.json().str("data", "asset") shouldBe "IMG_1.jpg"
            }
        }

    @Test
    fun `a client only hears what is meant for clients`() =
        apiTest {
            val w = world()
            val leia = join(w, "Leia O.")
            stream(w.shoot, headers = leia) { events ->
                call(post, "/assets/${w.photos[0]}/comments", """{"body":"team talk"}""", cookie = w.t)
                addRevision(w.t, w.photos[1], extra = ""","notifyClient":false""")
                addRevision(w.t, w.photos[2], extra = ""","notifyClient":true,"label":"Retouched"""")
                val f = events.frame()
                f["event"] shouldBe "revision.created"
                f.json().str("assetId") shouldBe w.photos[2]
                f.json().str("data", "label") shouldBe "Retouched"
            }
        }

    @Test
    fun `a reconnecting reader gets what it missed, in order, and then the live events`() =
        apiTest {
            val w = world()
            val g = join(w, "Leia O.")
            call(post, "/assets/${w.photos[0]}/comments", """{"body":"one"}""", headers = g)
            harness.clock.advance(Duration.ofSeconds(1))
            val ids = mutableListOf<String>()
            stream(w.shoot, w.t) { events ->
                for (n in listOf("two", "three", "four")) {
                    call(post, "/assets/${w.photos[0]}/comments", """{"body":"$n"}""", headers = g)
                    harness.clock.advance(Duration.ofSeconds(1))
                    ids += events.frame().getValue("id")
                }
            }
            stream(w.shoot, w.t, mapOf("Last-Event-ID" to ids[0])) { events ->
                events.frame()["id"] shouldBe ids[1]
                events.frame()["id"] shouldBe ids[2]
                call(post, "/assets/${w.photos[0]}/comments", """{"body":"five"}""", headers = g)
                val live = events.frame()
                live["event"] shouldBe "comment.created"
                (live["id"] in ids) shouldBe false
            }
        }

    @Test
    fun `an unknown last event id just starts live`() =
        apiTest {
            val w = world()
            val g = join(w, "Leia O.")
            stream(w.shoot, w.t, mapOf("Last-Event-ID" to "no-such-event")) { events ->
                call(post, "/assets/${w.photos[0]}/comments", """{"body":"hi"}""", headers = g)
                events.frame()["event"] shouldBe "comment.created"
            }
        }

    @Test
    fun `access is checked before the stream starts`() =
        apiTest {
            val w = world()
            val g = join(w, "Leia O.")
            val other = newShoot(w.t, "Other")
            val path = "/shoots/${w.shoot}/events"
            call(HttpMethod.Get, path).status.value shouldBe 401
            call(HttpMethod.Get, path, cookie = token("leia")).status.value shouldBe 403
            call(HttpMethod.Get, path, cookie = token("lando")).status.value shouldBe 404
            call(HttpMethod.Get, "/shoots/$other/events", headers = g).status.value shouldBe 404
            call(HttpMethod.Get, "/shoots/nope/events", cookie = w.t).status.value shouldBe 404
            call(HttpMethod.Get, path, headers = mapOf("X-Share-Session" to "nonsense")).status.value shouldBe 401
            val key =
                parse(
                    call(
                        post,
                        "/api-keys",
                        """{"name":"k","scopes":["read"],"shootIds":["$other"]}""",
                        cookie = w.t,
                    ).bodyAsText(),
                ).str("secret")!!
            call(HttpMethod.Get, path, bearer = key).status.value shouldBe 404
            harness.liveEvents.listenerCount shouldBe 0
        }

    @Test
    fun `a closed connection is forgotten`() =
        apiTest {
            val w = world()
            stream(w.shoot, w.t) { harness.liveEvents.listenerCount shouldBe 1 }
            repeat(50) { if (harness.liveEvents.listenerCount > 0) kotlinx.coroutines.delay(50) }
            harness.liveEvents.listenerCount shouldBe 0
        }

    @Test
    fun `the team sees who else has the shoot open`() =
        apiTest {
            val w = world()
            val leia = join(w, "Leia O.")
            val path = "/shoots/${w.shoot}/viewers"

            suspend fun names() =
                parse(call(HttpMethod.Get, path, cookie = w.t).bodyAsText()).items().map {
                    it.str("name") to
                        it.str("kind")
                }
            stream(w.shoot, w.t) { team ->
                // the caller is not among the viewers
                names() shouldBe emptyList()
                stream(w.shoot, headers = leia) {
                    val f = team.frame()
                    f["event"] shouldBe "presence.changed"
                    f["id"] shouldBe null
                    f.json().let {
                        OpenApiContract.validate("Event", it.toString()) shouldBe emptyList()
                        it.str("actor") shouldBe "Leia O."
                        it.str("actorKind") shouldBe "client"
                    }
                    val r = call(HttpMethod.Get, path, cookie = w.t)
                    conforms("/shoots/{shootId}/viewers", "get", r, "ViewerList")
                    r.headers[HttpHeaders.CacheControl] shouldBe "no-store"
                    names() shouldBe listOf("Leia O." to "client")
                    // another team member sees both
                    parse(
                        call(HttpMethod.Get, path, cookie = token("rey")).bodyAsText(),
                    ).items().map { it.str("name") } shouldBe
                        listOf("Han Solo", "Leia O.")
                }
                team.frame()["event"] shouldBe "presence.changed"
                names() shouldBe emptyList()
            }
            call(HttpMethod.Get, path).status.value shouldBe 401
            call(HttpMethod.Get, path, headers = leia).status.value shouldBe 401
            call(HttpMethod.Get, path, cookie = token("leia")).status.value shouldBe 403
            call(HttpMethod.Get, path, cookie = token("lando")).status.value shouldBe 404
        }
}
