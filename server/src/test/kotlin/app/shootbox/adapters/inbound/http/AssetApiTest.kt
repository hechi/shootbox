// SPDX-License-Identifier: AGPL-3.0-only
package app.shootbox.adapters.inbound.http

import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import io.ktor.client.request.header
import io.ktor.client.request.put
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.contentType
import org.junit.jupiter.api.Test
import java.nio.file.Files
import kotlin.io.path.exists

class AssetApiTest {
    private val post = HttpMethod.Post
    private val get = HttpMethod.Get
    private val delete = HttpMethod.Delete
    private val part = ApiHarness.PART_SIZE.toInt()

    private suspend fun Api.shoot(t: String): String =
        parse(call(post, "/shoots", """{"name":"S","mode":"collaboration"}""", cookie = t).bodyAsText()).str("id")!!

    private suspend fun Api.putPart(
        t: String,
        upload: String,
        n: Int,
        bytes: ByteArray,
        bearer: String? = null,
    ) = harnessClient().put("/v1/uploads/$upload/parts/$n") {
        if (bearer !=
            null
        ) {
            header(HttpHeaders.Authorization, "Bearer $bearer")
        } else {
            header(HttpHeaders.Cookie, "sb_session=$t")
        }
        contentType(ContentType.Application.OctetStream)
        setBody(bytes)
    }

