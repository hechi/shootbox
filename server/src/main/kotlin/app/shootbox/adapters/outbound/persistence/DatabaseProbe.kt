// SPDX-License-Identifier: AGPL-3.0-only
package app.shootbox.adapters.outbound.persistence

import app.shootbox.application.HealthProbe
import app.shootbox.application.Status
import javax.sql.DataSource

/** UP when the database answers a trivial query. */
class DatabaseProbe(
    private val dataSource: DataSource,
) : HealthProbe {
    override val name = "database"

    override fun check(): Status =
        runCatching {
            dataSource.connection.use { c ->
                c.createStatement().use { st -> st.executeQuery("SELECT 1").use { it.next() } }
            }
        }.fold({ if (it) Status.UP else Status.DOWN }, { Status.DOWN })
}
