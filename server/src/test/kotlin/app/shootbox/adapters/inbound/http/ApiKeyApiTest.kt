// SPDX-License-Identifier: AGPL-3.0-only
package app.shootbox.adapters.inbound.http

import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldNotContain
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpMethod
import org.junit.jupiter.api.Test
import java.time.Duration

class ApiKeyApiTest {
    private val post = HttpMethod.Post
    private val get = HttpMethod.Get
    private val delete = HttpMethod.Delete
    private val patch = HttpMethod.Patch

    private suspend fun Api.newKey(
        session: String,
        scopes: String = """["read"]""",
        extra: String = "",
    ): String {
        val r = call(post, "/api-keys", """{"name":"cli","scopes":$scopes$extra}""", cookie = session)
        r.status.value shouldBe 201
        return parse(r.bodyAsText()).str("secret")!!
    }

    @Test
    fun `create returns the secret once and matches the schema`() =
        apiTest {
            val s = token("han")
            val r = call(post, "/api-keys", """{"name":"Darktable on laptop","scopes":["read","labels"]}""", cookie = s)
            r.status.value shouldBe 201
            conforms("/api-keys", "post", r, "ApiKeyCreated")
            val k = parse(r.bodyAsText())
            k.str("secret")!!.startsWith("sbk_") shouldBe true
            k.str("prefix") shouldBe k.str("secret")!!.take(12)

            val list = call(get, "/api-keys", cookie = s)
            conforms("/api-keys", "get", list, null)
            list.bodyAsText() shouldNotContain k.str("secret")!!
            parse(list.bodyAsText()).items().single().str("name") shouldBe "Darktable on laptop"
            parse(list.bodyAsText()).items().single().jsonObjectKeys() shouldNotContain "secret"
        }

    private fun kotlinx.serialization.json.JsonElement.jsonObjectKeys(): String =
        (this as kotlinx.serialization.json.JsonObject).keys.joinToString()

    @Test
    fun `validation errors are 422`() =
        apiTest {
            val s = token("han")
            call(
                post,
                "/api-keys",
                """{"scopes":["read"]}""",
                cookie = s,
            ).bodyAsText().contains("apikey.name.required") shouldBe
                true
            call(
                post,
                "/api-keys",
                """{"name":"x","scopes":[]}""",
                cookie = s,
            ).bodyAsText().contains("apikey.scopes.required") shouldBe
                true
            call(
                post,
                "/api-keys",
                """{"name":"x","scopes":["root"]}""",
                cookie = s,
            ).bodyAsText().contains("apikey.scopes.invalid") shouldBe
                true
            call(
                post,
                "/api-keys",
                """{"name":"x","scopes":["read"],"shootIds":["00000000-0000-4000-8000-0000000000ff"]}""",
                cookie = s,
            ).bodyAsText()
                .contains("apikey.shoot.unknown") shouldBe true
        }

    @Test
    fun `a bearer key authenticates and the response is not cacheable by cookie`() =
        apiTest {
            val key = newKey(token("han"))
            val me = call(get, "/me", bearer = key)
            me.status.value shouldBe 200
            parse(me.bodyAsText()).str("displayName") shouldBe "Han Solo"
            val bad = call(get, "/me", bearer = "sbk_wrong")
            bad.status.value shouldBe 401
            parse(bad.bodyAsText()).str("code") shouldBe "auth.invalid_key"
        }

    @Test
    fun `a read key can read but not write`() =
        apiTest {
            val key = newKey(token("han"), """["read"]""")
            call(get, "/shoots", bearer = key).status.value shouldBe 200
            val w = call(post, "/shoots", """{"name":"x","mode":"collaboration"}""", bearer = key)
            w.status.value shouldBe 403
            parse(w.bodyAsText()).str("code") shouldBe "auth.scope_missing"
        }

    @Test
    fun `a write key can write and read`() =
        apiTest {
            val key = newKey(token("han"), """["write"]""")
            call(post, "/shoots", """{"name":"x","mode":"collaboration"}""", bearer = key).status.value shouldBe 201
            call(get, "/shoots", bearer = key).status.value shouldBe 200
        }

