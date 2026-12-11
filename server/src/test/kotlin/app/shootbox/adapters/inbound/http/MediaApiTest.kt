// SPDX-License-Identifier: AGPL-3.0-only
package app.shootbox.adapters.inbound.http

import app.shootbox.adapters.outbound.jobs.WorkerLoop
import app.shootbox.adapters.outbound.media.IccReader
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldStartWith
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.put
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsBytes
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import kotlinx.serialization.json.JsonElement
import org.junit.jupiter.api.Test
import java.awt.color.ColorSpace
import java.awt.color.ICC_Profile
import java.nio.file.Files
import java.time.Duration
import javax.imageio.ImageIO

class MediaApiTest {
    private val post = HttpMethod.Post
    private val get = HttpMethod.Get
    private val delete = HttpMethod.Delete
    private val part = ApiHarness.PART_SIZE.toInt()

    private suspend fun Api.shoot(t: String) =
        parse(call(post, "/shoots", """{"name":"S","mode":"collaboration"}""", cookie = t).bodyAsText()).str("id")!!

    private suspend fun Api.upload(
        t: String,
        shootId: String,
        name: String,
        bytes: ByteArray,
        type: String = "image/jpeg",
    ): String {
        val init =
            call(
                post,
                "/shoots/$shootId/assets",
                """{"filename":"$name","size":${bytes.size},"contentType":"$type"}""",
                cookie = t,
            )
        val uploadId = parse(init.bodyAsText()).str("id")!!
        bytes.toList().chunked(part).forEachIndexed { i, c ->
            harnessClient().put("/v1/uploads/$uploadId/parts/${i + 1}") {
                header(HttpHeaders.Cookie, "sb_session=$t")
                setBody(c.toByteArray())
            }
        }
        val done = call(post, "/uploads/$uploadId/complete", cookie = t)
        done.status.value shouldBe 202
        return parse(done.bodyAsText()).str("id")!!
    }

    private fun HttpResponse.path() =
        headers[HttpHeaders.Location]!!.substringAfter("://").substringAfter('/').let {
            "/$it"
        }

    private fun JsonElement.url(kind: String) =
        items()
            .single { it.str("kind") == kind }
            .str("url")!!
            .substringAfter("://")
            .substringAfter('/')
            .let { "/$it" }

    private suspend fun Api.raw(
        path: String,
        range: String? = null,
    ) = harnessClient().get(path) { range?.let { header(HttpHeaders.Range, it) } }

    @Test
    fun `processing makes the asset ready with size and profile, and renditions are listed with signed links`() =
        apiTest {
            val t = token("han")
            val s = shoot(t)
            val profile = ICC_Profile.getInstance(ColorSpace.CS_LINEAR_RGB).data
            val id = upload(t, s, "IMG_1.jpg", TestFiles.jpegWithProfile(profile, 1600, 1000))
            parse(call(get, "/assets/$id", cookie = t).bodyAsText()).str("state") shouldBe "processing"
            parse(call(get, "/assets/$id/renditions", cookie = t).bodyAsText()).items().size shouldBe 0

            harness.drainJobs()
            val asset = call(get, "/assets/$id", cookie = t)
            conforms("/assets/{assetId}", "get", asset, "Asset")
            val a = parse(asset.bodyAsText())
            a.str("state") shouldBe "ready"
            a.str("width") shouldBe "1600"
            a.str("height") shouldBe "1000"
            a.str("colorProfile") shouldBe IccReader.description(profile)

            val list = call(get, "/assets/$id/renditions", cookie = t)
            list.status.value shouldBe 200
            val body = parse(list.bodyAsText())
            body.items().map { it.str("kind")!! }.sorted() shouldBe listOf("preview", "thumb")
            body.items().forEach { OpenApiContract.validate("Rendition", it.toString()) shouldBe emptyList() }
            body.items().forEach { it.str("url")!! shouldStartWith "http://localhost/v1/media/$id/" }
            body.items().single { it.str("kind") == "thumb" }.str("colorProfile") shouldBe
                IccReader.description(profile)
        }

