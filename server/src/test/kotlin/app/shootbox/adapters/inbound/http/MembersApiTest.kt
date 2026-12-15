// SPDX-License-Identifier: AGPL-3.0-only
package app.shootbox.adapters.inbound.http

import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldStartWith
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.jsonArray
import org.junit.jupiter.api.Test
import java.time.Duration

class MembersApiTest {
    private val get = HttpMethod.Get
    private val post = HttpMethod.Post
    private val put = HttpMethod.Put
    private val patch = HttpMethod.Patch
    private val delete = HttpMethod.Delete

    private fun cookieOf(r: HttpResponse) =
        r.headers[HttpHeaders.SetCookie]!!.substringAfter("$SESSION_COOKIE=").substringBefore(';')

    private fun guest(session: String) = mapOf("X-Share-Session" to session)

    private suspend fun Api.invite(
        t: String,
        shoot: String,
        email: String,
        role: String,
        extra: String = "",
    ): HttpResponse = call(post, "/shoots/$shoot/members", """{"email":"$email","role":"$role"$extra}""", cookie = t)

    private suspend fun Api.members(
        t: String,
        shoot: String,
    ): List<JsonElement> = parse(call(get, "/shoots/$shoot/members", cookie = t).bodyAsText()).items()

    private fun ApiHarness.tokenOfLastMail() =
        mail.sent
            .last()
            .body
            .substringAfter("/invite/")
            .substringBefore("\n")
            .trim()

    private suspend fun Api.accept(
        token: String,
        name: String = "Pat Q.",
        password: String = "a long passphrase here",
        cookie: String? = null,
    ) = call(post, "/invitations/$token/accept", """{"displayName":"$name","password":"$password"}""", cookie = cookie)

    private suspend fun Api.joinLink(
        shoot: String,
        t: String,
        name: String,
        body: String = """{"role":"client"}""",
    ): Pair<String, String> {
        val link = parse(call(post, "/shoots/$shoot/shares", body, cookie = t).bodyAsText())
        val token = link.str("url")!!.substringAfter("/s/")
        val s =
            parse(
                call(post, "/share/$token/session", """{"displayName":"$name"}""").bodyAsText(),
            ).str("sessionToken")!!
        return token to s
    }

