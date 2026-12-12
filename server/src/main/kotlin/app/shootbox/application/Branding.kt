// SPDX-License-Identifier: AGPL-3.0-only
package app.shootbox.application

import app.shootbox.domain.Branding
import app.shootbox.domain.FieldError
import app.shootbox.domain.OrgId
import app.shootbox.domain.Policy
import app.shootbox.domain.Theme
import app.shootbox.domain.ValidationException
import java.time.Clock
import java.time.Instant
import java.time.temporal.ChronoUnit

interface BrandingRepository {
    fun find(orgId: OrgId): Branding?

    fun save(
        orgId: OrgId,
        branding: Branding,
        at: Instant,
    )
}

/**
 * What a request changes. A field that is absent stays as it is; `null` for the two that can be unset takes them
 * back.
 */
data class BrandingUpdate(
    val theme: Theme? = null,
    val accentColor: Change<String> = Change.Absent,
    val studioName: Change<String> = Change.Absent,
    val proofingCanvasBrightness: Int? = null,
    val showColorProfile: Boolean? = null,
    val softProof: Boolean? = null,
    val clientsMayChangeTheme: Boolean? = null,
)

/** Branding of the organization: the team may read it, owners and admins change it. */
class BrandingService(
    private val repo: BrandingRepository,
    private val audit: AuditLog,
    private val ids: IdGenerator,
    private val clock: Clock,
) {
    private fun now() = clock.instant().truncatedTo(ChronoUnit.MILLIS)

    /** The branding of an organization, the default one until it has saved some. Not checked: guests need it too. */
    fun forOrg(orgId: OrgId): Branding = repo.find(orgId) ?: Branding()

    fun get(p: Principal): Branding {
        if (!Policy.canViewShoots(p.user.role)) forbidden()
        return forOrg(p.user.orgId)
    }

    fun update(
        p: Principal,
        change: BrandingUpdate,
    ): Branding {
        if (p.isApiKey) forbidden("auth.session_required")
        if (!Policy.canManageOrganization(p.user.role)) forbidden()
        val before = forOrg(p.user.orgId)
        val after = apply(before, change)
        if (after != before) {
            repo.save(p.user.orgId, after, now())
            audit.record(
                AuditEntry(
                    ids.newId(),
                    p.user.orgId,
                    null,
                    p.actor,
                    "branding.changed",
                    mapOf("fields" to changedFields(before, after).joinToString(",")),
                    now(),
                ),
            )
        }
        return after
    }

    private fun apply(
        before: Branding,
        c: BrandingUpdate,
    ): Branding {
        val errors = mutableListOf<FieldError>()
        val accent = accentOf(before, c.accentColor, errors)
        val name = nameOf(before, c.studioName, errors)
        val brightness = c.proofingCanvasBrightness ?: before.proofingCanvasBrightness
        if (brightness !in
            0..MAX_BRIGHTNESS
        ) {
            errors += FieldError("proofingCanvasBrightness", "branding.brightness.range")
        }
        if (errors.isNotEmpty()) throw ValidationException(errors)
        return before.copy(
            theme = c.theme ?: before.theme,
            accentColor = accent,
            studioName = name,
            proofingCanvasBrightness = brightness,
            showColorProfile = c.showColorProfile ?: before.showColorProfile,
            softProof = c.softProof ?: before.softProof,
            clientsMayChangeTheme = c.clientsMayChangeTheme ?: before.clientsMayChangeTheme,
        )
    }

    private fun accentOf(
        before: Branding,
        change: Change<String>,
        errors: MutableList<FieldError>,
    ): String? =
        when (change) {
            Change.Absent -> before.accentColor
            is Change.Value ->
                change.value
                    ?.also {
                        if (!Branding.ACCENT.matches(it)) errors += FieldError("accentColor", "branding.accent.invalid")
                    }?.uppercase()
        }

    private fun nameOf(
        before: Branding,
        change: Change<String>,
        errors: MutableList<FieldError>,
    ): String? {
        val name =
            when (change) {
                Change.Absent -> before.studioName
                is Change.Value -> change.value?.trim()?.ifEmpty { null }
            }
        if ((name?.length ?: 0) > Branding.MAX_NAME) errors += FieldError("studioName", "branding.name.too_long")
        return name
    }

    private fun changedFields(
        a: Branding,
        b: Branding,
    ) = buildList {
        if (a.theme != b.theme) add("theme")
        if (a.accentColor != b.accentColor) add("accentColor")
        if (a.studioName != b.studioName) add("studioName")
        if (a.proofingCanvasBrightness != b.proofingCanvasBrightness) add("proofingCanvasBrightness")
        if (a.showColorProfile != b.showColorProfile) add("showColorProfile")
        if (a.softProof != b.softProof) add("softProof")
        if (a.clientsMayChangeTheme != b.clientsMayChangeTheme) add("clientsMayChangeTheme")
    }

    private companion object {
        const val MAX_BRIGHTNESS = 100
    }
}