    @Test
    fun `a signed link serves the file without a session and keeps the profile`() =
        apiTest {
            val t = token("han")
            val id =
                upload(
                    t,
                    shoot(t),
                    "IMG_1.jpg",
                    TestFiles.jpegWithProfile(ICC_Profile.getInstance(ColorSpace.CS_LINEAR_RGB).data, 1600, 1000),
                )
            harness.drainJobs()
            val items = parse(call(get, "/assets/$id/renditions", cookie = t).bodyAsText())
            val r = raw(items.url("thumb"))
            r.status.value shouldBe 200
            r.headers[HttpHeaders.ContentType] shouldBe "image/jpeg"
            r.headers[HttpHeaders.AcceptRanges] shouldBe "bytes"
            r.headers[HttpHeaders.CacheControl] shouldContain "private"
            val bytes = r.bodyAsBytes()
            ImageIO.read(bytes.inputStream()).width shouldBe 400
            IccReader.descriptionFromJpeg(bytes) shouldNotBe null
            OpenApiContract.declares("/media/{assetId}/{kind}", "get", 200) shouldBe true
        }

    @Test
    fun `tampered, expired, mismatched and incomplete links are refused`() =
        apiTest {
            val t = token("han")
            val id = upload(t, shoot(t), "IMG_1.jpg", TestFiles.jpeg(900, 600))
            harness.drainJobs()
            val items = parse(call(get, "/assets/$id/renditions", cookie = t).bodyAsText())
            val thumb = items.url("thumb")
            val sig = thumb.substringAfter("sig=")
            raw(thumb.replace("sig=$sig", "sig=${sig.reversed()}")).status.value shouldBe 403
            raw(thumb.replace("sig=$sig", "sig=")).status.value shouldBe 403
            raw(thumb.replace("/thumb?", "/preview?")).status.value shouldBe 403
            raw(thumb.replace("rev=1", "rev=2")).status.value shouldBe 403
            raw(thumb.substringBefore("&exp=")).status.value shouldBe 403
            val exp = thumb.substringAfter("exp=").substringBefore('&').toLong()
            raw(thumb.replace("exp=$exp", "exp=${exp + 600}")).status.value shouldBe 403
            val problem = raw(thumb.replace("sig=$sig", "sig=x"))
            parse(problem.bodyAsText()).str("code") shouldBe "media.bad_signature"
            raw(thumb).status.value shouldBe 200
            harness.clock.advance(Duration.ofMinutes(11))
            val expired = raw(thumb)
            expired.status.value shouldBe 403
            parse(expired.bodyAsText()).str("code") shouldBe "media.link_expired"
            raw("/v1/media/not-a-uuid/thumb?rev=1&exp=1&sig=x").status.value shouldBe 404
        }

    @Test
    fun `byte ranges are served for seeking`() =
        apiTest {
            val t = token("han")
            val jpeg = TestFiles.jpeg(900, 600)
            val id = upload(t, shoot(t), "a.jpg", jpeg)
            harness.drainJobs()
            val url = parse(call(get, "/assets/$id/renditions", cookie = t).bodyAsText()).url("preview")
            val whole = raw(url).bodyAsBytes()

            val head = raw(url, "bytes=0-9")
            head.status.value shouldBe 206
            head.headers[HttpHeaders.ContentRange] shouldBe "bytes 0-9/${whole.size}"
            head.headers[HttpHeaders.ContentLength] shouldBe "10"
            head.bodyAsBytes().contentEquals(whole.copyOfRange(0, 10)) shouldBe true

            val open = raw(url, "bytes=100-")
            open.status.value shouldBe 206
            open.bodyAsBytes().contentEquals(whole.copyOfRange(100, whole.size)) shouldBe true

            val tail = raw(url, "bytes=-7")
            tail.status.value shouldBe 206
            tail.bodyAsBytes().contentEquals(whole.copyOfRange(whole.size - 7, whole.size)) shouldBe true

            val past = raw(url, "bytes=${whole.size + 10}-")
            past.status.value shouldBe 416
            past.headers[HttpHeaders.ContentRange] shouldBe "bytes */${whole.size}"
            raw(url, "bytes=5-2").status.value shouldBe 416

            // unsupported forms are ignored: the whole file comes back
            raw(url, "bytes=0-1,5-6").bodyAsBytes().size shouldBe whole.size
            raw(url, "items=0-1").bodyAsBytes().size shouldBe whole.size
        }

