// SPDX-License-Identifier: AGPL-3.0-only
package app.shootbox.adapters.outbound.persistence

import app.shootbox.application.BrandingRepository
import app.shootbox.domain.Branding
import app.shootbox.domain.OrgId
import app.shootbox.domain.Theme
import org.jetbrains.exposed.v1.core.ResultRow
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.jdbc.Database
import org.jetbrains.exposed.v1.jdbc.insert
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import org.jetbrains.exposed.v1.jdbc.update
import java.time.Instant

class ExposedBrandingRepository(
    private val db: Database,
) : BrandingRepository {
    override fun find(orgId: OrgId): Branding? =
        transaction(db) {
            OrgBranding
                .selectAll()
                .where { OrgBranding.orgId eq orgId.value }
                .singleOrNull()
                ?.toBranding()
        }

    override fun save(
        orgId: OrgId,
        branding: Branding,
        at: Instant,
    ) {
        transaction(db) {
            val updated =
                OrgBranding.update({ OrgBranding.orgId eq orgId.value }) { fill(it, branding, at) }
            if (updated == 0) {
                OrgBranding.insert {
                    it[OrgBranding.orgId] = orgId.value
                    fill(it, branding, at)
                }
            }
        }
    }

    private fun fill(
        it: org.jetbrains.exposed.v1.core.statements.UpdateBuilder<*>,
        b: Branding,
        at: Instant,
    ) {
        it[OrgBranding.theme] = b.theme.wire
        it[OrgBranding.accentColor] = b.accentColor
        it[OrgBranding.studioName] = b.studioName
        it[OrgBranding.proofingBrightness] = b.proofingCanvasBrightness
        it[OrgBranding.showColorProfile] = b.showColorProfile
        it[OrgBranding.softProof] = b.softProof
        it[OrgBranding.clientsSetTheme] = b.clientsMayChangeTheme
        it[OrgBranding.updatedAt] = at.toEpochMilli()
    }

    private fun ResultRow.toBranding() =
        Branding(
            theme = Theme.fromWire(this[OrgBranding.theme]) ?: Theme.DARK,
            accentColor = this[OrgBranding.accentColor],
            studioName = this[OrgBranding.studioName],
            proofingCanvasBrightness = this[OrgBranding.proofingBrightness],
            showColorProfile = this[OrgBranding.showColorProfile],
            softProof = this[OrgBranding.softProof],
            clientsMayChangeTheme = this[OrgBranding.clientsSetTheme],
        )
}