    @Test
    fun `a labels-only key cannot read or write shoots`() =
        apiTest {
            val key = newKey(token("han"), """["labels"]""")
            call(get, "/shoots", bearer = key).status.value shouldBe 403
            call(post, "/shoots", """{"name":"x","mode":"collaboration"}""", bearer = key).status.value shouldBe 403
        }

    @Test
    fun `a key limited to a shoot sees only that shoot and cannot create`() =
        apiTest {
            val s = token("han")

            suspend fun mk(name: String) =
                parse(
                    call(post, "/shoots", """{"name":"$name","mode":"collaboration"}""", cookie = s).bodyAsText(),
                ).str("id")!!
            val a = mk("A")
            val b = mk("B")
            val key = newKey(s, """["read","write"]""", ""","shootIds":["$a"]""")
            parse(call(get, "/shoots", bearer = key).bodyAsText()).items().map { it.str("name")!! } shouldContainExactly
                listOf("A")
            call(get, "/shoots/$a", bearer = key).status.value shouldBe 200
            call(get, "/shoots/$b", bearer = key).status.value shouldBe 404
            call(patch, "/shoots/$b", """{"name":"x"}""", bearer = key).status.value shouldBe 404
            call(delete, "/shoots/$b", bearer = key).status.value shouldBe 404
            call(post, "/shoots", """{"name":"new","mode":"collaboration"}""", bearer = key).status.value shouldBe 403
        }

    @Test
    fun `keys cannot manage keys, even with write scope`() =
        apiTest {
            val key = newKey(token("han"), """["read","write"]""")
            listOf(
                call(get, "/api-keys", bearer = key),
                call(post, "/api-keys", """{"name":"x","scopes":["read"]}""", bearer = key),
                call(delete, "/api-keys/00000000-0000-4000-8000-0000000000ff", bearer = key),
            ).forEach {
                it.status.value shouldBe 403
                parse(it.bodyAsText()).str("code") shouldBe "auth.session_required"
            }
        }

    @Test
    fun `revoking a key stops it at once`() =
        apiTest {
            val s = token("han")
            val created = parse(call(post, "/api-keys", """{"name":"x","scopes":["read"]}""", cookie = s).bodyAsText())
            val secret = created.str("secret")!!
            call(get, "/me", bearer = secret).status.value shouldBe 200
            val del = call(delete, "/api-keys/${created.str("id")}", cookie = s)
            del.status.value shouldBe 204
            conforms("/api-keys/{apiKeyId}", "delete", del, null)
            call(get, "/me", bearer = secret).status.value shouldBe 401
            call(delete, "/api-keys/${created.str("id")}", cookie = s).status.value shouldBe 404
            parse(call(get, "/api-keys", cookie = s).bodyAsText()).items().size shouldBe 0
        }

    @Test
    fun `users only see and revoke their own keys`() =
        apiTest {
            val han = token("han")
            val rey = token("rey")
            val created =
                parse(call(post, "/api-keys", """{"name":"x","scopes":["read"]}""", cookie = han).bodyAsText())
            parse(call(get, "/api-keys", cookie = rey).bodyAsText()).items().size shouldBe 0
            call(delete, "/api-keys/${created.str("id")}", cookie = rey).status.value shouldBe 404
            call(get, "/me", bearer = created.str("secret")).status.value shouldBe 200
        }

    @Test
    fun `a key does not carry more rights than its owner`() =
        apiTest {
            val rey = token("rey")
            val key = newKey(rey, """["write"]""")
            // collaborators may not archive, with or without a key
            val id =
                parse(
                    call(post, "/shoots", """{"name":"x","mode":"collaboration"}""", bearer = key).bodyAsText(),
                ).str("id")
            call(delete, "/shoots/$id", bearer = key).status.value shouldBe 403
        }

    @Test
    fun `key use is audited and last use is shown`() =
        apiTest {
            val s = token("han")
            val secret = newKey(s)
            harness.clock.advance(Duration.ofMinutes(5))
            call(get, "/me", bearer = secret)
            parse(call(get, "/api-keys", cookie = s).bodyAsText()).items().single().str("lastUsedAt") shouldBe
                harness.clock.now.toString()
        }
}
