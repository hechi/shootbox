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

class ClientPicksApiTest {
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
        return mapOf(
            "X-Share-Session" to
                parse(
                    call(post, "/share/$token/session", """{"displayName":"$name"}""").bodyAsText(),
                ).str("sessionToken")!!,
        )
    }

    private fun JsonElement.field(name: String) = jsonObject[name]!!

    private suspend fun Api.assets(
        w: World,
        query: String = "",
    ) = parse(call(get, "/shoots/${w.shoot}/assets$query", cookie = w.t).bodyAsText())

    private fun JsonElement.byName() = items().associateBy { it.str("filename")!! }

    @Test
    fun `the photographer sees what the clients chose and the team's own marks stay their own`() =
        apiTest {
            val w = world()
            val leia = join(w, "Leia O.")
            val lando = join(w, "Lando C.")
            val (p1, p2, p3) = w.photos
            call(put, "/assets/$p1/rating", """{"stars":5}""", headers = leia)
            call(put, "/assets/$p1/rating", """{"stars":4}""", headers = lando)
            call(put, "/assets/$p1/labels", """{"labels":["green"]}""", headers = leia)
            call(put, "/assets/$p1/labels", """{"labels":["green"]}""", headers = lando)
            call(put, "/assets/$p1/like", """{"liked":true}""", headers = leia)
            call(put, "/assets/$p1/like", """{"liked":true}""", headers = lando)
            call(put, "/assets/$p1/flag", """{"flag":"yes"}""", headers = leia)
            call(put, "/assets/$p2/rating", """{"stars":3}""", headers = leia)
            call(put, "/assets/$p2/like", """{"liked":true}""", headers = leia)

            val page = assets(w)
            conforms(
                "/shoots/{shootId}/assets",
                "get",
                call(get, "/shoots/${w.shoot}/assets", cookie = w.t),
                "AssetPage",
            )
            val byName = page.byName()
            byName.getValue("IMG_1.jpg").field("review").let {
                it.str("stars") shouldBe "4.5"
                it.labels("labels") shouldBe listOf("green")
                it.str("flag") shouldBe "yes"
                it.str("likes") shouldBe "2"
                it.str("mine") shouldBe null
            }
            byName.getValue("IMG_2.jpg").field("review").let {
                it.str("stars") shouldBe "3.0"
                it.str("likes") shouldBe "1"
            }
            byName.getValue("IMG_3.jpg").field("review").str("stars") shouldBe "0.0"
            page.field("counts").let {
                it.str("starsFourUp") shouldBe "1"
                it.str("liked") shouldBe "2"
                it.str("labels", "green") shouldBe "1"
                it.str("flags", "yes") shouldBe "1"
            }

            fun names(p: JsonElement) = p.items().map { it.str("filename") }
            names(assets(w, "?minStars=5")) shouldBe listOf("IMG_1.jpg") // 4.5 counts as 5
            names(assets(w, "?minStars=3")) shouldBe listOf("IMG_1.jpg", "IMG_2.jpg")
            names(assets(w, "?labels=green")) shouldBe listOf("IMG_1.jpg")
            names(assets(w, "?flag=yes")) shouldBe listOf("IMG_1.jpg")
            names(assets(w, "?liked=true&sort=likes")) shouldBe listOf("IMG_1.jpg", "IMG_2.jpg")
            names(assets(w, "?sort=stars")).take(2) shouldBe listOf("IMG_1.jpg", "IMG_2.jpg")

            // the photographer's own rating wins, the likes still add up
            call(put, "/assets/$p1/rating", """{"stars":2}""", cookie = w.t)
            call(put, "/assets/$p1/labels", """{"labels":["red"]}""", cookie = w.t)
            assets(w).byName().getValue("IMG_1.jpg").field("review").let {
                it.str("stars") shouldBe "2.0"
                it.labels("labels") shouldBe listOf("red")
                it.str("likes") shouldBe "2"
                it.str("mine", "stars") shouldBe "2"
                it.str("mine", "version") shouldBe "2"
            }
            names(assets(w, "?minStars=3")) shouldBe listOf("IMG_2.jpg")
            names(assets(w, "?labels=red")) shouldBe listOf("IMG_1.jpg")
            call(get, "/assets/$p1", cookie = w.t).bodyAsText().let { parse(it).str("review", "likes") shouldBe "2" }
            call(get, "/assets/$p3", cookie = w.t).bodyAsText().let { parse(it).str("review", "stars") shouldBe "0.0" }
        }

    @Test
    fun `a client sees only their own marks`() =
        apiTest {
            val w = world()
            val leia = join(w, "Leia O.")
            val lando = join(w, "Lando C.")
            call(put, "/assets/${w.photos[0]}/rating", """{"stars":5}""", headers = leia)
            call(put, "/assets/${w.photos[0]}/like", """{"liked":true}""", headers = leia)
            call(put, "/assets/${w.photos[0]}/rating", """{"stars":1}""", cookie = w.t)
            val theirs =
                parse(
                    call(get, "/shoots/${w.shoot}/assets", headers = lando).bodyAsText(),
                ).byName().getValue("IMG_1.jpg")
            theirs.field("review").let {
                it.str("stars") shouldBe "0.0"
                it.str("likes") shouldBe "0"
            }
            val mine =
                parse(
                    call(get, "/shoots/${w.shoot}/assets", headers = leia).bodyAsText(),
                ).byName().getValue("IMG_1.jpg")
            mine.field("review").str("stars") shouldBe "5.0"
            mine.field("review").str("likes") shouldBe "1"
            parse(call(get, "/shoots/${w.shoot}/assets?liked=true", headers = lando).bodyAsText()).items().size shouldBe
                0
        }

    @Test
    fun `the editor pulls what the clients chose, and a client's mark makes the file show up again`() =
        apiTest {
            val w = world()
            val leia = join(w, "Leia O.")
            val (p1, p2) = w.photos
            harness.clock.advance(Duration.ofMinutes(1))
            call(put, "/assets/$p1/rating", """{"stars":4}""", headers = leia)
            call(put, "/assets/$p1/labels", """{"labels":["blue"]}""", headers = leia)
            val first = call(get, "/shoots/${w.shoot}/reviews", cookie = w.t)
            conforms("/shoots/{shootId}/reviews", "get", first, "ReviewDelta")
            val body = parse(first.bodyAsText())
            body.items().single().let {
                it.str("filename") shouldBe "IMG_1.jpg"
                it.str("state", "stars") shouldBe "4"
                it.labels("state", "labels") shouldBe listOf("blue")
                it.str("state", "version") shouldBe "0"
                it.str("state", "updatedBy") shouldBe "Leia O."
            }
            val cursor = body.str("nextCursor")

            harness.clock.advance(Duration.ofMinutes(1))
            call(put, "/assets/$p2/like", """{"liked":true}""", headers = leia)
            parse(call(get, "/shoots/${w.shoot}/reviews?since=$cursor", cookie = w.t).bodyAsText()).items().map {
                it.str("filename")
            } shouldBe
                listOf("IMG_1.jpg", "IMG_2.jpg") // the newest item of the last pull comes again
            parse(
                call(get, "/shoots/${w.shoot}/reviews?minStars=4&labels=blue", cookie = w.t).bodyAsText(),
            ).items().size shouldBe
                1
            parse(call(get, "/shoots/${w.shoot}/reviews?labels=red", cookie = w.t).bodyAsText()).items().size shouldBe 0

            // the editor takes over the pick: pushing with version 0 works because the team has not marked it yet
            val apply =
                call(
                    post,
                    "/shoots/${w.shoot}/reviews:apply",
                    """{"changes":[{"assetId":"$p1","baseVersion":0,"stars":5,"labels":["green"]}]}""",
                    cookie = w.t,
                )
            apply.status.value shouldBe 200
            parse(apply.bodyAsText())
                .field("applied")
                .jsonArray
                .single()
                .str("version") shouldBe "1"
            parse(call(get, "/shoots/${w.shoot}/reviews?minStars=5", cookie = w.t).bodyAsText()).items().single().let {
                it.str("state", "stars") shouldBe "5"
                it.labels("state", "labels") shouldBe listOf("green")
                it.str("state", "version") shouldBe "1"
            }
        }

    @Test
    fun `picks show who marked an asset how`() =
        apiTest {
            val w = world()
            val leia = join(w, "Leia O.")
            val lando = join(w, "Lando C.")
            val p = w.photos[0]
            call(put, "/assets/$p/rating", """{"stars":5}""", headers = leia)
            harness.clock.advance(Duration.ofMinutes(1))
            call(put, "/assets/$p/like", """{"liked":true}""", headers = lando)
            harness.clock.advance(Duration.ofMinutes(1))
            call(put, "/assets/$p/rating", """{"stars":3}""", cookie = w.t)
            val r = call(get, "/assets/$p/picks", cookie = w.t)
            r.status.value shouldBe 200
            conforms("/assets/{assetId}/picks", "get", r, null)
            val items = parse(r.bodyAsText()).items()
            items.map { it.str("actor") to it.str("actorKind") } shouldBe
                listOf("Han Solo" to "team", "Lando C." to "client", "Leia O." to "client")
            items[0].str("state", "stars") shouldBe "3"
            items[1].str("state", "liked") shouldBe "true"
            items[2].str("state", "stars") shouldBe "5"
            items.forEach { OpenApiContract.validate("ReviewState", it.field("state").toString()) shouldBe emptyList() }
            parse(call(get, "/assets/${w.photos[1]}/picks", cookie = w.t).bodyAsText()).items().size shouldBe 0
        }

    @Test
    fun `picks are for the team of the organization`() =
        apiTest {
            val w = world()
            val leia = join(w, "Leia O.")
            val path = "/assets/${w.photos[0]}/picks"
            call(get, path).status.value shouldBe 401
            call(get, path, headers = leia).status.value shouldBe 401
            call(get, path, cookie = token("leia")).status.value shouldBe 403
            call(get, path, cookie = token("lando")).status.value shouldBe 404
            call(get, "/assets/nope/picks", cookie = w.t).status.value shouldBe 404
            call(get, path, cookie = token("rey")).status.value shouldBe 200
            val read =
                parse(
                    call(post, "/api-keys", """{"name":"k","scopes":["read"]}""", cookie = w.t).bodyAsText(),
                ).str("secret")!!
            call(get, path, bearer = read).status.value shouldBe 200
            val other = newShoot(w.t, "Other")
            val limited =
                parse(
                    call(
                        post,
                        "/api-keys",
                        """{"name":"k","scopes":["read"],"shootIds":["$other"]}""",
                        cookie = w.t,
                    ).bodyAsText(),
                ).str("secret")!!
            call(get, path, bearer = limited).status.value shouldBe 404
        }
}
