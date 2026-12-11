// SPDX-License-Identifier: AGPL-3.0-only
package app.shootbox.adapters.outbound.storage

import app.shootbox.application.Status
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path

class StorageDirProbeTest {
    @Test
    fun `up for a writable directory and leaves no files behind`(
        @TempDir dir: Path,
    ) {
        StorageDirProbe(dir).check() shouldBe Status.UP
        Files.list(dir).use { it.count() } shouldBe 0
    }

    @Test
    fun `down for a missing directory`(
        @TempDir dir: Path,
    ) {
        StorageDirProbe(dir.resolve("missing")).check() shouldBe Status.DOWN
    }
}
