// SPDX-License-Identifier: AGPL-3.0-only
package app.shootbox.adapters.outbound.persistence

import app.shootbox.application.Status
import io.kotest.matchers.shouldBe
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.EnumSource

class DatabaseProbeTest {
    @ParameterizedTest
    @EnumSource(DbKind::class)
    fun `up while the pool is open, down after it is closed`(kind: DbKind) {
        val p = Databases.fresh(kind)
        DatabaseProbe(p.dataSource).check() shouldBe Status.UP
        p.close()
        DatabaseProbe(p.dataSource).check() shouldBe Status.DOWN
    }
}
