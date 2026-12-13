// SPDX-License-Identifier: AGPL-3.0-only
package app.shootbox.application

import app.shootbox.domain.Email
import app.shootbox.domain.FieldError
import app.shootbox.domain.Role
import app.shootbox.domain.User
import app.shootbox.domain.UserId
import app.shootbox.domain.ValidationException
import java.time.Clock
import java.time.temporal.ChronoUnit

/** What a guest does to become an account: a signed-in client claims the session, or the guest makes an account. */
class GuestAccountService(
    private val guests: GuestService,
    private val users: UserRepository,
    private val auth: AuthService,
    private val claims: GuestClaims,
    private val hasher: PasswordHasher,
    private val limiter: RateLimiter,
    private val ids: IdGenerator,
    private val clock: Clock,
) {
    /** The signed-in client takes over the guest session: its picks, comments and drawings become theirs. */
    fun claim(
        token: String,
        address: String,
        guest: GuestPrincipal,
        account: Principal,
    ): User {
        guests.linkOf(token, address, guest)
        if (account.user.role != Role.CLIENT || account.isApiKey) forbidden("claim.client_only")
        if (guest.accountId != null && guest.accountId != account.user.id.value) conflict("claim.already_claimed")
        claims.claim(guest.sessionId, account.user.id)
        return account.user
    }

    /** Makes a client account for a guest of a link that allows it, and moves the guest's picks to it. */
    fun register(
        token: String,
        address: String,
        guest: GuestPrincipal,
        email: String?,
        password: String?,
        displayName: String?,
    ): Pair<User, LoginResult> {
        val link = guests.linkOf(token, address, guest)
        if (!link.guestsMayRegister) forbidden("share.register_disabled")
        if (guest.accountId != null) conflict("claim.already_claimed")
        if (!limiter.tryAcquire("register:ip:$address")) tooManyRequests("share.too_many_attempts")
        val errors =
            buildList {
                if (email == null || !Email.isValid(email)) add(FieldError("email", "user.email.invalid"))
                if ((password?.length ?: 0) <
                    BootstrapOwner.MIN_PASSWORD
                ) {
                    add(FieldError("password", "user.password.too_short"))
                }
                if ((displayName?.length ?: 0) >
                    MAX_DISPLAY_NAME
                ) {
                    add(FieldError("displayName", "user.display_name.invalid"))
                }
            }
        if (errors.isNotEmpty()) throw ValidationException(errors)
        val normalized = Email.normalize(email.orEmpty())
        if (users.findByEmail(normalized) != null) conflict("user.email_taken")
        val user =
            User(
                id = UserId(ids.newId()),
                orgId = guest.orgId,
                email = normalized,
                displayName = displayName?.trim()?.ifEmpty { null } ?: guest.displayName,
                role = Role.CLIENT,
                createdAt = clock.instant().truncatedTo(ChronoUnit.MILLIS),
            )
        users.create(user, hasher.hash(password.orEmpty()))
        claims.claim(guest.sessionId, user.id)
        return user to auth.startSession(user)
    }
}
