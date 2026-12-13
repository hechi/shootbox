// SPDX-License-Identifier: AGPL-3.0-only
package app.shootbox.adapters.inbound.http

import app.shootbox.domain.OrgId
import app.shootbox.domain.Role
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldStartWith
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import kotlinx.serialization.json.jsonArray
import org.junit.jupiter.api.Test
import java.time.Duration

class TeamApiTest {
    private val get = HttpMethod.Get
    private val post = HttpMethod.Post
    private val patch = HttpMethod.Patch
    private val delete = HttpMethod.Delete

    private fun cookieOf(r: HttpResponse) =
        r.headers[HttpHeaders.SetCookie]!!.substringAfter("$SESSION_COOKIE=").substringBefore(';')

    private suspend fun Api.invite(
        t: String,
        email: String,
        role: String,
    ) = call(post, "/org/members", """{"email":"$email","role":"$role"}""", cookie = t)

    private fun ApiHarness.lastToken() =
        mail.sent
            .last()
            .body
            .substringAfter("/join/")
            .substringBefore("\n")
            .trim()

    private suspend fun Api.accept(
        token: String,
        name: String = "Poe Dameron",
        password: String = "a long passphrase here",
    ) = call(post, "/team-invitations/$token/accept", """{"displayName":"$name","password":"$password"}""")

    private suspend fun Api.team(t: String) = parse(call(get, "/org/members", cookie = t).bodyAsText()).items()

    private fun ApiHarness.admin(): String {
        addUser("poe", "Poe D.", Role.ADMIN, OrgId("00000000-0000-4000-8000-000000000001"))
        return "poe"
    }

    @Test
    fun `the team lists its people with who asks, and who may read it`() =
        apiTest {
            harness.admin()
            val r = call(get, "/org/members", cookie = token("han"))
            r.status.value shouldBe 200
            conforms("/org/members", "get", r, null)
            r.headers["Cache-Control"] shouldBe "no-store"
            val rows = parse(r.bodyAsText()).items()
            rows.map { it.str("displayName") } shouldBe listOf("Han Solo", "Rey P.", "Poe D.")
            rows.map { it.str("role") } shouldBe listOf("owner", "collaborator", "admin")
            rows.map { it.str("isYou") } shouldBe listOf("true", "false", "false")
            rows.all { it.str("status") == "active" } shouldBe true
            // a collaborator reads it, a client and a stranger do not, and the other organization has its own
            call(get, "/org/members", cookie = token("rey")).status.value shouldBe 200
            call(get, "/org/members", cookie = token("leia")).status.value shouldBe 403
            call(get, "/org/members").status.value shouldBe 401
            team(token("lando")).map { it.str("displayName") } shouldBe listOf("Lando C.")
        }

    @Test
    fun `an owner invites a collaborator by email, who joins and sees every shoot`() =
        apiTest {
            val t = token("han")
            val shoot = newShoot(t, "Summer")
            val r = invite(t, "Ren@Example.org", "collaborator")
            r.status.value shouldBe 201
            conforms("/org/members", "post", r, "TeamInviteResult")
            parse(r.bodyAsText()).let {
                it.str("emailSent") shouldBe "true"
                it.str("acceptUrl") shouldBe null
                it.str("member", "status") shouldBe "invited"
                it.str("member", "email") shouldBe "ren@example.org"
            }
            harness.mail.sent.single().let {
                it.to shouldBe "ren@example.org"
                it.body shouldContain "Han Solo invited you to join the team at Rebel Photo."
                it.body shouldContain "http://localhost/join/"
            }
            team(t).last().str("status") shouldBe "invited"
            val link = harness.lastToken()
            val info = call(get, "/team-invitations/$link")
            conforms("/team-invitations/{token}", "get", info, "TeamInvitationInfo")
            parse(info.bodyAsText()).let {
                it.str("role") shouldBe "collaborator"
                it.str("email") shouldBe "ren@example.org"
                it.str("invitedBy") shouldBe "Han Solo"
                it.str("studioName") shouldBe "Rebel Photo"
            }
            val ok = accept(link, "Ren K.")
            ok.status.value shouldBe 200
            conforms("/team-invitations/{token}/accept", "post", ok, "User")
            val cookie = cookieOf(ok)
            parse(ok.bodyAsText()).str("role") shouldBe "collaborator"
            // a member of the team, not of single shoots: every shoot is theirs
            parse(call(get, "/shoots", cookie = cookie).bodyAsText()).items().map { it.str("id") } shouldBe
                listOf(shoot)
            team(t).filter { it.str("email") == "ren@example.org" }.map { it.str("status") } shouldBe listOf("active")
            call(get, "/team-invitations/$link").status.value shouldBe 410
            accept(link).status.value shouldBe 410
            // and it is in the list of people of every shoot
            parse(
                call(get, "/shoots/$shoot/members", cookie = t).bodyAsText(),
            ).items().map { it.str("displayName") } shouldContain
                "Ren K."
        }

