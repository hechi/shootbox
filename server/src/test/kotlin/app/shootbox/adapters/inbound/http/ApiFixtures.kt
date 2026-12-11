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
