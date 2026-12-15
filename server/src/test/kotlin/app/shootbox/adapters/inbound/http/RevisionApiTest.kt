// SPDX-License-Identifier: AGPL-3.0-only
package app.shootbox.adapters.inbound.http

import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsBytes
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import org.junit.jupiter.api.Test
import java.nio.file.Files
import java.time.Duration

class RevisionApiTest {
    private val get = HttpMethod.Get
    private val post = HttpMethod.Post
    private val patch = HttpMethod.Patch
    private val delete = HttpMethod.Delete
    private val original = TestFiles.jpeg(600, 400)

    private class World(
        val t: String,
        val shoot: String,
        val asset: String,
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
        val a = uploadFile(t, s, "IMG_1.jpg", original)
        harness.drainJobs()
        return World(t, s, a)
    }

    private suspend fun Api.join(
        w: World,
        name: String,
        body: String = """{"role":"client"}""",
    ): Map<String, String> {
        val link = parse(call(post, "/shoots/${w.shoot}/shares", body, cookie = w.t).bodyAsText())
        val token = link.str("url")!!.substringAfter("/s/")
        val session =
            parse(
                call(post, "/share/$token/session", """{"displayName":"$name"}""").bodyAsText(),
            ).str("sessionToken")!!
        return mapOf("X-Share-Session" to session)
    }

    private fun HttpResponse.path() =
        headers[HttpHeaders.Location]!!
            .substringAfter("://")
            .substringAfter('/')
            .let {
                "/$it"
            }.removePrefix("/v1")

    private suspend fun Api.revisions(
        w: World,
        headers: Map<String, String> = emptyMap(),
    ) = parse(
        call(
            get,
            "/assets/${w.asset}/revisions",
            cookie = if (headers.isEmpty()) w.t else null,
            headers = headers,
        ).bodyAsText(),
    ).items()

    private suspend fun Api.asset(
        w: World,
        headers: Map<String, String> = emptyMap(),
    ) = parse(
        call(
            get,
            "/assets/${w.asset}",
            cookie = if (headers.isEmpty()) w.t else null,
            headers = headers,
        ).bodyAsText(),
    )

    // ---- the whole cycle ----