    @Test
    fun `without a mail server, or when it fails, the inviter gets the address`() =
        apiTest {
            val t = token("han")
            harness.mail.configured = false
            parse(invite(t, "a@example.org", "admin").bodyAsText()).let {
                it.str("emailSent") shouldBe "false"
                it.str("acceptUrl")!! shouldStartWith "http://localhost/join/"
            }
            harness.mail.configured = true
            harness.mail.failing = true
            val second = parse(invite(t, "b@example.org", "collaborator").bodyAsText())
            second.str("emailSent") shouldBe "false"
            accept(second.str("acceptUrl")!!.substringAfter("/join/")).status.value shouldBe 200
        }

    @Test
    fun `who may invite whom, and what is refused`() =
        apiTest {
            val owner = token("han")
            val admin = token(harness.admin())

            suspend fun refused(
                t: String,
                body: String,
            ): List<String> {
                val r = call(post, "/org/members", body, cookie = t)
                r.status.value shouldBe 422
                return parse(r.bodyAsText()).field("errors").jsonArray.map { it.str("code")!! }
            }
            refused(owner, """{"email":"nope","role":"admin"}""") shouldBe listOf("team.email.invalid")
            refused(owner, """{"email":"a@example.org","role":"owner"}""") shouldBe listOf("team.role.invalid")
            refused(owner, """{"email":"a@example.org","role":"client"}""") shouldBe listOf("team.role.invalid")
            refused(owner, """{"role":"admin"}""") shouldBe listOf("team.email.invalid")
            listOf("team.email.invalid", "team.role.invalid").take(1) + "team.role.invalid"
            // an owner invites an admin, an admin only collaborators, a collaborator nobody
            invite(owner, "a@example.org", "admin").status.value shouldBe 201
            invite(admin, "b@example.org", "admin").status.value shouldBe 403
            invite(admin, "b@example.org", "collaborator").status.value shouldBe 201
            invite(token("rey"), "c@example.org", "collaborator").status.value shouldBe 403
            invite(token("leia"), "c@example.org", "collaborator").status.value shouldBe 403
            call(post, "/org/members", """{"email":"c@example.org","role":"collaborator"}""").status.value shouldBe 401
            val key =
                parse(
                    call(post, "/api-keys", """{"name":"k","scopes":["read","write"]}""", cookie = owner).bodyAsText(),
                ).str("secret")!!
            call(
                post,
                "/org/members",
                """{"email":"c@example.org","role":"collaborator"}""",
                bearer = key,
            ).status.value shouldBe
                403
            // an address that has an account, or an invitation
            invite(owner, "rey@rebels.example", "collaborator").let {
                it.status.value shouldBe 409
                parse(it.bodyAsText()).str("code") shouldBe "team.email_taken"
            }
            invite(owner, "A@example.org", "collaborator").let {
                it.status.value shouldBe 409
                parse(it.bodyAsText()).str("code") shouldBe "team.invited"
            }
            // a person who is on single shoots only is not on the team and has no say in it
            val shoot = newShoot(owner)
            call(
                post,
                "/shoots/$shoot/members",
                """{"email":"ren@example.org","role":"collaborator"}""",
                cookie = owner,
            )
            val scoped =
                cookieOf(
                    call(
                        post,
                        "/invitations/${harness.mail.sent.last().body.substringAfter(
                            "/invite/",
                        ).substringBefore("\n").trim()}/accept",
                        """{"displayName":"Ren","password":"a long passphrase here"}""",
                    ),
                )
            call(get, "/org/members", cookie = scoped).status.value shouldBe 403
            invite(scoped, "d@example.org", "collaborator").status.value shouldBe 403
            team(owner).none { it.str("displayName") == "Ren" } shouldBe true
        }

    @Test
    fun `roles change within what the one who changes them may grant`() =
        apiTest {
            val owner = token("han")
            val admin = token(harness.admin())
            val rey = team(owner).first { it.str("displayName") == "Rey P." }.str("id")!!
            val poe = team(owner).first { it.str("displayName") == "Poe D." }.str("id")!!
            val han = team(owner).first { it.str("isYou") == "true" }.str("id")!!
            // an owner makes a collaborator an admin and back
            val up = call(patch, "/org/members/$rey", """{"role":"admin"}""", cookie = owner)
            up.status.value shouldBe 200
            conforms("/org/members/{memberId}", "patch", up, "TeamMember")
            parse(up.bodyAsText()).str("role") shouldBe "admin"
            // an admin cannot touch an admin, nor make one
            call(patch, "/org/members/$rey", """{"role":"collaborator"}""", cookie = admin).status.value shouldBe 403
            call(patch, "/org/members/$rey", """{"disabled":true}""", cookie = admin).status.value shouldBe 403
            call(patch, "/org/members/$rey", """{"role":"collaborator"}""", cookie = owner).status.value shouldBe 200
            call(patch, "/org/members/$rey", """{"role":"admin"}""", cookie = admin).status.value shouldBe 403
            // nobody changes an owner or themselves, and a collaborator changes nobody
            call(patch, "/org/members/$han", """{"role":"admin"}""", cookie = owner).status.value shouldBe 403
            call(patch, "/org/members/$han", """{"disabled":true}""", cookie = admin).status.value shouldBe 403
            call(patch, "/org/members/$poe", """{"role":"collaborator"}""", cookie = admin).status.value shouldBe 403
            call(patch, "/org/members/$poe", """{"disabled":true}""", cookie = admin).status.value shouldBe 403
            call(patch, "/org/members/$poe", """{"role":"collaborator"}""", cookie = token("rey")).status.value shouldBe
                403
            // wrong things
            call(patch, "/org/members/$rey", """{"role":"owner"}""", cookie = owner).status.value shouldBe 422
            call(patch, "/org/members/$rey", """{"role":"client"}""", cookie = owner).status.value shouldBe 422
            call(patch, "/org/members/$rey", """{"disabled":"yes"}""", cookie = owner).status.value shouldBe 422
            call(patch, "/org/members/nobody", """{"role":"admin"}""", cookie = owner).status.value shouldBe 404
            call(patch, "/org/members/$rey", """{"role":"admin"}""", cookie = token("lando")).status.value shouldBe 404
            call(patch, "/org/members/$rey", """{"role":"admin"}""").status.value shouldBe 401
            // the client account is not on the team
            val leia =
                harness.users
                    .findByEmail("leia@rebels.example")!!
                    .user.id.value
            call(patch, "/org/members/$leia", """{"disabled":true}""", cookie = owner).status.value shouldBe 404
            team(owner).first { it.str("id") == rey }.str("role") shouldBe "collaborator"
        }

    @Test
    fun `a disabled person cannot work, keeps their name in the list and comes back when enabled`() =
        apiTest {
            val owner = token("han")
            val admin = token(harness.admin())
            val shoot = newShoot(owner, "Summer")
            val rey = token("rey")
            val reyId = team(owner).first { it.str("displayName") == "Rey P." }.str("id")!!
            val key =
                parse(
                    call(post, "/api-keys", """{"name":"k","scopes":["read"]}""", cookie = rey).bodyAsText(),
                ).str("secret")!!
            call(get, "/shoots", cookie = rey).status.value shouldBe 200
            call(get, "/shoots", bearer = key).status.value shouldBe 200
            // the admin disables the collaborator: the session and the key stop at once
            val off = call(patch, "/org/members/$reyId", """{"disabled":true}""", cookie = admin)
            off.status.value shouldBe 200
            parse(off.bodyAsText()).str("status") shouldBe "disabled"
            call(get, "/shoots", cookie = rey).status.value shouldBe 401
            call(get, "/shoots", bearer = key).status.value shouldBe 401
            call(
                post,
                "/auth/login",
                """{"email":"rey@rebels.example","password":"${ApiHarness.PASSWORD}"}""",
            ).status.value shouldBe
                401
            team(owner).first { it.str("id") == reyId }.let {
                it.str("status") shouldBe "disabled"
                it.str("displayName") shouldBe "Rey P."
            }
            // a disabled person is not among those who see the shoot
            parse(
                call(get, "/shoots/$shoot/members", cookie = owner).bodyAsText(),
            ).items().map { it.str("displayName") } shouldBe
                listOf("Han Solo", "Poe D.")
            // enabled again, they sign in again
            call(patch, "/org/members/$reyId", """{"disabled":false}""", cookie = admin).status.value shouldBe 200
            call(
                post,
                "/auth/login",
                """{"email":"rey@rebels.example","password":"${ApiHarness.PASSWORD}"}""",
            ).status.value shouldBe
                200
            team(owner).first { it.str("id") == reyId }.str("status") shouldBe "active"
        }

    @Test
    fun `an invitation is withdrawn, and a person who joined is disabled instead`() =
        apiTest {
            val owner = token("han")
            val admin = token(harness.admin())
            val id = parse(invite(owner, "a@example.org", "collaborator").bodyAsText()).str("member", "id")!!
            val link = harness.lastToken()
            val adminInvite = parse(invite(owner, "b@example.org", "admin").bodyAsText()).str("member", "id")!!
            call(delete, "/org/members/$adminInvite", cookie = admin).status.value shouldBe 403
            call(delete, "/org/members/$id", cookie = token("rey")).status.value shouldBe 403
            call(delete, "/org/members/$id", cookie = admin).status.value shouldBe 204
            call(get, "/team-invitations/$link").let {
                it.status.value shouldBe 410
                parse(it.bodyAsText()).str("code") shouldBe "invitation.withdrawn"
            }
            call(delete, "/org/members/$id", cookie = owner).status.value shouldBe 404
            team(owner).none { it.str("email") == "a@example.org" } shouldBe true
            val rey = team(owner).first { it.str("displayName") == "Rey P." }.str("id")!!
            call(delete, "/org/members/$rey", cookie = owner).let {
                it.status.value shouldBe 422
                parse(it.bodyAsText()).field("errors").jsonArray.map { e -> e.str("code") } shouldBe
                    listOf("team.use_disable")
            }
            call(delete, "/org/members/nobody", cookie = owner).status.value shouldBe 404
            // inviting the same address again works after the withdrawal
            invite(owner, "a@example.org", "collaborator").status.value shouldBe 201
        }

    @Test
    fun `an invitation to the team needs a name and a long password, and runs out`() =
        apiTest {
            val owner = token("han")
            invite(owner, "a@example.org", "admin")
            val link = harness.lastToken()
            call(
                post,
                "/team-invitations/$link/accept",
                """{"displayName":"","password":"a long passphrase here"}""",
            ).status.value shouldBe
                422
            call(
                post,
                "/team-invitations/$link/accept",
                """{"displayName":"Pat","password":"short"}""",
            ).status.value shouldBe
                422
            harness.users.findByEmail("a@example.org") shouldBe null
            // the address got an account in the meantime: the invitation can no longer make one
            harness.users.create(
                app.shootbox.domain.User(
                    app.shootbox.domain.UserId(
                        java.util.UUID
                            .randomUUID()
                            .toString(),
                    ),
                    OrgId("00000000-0000-4000-8000-000000000002"),
                    "a@example.org",
                    "Somebody",
                    Role.CLIENT,
                    createdAt = harness.clock.now,
                ),
                null,
            )
            accept(link).let {
                it.status.value shouldBe 409
                parse(it.bodyAsText()).str("code") shouldBe "team.email_taken"
            }
            invite(owner, "b@example.org", "collaborator")
            val old = harness.lastToken()
            harness.clock.advance(Duration.ofDays(15))
            call(get, "/team-invitations/$old").let {
                it.status.value shouldBe 410
                parse(it.bodyAsText()).str("code") shouldBe "invitation.expired"
            }
            team(token("han")).none { it.str("status") == "invited" } shouldBe true
            call(get, "/team-invitations/${"x".repeat(43)}").status.value shouldBe 404
        }

    @Test
    fun `the page of an invitation to the team is rate limited per address`() =
        apiTest {
            repeat(20) { call(get, "/team-invitations/${"y".repeat(43)}").status.value shouldBe 404 }
            call(get, "/team-invitations/${"y".repeat(43)}").status.value shouldBe 429
        }

    @Test
    fun `changes of the team are in the audit log`() =
        apiTest {
            val owner = token("han")
            val reyId = team(owner).first { it.str("displayName") == "Rey P." }.str("id")!!
            invite(owner, "a@example.org", "collaborator")
            accept(harness.lastToken(), "Alex")
            call(patch, "/org/members/$reyId", """{"role":"admin"}""", cookie = owner)
            call(patch, "/org/members/$reyId", """{"disabled":true}""", cookie = owner)
            call(patch, "/org/members/$reyId", """{"disabled":false}""", cookie = owner)
            val actions =
                harness.persistence.dataSource.connection.use { c ->
                    c
                        .createStatement()
                        .executeQuery(
                            "SELECT action FROM audit_log WHERE action LIKE 'team.%' ORDER BY at, rowid",
                        ).use { rs ->
                            generateSequence { if (rs.next()) rs.getString(1) else null }.toList()
                        }
                }
            actions shouldBe listOf("team.invited", "team.joined", "team.role_changed", "team.disabled", "team.enabled")
        }
}
