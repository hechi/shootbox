// SPDX-License-Identifier: AGPL-3.0-only
package app.shootbox

import app.shootbox.adapters.inbound.http.shootboxModule
import app.shootbox.adapters.outbound.storage.StorageDirProbe
import app.shootbox.application.CheckHealth
import io.ktor.server.engine.embeddedServer
import io.ktor.server.netty.Netty
import java.nio.file.Files
import java.nio.file.Path

/** Composition root: the only place that wires adapters to ports. */
fun main() {
    val dataDir = Path.of(System.getenv("SHOOTBOX_DATA_DIR") ?: "data")
    Files.createDirectories(dataDir)
    val port = System.getenv("SHOOTBOX_PORT")?.toInt() ?: 8080
    val version = object {}.javaClass.`package`?.implementationVersion ?: "dev"
    val health = CheckHealth(listOf(StorageDirProbe(dataDir)))
    embeddedServer(Netty, port = port) { shootboxModule(health, version) }.start(wait = true)
}
