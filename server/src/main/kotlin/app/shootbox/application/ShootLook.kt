// SPDX-License-Identifier: AGPL-3.0-only
package app.shootbox.application

import app.shootbox.domain.Branding
import app.shootbox.domain.FieldError
import app.shootbox.domain.OrgId
import app.shootbox.domain.Policy
import app.shootbox.domain.ShootId
import app.shootbox.domain.ShootLook
import app.shootbox.domain.Theme
import app.shootbox.domain.ValidationException
import java.time.Clock
import java.time.Instant
import java.time.temporal.ChronoUnit

interface ShootLookRepository {
    fun find(shootId: ShootId): ShootLook?

    /** Replaces the look of the shoot. An empty look removes the row. */
    fun save(
        shootId: ShootId,
        look: ShootLook,
        at: Instant,
    )
}

/**
 * What a request changes. A field that is absent stays as it is; `null` takes the gallery back to the studio's value
 * (the title back to the name of the shoot).
 */
data class ShootLookUpdate(
    val galleryTitle: Change<String> = Change.Absent,
    val studioName: Change<String> = Change.Absent,
    val theme: Change<Theme> = Change.Absent,
    val accentColor: Change<String> = Change.Absent,
    val proofingCanvasBrightness: Change<Int> = Change.Absent,
    val showColorProfile: Change<Boolean> = Change.Absent,
)

/** What the dialog of screen 45 shows: the look of the gallery and the studio's values beside it. */
data class ShootLookView(
    val shootName: String,
    val look: ShootLook,
    /** The organization's branding; its [Branding.studioName] is the name of the organization when it set none. */
    val studio: Branding,
)

/** The look of one gallery. Everybody who may change a shoot may change its look. */
class ShootLookService(
    private val shoots: ShootRepository,
    private val repo: ShootLookRepository,
    private val audit: AuditLog,
    private val ids: IdGenerator,
    private val clock: Clock,
    private val brandingOf: (OrgId) -> Branding = { Branding() },
    private val studioNameOf: (OrgId) -> String? = { null },
) {
    private fun now() = clock.instant().truncatedTo(ChronoUnit.MILLIS)

    /** The look of a gallery, none until it has saved some. Not checked: guests need it too. */
    fun forShoot(id: ShootId): ShootLook? = repo.find(id)

    private fun studioOf(org: OrgId): Branding {
        val b = brandingOf(org)
        return b.copy(studioName = b.studioName ?: studioNameOf(org))
    }

    fun get(
        p: Principal,
        id: ShootId,
    ): ShootLookView {
        if (!Policy.canViewShoots(p.user.role)) forbidden()
        if (!p.allowsShoot(id)) notFound("shoot.not_found")
        val shoot = shoots.find(p.user.orgId, id)?.shoot ?: notFound("shoot.not_found")
        return ShootLookView(shoot.name, repo.find(id) ?: ShootLook(), studioOf(p.user.orgId))
    }

    fun update(
        p: Principal,
        id: ShootId,
        change: ShootLookUpdate,
    ): ShootLookView {
        if (!Policy.canManageShoots(p.user.role)) forbidden()
        if (!p.allowsShoot(id)) notFound("shoot.not_found")
        val shoot = shoots.find(p.user.orgId, id)?.shoot ?: notFound("shoot.not_found")
        val studio = studioOf(p.user.orgId)
        val before = repo.find(id) ?: ShootLook()
        val after = apply(before, change, shoot.name, studio)
        if (after != before) {
            repo.save(id, after, now())
            audit.record(
                AuditEntry(
                    ids.newId(),
                    p.user.orgId,
                    id,
                    p.actor,
                    "shoot.look_changed",
                    mapOf("fields" to changedFields(before, after).joinToString(",")),
                    now(),
                ),
            )
        }
        return ShootLookView(shoot.name, after, studio)
    }

    /** A value equal to the studio's (or the shoot's name) is stored as not set: it keeps following. */
    private fun apply(
        before: ShootLook,
        c: ShootLookUpdate,
        shootName: String,
        studio: Branding,
    ): ShootLook {
        val errors = mutableListOf<FieldError>()
        val title = text(c.galleryTitle, before.galleryTitle, "galleryTitle", ShootLook.MAX_TITLE, errors)
        val name = text(c.studioName, before.studioName, "studioName", Branding.MAX_NAME, errors)
        val accent = accent(c.accentColor, before.accentColor, errors)
        val brightness = pick(c.proofingCanvasBrightness, before.proofingCanvasBrightness)
        if (brightness != null && brightness !in 0..MAX_BRIGHTNESS) {
            errors += FieldError("proofingCanvasBrightness", "branding.brightness.range")
        }
        if (errors.isNotEmpty()) throw ValidationException(errors)
        return ShootLook(
            galleryTitle = title?.takeUnless { it == shootName },
            studioName = name?.takeUnless { it == studio.studioName },
            theme = pick(c.theme, before.theme)?.takeUnless { it == studio.theme },
            accentColor = accent?.takeUnless { it == studio.accentColor },
            proofingCanvasBrightness = brightness?.takeUnless { it == studio.proofingCanvasBrightness },
            showColorProfile =
                pick(c.showColorProfile, before.showColorProfile)?.takeUnless { it == studio.showColorProfile },
        )
    }

    private fun <T> pick(
        change: Change<T>,
        current: T?,
    ): T? =
        when (change) {
            Change.Absent -> current
            is Change.Value -> change.value
        }

    private fun text(
        change: Change<String>,
        current: String?,
        field: String,
        max: Int,
        errors: MutableList<FieldError>,
    ): String? {
        val value =
            when (change) {
                Change.Absent -> current
                is Change.Value -> change.value?.trim()?.ifEmpty { null }
            }
        if ((value?.length ?: 0) > max) errors += FieldError(field, "look.$field.too_long")
        return value
    }

    private fun accent(
        change: Change<String>,
        current: String?,
        errors: MutableList<FieldError>,
    ): String? =
        when (change) {
            Change.Absent -> current
            is Change.Value ->
                change.value
                    ?.also {
                        if (!Branding.ACCENT.matches(it)) errors += FieldError("accentColor", "branding.accent.invalid")
                    }?.uppercase()
        }

    private fun changedFields(
        a: ShootLook,
        b: ShootLook,
    ) = buildList {
        if (a.galleryTitle != b.galleryTitle) add("galleryTitle")
        if (a.studioName != b.studioName) add("studioName")
        if (a.theme != b.theme) add("theme")
        if (a.accentColor != b.accentColor) add("accentColor")
        if (a.proofingCanvasBrightness != b.proofingCanvasBrightness) add("proofingCanvasBrightness")
        if (a.showColorProfile != b.showColorProfile) add("showColorProfile")
    }

    private companion object {
        const val MAX_BRIGHTNESS = 100
    }
}
