// SPDX-License-Identifier: AGPL-3.0-only
package app.shootbox.application

import app.shootbox.domain.Branding
import app.shootbox.domain.FieldError
import app.shootbox.domain.Theme
import app.shootbox.domain.UserAppearance
import app.shootbox.domain.UserId
import app.shootbox.domain.ValidationException
import java.time.Clock
import java.time.Instant
import java.time.temporal.ChronoUnit

interface UserAppearanceRepository {
    fun find(userId: UserId): UserAppearance?

    fun save(
        userId: UserId,
        appearance: UserAppearance,
        at: Instant,
    )
}

/** What a request changes. A field that is absent stays as it is; `null` for the accent takes the theme's own back. */
data class UserAppearanceUpdate(
    val theme: Theme? = null,
    val accentColor: Change<String> = Change.Absent,
)

/** How ShootBox looks for a user: each signed-in person reads and changes their own, with a browser session only. */
class UserAppearanceService(
    private val repo: UserAppearanceRepository,
    private val audit: AuditLog,
    private val ids: IdGenerator,
    private val clock: Clock,
) {
    private fun now() = clock.instant().truncatedTo(ChronoUnit.MILLIS)

    fun get(p: Principal): UserAppearance {
        if (p.isApiKey) forbidden("auth.session_required")
        return repo.find(p.user.id) ?: UserAppearance()
    }

    fun update(
        p: Principal,
        change: UserAppearanceUpdate,
    ): UserAppearance {
        val before = get(p)
        val after = apply(before, change)
        if (after != before) {
            repo.save(p.user.id, after, now())
            audit.record(
                AuditEntry(
                    ids.newId(),
                    p.user.orgId,
                    null,
                    p.actor,
                    "profile.appearance_changed",
                    mapOf("fields" to changedFields(before, after).joinToString(",")),
                    now(),
                ),
            )
        }
        return after
    }

    private fun apply(
        before: UserAppearance,
        c: UserAppearanceUpdate,
    ): UserAppearance {
        val errors = mutableListOf<FieldError>()
        val accent =
            when (val a = c.accentColor) {
                Change.Absent -> before.accentColor
                is Change.Value ->
                    a.value
                        ?.also {
                            if (!Branding.ACCENT.matches(it)) {
                                errors +=
                                    FieldError("accentColor", "appearance.accent.invalid")
                            }
                        }?.uppercase()
            }
        if (errors.isNotEmpty()) throw ValidationException(errors)
        return before.copy(theme = c.theme ?: before.theme, accentColor = accent)
    }

    private fun changedFields(
        a: UserAppearance,
        b: UserAppearance,
    ) = buildList {
        if (a.theme != b.theme) add("theme")
        if (a.accentColor != b.accentColor) add("accentColor")
    }
}
