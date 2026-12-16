// SPDX-License-Identifier: AGPL-3.0-only
package app.shootbox.adapters.outbound.persistence

import app.shootbox.application.ShootLookRepository
import app.shootbox.domain.ShootId
import app.shootbox.domain.ShootLook
import app.shootbox.domain.Theme
import org.jetbrains.exposed.v1.core.ResultRow
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.jdbc.Database
import org.jetbrains.exposed.v1.jdbc.deleteWhere
import org.jetbrains.exposed.v1.jdbc.insert
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import org.jetbrains.exposed.v1.jdbc.update
import java.time.Instant

class ExposedShootLookRepository(
    private val db: Database,
) : ShootLookRepository {
    override fun find(shootId: ShootId): ShootLook? =
        transaction(db) {
            ShootLooks
                .selectAll()
                .where { ShootLooks.shootId eq shootId.value }
                .singleOrNull()
                ?.toLook()
        }

    override fun save(
        shootId: ShootId,
        look: ShootLook,
        at: Instant,
    ) {
        transaction(db) {
            if (look.isEmpty) {
                ShootLooks.deleteWhere { ShootLooks.shootId eq shootId.value }
                return@transaction
            }
            val updated = ShootLooks.update({ ShootLooks.shootId eq shootId.value }) { fill(it, look, at) }
            if (updated == 0) {
                ShootLooks.insert {
                    it[ShootLooks.shootId] = shootId.value
                    fill(it, look, at)
                }
            }
        }
    }

    private fun fill(
        it: org.jetbrains.exposed.v1.core.statements.UpdateBuilder<*>,
        l: ShootLook,
        at: Instant,
    ) {
        it[ShootLooks.galleryTitle] = l.galleryTitle
        it[ShootLooks.studioName] = l.studioName
        it[ShootLooks.theme] = l.theme?.wire
        it[ShootLooks.accentColor] = l.accentColor
        it[ShootLooks.proofingBrightness] = l.proofingCanvasBrightness
        it[ShootLooks.showColorProfile] = l.showColorProfile
        it[ShootLooks.updatedAt] = at.toEpochMilli()
    }

    private fun ResultRow.toLook() =
        ShootLook(
            galleryTitle = this[ShootLooks.galleryTitle],
            studioName = this[ShootLooks.studioName],
            theme = this[ShootLooks.theme]?.let(Theme::fromWire),
            accentColor = this[ShootLooks.accentColor],
            proofingCanvasBrightness = this[ShootLooks.proofingBrightness],
            showColorProfile = this[ShootLooks.showColorProfile],
        )
}
