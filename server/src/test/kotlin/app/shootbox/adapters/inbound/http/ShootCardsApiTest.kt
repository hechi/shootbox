// SPDX-License-Identifier: AGPL-3.0-only
package app.shootbox.adapters.inbound.http

import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldStartWith
import io.ktor.client.statement.bodyAsBytes
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.jsonObject
import org.junit.jupiter.api.Test
import java.time.Duration

class ShootCardsApiTest {
    private val get = HttpMethod.Get
    private val post = HttpMethod.Post
    private val put = HttpMethod.Put

    private suspend fun Api.shoot(
        t: String,
        name: String,
        mode: String = "collaboration",
    ) = parse(call(post, "/shoots", """{"name":"$name","mode":"$mode"}""", cookie = t).bodyAsText()).str("id")!!

    private suspend fun Api.join(
        t: String,
        shoot: String,
        name: String,
    ): Map<String, String> {
        val link = parse(call(post, "/shoots/$shoot/shares", """{"role":"client"}""", cookie = t).bodyAsText())
        val token = link.str("url")!!.substringAfter("/s/")
        return mapOf(
            "X-Share-Session" to
                parse(
                    call(post, "/share/$token/session", """{"displayName":"$name"}""").bodyAsText(),
                ).str("sessionToken")!!,
        )
    }

    private fun JsonElement.field(name: String) = jsonObject[name]!!

    private fun JsonElement.shootNamed(name: String) = items().first { it.str("name") == name }

    @Test
    fun `a card shows what the clients did in the shoot`() =
        apiTest {
            val t = token("han")
            val s = shoot(t, "Summer")
            val photos = (1..3).map { uploadFile(t, s, "IMG_$it.jpg", TestFiles.jpeg(100, 100)) }
            harness.drainJobs()
            val leia = join(t, s, "Leia O.")
            call(put, "/assets/${photos[0]}/like", """{"liked":true}""", headers = leia)
            call(put, "/assets/${photos[1]}/like", """{"liked":true}""", cookie = t)
            call(put, "/assets/${photos[0]}/flag", """{"flag":"yes"}""", headers = leia)
            call(put, "/assets/${photos[2]}/flag", """{"flag":"maybe"}""", headers = leia)
            call(post, "/assets/${photos[0]}/comments", """{"body":"a"}""", headers = leia)
            call(post, "/assets/${photos[1]}/comments", """{"body":"b"}""", cookie = t)

            val page = call(get, "/shoots", cookie = t)
            conforms("/shoots", "get", page, "ShootPage")
            val card = parse(page.bodyAsText()).shootNamed("Summer")
            card.str("assetCount") shouldBe "3"
            card.str("stats", "likes") shouldBe "2"
            card.str("stats", "selected") shouldBe "1"
            card.str("stats", "comments") shouldBe "2"
            card.str("stats", "downloads") shouldBe "0"
            card.field("stats").jsonObject.containsKey("uploadProgress") shouldBe false

            val one = parse(call(get, "/shoots/$s", cookie = t).bodyAsText())
            one.str("stats", "likes") shouldBe "2"
            one.str("stats", "comments") shouldBe "2"
        }

    @Test
    fun `downloads are counted and a shoot with files on their way shows the progress`() =
        apiTest {
            val t = token("han")
            val s = shoot(t, "Busy")
            val a = uploadFile(t, s, "IMG_1.jpg", TestFiles.jpeg(100, 100))
            harness.drainJobs()
            uploadFile(t, s, "IMG_2.jpg", TestFiles.jpeg(100, 100))
            call(get, "/assets/$a/download", cookie = t)
            call(get, "/assets/$a/download", cookie = t)
            val card = parse(call(get, "/shoots", cookie = t).bodyAsText()).shootNamed("Busy")
            card.str("stats", "downloads") shouldBe "2"
            card.str("stats", "uploadProgress") shouldBe "0.5"
            harness.drainJobs()
            parse(
                call(get, "/shoots/$s", cookie = t).bodyAsText(),
            ).field("stats").jsonObject.containsKey("uploadProgress") shouldBe
                false
        }

