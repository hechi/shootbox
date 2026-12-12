// SPDX-License-Identifier: AGPL-3.0-only
package app.shootbox.adapters.inbound.http

import io.kotest.matchers.shouldBe
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import org.junit.jupiter.api.Test

class StorageApiTest {
    private val get = HttpMethod.Get

    @Test
    fun `the team sees how much is stored and the limit`() =
        apiTest {
            val t = token("han")
            val empty = call(get, "/org/storage", cookie = t)
            empty.status.value shouldBe 200
            conforms("/org/storage", "get", empty, "StorageUsage")
            empty.headers[HttpHeaders.CacheControl] shouldBe "no-store"
            parse(empty.bodyAsText()).str("usedBytes") shouldBe "0"
            parse(empty.bodyAsText()).str("quotaBytes") shouldBe ApiHarness.STORAGE_QUOTA.toString()

            val s = newShoot(t)
            val jpeg = TestFiles.jpeg(300, 200)
            uploadFile(t, s, "IMG_1.jpg", jpeg)
            harness.drainJobs()
            val used = parse(call(get, "/org/storage", cookie = t).bodyAsText()).str("usedBytes")!!.toLong()
            // the original plus its thumbnail and preview
            (used > jpeg.size) shouldBe true
            // another organization has its own number
            parse(call(get, "/org/storage", cookie = token("lando")).bodyAsText()).str("usedBytes") shouldBe "0"
        }

    @Test
    fun `access to the storage numbers`() =
        apiTest {
            call(get, "/org/storage").status.value shouldBe 401
            call(get, "/org/storage", cookie = token("leia")).status.value shouldBe 403
            call(get, "/org/storage", cookie = token("rey")).status.value shouldBe 200
            val t = token("han")
            val read =
                parse(
                    call(HttpMethod.Post, "/api-keys", """{"name":"k","scopes":["read"]}""", cookie = t).bodyAsText(),
                ).str("secret")!!
            call(get, "/org/storage", bearer = read).status.value shouldBe 200
            val labels =
                parse(
                    call(HttpMethod.Post, "/api-keys", """{"name":"k","scopes":["labels"]}""", cookie = t).bodyAsText(),
                ).str("secret")!!
            call(get, "/org/storage", bearer = labels).status.value shouldBe 403
        }
}
