// SPDX-License-Identifier: AGPL-3.0-only
package app.shootbox.adapters.outbound.persistence

import app.shootbox.application.StorageUsageRepository
import app.shootbox.domain.OrgId
import org.jetbrains.exposed.v1.core.JoinType
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.core.sum
import org.jetbrains.exposed.v1.jdbc.Database
import org.jetbrains.exposed.v1.jdbc.select
import org.jetbrains.exposed.v1.jdbc.transactions.transaction

class ExposedStorageUsageRepository(
    private val db: Database,
) : StorageUsageRepository {
    override fun usedBytes(orgId: OrgId): Long =
        transaction(db) {
            val originals = Revisions.size.sum()
            val renditions = Renditions.size.sum()
            val a =
                Revisions
                    .join(Assets, JoinType.INNER, Revisions.assetId, Assets.id)
                    .join(Shoots, JoinType.INNER, Assets.shootId, Shoots.id)
                    .select(originals)
                    .where { Shoots.orgId eq orgId.value }
                    .singleOrNull()
                    ?.get(originals) ?: 0L
            val b =
                Renditions
                    .join(Assets, JoinType.INNER, Renditions.assetId, Assets.id)
                    .join(Shoots, JoinType.INNER, Assets.shootId, Shoots.id)
                    .select(renditions)
                    .where { Shoots.orgId eq orgId.value }
                    .singleOrNull()
                    ?.get(renditions) ?: 0L
            a + b
        }
}