    @Test
    fun `the original is downloaded through a redirect to a signed link, with a file name`() =
        apiTest {
            val t = token("han")
            val jpeg = TestFiles.jpeg(900, 600)
            val id = upload(t, shoot(t), "Grüße IMG_1.jpg", jpeg)
            harness.drainJobs()
            val r = call(get, "/assets/$id/download", cookie = t)
            r.status.value shouldBe 302
            conforms("/assets/{assetId}/download", "get", r, null)
            r.headers[HttpHeaders.CacheControl] shouldBe "no-store"
            val file = raw(r.path())
            file.status.value shouldBe 200
            file.bodyAsBytes().contentEquals(jpeg) shouldBe true
            file.headers[HttpHeaders.ContentDisposition]!! shouldStartWith "attachment"
            file.headers[HttpHeaders.ContentDisposition]!! shouldContain "IMG_1.jpg"
            val actions =
                harness.persistence.dataSource.connection.use { c ->
                    c
                        .createStatement()
                        .executeQuery(
                            "SELECT action FROM audit_log WHERE action = 'asset.downloaded'",
                        ).use { rs ->
                            generateSequence { if (rs.next()) rs.getString(1) else null }.toList()
                        }
                }
            actions.size shouldBe 1
        }

    @Test
    fun `download of an unknown revision or a missing asset is 404`() =
        apiTest {
            val t = token("han")
            val id = upload(t, shoot(t), "a.jpg", TestFiles.jpeg(100, 100))
            call(get, "/assets/$id/download?revision=2", cookie = t).status.value shouldBe 404
            call(get, "/assets/$id/download?revision=abc", cookie = t).status.value shouldBe 404
            call(get, "/assets/00000000-0000-4000-8000-0000000000ff/download", cookie = t).status.value shouldBe 404
        }

    @Test
    fun `access control for renditions and downloads`() =
        apiTest {
            val han = token("han")
            val id = upload(han, shoot(han), "a.jpg", TestFiles.jpeg(100, 100))
            harness.drainJobs()
            call(get, "/assets/$id/renditions").status.value shouldBe 401
            call(get, "/assets/$id/renditions", cookie = token("leia")).status.value shouldBe 403
            call(get, "/assets/$id/download", cookie = token("leia")).status.value shouldBe 403
            call(get, "/assets/$id/renditions", cookie = token("lando")).status.value shouldBe 404
            call(get, "/assets/$id/download", cookie = token("lando")).status.value shouldBe 404
            call(get, "/assets/$id/renditions", cookie = token("rey")).status.value shouldBe 200
        }

    @Test
    fun `an api key may fetch renditions with read scope, but not for another shoot`() =
        apiTest {
            val t = token("han")
            val a = shoot(t)
            val b = shoot(t)
            val idA = upload(t, a, "a.jpg", TestFiles.jpeg(100, 100))
            val idB = upload(t, b, "b.jpg", TestFiles.jpeg(100, 100))
            harness.drainJobs()
            val key =
                parse(
                    call(
                        post,
                        "/api-keys",
                        """{"name":"k","scopes":["read"],"shootIds":["$a"]}""",
                        cookie = t,
                    ).bodyAsText(),
                ).str("secret")!!
            call(get, "/assets/$idA/renditions", bearer = key).status.value shouldBe 200
            call(get, "/assets/$idB/renditions", bearer = key).status.value shouldBe 404
            call(get, "/assets/$idB/download", bearer = key).status.value shouldBe 404
            call(get, "/assets/$idA/download", bearer = key).status.value shouldBe 302
        }