    /** Runs the whole flow and returns the asset JSON. */
    private suspend fun Api.upload(
        t: String,
        shootId: String,
        name: String,
        bytes: ByteArray,
        type: String = "image/jpeg",
        sha: String? = null,
    ): io.ktor.client.statement.HttpResponse {
        val shaJson = sha?.let { ""","sha256":"$it"""" } ?: ""
        val init =
            call(
                post,
                "/shoots/$shootId/assets",
                """{"filename":"$name","size":${bytes.size},"contentType":"$type"$shaJson}""",
                cookie = t,
            )
        init.status.value shouldBe 201
        val id = parse(init.bodyAsText()).str("id")!!
        bytes.toList().chunked(part).forEachIndexed { i, c ->
            putPart(t, id, i + 1, c.toByteArray()).status.value shouldBe
                200
        }
        return call(post, "/uploads/$id/complete", cookie = t)
    }

    @Test
    fun `initiate returns an upload with the part size and matches the schema`() =
        apiTest {
            val t = token("han")
            val s = shoot(t)
            val r =
                call(
                    post,
                    "/shoots/$s/assets",
                    """{"filename":"IMG_0401.jpg","size":5000,"contentType":"image/jpeg"}""",
                    cookie = t,
                )
            r.status.value shouldBe 201
            conforms("/shoots/{shootId}/assets", "post", r, "Upload")
            val u = parse(r.bodyAsText())
            u.str("partSize") shouldBe "1024"
            u.str("state") shouldBe "open"
        }

    @Test
    fun `a full multipart upload creates a processing asset and stores the original`() =
        apiTest {
            val t = token("han")
            val s = shoot(t)
            val jpeg = TestFiles.jpeg()
            (jpeg.size > part * 2) shouldBe true
            val done = upload(t, s, "IMG_0401.jpg", jpeg, sha = TestFiles.sha256(jpeg))
            done.status.value shouldBe 202
            conforms("/uploads/{uploadId}/complete", "post", done, "Asset")
            val a = parse(done.bodyAsText())
            a.str("state") shouldBe "processing"
            a.str("kind") shouldBe "photo"
            a.str("mimeType") shouldBe "image/jpeg"
            a.str("size") shouldBe jpeg.size.toString()
            val stored = harness.filesDir.resolve("originals/$s/${a.str("id")}/1")
            Files.readAllBytes(stored).contentEquals(jpeg) shouldBe true
            // parts are gone
            harness.filesDir.resolve("uploads").let {
                !it.exists() ||
                    Files.list(it).use { s2 ->
                        s2.count()
                    } == 0L
            } shouldBe
                true
        }

    @Test
    fun `status lists received parts so an interrupted upload can resume`() =
        apiTest {
            val t = token("han")
            val s = shoot(t)
            val bytes = TestFiles.jpeg()
            val id =
                parse(
                    call(
                        post,
                        "/shoots/$s/assets",
                        """{"filename":"a.jpg","size":${bytes.size},"contentType":"image/jpeg"}""",
                        cookie = t,
                    ).bodyAsText(),
                ).str("id")!!
            putPart(t, id, 2, bytes.copyOfRange(part, part * 2)).status.value shouldBe 200
            val st = call(get, "/uploads/$id", cookie = t)
            conforms("/uploads/{uploadId}", "get", st, "Upload")
            parse(st.bodyAsText()).jsonObjectOrNull("receivedParts") shouldBe "[2]"
            call(post, "/uploads/$id/complete", cookie = t).status.value shouldBe 409
        }

    private fun kotlinx.serialization.json.JsonElement.jsonObjectOrNull(key: String) =
        (this as kotlinx.serialization.json.JsonObject)[key]?.toString()

    @Test
    fun `a part with the wrong size or number is refused`() =
        apiTest {
            val t = token("han")
            val s = shoot(t)
            val id =
                parse(
                    call(
                        post,
                        "/shoots/$s/assets",
                        """{"filename":"a.jpg","size":3000,"contentType":"image/jpeg"}""",
                        cookie = t,
                    ).bodyAsText(),
                ).str("id")!!
            putPart(t, id, 1, ByteArray(part + 1)).also {
                it.status.value shouldBe 413
                OpenApiContract.declares("/uploads/{uploadId}/parts/{partNumber}", "put", it.status.value) shouldBe true
            }
            putPart(t, id, 1, ByteArray(10)).status.value shouldBe 422
            putPart(t, id, 9, ByteArray(part)).status.value shouldBe 422
            putPart(t, id, 0, ByteArray(part)).status.value shouldBe 422
        }

    @Test
    fun `an html file renamed to jpg is refused by content and nothing is kept`() =
        apiTest {
            val t = token("han")
            val s = shoot(t)
            val html = "<html><body><script>alert(1)</script></body></html>".toByteArray()
            val r = upload(t, s, "holiday.jpg", html)
            r.status.value shouldBe 415
            conforms("/uploads/{uploadId}/complete", "post", r, "Problem")
            parse(r.bodyAsText()).str("code") shouldBe "upload.type_unsupported"
            parse(call(get, "/shoots/$s/assets", cookie = t).bodyAsText()).items().size shouldBe 0
            Files.walk(harness.filesDir).use { st -> st.filter { Files.isRegularFile(it) }.count() } shouldBe 0
        }

    @Test
    fun `a png is accepted even when declared as jpeg, and the sniffed type wins`() =
        apiTest {
            val t = token("han")
            val s = shoot(t)
            val r = upload(t, s, "scan.jpg", TestFiles.png(), type = "image/jpeg")
            r.status.value shouldBe 202
            parse(r.bodyAsText()).str("mimeType") shouldBe "image/png"
        }

    @Test
    fun `a video is stored as a video`() =
        apiTest {
            val t = token("han")
            val s = shoot(t)
            val mp4 = TestFiles.mp4()
            val r = upload(t, s, "CLIP_1.mp4", mp4, type = "video/mp4")
            r.status.value shouldBe 202
            parse(r.bodyAsText()).str("kind") shouldBe "video"
            parse(r.bodyAsText()).str("mimeType") shouldBe "video/mp4"
        }

    @Test
    fun `a wrong checksum is a 409`() =
        apiTest {
            val t = token("han")
            val s = shoot(t)
            val r = upload(t, s, "a.jpg", TestFiles.jpeg(), sha = "0".repeat(64))
            r.status.value shouldBe 409
            parse(r.bodyAsText()).str("code") shouldBe "upload.checksum_mismatch"
        }

    @Test
    fun `input validation on initiate`() =
        apiTest {
            val t = token("han")
            val s = shoot(t)

            suspend fun body(b: String) = call(post, "/shoots/$s/assets", b, cookie = t)
            body(
                """{"filename":"../","size":10,"contentType":"image/jpeg"}""",
            ).bodyAsText().contains("upload.filename.invalid") shouldBe
                true
            body(
                """{"filename":"a.jpg","size":0,"contentType":"image/jpeg"}""",
            ).bodyAsText().contains("upload.size.invalid") shouldBe
                true
            body("""{"filename":"a.jpg","size":10}""").bodyAsText().contains("upload.content_type.required") shouldBe
                true
            body("""{"filename":"a.exe","size":10,"contentType":"application/x-msdownload"}""").status.value shouldBe
                415
        }

    @Test
    fun `access control for uploads`() =
        apiTest {
            val han = token("han")
            val s = shoot(han)
            val body = """{"filename":"a.jpg","size":10,"contentType":"image/jpeg"}"""
            call(post, "/shoots/$s/assets", body).status.value shouldBe 401
            call(post, "/shoots/$s/assets", body, cookie = token("leia")).status.value shouldBe 403
            call(post, "/shoots/$s/assets", body, cookie = token("lando")).status.value shouldBe 404
            call(post, "/shoots/$s/assets", body, cookie = token("rey")).status.value shouldBe 201
            val id = parse(call(post, "/shoots/$s/assets", body, cookie = han).bodyAsText()).str("id")!!
            call(get, "/uploads/$id", cookie = token("lando")).status.value shouldBe 404
            putPart("", id, 1, ByteArray(10), bearer = "sbk_nope").status.value shouldBe 401
        }

    @Test
    fun `list, get and delete assets`() =
        apiTest {
            val t = token("han")
            val s = shoot(t)
            val ids =
                listOf("b.jpg", "a.jpg", "c.jpg").map {
                    parse(upload(t, s, it, TestFiles.jpeg(60, 40)).bodyAsText()).str("id")!!
                }
            val page = call(get, "/shoots/$s/assets", cookie = t)
            conforms("/shoots/{shootId}/assets", "get", page, "AssetPage")
            parse(page.bodyAsText()).items().map { it.str("filename")!! } shouldContainExactly
                listOf("a.jpg", "b.jpg", "c.jpg")

            val one = call(get, "/assets/${ids[0]}", cookie = t)
            conforms("/assets/{assetId}", "get", one, "Asset")
            call(get, "/assets/${ids[0]}", cookie = token("lando")).status.value shouldBe 404

            val d = call(delete, "/assets/${ids[0]}", cookie = t)
            d.status.value shouldBe 204
            call(get, "/assets/${ids[0]}", cookie = t).status.value shouldBe 404
            Files.exists(harness.filesDir.resolve("originals/$s/${ids[0]}")) shouldBe false
            Files.exists(harness.filesDir.resolve("originals/$s/${ids[1]}")) shouldBe true
        }

    @Test
    fun `assets page through a cursor and bad query values are 422`() =
        apiTest {
            val t = token("han")
            val s = shoot(t)
            listOf("1", "2", "3", "4", "5").forEach { upload(t, s, "IMG_$it.jpg", TestFiles.jpeg(60, 40)) }
            val seen = mutableListOf<String>()
            var cursor: String? = null
            do {
                val r =
                    parse(
                        call(
                            get,
                            "/shoots/$s/assets?limit=2" + (cursor?.let { "&cursor=$it" } ?: ""),
                            cookie = t,
                        ).bodyAsText(),
                    )
                seen += r.items().map { it.str("filename")!! }
                cursor = r.str("nextCursor")
            } while (cursor != null)
            seen shouldContainExactly listOf("IMG_1.jpg", "IMG_2.jpg", "IMG_3.jpg", "IMG_4.jpg", "IMG_5.jpg")
            call(get, "/shoots/$s/assets?kind=audio", cookie = t).status.value shouldBe 422
            call(get, "/shoots/$s/assets?sort=nope", cookie = t).status.value shouldBe 422
            call(get, "/shoots/$s/assets?cursor=@@", cookie = t).status.value shouldBe 422
            call(get, "/shoots/$s/assets?kind=video", cookie = t).bodyAsText().let { parse(it).items().size } shouldBe 0
        }

    @Test
    fun `purging a shoot removes its files`() =
        apiTest {
            val t = token("han")
            val s = shoot(t)
            upload(t, s, "a.jpg", TestFiles.jpeg(60, 40)).status.value shouldBe 202
            Files.exists(harness.filesDir.resolve("originals/$s")) shouldBe true
            call(delete, "/shoots/$s?purge=true", cookie = t).status.value shouldBe 204
            Files.exists(harness.filesDir.resolve("originals/$s")) shouldBe false
        }

    @Test
    fun `a key restricted to another shoot cannot upload here`() =
        apiTest {
            val t = token("han")
            val a = shoot(t)
            val b = shoot(t)
            val key =
                parse(
                    call(
                        post,
                        "/api-keys",
                        """{"name":"k","scopes":["write"],"shootIds":["$a"]}""",
                        cookie = t,
                    ).bodyAsText(),
                ).str("secret")!!
            val body = """{"filename":"a.jpg","size":10,"contentType":"image/jpeg"}"""
            call(post, "/shoots/$a/assets", body, bearer = key).status.value shouldBe 201
            call(post, "/shoots/$b/assets", body, bearer = key).status.value shouldBe 404
        }
}
