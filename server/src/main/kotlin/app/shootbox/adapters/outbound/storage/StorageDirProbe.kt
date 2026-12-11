// SPDX-License-Identifier: AGPL-3.0-only
package app.shootbox.adapters.outbound.storage

import app.shootbox.application.HealthProbe
import app.shootbox.application.Status
import java.nio.file.Files
import java.nio.file.Path

/** Reports UP when the data directory exists and can be written to. */
class StorageDirProbe(
    private val dir: Path,
) : HealthProbe {
    override val name = "storage"

    override fun check(): Status {
        if (!Files.isDirectory(dir)) return Status.DOWN
        return runCatching {
            Files.deleteIfExists(Files.createTempFile(dir, ".probe", null))
            Status.UP
        }.getOrDefault(Status.DOWN)
    }
}