    @Test
    fun `a clip gets a poster, a thumbnail and a transcode, and the video can be sought`() =
        apiTest {
            val t = token("han")
            val id = upload(t, shoot(t), "CLIP.mp4", TestFiles.mp4(), "video/mp4")
            harness.drainJobs()
            val a = parse(call(get, "/assets/$id", cookie = t).bodyAsText())
            a.str("state") shouldBe "ready"
            a.str("kind") shouldBe "video"
            a.str("width") shouldBe "320"
            (a.str("durationMs")!!.toLong() in 900..1200) shouldBe true
            val list = parse(call(get, "/assets/$id/renditions", cookie = t).bodyAsText())
            list.items().map { it.str("kind")!! }.sorted() shouldBe listOf("poster", "thumb", "video-720p")
            val video = raw(list.url("video-720p"))
            video.headers[HttpHeaders.ContentType] shouldBe "video/mp4"
            val whole = video.bodyAsBytes()
            val part = raw(list.url("video-720p"), "bytes=0-99")
            part.status.value shouldBe 206
            part.bodyAsBytes().contentEquals(whole.copyOfRange(0, 100)) shouldBe true
        }

    @Test
    fun `a file that looks like a jpeg but cannot be decoded ends as failed after the retries`() =
        apiTest {
            val t = token("han")
            val broken = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte()) + ByteArray(500) { 7 }
            val id = upload(t, shoot(t), "broken.jpg", broken)
            harness.drainJobs()
            parse(call(get, "/assets/$id", cookie = t).bodyAsText()).str("state") shouldBe "failed"
            parse(call(get, "/assets/$id/renditions", cookie = t).bodyAsText()).items().size shouldBe 0
            // the original is still kept
            call(get, "/assets/$id/download", cookie = t).status.value shouldBe 302
        }

    @Test
    fun `deleting an asset removes its renditions from disk`() =
        apiTest {
            val t = token("han")
            val s = shoot(t)
            val id = upload(t, s, "a.jpg", TestFiles.jpeg(800, 500))
            harness.drainJobs()
            Files.exists(harness.filesDir.resolve("renditions/$s/$id/1/thumb.jpg")) shouldBe true
            call(delete, "/assets/$id", cookie = t).status.value shouldBe 204
            Files.exists(harness.filesDir.resolve("renditions/$s/$id")) shouldBe false
            Files.exists(harness.filesDir.resolve("originals/$s/$id")) shouldBe false
        }

    @Test
    fun `purging a shoot removes renditions as well`() =
        apiTest {
            val t = token("han")
            val s = shoot(t)
            upload(t, s, "a.jpg", TestFiles.jpeg(800, 500))
            harness.drainJobs()
            Files.exists(harness.filesDir.resolve("renditions/$s")) shouldBe true
            call(delete, "/shoots/$s?purge=true", cookie = t).status.value shouldBe 204
            Files.exists(harness.filesDir.resolve("renditions/$s")) shouldBe false
        }

    @Test
    fun `the background worker picks up an uploaded file on its own`() =
        apiTest {
            val t = token("han")
            val id = upload(t, shoot(t), "a.jpg", TestFiles.jpeg(800, 500))
            WorkerLoop(harness.processing, idleMillis = 50).use { worker ->
                worker.start()
                val deadline = System.nanoTime() + 20_000_000_000L
                var state = ""
                while (System.nanoTime() < deadline && state != "ready") {
                    state = parse(call(get, "/assets/$id", cookie = t).bodyAsText()).str("state")!!
                    if (state != "ready") Thread.sleep(100)
                }
                state shouldBe "ready"
            }
        }
}
