// SPDX-License-Identifier: AGPL-3.0-only
package app.shootbox.adapters.inbound.http

import io.kotest.matchers.shouldBe
import io.ktor.client.statement.bodyAsBytes
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.jsonArray
import org.junit.jupiter.api.Test
import java.time.Duration

class CollectionApiTest {
    private val get = HttpMethod.Get
    private val post = HttpMethod.Post
    private val patch = HttpMethod.Patch
    private val delete = HttpMethod.Delete

    private class World(
        val t: String,
        val summer: String,
        val autumn: String,
        val a1: String,
        val a2: String,
        val b1: String,
    )

    /** Two shoots with finished photos: IMG_1 and IMG_2 in Summer, IMG_3 in Autumn. */
    private suspend fun Api.world(): World {
        val t = token("han")
        val summer = newShoot(t, "Summer")
        val autumn = newShoot(t, "Autumn")
        val a1 = uploadFile(t, summer, "IMG_1.jpg", TestFiles.jpeg(100, 80))
        val a2 = uploadFile(t, summer, "IMG_2.jpg", TestFiles.jpeg(100, 80))
        val b1 = uploadFile(t, autumn, "IMG_3.jpg", TestFiles.jpeg(100, 80))
        harness.drainJobs()
        return World(t, summer, autumn, a1, a2, b1)
    }

    private fun Api.tick() = harness.clock.advance(Duration.ofSeconds(10))

    private suspend fun Api.make(
        t: String,
        name: String,
    ): String {
        val r = call(post, "/collections", """{"name":"$name"}""", cookie = t)
        r.status.value shouldBe 201
        tick()
        return parse(r.bodyAsText()).str("id")!!
    }

    private suspend fun Api.add(
        t: String,
        id: String,
        vararg assets: String,
    ) = call(
        post,
        "/collections/$id/assets",
        """{"assetIds":[${assets.joinToString(",") { "\"$it\"" }}]}""",
        cookie = t,
    )

    @Test
    fun `a collection is made, listed, renamed and deleted`() =
        apiTest {
            val t = token("han")
            val made = call(post, "/collections", """{"name":"  Portfolio 2026 "}""", cookie = t)
            made.status.value shouldBe 201
            conforms("/collections", "post", made, "Collection")
            val c = parse(made.bodyAsText())
            c.str("name") shouldBe "Portfolio 2026"
            c.str("photoCount") shouldBe "0"
            c.str("shootCount") shouldBe "0"
            c.field("coverAssetIds").jsonArray.size shouldBe 0
            val id = c.str("id")!!
            tick()
            make(t, "Weddings, best of")
            val list = call(get, "/collections", cookie = t)
            list.status.value shouldBe 200
            conforms("/collections", "get", list, null)
            list.headers[HttpHeaders.CacheControl] shouldBe "no-store"
            // the one that changed last comes first
            parse(list.bodyAsText()).items().map { it.str("name") } shouldBe
                listOf("Weddings, best of", "Portfolio 2026")
            val one = call(get, "/collections/$id", cookie = t)
            conforms("/collections/{collectionId}", "get", one, "Collection")
            val renamed = call(patch, "/collections/$id", """{"name":"Portfolio"}""", cookie = t)
            renamed.status.value shouldBe 200
            conforms("/collections/{collectionId}", "patch", renamed, "Collection")
            parse(renamed.bodyAsText()).str("name") shouldBe "Portfolio"
            // another case of its own name is fine
            call(patch, "/collections/$id", """{"name":"PORTFOLIO"}""", cookie = t).status.value shouldBe 200
            val gone = call(delete, "/collections/$id", cookie = t)
            gone.status.value shouldBe 204
            conforms("/collections/{collectionId}", "delete", gone, null)
            call(get, "/collections/$id", cookie = t).status.value shouldBe 404
            call(delete, "/collections/$id", cookie = t).status.value shouldBe 404
            parse(call(get, "/collections", cookie = t).bodyAsText()).items().size shouldBe 1
        }

