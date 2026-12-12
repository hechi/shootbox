// SPDX-License-Identifier: AGPL-3.0-only
package app.shootbox.adapters.inbound.http

import io.kotest.matchers.shouldBe
import io.ktor.client.request.header
import io.ktor.client.request.put
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod

/** Creates a shoot as the signed-in user with session token [t] and returns its id. */
suspend fun Api.newShoot(
    t: String,
    name: String = "S",
): String =
    parse(
        call(HttpMethod.Post, "/shoots", """{"name":"$name","mode":"collaboration"}""", cookie = t).bodyAsText(),
    ).str("id")!!

/** Uploads [bytes] in parts and returns the asset id. The asset is still processing afterwards. */
suspend fun Api.uploadFile(
    t: String,
    shootId: String,
    name: String,
    bytes: ByteArray,
    type: String = "image/jpeg",
): String {
    val init =
        call(
            HttpMethod.Post,
            "/shoots/$shootId/assets",
            """{"filename":"$name","size":${bytes.size},"contentType":"$type"}""",
            cookie = t,
        )
    val uploadId = parse(init.bodyAsText()).str("id")!!
    bytes.toList().chunked(ApiHarness.PART_SIZE.toInt()).forEachIndexed { i, c ->
        harnessClient().put("/v1/uploads/$uploadId/parts/${i + 1}") {
            header(HttpHeaders.Cookie, "sb_session=$t")
            setBody(c.toByteArray())
        }
    }
    val done = call(HttpMethod.Post, "/uploads/$uploadId/complete", cookie = t)
    done.status.value shouldBe 202
    return parse(done.bodyAsText()).str("id")!!
}

/** Sends the parts of [bytes] to an open upload and completes it. Returns the response of the completion. */
suspend fun Api.sendAndComplete(
    t: String,
    uploadId: String,
    bytes: ByteArray,
): io.ktor.client.statement.HttpResponse {
    bytes.toList().chunked(ApiHarness.PART_SIZE.toInt()).forEachIndexed { i, c ->
        harnessClient().put("/v1/uploads/$uploadId/parts/${i + 1}") {
            header(HttpHeaders.Cookie, "sb_session=$t")
            setBody(c.toByteArray())
        }
    }
    return call(HttpMethod.Post, "/uploads/$uploadId/complete", cookie = t)
}

/** Starts a revision of [assetId] with the given [bytes] and returns the raw response. */
suspend fun Api.startRevision(
    t: String,
    assetId: String,
    bytes: ByteArray,
    name: String = "IMG_1_retouched.jpg",
    type: String = "image/jpeg",
    extra: String = "",
): io.ktor.client.statement.HttpResponse =
    call(
        HttpMethod.Post,
        "/assets/$assetId/revisions",
        """{"upload":{"filename":"$name","size":${bytes.size},"contentType":"$type"}$extra}""",
        cookie = t,
    )

/** Adds a finished revision: starts it, uploads the file and runs the jobs. Returns the revision number. */
suspend fun Api.addRevision(
    t: String,
    assetId: String,
    bytes: ByteArray = TestFiles.jpeg(800, 500),
    extra: String = "",
    name: String = "IMG_1_retouched.jpg",
    type: String = "image/jpeg",
): Int {
    val r = startRevision(t, assetId, bytes, name, type, extra)
    r.status.value shouldBe 201
    val body = parse(r.bodyAsText())
    sendAndComplete(t, body.field("upload").str("id")!!, bytes).status.value shouldBe 202
    harness.drainJobs()
    return body.field("revision").str("number")!!.toInt()
}

fun kotlinx.serialization.json.JsonElement.field(name: String): kotlinx.serialization.json.JsonElement =
    (this as kotlinx.serialization.json.JsonObject)[name]!!