    @Test
    fun `an invitation for a client goes out by email, is accepted and gives an account`() =
        apiTest {
            val t = token("han")
            val shoot = newShoot(t, "Summer")
            val r = invite(t, shoot, "Pat@Example.org", "client", ""","message":"Welcome!"""")
            r.status.value shouldBe 201
            conforms("/shoots/{shootId}/members", "post", r, "InviteResult")
            val out = parse(r.bodyAsText())
            out.str("emailSent") shouldBe "true"
            out.str("acceptUrl") shouldBe null
            out.str("member", "kind") shouldBe "invited"
            out.str("member", "email") shouldBe "pat@example.org"
            harness.mail.sent.single().let {
                it.to shouldBe "pat@example.org"
                it.subject shouldContain "Summer"
                it.body shouldContain "Han Solo invited you"
                it.body shouldContain "Welcome!"
                it.body shouldContain "http://localhost/invite/"
            }
            // the shoot has a link for the client now
            parse(call(get, "/shoots/$shoot/shares", cookie = t).bodyAsText()).items().size shouldBe 1
            members(t, shoot).map { it.str("kind") } shouldContain "invited"

            val link = harness.tokenOfLastMail()
            val info = call(get, "/invitations/$link")
            info.status.value shouldBe 200
            conforms("/invitations/{token}", "get", info, "InvitationInfo")
            parse(info.bodyAsText()).let {
                it.str("shootName") shouldBe "Summer"
                it.str("role") shouldBe "client"
                it.str("accountExists") shouldBe "false"
                it.str("invitedBy") shouldBe "Han Solo"
                it.str("studioName") shouldBe "Rebel Photo"
            }
            val ok = accept(link)
            ok.status.value shouldBe 200
            conforms("/invitations/{token}/accept", "post", ok, "InvitationAccepted")
            parse(ok.bodyAsText()).let {
                it.str("user", "role") shouldBe "client"
                it.str("user", "email") shouldBe "pat@example.org"
                it.str("shootId") shouldBe shoot
                it.str("shareUrl")!! shouldStartWith "http://localhost/s/"
            }
            // signed in as the new account, which has no staff access
            val cookie = cookieOf(ok)
            parse(call(get, "/me", cookie = cookie).bodyAsText()).str("displayName") shouldBe "Pat Q."
            call(get, "/shoots", cookie = cookie).status.value shouldBe 403
            // and they can sign in again with the password
            call(
                post,
                "/auth/login",
                """{"email":"pat@example.org","password":"a long passphrase here"}""",
            ).status.value shouldBe
                200
            val row = members(t, shoot).single { it.str("email") == "pat@example.org" }
            row.str("kind") shouldBe "member"
            row.str("role") shouldBe "client"
            row.str("hasAccount") shouldBe "true"
            // an invitation is used once
            call(get, "/invitations/$link").status.value shouldBe 410
            accept(link).status.value shouldBe 410
        }

    @Test
    fun `without a mail server, or when it fails, the inviter gets the address to send by hand`() =
        apiTest {
            val t = token("han")
            val shoot = newShoot(t)
            harness.mail.configured = false
            val first = parse(invite(t, shoot, "a@example.org", "collaborator").bodyAsText())
            first.str("emailSent") shouldBe "false"
            first.str("acceptUrl")!! shouldStartWith "http://localhost/invite/"
            harness.mail.sent.size shouldBe 0
            harness.mail.configured = true
            harness.mail.failing = true
            val second = parse(invite(t, shoot, "b@example.org", "collaborator").bodyAsText())
            second.str("emailSent") shouldBe "false"
            second.str("acceptUrl")!! shouldStartWith "http://localhost/invite/"
            // the address works
            val token = second.str("acceptUrl")!!.substringAfter("/invite/")
            accept(token).status.value shouldBe 200
        }

    @Test
    fun `an invited collaborator sees only the shoots they are on and cannot manage anything else`() =
        apiTest {
            val t = token("han")
            val mine = newShoot(t, "Mine")
            val other = newShoot(t, "Other")
            invite(t, mine, "ren@example.org", "collaborator").status.value shouldBe 201
            val cookie = cookieOf(accept(harness.tokenOfLastMail(), "Ren K."))
            parse(call(get, "/me", cookie = cookie).bodyAsText()).str("role") shouldBe "collaborator"
            parse(call(get, "/shoots", cookie = cookie).bodyAsText()).items().map { it.str("id") } shouldBe listOf(mine)
            call(get, "/shoots/$mine", cookie = cookie).status.value shouldBe 200
            call(get, "/shoots/$other", cookie = cookie).status.value shouldBe 404
            call(get, "/shoots/$other/members", cookie = cookie).status.value shouldBe 404
            call(post, "/shoots", """{"name":"New","mode":"collaboration"}""", cookie = cookie).status.value shouldBe
                403
            // they work on the shoot: upload and see its people
            uploadFile(cookie, mine, "IMG_1.jpg", TestFiles.jpeg(300, 200))
            members(cookie, mine).map { it.str("displayName") } shouldContain "Ren K."
            // not what belongs to the whole organization
            call(get, "/org/storage", cookie = cookie).status.value shouldBe 403
            call(post, "/api-keys", """{"name":"k","scopes":["read"]}""", cookie = cookie).status.value shouldBe 403
            invite(cookie, mine, "x@example.org", "client").status.value shouldBe 403
            call(put, "/org/branding", """{"theme":"light"}""", cookie = cookie).status.value shouldBe 403
            // the activity feed only has their shoots
            parse(
                call(get, "/activity", cookie = cookie).bodyAsText(),
            ).items().all { it.str("shootId") == mine } shouldBe
                true
        }

    @Test
    fun `a person with no shoot left sees nothing, not everything`() =
        apiTest {
            val t = token("han")
            val shoot = newShoot(t)
            invite(t, shoot, "ren@example.org", "collaborator")
            val accepted = accept(harness.tokenOfLastMail(), "Ren K.")
            val cookie = cookieOf(accepted)
            val id = parse(accepted.bodyAsText()).str("user", "id")!!
            call(delete, "/shoots/$shoot/members/$id", cookie = t).status.value shouldBe 204
            parse(call(get, "/shoots", cookie = cookie).bodyAsText()).items().size shouldBe 0
            call(get, "/shoots/$shoot", cookie = cookie).status.value shouldBe 404
        }

    @Test
    fun `an invitation is checked before it is made`() =
        apiTest {
            val t = token("han")
            val shoot = newShoot(t)

            suspend fun refused(body: String): List<String> {
                val r = call(post, "/shoots/$shoot/members", body, cookie = t)
                r.status.value shouldBe 422
                return parse(r.bodyAsText()).field("errors").jsonArray.map { it.str("code")!! }
            }
            refused("""{"email":"nope","role":"client"}""") shouldBe listOf("member.email.invalid")
            refused("""{"email":"a@example.org","role":"owner"}""") shouldBe listOf("member.role.invalid")
            refused("""{"role":"client"}""") shouldBe listOf("member.email.invalid")
            refused("""{"email":"a@example.org","role":"client","message":"${"x".repeat(1001)}"}""") shouldBe
                listOf("member.message.too_long")
            refused("""{"email":"a@example.org","role":"client","guestId":"nobody"}""") shouldBe
                listOf("member.guest.unknown")
            refused("""{"email":5,"role":"client"}""") shouldBe listOf("member.email.invalid")
            members(t, shoot).none { it.str("kind") == "invited" } shouldBe true
            // the team already has access, and nobody is invited twice
            call(post, "/shoots/$shoot/members", """{"email":"rey@rebels.example","role":"client"}""", cookie = t).let {
                it.status.value shouldBe 409
                parse(it.bodyAsText()).str("code") shouldBe "member.is_team"
            }
            invite(t, shoot, "pat@example.org", "client").status.value shouldBe 201
            invite(t, shoot, "PAT@example.org", "collaborator").let {
                it.status.value shouldBe 409
                parse(it.bodyAsText()).str("code") shouldBe "member.invited"
            }
            accept(harness.tokenOfLastMail()).status.value shouldBe 200
            invite(t, shoot, "pat@example.org", "client").let {
                it.status.value shouldBe 409
                parse(it.bodyAsText()).str("code") shouldBe "member.exists"
            }
            // an address that belongs to another organization
            invite(t, shoot, "lando@rebels.example", "client").status.value shouldBe 409
        }

    @Test
    fun `who may invite and who may read the list`() =
        apiTest {
            val t = token("han")
            val shoot = newShoot(t)
            val body = """{"email":"pat@example.org","role":"client"}"""
            call(post, "/shoots/$shoot/members", body).status.value shouldBe 401
            call(get, "/shoots/$shoot/members").status.value shouldBe 401
            call(post, "/shoots/$shoot/members", body, cookie = token("leia")).status.value shouldBe 403
            call(get, "/shoots/$shoot/members", cookie = token("leia")).status.value shouldBe 403
            call(post, "/shoots/$shoot/members", body, cookie = token("lando")).status.value shouldBe 404
            call(get, "/shoots/$shoot/members", cookie = token("lando")).status.value shouldBe 404
            call(post, "/shoots/nope/members", body, cookie = t).status.value shouldBe 404
            call(post, "/shoots/$shoot/members", body, cookie = token("rey")).status.value shouldBe 201
            val key =
                parse(
                    call(post, "/api-keys", """{"name":"k","scopes":["read","write"]}""", cookie = t).bodyAsText(),
                ).str("secret")!!
            call(get, "/shoots/$shoot/members", bearer = key).status.value shouldBe 200
            call(
                post,
                "/shoots/$shoot/members",
                """{"email":"b@example.org","role":"client"}""",
                bearer = key,
            ).status.value shouldBe
                403
        }

    @Test
    fun `the list has the team, the invited, the guests and the waiting, and says who is asking`() =
        apiTest {
            val t = token("han")
            val shoot = newShoot(t, "Summer")
            joinLink(shoot, t, "Lando C.")
            invite(t, shoot, "pat@example.org", "client")
            accept(harness.tokenOfLastMail())
            invite(t, shoot, "wait@example.org", "collaborator")
            val r = call(get, "/shoots/$shoot/members", cookie = t)
            conforms("/shoots/{shootId}/members", "get", r, null)
            val rows = parse(r.bodyAsText()).items()
            rows.map { it.str("kind") } shouldBe listOf("team", "team", "member", "guest", "invited")
            rows[0].let {
                it.str("displayName") shouldBe "Han Solo"
                it.str("role") shouldBe "owner"
                it.str("isYou") shouldBe "true"
            }
            rows[1].let {
                it.str("displayName") shouldBe "Rey P."
                it.str("role") shouldBe "collaborator"
                it.str("isYou") shouldBe "false"
            }
            rows[3].let {
                it.str("displayName") shouldBe "Lando C."
                it.str("isGuest") shouldBe "true"
                it.str("hasAccount") shouldBe "false"
                it.str("role") shouldBe "client"
            }
            rows[4].let {
                it.str("email") shouldBe "wait@example.org"
                it.str("role") shouldBe "collaborator"
                it.str("expiresAt")!!.isNotEmpty() shouldBe true
            }
            // the clients are not in the list of the team, and the members of another shoot are not in this one
            members(t, newShoot(t, "Other")).map { it.str("kind") } shouldBe listOf("team", "team")
        }

    @Test
    fun `roles change, and people are taken off the shoot`() =
        apiTest {
            val t = token("han")
            val shoot = newShoot(t)
            val other = newShoot(t, "Other")
            // a waiting invitation changes its role
            val waiting = parse(invite(t, shoot, "w@example.org", "client").bodyAsText()).str("member", "id")!!
            val changed = call(patch, "/shoots/$shoot/members/$waiting", """{"role":"collaborator"}""", cookie = t)
            changed.status.value shouldBe 200
            conforms("/shoots/{shootId}/members/{memberId}", "patch", changed, "Member")
            parse(changed.bodyAsText()).str("role") shouldBe "collaborator"
            // a collaborator becomes a client: the shoot is no longer theirs to work on
            invite(t, shoot, "ren@example.org", "collaborator")
            val accepted = accept(harness.tokenOfLastMail(), "Ren K.")
            val ren = parse(accepted.bodyAsText()).str("user", "id")!!
            val cookie = cookieOf(accepted)
            call(get, "/shoots/$shoot", cookie = cookie).status.value shouldBe 200
            parse(
                call(patch, "/shoots/$shoot/members/$ren", """{"role":"client"}""", cookie = t).bodyAsText(),
            ).str("role") shouldBe
                "client"
            call(get, "/shoots/$shoot", cookie = cookie).status.value shouldBe 404
            // and back
            call(patch, "/shoots/$shoot/members/$ren", """{"role":"collaborator"}""", cookie = t).status.value shouldBe
                200
            call(get, "/shoots/$shoot", cookie = cookie).status.value shouldBe 200
            call(get, "/shoots/$other", cookie = cookie).status.value shouldBe 404
            // a client account that is made a collaborator becomes scoped to the shoot
            invite(t, shoot, "cli@example.org", "client")
            val client = parse(accept(harness.tokenOfLastMail(), "Cli Z.").bodyAsText()).str("user", "id")!!
            call(
                patch,
                "/shoots/$shoot/members/$client",
                """{"role":"collaborator"}""",
                cookie = t,
            ).status.value shouldBe
                200
            val clientCookie =
                cookieOf(
                    call(post, "/auth/login", """{"email":"cli@example.org","password":"a long passphrase here"}"""),
                )
            parse(call(get, "/shoots", cookie = clientCookie).bodyAsText()).items().map { it.str("id") } shouldBe
                listOf(shoot)
            // wrong things
            val team = parse(call(get, "/shoots/$shoot/members", cookie = t).bodyAsText()).items().first().str("id")!!
            call(patch, "/shoots/$shoot/members/$team", """{"role":"client"}""", cookie = t).let {
                it.status.value shouldBe 422
            }
            call(patch, "/shoots/$shoot/members/$ren", """{"role":"owner"}""", cookie = t).status.value shouldBe 422
            call(patch, "/shoots/$shoot/members/nobody", """{"role":"client"}""", cookie = t).status.value shouldBe 404
            call(
                patch,
                "/shoots/$shoot/members/$ren",
                """{"role":"client"}""",
                cookie = token("leia"),
            ).status.value shouldBe
                403
            // removing
            call(delete, "/shoots/$shoot/members/$waiting", cookie = t).status.value shouldBe 204
            call(delete, "/shoots/$shoot/members/$ren", cookie = t).status.value shouldBe 204
            call(delete, "/shoots/$shoot/members/$ren", cookie = t).status.value shouldBe 404
            call(delete, "/shoots/$shoot/members/$team", cookie = t).status.value shouldBe 422
            members(t, shoot).none { it.str("id") in listOf(waiting, ren) } shouldBe true
        }

    @Test
    fun `a withdrawn or old invitation does not work`() =
        apiTest {
            val t = token("han")
            val shoot = newShoot(t)
            val id = parse(invite(t, shoot, "a@example.org", "client").bodyAsText()).str("member", "id")!!
            val withdrawn = harness.tokenOfLastMail()
            call(delete, "/shoots/$shoot/members/$id", cookie = t).status.value shouldBe 204
            call(get, "/invitations/$withdrawn").let {
                it.status.value shouldBe 410
                parse(it.bodyAsText()).str("code") shouldBe "invitation.withdrawn"
            }
            accept(withdrawn).status.value shouldBe 410
            invite(t, shoot, "b@example.org", "client")
            val old = harness.tokenOfLastMail()
            harness.clock.advance(Duration.ofDays(15))
            call(get, "/invitations/$old").let {
                it.status.value shouldBe 410
                parse(it.bodyAsText()).str("code") shouldBe "invitation.expired"
            }
            // the photographer's own session has run out as well after two weeks
            members(token("han"), shoot).none { it.str("kind") == "invited" } shouldBe true
            call(get, "/invitations/${"x".repeat(43)}").status.value shouldBe 404
        }

    @Test
    fun `an address that has an account signs in to accept, and the account is not made twice`() =
        apiTest {
            val t = token("han")
            val one = newShoot(t, "One")
            val two = newShoot(t, "Two")
            invite(t, one, "pat@example.org", "client")
            accept(harness.tokenOfLastMail())
            invite(t, two, "pat@example.org", "client").status.value shouldBe 201
            val link = harness.tokenOfLastMail()
            parse(call(get, "/invitations/$link").bodyAsText()).str("accountExists") shouldBe "true"
            // without signing in, or as somebody else, it is refused
            accept(link).status.value shouldBe 401
            accept(link, cookie = token("rey")).status.value shouldBe 401
            val pat =
                cookieOf(
                    call(post, "/auth/login", """{"email":"pat@example.org","password":"a long passphrase here"}"""),
                )
            val ok = call(post, "/invitations/$link/accept", cookie = pat)
            ok.status.value shouldBe 200
            ok.headers[HttpHeaders.SetCookie] shouldBe null
            members(t, two).count { it.str("email") == "pat@example.org" } shouldBe 1
        }

    @Test
    fun `a new account needs a name and a long password`() =
        apiTest {
            val t = token("han")
            val shoot = newShoot(t)
            invite(t, shoot, "pat@example.org", "client")
            val link = harness.tokenOfLastMail()
            call(
                post,
                "/invitations/$link/accept",
                """{"displayName":"","password":"a long passphrase here"}""",
            ).status.value shouldBe
                422
            call(
                post,
                "/invitations/$link/accept",
                """{"displayName":"Pat","password":"short"}""",
            ).status.value shouldBe
                422
            call(post, "/invitations/$link/accept", "{}").status.value shouldBe 422
            call(post, "/invitations/$link/accept").status.value shouldBe 422
            harness.users.findByEmail("pat@example.org") shouldBe null
            // the invitation is still good
            accept(link).status.value shouldBe 200
        }

    @Test
    fun `the page of an invitation is rate limited per address`() =
        apiTest {
            repeat(20) { call(get, "/invitations/${"y".repeat(43)}").status.value shouldBe 404 }
            call(get, "/invitations/${"y".repeat(43)}").status.value shouldBe 429
        }

    // ---- guests become accounts ----

    private suspend fun Api.photo(
        t: String,
        shoot: String,
    ): String {
        val id = uploadFile(t, shoot, "IMG_1.jpg", TestFiles.jpeg(300, 200))
        harness.drainJobs()
        return id
    }

    @Test
    fun `an invitation that names a guest takes the guest's picks and comments to the new account`() =
        apiTest {
            val t = token("han")
            val shoot = newShoot(t, "Summer")
            val asset = photo(t, shoot)
            val (link, session) = joinLink(shoot, t, "Lando C.")
            call(put, "/assets/$asset/rating", """{"stars":4}""", headers = guest(session)).status.value shouldBe 200
            call(
                post,
                "/assets/$asset/comments",
                """{"body":"Love it"}""",
                headers = guest(session),
            ).status.value shouldBe
                201
            val row = members(t, shoot).single { it.str("kind") == "guest" }
            row.str("displayName") shouldBe "Lando C."
            invite(t, shoot, "lando@example.org", "client", ""","guestId":"${row.str("id")}"""").status.value shouldBe
                201
            val accepted = accept(harness.tokenOfLastMail(), "Lando Calrissian")
            accepted.status.value shouldBe 200
            // the guest is now an account, not a guest
            members(t, shoot).map { it.str("kind") } shouldBe listOf("team", "team", "member")
            // the picks stay with them, the same session carries on as the account
            val me = parse(call(get, "/share/$link/me", headers = guest(session)).bodyAsText())
            me.str("hasAccount") shouldBe "true"
            parse(call(get, "/assets/$asset", headers = guest(session)).bodyAsText()).str("review", "stars") shouldBe
                "4.0"
            parse(call(get, "/assets/$asset/comments", headers = guest(session)).bodyAsText()).items().single().let {
                it.str("body") shouldBe "Love it"
                it.str("author") shouldBe "Lando C."
            }
            // a new visit, signed in as the account, carries on with the same picks
            val cookie = cookieOf(accepted)
            val again =
                parse(call(post, "/share/$link/session", """{"displayName":"ignored"}""", cookie = cookie).bodyAsText())
            again.str("displayName") shouldBe "Lando Calrissian"
            val second = again.str("sessionToken")!!
            parse(call(get, "/assets/$asset", headers = guest(second)).bodyAsText()).str("review", "stars") shouldBe
                "4.0"
            // and the photographer sees one person who rated, not two
            parse(call(get, "/assets/$asset", cookie = t).bodyAsText()).str("review", "stars") shouldBe "4.0"
        }

    @Test
    fun `a guest is removed from the list by ending the session`() =
        apiTest {
            val t = token("han")
            val shoot = newShoot(t)
            val (link, session) = joinLink(shoot, t, "Lando C.")
            val id = members(t, shoot).single { it.str("kind") == "guest" }.str("id")!!
            call(get, "/share/$link/me", headers = guest(session)).status.value shouldBe 200
            call(delete, "/shoots/$shoot/members/$id", cookie = t).status.value shouldBe 204
            call(get, "/share/$link/me", headers = guest(session)).status.value shouldBe 401
            members(t, shoot).none { it.str("kind") == "guest" } shouldBe true
            // a guest of another shoot cannot be named here
            val other = newShoot(t, "Other")
            val (_, s2) = joinLink(other, t, "Rey")
            val otherId = members(t, other).single { it.str("kind") == "guest" }.str("id")!!
            call(delete, "/shoots/$shoot/members/$otherId", cookie = t).status.value shouldBe 404
            call(get, "/share/${"z".repeat(43)}/me", headers = guest(s2)).status.value shouldBe 404
        }

    @Test
    fun `guests may make an account only on a link that allows it, and keep their picks`() =
        apiTest {
            val t = token("han")
            val shoot = newShoot(t, "Summer")
            val asset = photo(t, shoot)
            val (closed, s1) = joinLink(shoot, t, "Lando C.")
            val body =
                """{"email":"lando@example.org","password":"a long passphrase here",""" +
                    """"displayName":"Lando Calrissian"}"""
            call(post, "/share/$closed/register", body, headers = guest(s1)).let {
                it.status.value shouldBe 403
                parse(it.bodyAsText()).str("code") shouldBe "share.register_disabled"
            }
            parse(call(get, "/share/$closed").bodyAsText()).str("guestsMayRegister") shouldBe "false"
            val (open, session) = joinLink(shoot, t, "Lando C.", """{"role":"client","guestsMayRegister":true}""")
            parse(call(get, "/share/$open").bodyAsText()).str("guestsMayRegister") shouldBe "true"
            call(put, "/assets/$asset/rating", """{"stars":5}""", headers = guest(session)).status.value shouldBe 200
            call(post, "/share/$open/register", body).status.value shouldBe 401
            val bad =
                call(post, "/share/$open/register", """{"email":"nope","password":"short"}""", headers = guest(session))
            bad.status.value shouldBe 422
            val r = call(post, "/share/$open/register", body, headers = guest(session))
            r.status.value shouldBe 201
            conforms("/share/{token}/register", "post", r, "User")
            parse(r.bodyAsText()).let {
                it.str("role") shouldBe "client"
                it.str("displayName") shouldBe "Lando Calrissian"
                it.str("email") shouldBe "lando@example.org"
            }
            val cookie = cookieOf(r)
            call(get, "/me", cookie = cookie).status.value shouldBe 200
            parse(call(get, "/share/$open/me", headers = guest(session)).bodyAsText()).str("hasAccount") shouldBe "true"
            parse(call(get, "/assets/$asset", headers = guest(session)).bodyAsText()).str("review", "stars") shouldBe
                "5.0"
            members(t, shoot).single { it.str("email") == "lando@example.org" }.str("kind") shouldBe "member"
            // the address is taken now, and a session cannot register twice
            call(post, "/share/$open/register", body, headers = guest(session)).status.value shouldBe 409
            val s3 =
                parse(
                    call(post, "/share/$open/session", """{"displayName":"Rey"}""").bodyAsText(),
                ).str("sessionToken")!!
            call(post, "/share/$open/register", body, headers = guest(s3)).status.value shouldBe 409
        }

    @Test
    fun `a signed in client claims a guest session, and the newer mark of two stays`() =
        apiTest {
            val t = token("han")
            val shoot = newShoot(t, "Summer")
            val asset = photo(t, shoot)
            invite(t, shoot, "pat@example.org", "client")
            val client = cookieOf(accept(harness.tokenOfLastMail()))
            val (link, session) = joinLink(shoot, t, "Pat on the phone")
            // the account marked the photo earlier on a laptop, the guest later
            val laptop =
                parse(
                    call(post, "/share/$link/session", """{"displayName":"x"}""", cookie = client).bodyAsText(),
                ).str("sessionToken")!!
            call(put, "/assets/$asset/rating", """{"stars":2}""", headers = guest(laptop)).status.value shouldBe 200
            harness.clock.advance(Duration.ofMinutes(5))
            call(put, "/assets/$asset/rating", """{"stars":5}""", headers = guest(session)).status.value shouldBe 200
            val r = call(post, "/share/$link/claim", cookie = client, headers = guest(session))
            r.status.value shouldBe 200
            conforms("/share/{token}/claim", "post", r, "User")
            parse(r.bodyAsText()).str("email") shouldBe "pat@example.org"
            parse(call(get, "/assets/$asset", headers = guest(laptop)).bodyAsText()).str("review", "stars") shouldBe
                "5.0"
            parse(call(get, "/assets/$asset", cookie = t).bodyAsText()).str("review", "stars") shouldBe "5.0"
            // claiming twice does nothing more
            call(post, "/share/$link/claim", cookie = client, headers = guest(session)).status.value shouldBe 200
            // somebody who is not a client, no sign-in, no guest, or another link
            call(post, "/share/$link/claim", cookie = t, headers = guest(session)).status.value shouldBe 403
            call(post, "/share/$link/claim", headers = guest(session)).status.value shouldBe 401
            // a session that is the account takes the account's name
            call(patch, "/share/$link/me", """{"displayName":"Someone"}""", headers = guest(session)).let {
                it.status.value shouldBe 409
                it.bodyAsText() shouldContain "share.session_is_account"
            }
            call(post, "/share/$link/claim", cookie = client).status.value shouldBe 401
            val other = newShoot(t, "Other")
            val (otherLink, _) = joinLink(other, t, "Rey")
            call(post, "/share/$otherLink/claim", cookie = client, headers = guest(session)).status.value shouldBe 401
            // another account cannot take a claimed session
            invite(t, shoot, "sam@example.org", "client")
            val sam = cookieOf(accept(harness.tokenOfLastMail(), "Sam"))
            call(post, "/share/$link/claim", cookie = sam, headers = guest(session)).status.value shouldBe 409
        }

    @Test
    fun `a link says whether guests may make accounts`() =
        apiTest {
            val t = token("han")
            val shoot = newShoot(t)
            val made = parse(call(post, "/shoots/$shoot/shares", """{"role":"client"}""", cookie = t).bodyAsText())
            made.str("guestsMayRegister") shouldBe "false"
            val patched = call(patch, "/shares/${made.str("id")}", """{"guestsMayRegister":true}""", cookie = t)
            conforms("/shares/{shareId}", "patch", patched, "ShareLink")
            parse(patched.bodyAsText()).str("guestsMayRegister") shouldBe "true"
            call(
                patch,
                "/shares/${made.str("id")}",
                """{"guestsMayRegister":"yes"}""",
                cookie = t,
            ).status.value shouldBe
                422
        }
}