    @Test
    fun `names are checked, and are unique whatever the case`() =
        apiTest {
            val t = token("han")

            fun codes(r: JsonElement) = r.field("errors").jsonArray.map { it.str("code") }
            val bad =
                listOf(
                    """{"name":""}""",
                    """{"name":"   "}""",
                    """{}""",
                    """{"name":5}""",
                    """{"name":"${"x".repeat(101)}"}""",
                    """{"name":"a\nb"}""",
                )
            for (body in bad) {
                val r = call(post, "/collections", body, cookie = t)
                r.status.value shouldBe 422
                codes(parse(r.bodyAsText())) shouldBe listOf("collection.name.invalid")
            }
            make(t, "Portraits")
            val other = make(t, "Landscapes")
            call(post, "/collections", """{"name":"portraits"}""", cookie = t).let {
                it.status.value shouldBe 409
                parse(it.bodyAsText()).str("code") shouldBe "collection.name_taken"
            }
            call(patch, "/collections/$other", """{"name":"PORTRAITS"}""", cookie = t).status.value shouldBe 409
            call(patch, "/collections/$other", """{"name":""}""", cookie = t).status.value shouldBe 422
            // the other organization has its own names, and cannot see these
            val lando = token("lando")
            call(post, "/collections", """{"name":"Portraits"}""", cookie = lando).status.value shouldBe 201
            call(get, "/collections/$other", cookie = lando).status.value shouldBe 404
            call(patch, "/collections/$other", """{"name":"Mine"}""", cookie = lando).status.value shouldBe 404
            call(delete, "/collections/$other", cookie = lando).status.value shouldBe 404
            call(get, "/collections/nope", cookie = t).status.value shouldBe 404
        }

    @Test
    fun `photos from different shoots are added once, listed newest first and taken out again`() =
        apiTest {
            val w = world()
            val id = make(w.t, "Best")
            val first = add(w.t, id, w.a1, w.b1)
            first.status.value shouldBe 200
            conforms("/collections/{collectionId}/assets", "post", first, null)
            parse(first.bodyAsText()).str("added") shouldBe "2"
            // adding again changes nothing, and what is new is counted
            parse(add(w.t, id, w.a1, w.b1).bodyAsText()).str("added") shouldBe "0"
            tick()
            parse(add(w.t, id, w.a1, w.a2).bodyAsText()).str("added") shouldBe "1"
            val c = parse(call(get, "/collections/$id", cookie = w.t).bodyAsText())
            c.str("photoCount") shouldBe "3"
            c.str("shootCount") shouldBe "2"
            val covers = c.field("coverAssetIds").jsonArray.map { it.str() }
            covers.first() shouldBe w.a2
            covers.toSet() shouldBe setOf(w.a1, w.a2, w.b1)
            val page = call(get, "/collections/$id/assets", cookie = w.t)
            page.status.value shouldBe 200
            conforms("/collections/{collectionId}/assets", "get", page, null)
            val items = parse(page.bodyAsText()).items()
            items.first().let {
                it.str("assetId") shouldBe w.a2
                it.str("filename") shouldBe "IMG_2.jpg"
                it.str("kind") shouldBe "photo"
                it.str("shootName") shouldBe "Summer"
                it.str("shootId") shouldBe w.summer
            }
            items.map { it.str("shootName") }.toSet() shouldBe setOf("Summer", "Autumn")
            // the file says which collections it is in
            val of = call(get, "/assets/${w.b1}/collections", cookie = w.t)
            conforms("/assets/{assetId}/collections", "get", of, null)
            parse(of.bodyAsText()).items().map { it.str("name") } shouldBe listOf("Best")
            parse(call(get, "/assets/${w.a2}/collections", cookie = w.t).bodyAsText()).items().size shouldBe 1
            // taking a photo out leaves it in its shoot
            val out = call(delete, "/collections/$id/assets/${w.b1}", cookie = w.t)
            out.status.value shouldBe 204
            conforms("/collections/{collectionId}/assets/{assetId}", "delete", out, null)
            call(delete, "/collections/$id/assets/${w.b1}", cookie = w.t).status.value shouldBe 204
            parse(call(get, "/collections/$id", cookie = w.t).bodyAsText()).str("photoCount") shouldBe "2"
            call(get, "/assets/${w.b1}", cookie = w.t).status.value shouldBe 200
            parse(call(get, "/assets/${w.b1}/collections", cookie = w.t).bodyAsText()).items().size shouldBe 0
        }