    @Test
    fun `counts and the needs review filter`() =
        apiTest {
            val t = token("han")
            val a = shoot(t, "A")
            val b = shoot(t, "B", "presentation")
            val c = shoot(t, "C")
            val archived = shoot(t, "D")
            val photos = listOf(a, b, c, archived).map { uploadFile(t, it, "IMG.jpg", TestFiles.jpeg(100, 100)) }
            harness.drainJobs()
            val leia = join(t, a, "Leia O.")
            val lando = join(t, b, "Lando C.")
            call(post, "/assets/${photos[0]}/comments", """{"body":"Crop tighter"}""", headers = leia)
            val answered =
                parse(
                    call(post, "/assets/${photos[1]}/comments", """{"body":"ok?"}""", headers = lando).bodyAsText(),
                ).str("id")
            call(HttpMethod.Patch, "/comments/$answered", """{"resolved":true}""", cookie = t)
            call(post, "/assets/${photos[2]}/comments", """{"body":"team note"}""", cookie = t)
            call(HttpMethod.Delete, "/shoots/$archived", cookie = t)

            val first = call(get, "/shoots", cookie = t)
            conforms("/shoots", "get", first, "ShootPage")
            parse(first.bodyAsText()).field("counts").let {
                it.str("all") shouldBe "3"
                it.str("collaboration") shouldBe "2"
                it.str("presentation") shouldBe "1"
                it.str("needsReview") shouldBe "1"
            }

            suspend fun names(q: String) =
                parse(call(get, "/shoots$q", cookie = t).bodyAsText()).items().map { it.str("name")!! }.sorted()
            names("?needsReview=true") shouldBe listOf("A")
            names("?needsReview=false") shouldBe listOf("B", "C")
            names("?needsReview=true&mode=presentation") shouldBe emptyList()
            // counts do not depend on the filters
            parse(call(get, "/shoots?mode=presentation", cookie = t).bodyAsText()).str("counts", "all") shouldBe "3"

            val bad = call(get, "/shoots?needsReview=maybe", cookie = t)
            bad.status.value shouldBe 422
            parse(bad.bodyAsText()).field("errors").let { it.toString().contains("needsReview") shouldBe true }
        }

    @Test
    fun `counts come with the first page only and respect other organizations and restricted keys`() =
        apiTest {
            val t = token("han")
            val a = shoot(t, "A")
            val b = shoot(t, "B")
            repeat(3) { shoot(t, "More $it") }
            val first = parse(call(get, "/shoots?limit=2", cookie = t).bodyAsText())
            first.str("counts", "all") shouldBe "5"
            val second = parse(call(get, "/shoots?limit=2&cursor=${first.str("nextCursor")}", cookie = t).bodyAsText())
            second.jsonObject.containsKey("counts") shouldBe false

            parse(call(get, "/shoots", cookie = token("lando")).bodyAsText()).field("counts").let {
                it.str("all") shouldBe
                    "0"
            }
            val key =
                parse(
                    call(
                        post,
                        "/api-keys",
                        """{"name":"k","scopes":["read"],"shootIds":["$a","$b"]}""",
                        cookie = t,
                    ).bodyAsText(),
                ).str("secret")!!
            parse(call(get, "/shoots", bearer = key).bodyAsText()).str("counts", "all") shouldBe "2"
        }

    // ---- pictures by address ----

    @Test
    fun `a picture has an address that leads to a fresh signed link`() =
        apiTest {
            val t = token("han")
            val s = shoot(t, "Pics")
            val id = uploadFile(t, s, "IMG_1.jpg", TestFiles.jpeg(900, 600))
            call(get, "/assets/$id/renditions/thumb", cookie = t).status.value shouldBe 404 // still processing
            harness.drainJobs()
            val r = call(get, "/assets/$id/renditions/thumb", cookie = t)
            r.status.value shouldBe 302
            conforms("/assets/{assetId}/renditions/{kind}", "get", r, null)
            r.headers[HttpHeaders.CacheControl] shouldBe "private, max-age=300"
            val location = r.headers[HttpHeaders.Location]!!
            location shouldStartWith "http://localhost/v1/media/$id/thumb?"
            val file = call(get, location.substringAfter("http://localhost/v1"))
            file.status.value shouldBe 200
            file.headers[HttpHeaders.ContentType] shouldBe "image/jpeg"
            javax.imageio.ImageIO
                .read(file.bodyAsBytes().inputStream())
                .width shouldBe 400
            call(get, "/assets/$id/renditions/preview", cookie = t).status.value shouldBe 302
        }

    @Test
    fun `picture addresses refuse what does not exist`() =
        apiTest {
            val t = token("han")
            val s = shoot(t, "Pics")
            val id = uploadFile(t, s, "IMG_1.jpg", TestFiles.jpeg(300, 200))
            harness.drainJobs()
            call(get, "/assets/$id/renditions/poster", cookie = t).status.value shouldBe 404 // a photo has no poster
            call(get, "/assets/$id/renditions/huge", cookie = t).status.value shouldBe 404
            call(get, "/assets/$id/renditions/thumb?revision=2", cookie = t).status.value shouldBe 404
            call(get, "/assets/$id/renditions/thumb?revision=x", cookie = t).status.value shouldBe 404
            call(get, "/assets/nope/renditions/thumb", cookie = t).status.value shouldBe 404
            call(get, "/assets/$id/renditions/thumb").status.value shouldBe 401
            call(get, "/assets/$id/renditions/thumb", cookie = token("leia")).status.value shouldBe 403
            call(get, "/assets/$id/renditions/thumb", cookie = token("lando")).status.value shouldBe 404
        }

