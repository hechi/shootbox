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

/** What the photographer sees of the clients' marks: one photo's summary, the files a client marked, who sent. */
class ClientFeedbackApiTest {
    private val get = HttpMethod.Get
    private val post = HttpMethod.Post
    private val put = HttpMethod.Put

    private class World(
        val t: String,
        val shoot: String,
        val photos: List<String>,
    )

    private suspend fun Api.world(): World {
        val t = token("han")
        val s = newShoot(t)
        val photos = (1..4).map { uploadFile(t, s, "IMG_$it.jpg", TestFiles.jpeg(100, 100)) }
        harness.drainJobs()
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
                parse(call(post, "/share/$token/session", """{"displayName":"$name"}""").bodyAsText())
                    .str("sessionToken")!!,
        )
    }

    private suspend fun Api.mark(
        asset: String,
        who: Map<String, String>,
        body: Map<String, String>,
    ) {
        for ((path, json) in body) {
            call(put, "/assets/$asset/$path", json, headers = who).status.value shouldBe 200
            harness.clock.advance(Duration.ofSeconds(1))
        }
    }

    private fun JsonElement.field(name: String) = jsonObject[name]!!

    private fun JsonElement.number(vararg path: String) = path.fold(this) { e, k -> e.field(k) }.toString()

    private suspend fun Api.list(
        w: World,
        query: String = "",
        headers: Map<String, String> = emptyMap(),
    ): JsonElement {
        val r =
            call(
                get,
                "/shoots/${w.shoot}/assets$query",
                cookie = if (headers.isEmpty()) w.t else null,
                headers = headers,
            )
        r.status.value shouldBe 200
        return parse(r.bodyAsText())
    }

    private fun JsonElement.byName() = items().associateBy { it.str("filename")!! }

    /** Leia, Lando and Chewie marked IMG_1, Leia also IMG_2. Luke joined and marked nothing. The team rated IMG_1. */
    private suspend fun Api.crowd(w: World): Map<String, Map<String, String>> {
        val leia = join(w, "Leia O.")
        val lando = join(w, "Lando C.")
        val chewie = join(w, "Chewie")
        val luke = join(w, "Luke S.")
        val p = w.photos[0]
        mark(
            p,
            leia,
            mapOf(
                "rating" to """{"stars":5}""",
                "labels" to """{"labels":["green"]}""",
                "flag" to """{"flag":"yes"}""",
                "like" to """{"liked":true}""",
            ),
        )
        mark(
            p,
            lando,
            mapOf(
                "rating" to """{"stars":4}""",
                "labels" to """{"labels":["green"]}""",
                "flag" to """{"flag":"maybe"}""",
            ),
        )
        mark(
            p,
            chewie,
            mapOf(
                "rating" to """{"stars":4}""",
                "labels" to """{"labels":["red"]}""",
                "flag" to """{"flag":"no"}""",
            ),
        )
        mark(w.photos[1], leia, mapOf("labels" to """{"labels":["yellow"]}"""))
        call(put, "/assets/$p/rating", """{"stars":1}""", cookie = w.t).status.value shouldBe 200
        return mapOf("leia" to leia, "lando" to lando, "chewie" to chewie, "luke" to luke)
    }

    @Test
    fun `one photo shows what the clients chose, apart from the team, and who has not marked it`() =
        apiTest {
            val w = world()
            crowd(w)
            val r = call(get, "/assets/${w.photos[0]}/picks", cookie = w.t)
            r.status.value shouldBe 200
            conforms("/assets/{assetId}/picks", "get", r, null)
            val body = parse(r.bodyAsText())
            val f = body.field("feedback")
            f.number("average") shouldBe "4.3"
            f.number("rated") shouldBe "3"
            f.number("likes") shouldBe "1"
            f.number("clients") shouldBe "4"
            f.number("labels", "green") shouldBe "2"
            f.number("labels", "red") shouldBe "1"
            f.number("labels", "blue") shouldBe "0"
            f.number("flags", "yes") shouldBe "1"
            f.number("flags", "maybe") shouldBe "1"
            f.number("flags", "no") shouldBe "1"
            body.field("quiet").jsonArray.map { it.toString() } shouldBe listOf("\"Luke S.\"")
            // a photo nobody marked: nothing counted, everybody is quiet
            val none = parse(call(get, "/assets/${w.photos[3]}/picks", cookie = w.t).bodyAsText())
            none.field("feedback").number("rated") shouldBe "0"
            none.field("feedback").number("average") shouldBe "0.0"
            none.field("quiet").jsonArray.size shouldBe 4
        }

    @Test
    fun `the file list can show only what clients marked, or what one client marked`() =
        apiTest {
            val w = world()
            val crowd = crowd(w)
            val all = list(w)
            all.field("counts").number("markedByClients") shouldBe "2"
            val clients = all.field("counts").field("clients").jsonArray
            clients.map { it.str("name") to it.str("files") } shouldBe
                listOf("Leia O." to "2", "Chewie" to "1", "Lando C." to "1")
            val idOf = clients.associate { it.str("name")!! to it.str("id")!! }

            list(w, "?markedBy=clients").items().map { it.str("filename") } shouldBe listOf("IMG_1.jpg", "IMG_2.jpg")
            list(w, "?markedBy=${idOf.getValue("Lando C.")}").items().map { it.str("filename") } shouldBe
                listOf("IMG_1.jpg")
            list(w, "?markedBy=${idOf.getValue("Leia O.")}").items().size shouldBe 2
            list(w, "?markedBy=nobody").items().size shouldBe 0
            // it narrows like any other filter, and the counts still cover the whole shoot
            list(w, "?markedBy=clients&labels=yellow").items().map { it.str("filename") } shouldBe listOf("IMG_2.jpg")
            list(w, "?markedBy=clients&labels=yellow").field("counts").number("markedByClients") shouldBe "2"
            call(get, "/shoots/${w.shoot}/assets?markedBy=${"x".repeat(65)}", cookie = w.t).status.value shouldBe 422

            // each file says what the clients chose, or what the chosen client did
            val first =
                list(w, "?markedBy=clients")
                    .byName()
                    .getValue("IMG_1.jpg")
                    .field("review")
                    .field("clients")
            first.number("average") shouldBe "4.3"
            first.number("labels", "green") shouldBe "2"
            val lando =
                list(
                    w,
                    "?markedBy=${idOf.getValue("Lando C.")}",
                ).items().single().field("review").field("clients")
            lando.number("average") shouldBe "4.0"
            lando.number("rated") shouldBe "1"
            lando.number("flags", "maybe") shouldBe "1"
            lando.number("flags", "yes") shouldBe "0"
            crowd.size shouldBe 4
        }

    @Test
    fun `the team's own marks are not the clients' marks`() =
        apiTest {
            val w = world()
            call(put, "/assets/${w.photos[0]}/rating", """{"stars":5}""", cookie = w.t).status.value shouldBe 200
            val page = list(w)
            page.field("counts").number("markedByClients") shouldBe "0"
            page
                .field("counts")
                .field("clients")
                .jsonArray.size shouldBe 0
            list(w, "?markedBy=clients").items().size shouldBe 0
        }

    @Test
    fun `a client sees nobody else, whatever they ask for`() =
        apiTest {
            val w = world()
            val crowd = crowd(w)
            val luke = crowd.getValue("luke")
            val page = list(w, "?markedBy=clients", luke)
            page.items().size shouldBe 4
            page.field("counts").number("markedByClients") shouldBe "0"
            page
                .field("counts")
                .field("clients")
                .jsonArray.size shouldBe 0
            page.items().forEach { it.field("review").jsonObject.containsKey("clients") shouldBe false }
            val leia = list(w, "", crowd.getValue("leia"))
            leia.field("counts").number("markedByClients") shouldBe "0"
            call(get, "/assets/${w.photos[0]}/picks", headers = luke).status.value shouldBe 401
        }

    @Test
    fun `a sent selection says who sent it, and that id opens the shoot with their files`() =
        apiTest {
            val w = world()
            val leia = join(w, "Leia O.")
            val lando = join(w, "Lando C.")
            mark(w.photos[0], leia, mapOf("like" to """{"liked":true}"""))
            mark(w.photos[1], lando, mapOf("labels" to """{"labels":["red"]}"""))
            mark(w.photos[2], lando, mapOf("rating" to """{"stars":3}"""))
            call(post, "/shoots/${w.shoot}/selection:send", headers = lando).status.value shouldBe 200
            val r = call(get, "/inbox", cookie = w.t)
            conforms("/inbox", "get", r, "Inbox")
            val item = parse(r.bodyAsText()).items().single { it.str("kind") == "selection" }
            item.str("actor") shouldBe "Lando C."
            val id = item.str("clientId")!!
            list(w, "?markedBy=$id").items().map { it.str("filename") } shouldBe listOf("IMG_2.jpg", "IMG_3.jpg")
        }
}