    @Test
    fun `a bad list of photos is refused and nothing is added`() =
        apiTest {
            val w = world()
            val id = make(w.t, "Best")
            val ghost = "00000000-0000-4000-8000-0000000000ff"
            add(w.t, id, w.a1, ghost).status.value shouldBe 404
            parse(call(get, "/collections/$id", cookie = w.t).bodyAsText()).str("photoCount") shouldBe "0"
            // a file of another organization is as unknown
            val lando = token("lando")
            val theirs = uploadFile(lando, newShoot(lando, "Theirs"), "X.jpg", TestFiles.jpeg(50, 50))
            add(w.t, id, theirs).status.value shouldBe 404
            for (body in listOf(
                """{}""",
                """{"assetIds":[]}""",
                """{"assetIds":["nope"]}""",
                """{"assetIds":[5]}""",
                """{"assetIds":"x"}""",
            )) {
                call(post, "/collections/$id/assets", body, cookie = w.t).status.value shouldBe 422
            }
            val many = (1..101).joinToString(",") { "\"00000000-0000-4000-8000-%012d\"".format(it) }
            call(post, "/collections/$id/assets", """{"assetIds":[$many]}""", cookie = w.t).status.value shouldBe 422
            call(delete, "/collections/$id/assets/nope", cookie = w.t).status.value shouldBe 404
            call(get, "/assets/nope/collections", cookie = w.t).status.value shouldBe 404
        }

    @Test
    fun `photos page through a cursor`() =
        apiTest {
            val w = world()
            val id = make(w.t, "Best")
            for (a in listOf(w.a1, w.a2, w.b1)) {
                add(w.t, id, a)
                tick()
            }
            val seen = mutableListOf<String>()
            var cursor: String? = null
            var pages = 0
            do {
                val r =
                    parse(
                        call(
                            get,
                            "/collections/$id/assets?limit=2" + (cursor?.let { "&cursor=$it" } ?: ""),
                            cookie = w.t,
                        ).bodyAsText(),
                    )
                seen += r.items().map { it.str("assetId")!! }
                cursor = r.str("nextCursor")
                pages++
            } while (cursor != null)
            seen shouldBe listOf(w.b1, w.a2, w.a1)
            pages shouldBe 2
            call(get, "/collections/$id/assets?cursor=zzz", cookie = w.t).status.value shouldBe 422
            call(get, "/collections/$id/assets?limit=0", cookie = w.t).status.value shouldBe 422
        }

    @Test
    fun `a deleted photo, a purged shoot and a deleted collection leave the rest alone`() =
        apiTest {
            val w = world()
            val id = make(w.t, "Best")
            val other = make(w.t, "More")
            add(w.t, id, w.a1, w.a2, w.b1)
            add(w.t, other, w.a1)
            call(delete, "/assets/${w.a1}", cookie = w.t).status.value shouldBe 204
            parse(call(get, "/collections/$id", cookie = w.t).bodyAsText()).str("photoCount") shouldBe "2"
            parse(call(get, "/collections/$other", cookie = w.t).bodyAsText()).str("photoCount") shouldBe "0"
            call(delete, "/shoots/${w.autumn}?purge=true", cookie = w.t).status.value shouldBe 204
            val c = parse(call(get, "/collections/$id", cookie = w.t).bodyAsText())
            c.str("photoCount") shouldBe "1"
            c.str("shootCount") shouldBe "1"
            // deleting a collection keeps the photo
            call(delete, "/collections/$id", cookie = w.t).status.value shouldBe 204
            call(get, "/assets/${w.a2}", cookie = w.t).status.value shouldBe 200
            // an archived shoot keeps its photos in the collections
            val again = make(w.t, "Again")
            add(w.t, again, w.a2)
            call(delete, "/shoots/${w.summer}", cookie = w.t).status.value shouldBe 204
            parse(call(get, "/collections/$again", cookie = w.t).bodyAsText()).str("photoCount") shouldBe "1"
        }

    @Test
    fun `who may use collections`() =
        apiTest {
            val w = world()
            val id = make(w.t, "Best")
            add(w.t, id, w.a1)
            call(get, "/collections").status.value shouldBe 401
            call(post, "/collections", """{"name":"x"}""").status.value shouldBe 401
            call(get, "/collections/$id/download").status.value shouldBe 401
            // a client account has no staff access
            call(get, "/collections", cookie = token("leia")).status.value shouldBe 403
            call(post, "/collections", """{"name":"x"}""", cookie = token("leia")).status.value shouldBe 403
            // a collaborator who sees every shoot works with them, as the team does
            val rey = token("rey")
            call(get, "/collections", cookie = rey).status.value shouldBe 200
            call(post, "/collections/$id/assets", """{"assetIds":["${w.a2}"]}""", cookie = rey).status.value shouldBe
                200
            call(patch, "/collections/$id", """{"name":"Reys"}""", cookie = rey).status.value shouldBe 200
            // a key that may only read cannot change anything
            val key =
                parse(
                    call(post, "/api-keys", """{"name":"k","scopes":["read"]}""", cookie = w.t).bodyAsText(),
                ).str("secret")!!
            call(get, "/collections", bearer = key).status.value shouldBe 200
            call(post, "/collections", """{"name":"y"}""", bearer = key).status.value shouldBe 403
            call(delete, "/collections/$id", bearer = key).status.value shouldBe 403
        }