    @Test
    fun `a client opens pictures with their session, of the revision they see`() =
        apiTest {
            val t = token("han")
            val s = shoot(t, "Pics")
            val id = uploadFile(t, s, "IMG_1.jpg", TestFiles.jpeg(300, 200))
            harness.drainJobs()
            val leia = join(t, s, "Leia O.")
            call(get, "/assets/$id/renditions/thumb", headers = leia).status.value shouldBe 302
            addRevision(t, id, TestFiles.jpeg(800, 500), extra = ""","visibleToClient":false""")
            harness.clock.advance(Duration.ofMinutes(1))
            // revision 2 is hidden from clients
            call(get, "/assets/$id/renditions/thumb?revision=2", headers = leia).status.value shouldBe 404
            call(get, "/assets/$id/renditions/thumb?revision=1", headers = leia).status.value shouldBe 302
            call(get, "/assets/$id/renditions/thumb?revision=2", cookie = t).status.value shouldBe 302
            call(
                get,
                "/assets/$id/renditions/thumb",
                headers = mapOf("X-Share-Session" to "nonsense"),
            ).status.value shouldBe
                401
        }

    @Test
    fun `a shoot gets its first finished file as cover and a new one when that is deleted`() =
        apiTest {
            val t = token("han")
            val s = shoot(t, "Covers")
            parse(call(get, "/shoots/$s", cookie = t).bodyAsText()).jsonObject.containsKey("coverAssetId") shouldBe
                false
            val first = uploadFile(t, s, "IMG_1.jpg", TestFiles.jpeg(100, 100))
            harness.drainJobs()
            harness.clock.advance(Duration.ofMinutes(1))
            val second = uploadFile(t, s, "IMG_2.jpg", TestFiles.jpeg(100, 100))
            harness.drainJobs()
            parse(call(get, "/shoots/$s", cookie = t).bodyAsText()).str("coverAssetId") shouldBe first
            parse(call(get, "/shoots", cookie = t).bodyAsText()).shootNamed("Covers").str("coverAssetId") shouldBe first
            call(HttpMethod.Delete, "/assets/$first", cookie = t)
            parse(call(get, "/shoots/$s", cookie = t).bodyAsText()).str("coverAssetId") shouldBe second
            call(get, "/assets/$second/renditions/thumb", cookie = t).status.value shouldBe 302
        }

    @Test
    fun `a card says when the link of the shoot has a password`() =
        apiTest {
            val t = token("han")
            val s = shoot(t, "Locked", "presentation")

            suspend fun locked() =
                parse(call(get, "/shoots/$s", cookie = t).bodyAsText()).str("stats", "passwordProtected")
            locked() shouldBe "false"
            val link =
                parse(
                    call(
                        post,
                        "/shoots/$s/shares",
                        """{"role":"client","password":"secret1"}""",
                        cookie = t,
                    ).bodyAsText(),
                )
            locked() shouldBe "true"
            parse(
                call(get, "/shoots", cookie = t).bodyAsText(),
            ).shootNamed("Locked").str("stats", "passwordProtected") shouldBe
                "true"
            call(HttpMethod.Delete, "/shares/${link.str("id")}", cookie = t)
            locked() shouldBe "false"
        }

    @Test
    fun `a card says when somebody is in the shoot`() =
        apiTest {
            val t = token("han")
            val s = shoot(t, "Busy", "collaboration")

            suspend fun live() = parse(call(get, "/shoots/$s", cookie = t).bodyAsText()).str("stats", "live")

            suspend fun listed() =
                parse(call(get, "/shoots", cookie = t).bodyAsText()).shootNamed("Busy").str("stats", "live")
            // creating the shoot is not something a client sees happen
            live() shouldBe "false"
            call(post, "/shoots/$s/shares", """{"role":"client"}""", cookie = t)
            live() shouldBe "true"
            listed() shouldBe "true"
            harness.clock.now = harness.clock.now.plusSeconds(6 * 60)
            live() shouldBe "false"
            val open = harness.liveEvents.subscribe(app.shootbox.domain.ShootId(s)) {}
            live() shouldBe "true"
            listed() shouldBe "true"
            open.close()
            live() shouldBe "false"
        }
}
