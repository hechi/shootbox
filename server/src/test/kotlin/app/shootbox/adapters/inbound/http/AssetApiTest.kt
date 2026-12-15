// SPDX-License-Identifier: AGPL-3.0-only
package app.shootbox.adapters.inbound.http

import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.put
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsBytes
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.contentType
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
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

    // ---- PATCH and DELETE of a file ----

    private val patch = HttpMethod.Patch

    private suspend fun Api.auditRows(action: String): List<kotlinx.serialization.json.JsonElement> =
        harness.persistence.dataSource.connection.use { c ->
            c
                .createStatement()
                .executeQuery("SELECT data FROM audit_log WHERE action = '$action' ORDER BY at, rowid")
                .use { rs -> generateSequence { if (rs.next()) parse(rs.getString(1)) else null }.toList() }
        }

    private suspend fun Api.patchAsset(
        t: String,
        id: String,
        body: String,
    ) = call(patch, "/assets/$id", body, cookie = t)

    private fun kotlinx.serialization.json.JsonElement.tags(): List<String>? =
        (this as kotlinx.serialization.json.JsonObject)["tags"]?.let { el ->
            el.jsonArray.map { it.jsonPrimitive.content }
        }

    private suspend fun Api.errorCodes(r: io.ktor.client.statement.HttpResponse): List<Pair<String, String>> {
        r.status.value shouldBe 422
        conforms("/assets/{assetId}", "patch", r, "Problem")
        return parse(r.bodyAsText()).field("errors").jsonArray.map { it.str("field")!! to it.str("code")!! }
    }

    @Test
    fun `patch changes the name, caption, tags and the setting, and answers with the file`() =
        apiTest {
            val t = token("han")
            val s = shoot(t)
            val id = parse(upload(t, s, "IMG_1.jpg", TestFiles.jpeg(60, 40)).bodyAsText()).str("id")!!
            parse(call(get, "/assets/$id", cookie = t).bodyAsText()).let {
                it.tags() shouldBe emptyList()
                it.str("caption") shouldBe null
            }

            val r =
                patchAsset(
                    t,
                    id,
                    """{"filename":"  Beach.JPG ","caption":" Golden hour ","tags":[" sky","Sky","sea",""]}""",
                )
            r.status.value shouldBe 200
            conforms("/assets/{assetId}", "patch", r, "Asset")
            val a = parse(r.bodyAsText())
            a.str("filename") shouldBe "Beach.JPG"
            a.str("caption") shouldBe "Golden hour"
            a.tags() shouldBe listOf("sky", "sea")
            a.str("earlierVersionsVisible") shouldBe "true"
            parse(call(get, "/assets/$id", cookie = t).bodyAsText()).str("filename") shouldBe "Beach.JPG"

            // fields left out stay; null removes the caption; [] removes the tags
            patchAsset(t, id, """{"earlierVersionsVisible":false}""").let {
                conforms("/assets/{assetId}", "patch", it, "Asset")
                parse(it.bodyAsText()).let { b ->
                    b.str("caption") shouldBe "Golden hour"
                    b.tags() shouldBe listOf("sky", "sea")
                    b.str("earlierVersionsVisible") shouldBe "false"
                }
            }
            patchAsset(t, id, """{"caption":null,"tags":[]}""").let {
                conforms("/assets/{assetId}", "patch", it, "Asset")
                parse(it.bodyAsText()).let { b ->
                    b.str("caption") shouldBe null
                    b.tags() shouldBe emptyList()
                }
            }
            patchAsset(t, id, """{"caption":"   "}""").status.value shouldBe 200

            // the audit log has what changed, and the old name; a caption text is not in it
            val rows = auditRows("asset.updated")
            rows.size shouldBe 3
            rows[0].str("filename") shouldBe "Beach.JPG"
            rows[0].str("previousFilename") shouldBe "IMG_1.jpg"
            rows[0].str("changed") shouldBe "caption,filename,tags"
            rows[0].str("caption") shouldBe "changed"
            rows[1].str("changed") shouldBe "earlierVersionsVisible"
            rows[1].str("previousFilename") shouldBe null
            rows[1].str("filename") shouldBe "Beach.JPG"
            rows[2].str("changed") shouldBe "caption,tags"
        }

    @Test
    fun `patch that changes nothing writes no audit entry`() =
        apiTest {
            val t = token("han")
            val id = parse(upload(t, shoot(t), "IMG_1.jpg", TestFiles.jpeg(60, 40)).bodyAsText()).str("id")!!
            patchAsset(t, id, """{"filename":"IMG_1.jpg","caption":null,"tags":[],"earlierVersionsVisible":true}""")
                .status.value shouldBe 200
            auditRows("asset.updated").size shouldBe 0
        }

    @Test
    fun `patch refuses bad names, with the field and the code`() =
        apiTest {
            val t = token("han")
            val s = shoot(t)
            val a = parse(upload(t, s, "IMG_1.jpg", TestFiles.jpeg(60, 40)).bodyAsText()).str("id")!!
            upload(t, s, "IMG_2.jpg", TestFiles.jpeg(60, 40)).status.value shouldBe 202
            val other = shoot(t)
            upload(t, other, "Beach.jpg", TestFiles.jpeg(60, 40)).status.value shouldBe 202

            errorCodes(patchAsset(t, a, """{"filename":"IMG_1.png"}""")) shouldBe
                listOf("filename" to "asset.filename.extension")
            errorCodes(patchAsset(t, a, """{"filename":"IMG_1"}""")) shouldBe
                listOf("filename" to "asset.filename.extension")
            errorCodes(patchAsset(t, a, """{"filename":"img_2.JPG"}""")) shouldBe
                listOf("filename" to "asset.filename.taken")
            errorCodes(patchAsset(t, a, """{"filename":"   "}""")) shouldBe
                listOf("filename" to "asset.filename.invalid")
            errorCodes(patchAsset(t, a, """{"filename":""}""")) shouldBe listOf("filename" to "asset.filename.invalid")
            errorCodes(patchAsset(t, a, """{"filename":5}""")) shouldBe listOf("filename" to "asset.filename.invalid")
            errorCodes(patchAsset(t, a, """{"filename":null}""")) shouldBe
                listOf("filename" to "asset.filename.invalid")
            // the name of a file in another shoot is free
            patchAsset(t, a, """{"filename":"Beach.jpg"}""").status.value shouldBe 200
            // renaming to its own name, or only changing the case of it, is fine
            patchAsset(t, a, """{"filename":"BEACH.JPG"}""").status.value shouldBe 200
            parse(call(get, "/assets/$a", cookie = t).bodyAsText()).str("filename") shouldBe "BEACH.JPG"
        }

    @Test
    fun `patch refuses bad captions, tags and empty requests`() =
        apiTest {
            val t = token("han")
            val a = parse(upload(t, shoot(t), "IMG_1.jpg", TestFiles.jpeg(60, 40)).bodyAsText()).str("id")!!
            errorCodes(patchAsset(t, a, """{"caption":5}""")) shouldBe listOf("caption" to "asset.caption.invalid")
            errorCodes(patchAsset(t, a, """{"caption":["x"]}""")) shouldBe listOf("caption" to "asset.caption.invalid")
            errorCodes(patchAsset(t, a, """{"caption":"${"c".repeat(1001)}"}""")) shouldBe
                listOf("caption" to "asset.caption.too_long")
            errorCodes(patchAsset(t, a, """{"tags":"sky"}""")) shouldBe listOf("tags" to "asset.tags.invalid")
            errorCodes(patchAsset(t, a, """{"tags":["a",1]}""")) shouldBe listOf("tags" to "asset.tags.invalid")
            errorCodes(patchAsset(t, a, """{"tags":["a",null]}""")) shouldBe listOf("tags" to "asset.tags.invalid")
            errorCodes(patchAsset(t, a, """{"tags":null}""")) shouldBe listOf("tags" to "asset.tags.invalid")
            errorCodes(patchAsset(t, a, """{"tags":[${(1..21).joinToString(",") { "\"t$it\"" }}]}""")) shouldBe
                listOf("tags" to "asset.tags.too_many")
            errorCodes(patchAsset(t, a, """{"tags":["${"x".repeat(41)}"]}""")) shouldBe
                listOf("tags" to "asset.tags.too_long")
            errorCodes(patchAsset(t, a, """{"earlierVersionsVisible":"no"}""")) shouldBe
                listOf("earlierVersionsVisible" to "request.boolean_required")
            errorCodes(patchAsset(t, a, """{"earlierVersionsVisible":null}""")) shouldBe
                listOf("earlierVersionsVisible" to "request.boolean_required")
            errorCodes(patchAsset(t, a, "{}")) shouldBe listOf("body" to "request.nothing_to_change")
            errorCodes(patchAsset(t, a, """{"colour":"red"}""")) shouldBe listOf("body" to "request.nothing_to_change")
            // several wrong fields are all reported
            errorCodes(patchAsset(t, a, """{"filename":5,"caption":1,"tags":"a"}""")).map { it.first } shouldBe
                listOf("filename", "caption", "tags")
            errorCodes(
                patchAsset(
                    t,
                    a,
                    """{"filename":"x.png","caption":"${"c".repeat(1001)}","tags":["${"x".repeat(41)}"]}""",
                ),
            ).map { it.first } shouldBe listOf("filename", "caption", "tags")
            patchAsset(t, a, "[]").status.value shouldBe 400
            auditRows("asset.updated").size shouldBe 0
        }

    @Test
    fun `only the team patches a file`() =
        apiTest {
            val t = token("han")
            val a = parse(upload(t, shoot(t), "IMG_1.jpg", TestFiles.jpeg(60, 40)).bodyAsText()).str("id")!!
            patchAsset(token("leia"), a, """{"caption":"x"}""").status.value shouldBe 403
            patchAsset(token("lando"), a, """{"caption":"x"}""").status.value shouldBe 404
            call(patch, "/assets/$a", """{"caption":"x"}""").status.value shouldBe 401
            patchAsset(t, "00000000-0000-4000-8000-0000000000ff", """{"caption":"x"}""").status.value shouldBe 404
            auditRows("asset.updated").size shouldBe 0
        }

    @Test
    fun `a guest sees the caption of a file but never its tags`() =
        apiTest {
            val t = token("han")
            val s = shoot(t)
            val a = parse(upload(t, s, "IMG_1.jpg", TestFiles.jpeg(60, 40)).bodyAsText()).str("id")!!
            harness.drainJobs()
            patchAsset(t, a, """{"caption":"Golden hour","tags":["sky","sea"]}""").status.value shouldBe 200
            val link = parse(call(post, "/shoots/$s/shares", """{"role":"client"}""", cookie = t).bodyAsText())
            val token = link.str("url")!!.substringAfter("/s/")
            val session =
                parse(
                    call(post, "/share/$token/session", """{"displayName":"Rey"}""").bodyAsText(),
                ).str("sessionToken")!!
            val guest = mapOf("X-Share-Session" to session)

            val one = call(get, "/assets/$a", headers = guest)
            one.status.value shouldBe 200
            conforms("/assets/{assetId}", "get", one, "Asset")
            parse(one.bodyAsText()).let {
                it.str("caption") shouldBe "Golden hour"
                it.tags() shouldBe null
            }
            val list = call(get, "/shoots/$s/assets", headers = guest)
            conforms("/shoots/{shootId}/assets", "get", list, "AssetPage")
            parse(list.bodyAsText()).items().single().let {
                it.str("caption") shouldBe "Golden hour"
                it.tags() shouldBe null
            }
            // the team sees both, in a single file and in the list
            parse(call(get, "/assets/$a", cookie = t).bodyAsText()).tags() shouldBe listOf("sky", "sea")
            parse(call(get, "/shoots/$s/assets", cookie = t).bodyAsText()).items().single().tags() shouldBe
                listOf("sky", "sea")
            // a guest cannot change anything
            call(patch, "/assets/$a", """{"caption":"x"}""", headers = guest).status.value shouldBe 401
        }

    @Test
    fun `deleting a file is permanent and audited, and only the team may do it`() =
        apiTest {
            val t = token("han")
            val s = shoot(t)
            val a = parse(upload(t, s, "IMG_1.jpg", TestFiles.jpeg(60, 40)).bodyAsText()).str("id")!!
            harness.drainJobs()
            call(post, "/assets/$a/comments", """{"body":"Crop it"}""", cookie = t).status.value shouldBe 201
            call(delete, "/assets/$a", cookie = token("leia")).status.value shouldBe 403
            call(delete, "/assets/$a", cookie = token("lando")).status.value shouldBe 404
            call(delete, "/assets/$a").status.value shouldBe 401
            val r = call(delete, "/assets/$a", cookie = t)
            r.status.value shouldBe 204
            conforms("/assets/{assetId}", "delete", r, null)
            call(get, "/assets/$a", cookie = t).status.value shouldBe 404
            call(get, "/assets/$a/comments", cookie = t).status.value shouldBe 404
            call(get, "/assets/$a/download", cookie = t).status.value shouldBe 404
            call(delete, "/assets/$a", cookie = t).status.value shouldBe 404
            Files.exists(harness.filesDir.resolve("originals/$s/$a")) shouldBe false
            Files.exists(harness.filesDir.resolve("renditions/$s/$a")) shouldBe false
            parse(call(get, "/shoots/$s/assets", cookie = t).bodyAsText()).items().size shouldBe 0
            harness.persistence.dataSource.connection.use { c ->
                c.createStatement().use { st ->
                    for (table in listOf("comments", "revisions", "renditions")) {
                        st.executeQuery("SELECT COUNT(*) FROM $table WHERE asset_id = '$a'").use { rs ->
                            rs.next()
                            rs.getInt(1) shouldBe 0
                        }
                    }
                }
            }
            auditRows("asset.deleted").single().str("filename") shouldBe "IMG_1.jpg"
        }

    @Test
    fun `downloads, the shoot ZIP, the collection ZIP and the review pull use the new name`() =
        apiTest {
            val t = token("han")
            val s = shoot(t)
            val jpeg = TestFiles.jpeg(90, 60)
            val a = parse(upload(t, s, "IMG_1.jpg", jpeg).bodyAsText()).str("id")!!
            val b = parse(upload(t, s, "IMG_2.jpg", TestFiles.jpeg(60, 40)).bodyAsText()).str("id")!!
            harness.drainJobs()
            val c = parse(call(post, "/collections", """{"name":"Best"}""", cookie = t).bodyAsText()).str("id")!!
            call(post, "/collections/$c/assets", """{"assetIds":["$a","$b"]}""", cookie = t).status.value shouldBe 200
            call(HttpMethod.Put, "/assets/$a/rating", """{"stars":4}""", cookie = t).status.value shouldBe 200
            patchAsset(t, a, """{"filename":"Beach day.jpg"}""").status.value shouldBe 200

            suspend fun names(path: String) =
                java.util.zip.ZipInputStream(call(get, path, cookie = t).bodyAsBytes().inputStream()).use { zin ->
                    generateSequence { zin.nextEntry }.map { it.name }.toList().sorted()
                }
            names("/shoots/$s/download") shouldBe listOf("Beach day.jpg", "IMG_2.jpg")
            names("/collections/$c/download") shouldBe listOf("Beach day.jpg", "IMG_2.jpg")

            val r = call(get, "/assets/$a/download", cookie = t)
            r.status.value shouldBe 302
            val path = "/" + r.headers[HttpHeaders.Location]!!.substringAfter("://").substringAfter('/')
            val file = harnessClient().get(path)
            file.status.value shouldBe 200
            file.headers[HttpHeaders.ContentDisposition]!!.let {
                (it.contains("Beach day.jpg") || it.contains("Beach%20day.jpg")) shouldBe true
                it.contains("IMG_1") shouldBe false
            }
            file.bodyAsBytes().contentEquals(jpeg) shouldBe true
            auditRows("asset.downloaded").single().str("filename") shouldBe "Beach day.jpg"

            val pull = parse(call(get, "/shoots/$s/reviews", cookie = t).bodyAsText())
            val named = pull.items().associate { it.str("assetId")!! to it.str("filename")!! }
            named[a] shouldBe "Beach day.jpg"
        }

    @Test
    fun `the shoot ZIP can hold only the selected files`() =
        apiTest {
            val t = token("han")
            val s = shoot(t)
            val a = parse(upload(t, s, "IMG_1.jpg", TestFiles.jpeg(90, 60)).bodyAsText()).str("id")!!
            parse(upload(t, s, "IMG_2.jpg", TestFiles.jpeg(60, 40)).bodyAsText()).str("id")!!
            val c = parse(upload(t, s, "IMG_3.jpg", TestFiles.jpeg(40, 30)).bodyAsText()).str("id")!!
            harness.drainJobs()
            val elsewhere = shoot(t)
            val d = parse(upload(t, elsewhere, "IMG_9.jpg", TestFiles.jpeg(40, 30)).bodyAsText()).str("id")!!
            harness.drainJobs()

            suspend fun names(query: String) =
                call(get, "/shoots/$s/download?assets=$query", cookie = t).let { r ->
                    r.status.value shouldBe 200
                    java.util.zip.ZipInputStream(r.bodyAsBytes().inputStream()).use { zin ->
                        generateSequence { zin.nextEntry }.map { it.name }.toList().sorted()
                    }
                }
            names("$a,$c") shouldBe listOf("IMG_1.jpg", "IMG_3.jpg")
            // a file of another shoot is left out, not added
            names("$c,$d") shouldBe listOf("IMG_3.jpg")
            call(get, "/shoots/$s/download?assets=$d", cookie = t).let {
                it.status.value shouldBe 404
                parse(it.bodyAsText()).str("code") shouldBe "shoot.no_files"
            }
            for (bad in listOf("nope", "$a,", (1..101).joinToString(",") { a })) {
                call(get, "/shoots/$s/download?assets=$bad", cookie = t).let {
                    it.status.value shouldBe 422
                    it.bodyAsText() shouldContain "download.assets_invalid"
                }
            }
        }

    @Test
    fun `a version in another file type keeps its own extension after a rename`() =
        apiTest {
            val t = token("han")
            val s = shoot(t)
            val a = parse(upload(t, s, "IMG_1.jpg", TestFiles.jpeg(90, 60)).bodyAsText()).str("id")!!
            harness.drainJobs()
            val png = TestFiles.png()
            addRevision(t, a, png, name = "IMG_1_final.png", type = "image/png")
            patchAsset(t, a, """{"filename":"Beach.jpg"}""").status.value shouldBe 200

            java.util.zip.ZipInputStream(call(get, "/shoots/$s/download", cookie = t).bodyAsBytes().inputStream()).use {
                generateSequence { it.nextEntry }.map { e -> e.name }.toList()
            } shouldBe listOf("Beach.png")
            val newest = call(get, "/assets/$a/download", cookie = t)
            val newestFile =
                harnessClient().get(
                    "/" + newest.headers[HttpHeaders.Location]!!.substringAfter("://").substringAfter('/'),
                )
            newestFile.headers[HttpHeaders.ContentDisposition]!! shouldContain "Beach.png"
            newestFile.bodyAsBytes().contentEquals(png) shouldBe true
            // the first version is a JPG, so it is named like the file
            val first = call(get, "/assets/$a/download?revision=1", cookie = t)
            val firstFile =
                harnessClient().get(
                    "/" + first.headers[HttpHeaders.Location]!!.substringAfter("://").substringAfter('/'),
                )
            firstFile.headers[HttpHeaders.ContentDisposition]!! shouldContain "Beach.jpg"
        }
}