    @Test
    fun `a collaborator on single shoots has no collections`() =
        apiTest {
            val w = world()
            val id = make(w.t, "Best")
            call(
                post,
                "/shoots/${w.summer}/members",
                """{"email":"ren@example.org","role":"collaborator"}""",
                cookie = w.t,
            )
            val link =
                harness.mail.sent
                    .last()
                    .body
                    .substringAfter("/invite/")
                    .substringBefore("\n")
                    .trim()
            val joined =
                call(post, "/invitations/$link/accept", """{"displayName":"Ren","password":"a long passphrase here"}""")
            val ren = joined.headers[HttpHeaders.SetCookie]!!.substringAfter("$SESSION_COOKIE=").substringBefore(';')
            call(get, "/collections", cookie = ren).status.value shouldBe 403
            call(post, "/collections", """{"name":"x"}""", cookie = ren).status.value shouldBe 403
            call(get, "/collections/$id", cookie = ren).status.value shouldBe 403
            call(get, "/assets/${w.a1}/collections", cookie = ren).status.value shouldBe 403
        }

    @Test
    fun `a collection is downloaded as a ZIP of the proofing files`() =
        apiTest {
            val w = world()
            val id = make(w.t, "Best of 2026")
            call(get, "/collections/$id/download", cookie = w.t).let {
                it.status.value shouldBe 404
                parse(it.bodyAsText()).str("code") shouldBe "collection.no_files"
            }
            // a file with the same name in another shoot, and one that is still being processed
            val same = uploadFile(w.t, w.autumn, "IMG_1.jpg", TestFiles.jpeg(90, 60))
            harness.drainJobs()
            val busy = uploadFile(w.t, w.autumn, "IMG_9.jpg", TestFiles.jpeg(90, 60))
            add(w.t, id, w.a1, w.b1, same, busy)
            val r = call(get, "/collections/$id/download", cookie = w.t)
            r.status.value shouldBe 200
            conforms("/collections/{collectionId}/download", "get", r, null)
            r.headers[HttpHeaders.ContentType] shouldBe "application/zip"
            r.headers[HttpHeaders.ContentDisposition] shouldBe "attachment; filename=\"Best of 2026.zip\""
            r.headers[HttpHeaders.CacheControl] shouldBe "no-store"
            val files =
                java.util.zip.ZipInputStream(r.bodyAsBytes().inputStream()).use { zin ->
                    generateSequence { zin.nextEntry }.associate { it.name to zin.readBytes() }
                }
            files.keys.sorted() shouldBe listOf("IMG_1 (2).jpg", "IMG_1.jpg", "IMG_3.jpg")
            // they are the proofing previews, which are not the originals
            val original = TestFiles.jpeg(100, 80)
            files.values.all { it.size > 2 && it[0] == 0xFF.toByte() && it[1] == 0xD8.toByte() } shouldBe true
            files.getValue("IMG_3.jpg").contentEquals(original) shouldBe false
            val sql = "SELECT data FROM audit_log WHERE action = 'collection.downloaded'"
            val rows =
                harness.persistence.dataSource.connection.use { c ->
                    c.createStatement().executeQuery(sql).use { rs ->
                        generateSequence { if (rs.next()) rs.getString(1) else null }.toList()
                    }
                }
            rows.size shouldBe 1
            rows[0].replace(" ", "").contains("""files":"3""") shouldBe true
        }

    @Test
    fun `changes to collections are in the audit log`() =
        apiTest {
            val w = world()
            val id = make(w.t, "Best")
            add(w.t, id, w.a1)
            call(delete, "/collections/$id/assets/${w.a1}", cookie = w.t)
            call(patch, "/collections/$id", """{"name":"Better"}""", cookie = w.t)
            call(delete, "/collections/$id", cookie = w.t)
            val sql = "SELECT action FROM audit_log WHERE action LIKE 'collection.%' ORDER BY at, rowid"
            val actions =
                harness.persistence.dataSource.connection.use { c ->
                    c.createStatement().executeQuery(sql).use { rs ->
                        generateSequence { if (rs.next()) rs.getString(1) else null }.toList()
                    }
                }
            actions shouldBe
                listOf(
                    "collection.created",
                    "collection.photos_added",
                    "collection.photo_removed",
                    "collection.renamed",
                    "collection.deleted",
                )
        }
}
