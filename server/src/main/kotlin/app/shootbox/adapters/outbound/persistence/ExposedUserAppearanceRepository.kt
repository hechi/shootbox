// SPDX-License-Identifier: AGPL-3.0-only
package app.shootbox.adapters.outbound.persistence

import app.shootbox.application.UserAppearanceRepository
import app.shootbox.domain.Theme
import app.shootbox.domain.UserAppearance
import app.shootbox.domain.UserId
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.core.statements.UpdateBuilder
import org.jetbrains.exposed.v1.jdbc.Database
import org.jetbrains.exposed.v1.jdbc.insert
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import org.jetbrains.exposed.v1.jdbc.update
import java.time.Instant

class ExposedUserAppearanceRepository(
    private val db: Database,
) : UserAppearanceRepository {
    override fun find(userId: UserId): UserAppearance? =
        transaction(db) {
            UserAppearances
                .selectAll()
                .where { UserAppearances.userId eq userId.value }
                .singleOrNull()
                ?.let {
                    UserAppearance(
                        theme = Theme.fromWire(it[UserAppearances.theme]) ?: Theme.DARK,
                        accentColor = it[UserAppearances.accentColor],
                    )
                }
        }

    override fun save(
        userId: UserId,
        appearance: UserAppearance,
        at: Instant,
    ) {
        transaction(db) {
            val updated =
                UserAppearances.update(
                    { UserAppearances.userId eq userId.value },
                ) { fill(it, appearance, at) }
            if (updated == 0) {
                UserAppearances.insert {
                    it[UserAppearances.userId] = userId.value
                    fill(it, appearance, at)
                }
            }
        }
    }

    private fun fill(
        it: UpdateBuilder<*>,
        a: UserAppearance,
        at: Instant,
    ) {
        it[UserAppearances.theme] = a.theme.wire
        it[UserAppearances.accentColor] = a.accentColor
        it[UserAppearances.updatedAt] = at.toEpochMilli()
    }
}