    @Test
    fun `a new revision is uploaded, processed and becomes the current file while the original stays`() =
        apiTest {
            val w = world()
            val edited = TestFiles.jpeg(800, 500)
            val r =
                startRevision(w.t, w.asset, edited, extra = ""","label":"  Retouched ","note":"Skin tone softened"""")
            r.status.value shouldBe 201
            conforms("/assets/{assetId}/revisions", "post", r, null)
            val started = parse(r.bodyAsText())
            OpenApiContract.validate("Revision", started.field("revision").toString()) shouldBe emptyList()
            OpenApiContract.validate("Upload", started.field("upload").toString()) shouldBe emptyList()
            started.field("revision").let {
                it.str("number") shouldBe "2"
                it.str("label") shouldBe "Retouched"
                it.str("note") shouldBe "Skin tone softened"
                it.str("state") shouldBe "uploading"
                it.str("status") shouldBe "awaiting-approval"
                it.str("approved") shouldBe "false"
                it.str("visibleToClient") shouldBe "true"
                it.str("createdBy") shouldBe "Han Solo"
                it.str("filename") shouldBe "IMG_1_retouched.jpg"
            }
            asset(w).str("currentRevision") shouldBe "1"

            val done = sendAndComplete(w.t, started.field("upload").str("id")!!, edited)
            done.status.value shouldBe 202
            conforms("/uploads/{uploadId}/complete", "post", done, "Asset")
            revisions(w).first().str("state") shouldBe "processing"
            asset(w).str("currentRevision") shouldBe "1" // the old one stays current until the new one is ready

            harness.drainJobs()
            asset(w).let {
                it.str("currentRevision") shouldBe "2"
                it.str("width") shouldBe "800"
                it.str("height") shouldBe "500"
                it.str("filename") shouldBe "IMG_1.jpg" // the asset keeps its identity
                it.str("state") shouldBe "ready"
            }
            val list = call(get, "/assets/${w.asset}/revisions", cookie = w.t)
            conforms("/assets/{assetId}/revisions", "get", list, null)
            val items = parse(list.bodyAsText()).items()
            items.map { it.str("number") } shouldBe listOf("2", "1")
            items.map { it.str("state") } shouldBe listOf("ready", "ready")
            items[1].let {
                it.str("width") shouldBe "600"
                it.str("filename") shouldBe "IMG_1.jpg"
            }

            // renditions: the current one by default, the original on request
            fun previewWidth(body: String) = parse(body).items().first { it.str("kind") == "preview" }.str("width")
            previewWidth(call(get, "/assets/${w.asset}/renditions", cookie = w.t).bodyAsText()) shouldBe "800"
            previewWidth(call(get, "/assets/${w.asset}/renditions?revision=1", cookie = w.t).bodyAsText()) shouldBe
                "600"
            call(get, "/assets/${w.asset}/renditions?revision=2", cookie = w.t).status.value shouldBe 200
            call(get, "/assets/${w.asset}/renditions?revision=3", cookie = w.t).status.value shouldBe 404
            call(get, "/assets/${w.asset}/renditions?revision=0", cookie = w.t).status.value shouldBe 404

            // originals: both are kept and downloadable, named like the file (a rename shows in downloads)
            val now = call(get, "/assets/${w.asset}/download", cookie = w.t)
            now.status.value shouldBe 302
            val newFile = call(get, now.path())
            newFile.bodyAsBytes().contentEquals(edited) shouldBe true
            newFile.headers[HttpHeaders.ContentDisposition]!! shouldContain "IMG_1.jpg"
            val first = call(get, call(get, "/assets/${w.asset}/download?revision=1", cookie = w.t).path())
            first.bodyAsBytes().contentEquals(original) shouldBe true
            first.headers[HttpHeaders.ContentDisposition]!! shouldContain "IMG_1.jpg"
            call(get, "/assets/${w.asset}/download?revision=9", cookie = w.t).status.value shouldBe 404
        }

    @Test
    fun `approving, the changelog and the status that follows the comments`() =
        apiTest {
            val w = world()
            val client = join(w, "Leia O.")
            val n = addRevision(w.t, w.asset, extra = ""","label":"Retouched"""")
            harness.clock.advance(Duration.ofMinutes(5))

            // a client comment on revision 2 asks for changes, a team comment does not
            val said =
                call(post, "/assets/${w.asset}/comments", """{"body":"Too warm","revision":2}""", headers = client)
            said.status.value shouldBe 201
            call(post, "/assets/${w.asset}/comments", """{"body":"noted","revision":2}""", cookie = w.t)
            revisions(w).first { it.str("number") == "2" }.let {
                it.str("status") shouldBe "changes-requested"
                it.str("commentCount") shouldBe "2"
                it.str("openCommentCount") shouldBe "2"
            }
            call(patch, "/comments/${parse(said.bodyAsText()).str("id")}", """{"resolved":true}""", cookie = w.t)
            revisions(w).first { it.str("number") == "2" }.str("status") shouldBe "awaiting-approval"

            val ok = call(post, "/assets/${w.asset}/revisions/$n/approve", cookie = w.t)
            ok.status.value shouldBe 200
            conforms("/assets/{assetId}/revisions/{revisionNumber}/approve", "post", ok, "Revision")
            parse(ok.bodyAsText()).let {
                it.str("approved") shouldBe "true"
                it.str("status") shouldBe "approved"
                it.str("approvedBy") shouldBe "Han Solo"
                it.str("approvedAt")!!.startsWith("20") shouldBe true
            }
            val again = parse(call(post, "/assets/${w.asset}/revisions/$n/approve", cookie = w.t).bodyAsText())
            again.str("approvedAt") shouldBe parse(ok.bodyAsText()).str("approvedAt")
            revisions(w).first { it.str("number") == "1" }.str("approved") shouldBe "false"

            val log = call(get, "/assets/${w.asset}/changelog", cookie = w.t)
            log.status.value shouldBe 200
            conforms("/assets/{assetId}/changelog", "get", log, null)
            val entries = parse(log.bodyAsText()).items()
            entries.map { it.str("code") } shouldBe
                listOf("changelog.revision_approved", "changelog.revision_added", "changelog.original_uploaded")
            entries.map { it.str("summary") } shouldBe
                listOf("Revision 2 approved", "Revision 2 added: Retouched", "Original uploaded")
            entries.map { it.str("actor") } shouldBe listOf("Han Solo", "Han Solo", "Han Solo")
            entries.map { it.str("revision") } shouldBe listOf("2", "2", "1")
            entries.forEach { OpenApiContract.validate("ChangelogEntry", it.toString()) shouldBe emptyList() }
        }

    @Test
    fun `approving needs a finished revision and a team member`() =
        apiTest {
            val w = world()
            val started = parse(startRevision(w.t, w.asset, TestFiles.jpeg(100, 100)).bodyAsText())
            val n = started.field("revision").str("number")
            call(post, "/assets/${w.asset}/revisions/$n/approve", cookie = w.t).let {
                it.status.value shouldBe 409
                parse(it.bodyAsText()).str("code") shouldBe "revision.not_ready"
            }
            call(post, "/assets/${w.asset}/revisions/7/approve", cookie = w.t).status.value shouldBe 404
            call(post, "/assets/${w.asset}/revisions/x/approve", cookie = w.t).status.value shouldBe 404
            call(post, "/assets/${w.asset}/revisions/1/approve").status.value shouldBe 401
            call(post, "/assets/${w.asset}/revisions/1/approve", cookie = token("leia")).status.value shouldBe 403
            call(post, "/assets/${w.asset}/revisions/1/approve", cookie = token("lando")).status.value shouldBe 404
            call(
                post,
                "/assets/${w.asset}/revisions/1/approve",
                headers = mapOf("X-Share-Session" to "nonsense"),
            ).status.value shouldBe
                401
            call(post, "/assets/${w.asset}/revisions/1/approve", cookie = token("rey")).status.value shouldBe 200
        }

    @Test
    fun `a revision answers comments and they are resolved when it is ready`() =
        apiTest {
            val w = world()
            val client = join(w, "Leia O.")
            val c1 =
                parse(
                    call(
                        post,
                        "/assets/${w.asset}/comments",
                        """{"body":"Crop tighter"}""",
                        headers = client,
                    ).bodyAsText(),
                ).str("id")!!
            val c2 =
                parse(
                    call(
                        post,
                        "/assets/${w.asset}/comments",
                        """{"body":"Warm skin"}""",
                        headers = client,
                    ).bodyAsText(),
                ).str("id")!!
            val untouched =
                parse(
                    call(post, "/assets/${w.asset}/comments", """{"body":"Nice"}""", headers = client).bodyAsText(),
                ).str("id")!!
            val bytes = TestFiles.jpeg(700, 450)
            val r = startRevision(w.t, w.asset, bytes, extra = ""","resolvesCommentIds":["$c1","$c2","$c1"]""")
            val body = parse(r.bodyAsText())
            body
                .field("revision")
                .field("resolvesCommentIds")
                .jsonArray
                .map { it.toString().trim('"') } shouldBe
                listOf(c1, c2)

            // not before the file is ready
            suspend fun comments() = call(get, "/assets/${w.asset}/comments", cookie = w.t)
            parse(comments().bodyAsText()).items().map { it.str("resolved") } shouldBe listOf("false", "false", "false")
            sendAndComplete(w.t, body.field("upload").str("id")!!, bytes)
            parse(comments().bodyAsText()).items().map { it.str("resolved") } shouldBe listOf("false", "false", "false")
            harness.drainJobs()
            val after = parse(comments().bodyAsText()).items().associateBy { it.str("id")!! }
            after.getValue(c1).let {
                it.str("resolved") shouldBe "true"
                it.str("resolvedInRevision") shouldBe "2"
                OpenApiContract.validate("Comment", it.toString()) shouldBe emptyList()
            }
            after.getValue(c2).str("resolvedInRevision") shouldBe "2"
            after.getValue(untouched).str("resolved") shouldBe "false"
            after.getValue(untouched).jsonObject.containsKey("resolvedInRevision") shouldBe false
            // reopening by hand forgets which revision answered it
            parse(
                call(patch, "/comments/$c1", """{"resolved":false}""", cookie = w.t).bodyAsText(),
            ).jsonObject.containsKey("resolvedInRevision") shouldBe
                false
        }

    // ---- what guests see ----

    @Test
    fun `a revision shown to clients is what guests see, one that is not stays hidden`() =
        apiTest {
            val w = world(tools = """{"downloads":true}""")
            val guest = join(w, "Leia O.", """{"role":"client","permissions":{"downloads":true}}""")
            addRevision(w.t, w.asset, TestFiles.jpeg(800, 500), extra = ""","visibleToClient":false,"label":"Draft"""")

            asset(w, guest).let {
                it.str("currentRevision") shouldBe "1"
                it.str("width") shouldBe "600"
            }
            asset(w).str("currentRevision") shouldBe "2"
            parse(
                call(get, "/shoots/${w.shoot}/assets", headers = guest).bodyAsText(),
            ).items().single().str("width") shouldBe
                "600"
            revisions(w, guest).map { it.str("number") } shouldBe listOf("1")
            parse(call(get, "/assets/${w.asset}/changelog", headers = guest).bodyAsText()).items().map {
                it.str("revision")
            } shouldBe
                listOf("1")
            call(get, "/assets/${w.asset}/renditions?revision=2", headers = guest).status.value shouldBe 404
            call(get, "/assets/${w.asset}/download?revision=2", headers = guest).status.value shouldBe 404
            parse(call(get, "/assets/${w.asset}/renditions", headers = guest).bodyAsText())
                .items()
                .first {
                    it.str("kind") ==
                        "preview"
                }.str("width") shouldBe
                "600"
            call(
                get,
                call(get, "/assets/${w.asset}/download", headers = guest).path(),
            ).bodyAsBytes().contentEquals(original) shouldBe
                true

            // talk on the hidden revision stays inside the team
            val internal =
                parse(
                    call(
                        post,
                        "/assets/${w.asset}/comments",
                        """{"body":"Fix the sky first","revision":2}""",
                        cookie = w.t,
                    ).bodyAsText(),
                ).str("id")!!
            call(
                post,
                "/assets/${w.asset}/annotations",
                """{"shape":{"type":"pin","points":[[0.5,0.5]]},"revision":2}""",
                cookie = w.t,
            ).status.value shouldBe
                201
            parse(call(get, "/assets/${w.asset}/comments", headers = guest).bodyAsText()).items().size shouldBe 0
            parse(call(get, "/assets/${w.asset}/annotations", headers = guest).bodyAsText()).items().size shouldBe 0
            call(patch, "/comments/$internal", """{"resolved":true}""", headers = guest).status.value shouldBe 404
            call(delete, "/comments/$internal", headers = guest).status.value shouldBe 404
            call(post, "/assets/${w.asset}/comments", """{"body":"x","revision":2}""", headers = guest).let {
                it.status.value shouldBe 422
                parse(it.bodyAsText())
                    .field("errors")
                    .jsonArray
                    .single()
                    .str("code") shouldBe "revision.invalid"
            }
            // and what a guest says without naming a revision goes to the one they see
            parse(
                call(post, "/assets/${w.asset}/comments", """{"body":"Looks good"}""", headers = guest).bodyAsText(),
            ).str("revision") shouldBe
                "1"
            parse(
                call(post, "/assets/${w.asset}/comments", """{"body":"Staff, default"}""", cookie = w.t).bodyAsText(),
            ).str("revision") shouldBe
                "2"
        }

    @Test
    fun `a revision that is shown to clients replaces the file guests see`() =
        apiTest {
            val w = world()
            val guest = join(w, "Leia O.")
            asset(w, guest).str("width") shouldBe "600"
            addRevision(w.t, w.asset, TestFiles.jpeg(800, 500))
            asset(w, guest).let {
                it.str("currentRevision") shouldBe "2"
                it.str("width") shouldBe "800"
            }
            revisions(w, guest).map { it.str("number") } shouldBe listOf("2", "1")
            call(post, "/assets/${w.asset}/comments", """{"body":"On the new one"}""", headers = guest).let {
                parse(it.bodyAsText()).str("revision") shouldBe "2"
            }
            call(
                post,
                "/assets/${w.asset}/comments",
                """{"body":"On the old one","revision":1}""",
                headers = guest,
            ).status.value shouldBe
                201
        }

    @Test
    fun `the address of a picture leads to the new version at once, and a named version may be kept`() =
        apiTest {
            val w = world()
            val guest = join(w, "Leia O.")
            val address = "/assets/${w.asset}/renditions/preview"

            fun HttpResponse.rev() = headers[HttpHeaders.Location]!!.substringAfter("rev=").substringBefore("&")
            for (who in listOf(mapOf("Cookie" to "$SESSION_COOKIE=${w.t}"), guest)) {
                val before = call(get, address, headers = who)
                before.status.value shouldBe 302
                before.rev() shouldBe "1"
                // a browser that keeps this answer would show the old picture after the upload
                before.headers[HttpHeaders.CacheControl] shouldBe "private, no-cache"
            }
            addRevision(w.t, w.asset, TestFiles.jpeg(800, 500))
            for (who in listOf(mapOf("Cookie" to "$SESSION_COOKIE=${w.t}"), guest)) {
                call(get, address, headers = who).rev() shouldBe "2"
            }
            // a named version cannot change: its answer may be kept for five minutes
            call(get, "$address?revision=1", headers = guest).let {
                it.rev() shouldBe "1"
                it.headers[HttpHeaders.CacheControl] shouldBe "private, max-age=300"
            }
        }

    // ---- bad requests ----

    @Test
    fun `bad revision requests are refused with fields and nothing is left behind`() =
        apiTest {
            val w = world()
            val bytes = TestFiles.jpeg(100, 100)
            val file = """{"filename":"a.jpg","size":${bytes.size},"contentType":"image/jpeg"}"""

            suspend fun bad(
                body: String,
                status: Int = 422,
                vararg expected: Pair<String, String>,
            ) {
                val r = call(post, "/assets/${w.asset}/revisions", body, cookie = w.t)
                r.status.value shouldBe status
                conforms("/assets/{assetId}/revisions", "post", r, null)
                if (expected.isNotEmpty()) {
                    parse(
                        r.bodyAsText(),
                    ).field("errors").jsonArray.map { it.str("field")!! to it.str("code")!! } shouldBe
                        expected.toList()
                }
            }
            bad("{}", 422, "upload" to "revision.upload.required")
            bad("""{"upload":5}""", 422, "upload" to "revision.upload.invalid")
            bad(
                """{"upload":{}}""",
                422,
                "upload.filename" to "upload.filename.invalid",
                "upload.size" to "upload.size.invalid",
                "upload.contentType" to "upload.content_type.required",
            )
            bad(
                """{"upload":{"filename":"a.jpg","size":-1,"contentType":"image/jpeg"}}""",
                422,
                "upload.size" to "upload.size.invalid",
            )
            bad(
                """{"upload":{"filename":"a.jpg","size":5,"contentType":"image/jpeg","sha256":"xyz"}}""",
                422,
                "upload.sha256" to "upload.sha256.invalid",
            )
            bad(
                """{"upload":$file,"label":"${"x".repeat(101)}","note":"${"y".repeat(1001)}"}""",
                422,
                "label" to "revision.label.too_long",
                "note" to "revision.note.too_long",
            )
            bad(
                """{"upload":$file,"label":5,"visibleToClient":"yes","notifyClient":1}""",
                422,
                "label" to "revision.label.invalid",
                "notifyClient" to "revision.notifyClient.invalid",
                "visibleToClient" to "revision.visibleToClient.invalid",
            )
            bad(
                """{"upload":$file,"resolvesCommentIds":["00000000-0000-4000-8000-0000000000ff"]}""",
                422,
                "resolvesCommentIds[0]" to "revision.resolves.unknown",
            )
            bad(
                """{"upload":$file,"resolvesCommentIds":"all"}""",
                422,
                "resolvesCommentIds" to "revision.resolves.invalid",
            )
            bad("""{"upload":{"filename":"a.mp4","size":5,"contentType":"video/mp4"}}""", 415)
            bad("""{"upload":{"filename":"a.exe","size":5,"contentType":"application/x-msdownload"}}""", 415)
            call(post, "/assets/${w.asset}/revisions", "[]", cookie = w.t).status.value shouldBe 400
            revisions(w).size shouldBe 1

            // a comment of another asset cannot be named
            val other = uploadFile(w.t, w.shoot, "IMG_2.jpg", TestFiles.jpeg(100, 100))
            harness.drainJobs()
            val foreign =
                parse(
                    call(post, "/assets/$other/comments", """{"body":"x"}""", cookie = w.t).bodyAsText(),
                ).str("id")
            bad(
                """{"upload":$file,"resolvesCommentIds":["$foreign"]}""",
                422,
                "resolvesCommentIds[0]" to "revision.resolves.unknown",
            )
            revisions(w).size shouldBe 1
        }

    @Test
    fun `an asset that is not ready cannot get a revision and the number of revisions is limited`() =
        apiTest {
            val w = world()
            val pending = uploadFile(w.t, w.shoot, "IMG_2.jpg", TestFiles.jpeg(100, 100))
            startRevision(w.t, pending, TestFiles.jpeg(50, 50)).let {
                it.status.value shouldBe 409
                parse(it.bodyAsText()).str("code") shouldBe "asset.not_ready"
            }
            repeat(49) { startRevision(w.t, w.asset, TestFiles.jpeg(50, 50)).status.value shouldBe 201 }
            startRevision(w.t, w.asset, TestFiles.jpeg(50, 50)).let {
                it.status.value shouldBe 409
                parse(it.bodyAsText()).str("code") shouldBe "revision.limit_reached"
            }
            revisions(w).size shouldBe 50
        }

    @Test
    fun `a file that is not what it says is refused and its revision is removed`() =
        apiTest {
            val w = world()
            val junk = ByteArray(300) { 7 }
            val r = startRevision(w.t, w.asset, junk)
            val uploadId = parse(r.bodyAsText()).field("upload").str("id")!!
            sendAndComplete(w.t, uploadId, junk).let {
                it.status.value shouldBe 415
                parse(it.bodyAsText()).str("code") shouldBe "upload.type_unsupported"
            }
            revisions(w).map { it.str("number") } shouldBe listOf("1")
            Files.exists(harness.filesDir.resolve("originals/${w.shoot}/${w.asset}/2")) shouldBe false

            // a clip posing as a photo
            val clip = TestFiles.mp4()
            val second = parse(startRevision(w.t, w.asset, clip).bodyAsText())
            second.field("revision").str("number") shouldBe "2" // the number is free again
            sendAndComplete(w.t, second.field("upload").str("id")!!, clip).let {
                it.status.value shouldBe 415
                parse(it.bodyAsText()).str("code") shouldBe "upload.type_mismatch"
            }
            revisions(w).size shouldBe 1
            asset(w).str("currentRevision") shouldBe "1"
        }

    @Test
    fun `a revision that cannot be processed fails and the asset keeps its file`() =
        apiTest {
            val w = world()
            val broken = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte()) + ByteArray(500) { 7 }
            addRevision(w.t, w.asset, broken)
            revisions(w).let {
                it.map { r -> r.str("state") } shouldBe listOf("failed", "ready")
            }
            asset(w).let {
                it.str("state") shouldBe "ready"
                it.str("currentRevision") shouldBe "1"
                it.str("width") shouldBe "600"
            }
            call(post, "/assets/${w.asset}/revisions/2/approve", cookie = w.t).status.value shouldBe 409
            parse(call(get, "/assets/${w.asset}/renditions", cookie = w.t).bodyAsText()).items().size shouldBe 2
            // the failed file is still there for the photographer
            call(get, "/assets/${w.asset}/download?revision=2", cookie = w.t).status.value shouldBe 302
        }

    @Test
    fun `a clip gets a new revision too`() =
        apiTest {
            val t = token("han")
            val s = newShoot(t)
            val clip = uploadFile(t, s, "CLIP.mp4", TestFiles.mp4(), "video/mp4")
            harness.drainJobs()
            val w = World(t, s, clip)
            val n = addRevision(t, clip, TestFiles.mp4(), name = "CLIP_graded.mp4", type = "video/mp4")
            n shouldBe 2
            asset(w).let {
                it.str("currentRevision") shouldBe "2"
                it.str("kind") shouldBe "video"
                it.str("state") shouldBe "ready"
            }
            parse(
                call(get, "/assets/$clip/renditions", cookie = t).bodyAsText(),
            ).items().map { it.str("kind")!! }.sorted() shouldBe
                listOf("poster", "thumb", "video-720p")
            call(get, "/assets/$clip/renditions?revision=1", cookie = t).status.value shouldBe 200
        }

    // ---- access ----

    @Test
    fun `revisions follow the access rules of the asset`() =
        apiTest {
            val w = world()
            val bytes = TestFiles.jpeg(100, 100)
            val path = "/assets/${w.asset}/revisions"
            call(get, path).status.value shouldBe 401
            call(get, path, cookie = token("leia")).status.value shouldBe 403
            call(get, path, cookie = token("lando")).status.value shouldBe 404
            call(get, "/assets/${w.asset}/changelog", cookie = token("lando")).status.value shouldBe 404
            call(get, "/assets/nope/revisions", cookie = w.t).status.value shouldBe 404
            startRevision(token("leia"), w.asset, bytes).status.value shouldBe 403
            startRevision(token("lando"), w.asset, bytes).status.value shouldBe 404
            call(post, path, """{"upload":{}}""").status.value shouldBe 401
            startRevision(token("rey"), w.asset, bytes).status.value shouldBe 201

            val read =
                parse(
                    call(post, "/api-keys", """{"name":"k","scopes":["read"]}""", cookie = w.t).bodyAsText(),
                ).str("secret")!!
            call(get, path, bearer = read).status.value shouldBe 200
            call(post, path, """{"upload":{}}""", bearer = read).status.value shouldBe 403
            val other = newShoot(w.t, "Other")
            val limited =
                parse(
                    call(
                        post,
                        "/api-keys",
                        """{"name":"k","scopes":["write"],"shootIds":["$other"]}""",
                        cookie = w.t,
                    ).bodyAsText(),
                ).str("secret")!!
            call(get, path, bearer = limited).status.value shouldBe 404
            val guest = join(w, "Leia O.")
            call(post, path, """{"upload":{}}""", headers = guest).status.value shouldBe 401
        }

    @Test
    fun `deleting an asset removes every revision and every file`() =
        apiTest {
            val w = world()
            addRevision(w.t, w.asset)
            Files.exists(harness.filesDir.resolve("originals/${w.shoot}/${w.asset}/1")) shouldBe true
            Files.exists(harness.filesDir.resolve("originals/${w.shoot}/${w.asset}/2")) shouldBe true
            Files.exists(harness.filesDir.resolve("renditions/${w.shoot}/${w.asset}/2/thumb.jpg")) shouldBe true
            call(delete, "/assets/${w.asset}", cookie = w.t).status.value shouldBe 204
            Files.exists(harness.filesDir.resolve("originals/${w.shoot}/${w.asset}")) shouldBe false
            Files.exists(harness.filesDir.resolve("renditions/${w.shoot}/${w.asset}")) shouldBe false
            count("revisions") shouldBe 0

            val second = world()
            addRevision(second.t, second.asset)
            call(delete, "/shoots/${second.shoot}?purge=true", cookie = second.t).status.value shouldBe 204
            count("revisions") shouldBe 0
        }

    private fun Api.count(table: String): Int =
        harness.persistence.dataSource.connection.use { c ->
            c.createStatement().executeQuery("SELECT COUNT(*) FROM $table").use { rs ->
                rs.next()
                rs.getInt(1)
            }
        }

    @Test
    fun `revisions are in the audit log without being mistaken for new assets`() =
        apiTest {
            val w = world()
            val n = addRevision(w.t, w.asset)
            call(post, "/assets/${w.asset}/revisions/$n/approve", cookie = w.t)
            val actions =
                harness.persistence.dataSource.connection.use { c ->
                    c
                        .createStatement()
                        .executeQuery(
                            "SELECT actor, action FROM audit_log WHERE action LIKE 'revision.%' ORDER BY at, rowid",
                        ).use { rs ->
                            generateSequence { if (rs.next()) rs.getString(1) to rs.getString(2) else null }.toList()
                        }
                }
            actions shouldBe
                listOf(
                    "Han Solo" to "revision.created",
                    "Han Solo" to "revision.uploaded",
                    "Han Solo" to "revision.approved",
                )
            parse(call(get, "/shoots/${w.shoot}/assets", cookie = w.t).bodyAsText()).items().size shouldBe 1
        }

    @Test
    fun `the photographer can keep the earlier versions of a file to the team`() =
        apiTest {
            val w = world()
            val guest = join(w, "Leia O.")
            val onV1 =
                parse(call(post, "/assets/${w.asset}/comments", """{"body":"Crop it"}""", headers = guest).bodyAsText())
                    .str("id")!!
            addRevision(w.t, w.asset, TestFiles.jpeg(800, 500))
            revisions(w, guest).map { it.str("number") } shouldBe listOf("2", "1")
            asset(w).str("earlierVersionsVisible") shouldBe "true"

            val r = call(patch, "/assets/${w.asset}", """{"earlierVersionsVisible":false}""", cookie = w.t)
            r.status.value shouldBe 200
            conforms("/assets/{assetId}", "patch", r, "Asset")
            parse(r.bodyAsText()).str("earlierVersionsVisible") shouldBe "false"
            // the guest now sees only the newest version and what was said on it
            revisions(w, guest).map { it.str("number") } shouldBe listOf("2")
            parse(call(get, "/assets/${w.asset}/changelog", headers = guest).bodyAsText()).items().map {
                it.str("revision")
            } shouldBe listOf("2")
            call(get, "/assets/${w.asset}/renditions?revision=1", headers = guest).status.value shouldBe 404
            parse(
                call(get, "/assets/${w.asset}/comments", headers = guest).bodyAsText(),
            ).items().map { it.str("id") } shouldBe
                emptyList()
            call(post, "/assets/${w.asset}/revisions/1/approve", headers = guest).status.value shouldBe 404
            asset(w, guest).str("currentRevision") shouldBe "2"
            // the team still has everything
            revisions(w).map { it.str("number") } shouldBe listOf("2", "1")
            parse(
                call(get, "/assets/${w.asset}/comments", cookie = w.t).bodyAsText(),
            ).items().map { it.str("id") } shouldBe
                listOf(onV1)

            call(patch, "/assets/${w.asset}", """{"earlierVersionsVisible":true}""", cookie = w.t)
            revisions(w, guest).map { it.str("number") } shouldBe listOf("2", "1")

            // only the team changes it, with a true or false
            call(
                patch,
                "/assets/${w.asset}",
                """{"earlierVersionsVisible":false}""",
                headers = guest,
            ).status.value shouldBe
                401
            call(
                patch,
                "/assets/${w.asset}",
                """{"earlierVersionsVisible":false}""",
                cookie = token("leia"),
            ).status.value shouldBe
                403
            call(
                patch,
                "/assets/${w.asset}",
                """{"earlierVersionsVisible":false}""",
                cookie = token("lando"),
            ).status.value shouldBe
                404
            call(patch, "/assets/${w.asset}", """{"earlierVersionsVisible":"no"}""", cookie = w.t).let {
                it.status.value shouldBe 422
                parse(it.bodyAsText())
                    .field("errors")
                    .jsonArray
                    .single()
                    .str("field") shouldBe "earlierVersionsVisible"
            }
        }
}
