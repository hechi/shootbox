// SPDX-License-Identifier: AGPL-3.0-only
package app.shootbox.architecture

import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import java.io.File

/** Hexagonal rule: dependencies point inward. domain <- application <- adapters. */
class DependencyRuleTest {
    private val root = File(System.getProperty("project.root"), "src/main/kotlin/app/shootbox")

    private fun imports(layer: String): List<Pair<String, String>> =
        File(root, layer)
            .walkTopDown()
            .filter { it.extension == "kt" }
            .flatMap { f ->
                f.readLines().filter { it.startsWith("import ") }.map { f.name to it.removePrefix("import ").trim() }
            }.toList()

    private val frameworks =
        listOf(
            "io.ktor",
            "org.jetbrains.exposed",
            "org.jooq",
            "java.sql",
            "javax.sql",
            "org.flywaydb",
            "ch.qos",
            "org.slf4j",
            "com.fasterxml",
            "kotlinx.serialization",
            "java.nio.file",
            "java.io",
        )

    @Test
    fun `domain imports no framework, IO, application or adapter code`() {
        val bad =
            imports("domain").filter { (_, i) ->
                frameworks.any(i::startsWith) ||
                    i.startsWith("app.shootbox.application") ||
                    i.startsWith("app.shootbox.adapters")
            }
        bad.shouldBeEmpty()
    }

    @Test
    fun `application imports no framework, file system or adapter code`() {
        // Streams (java.io.InputStream) are allowed in ports. Files and paths are not.
        val streams = setOf("java.io.InputStream", "java.io.OutputStream", "java.io.Closeable")
        val bad =
            imports("application").filter { (_, i) ->
                i !in streams && (frameworks.any(i::startsWith) || i.startsWith("app.shootbox.adapters"))
            }
        bad.shouldBeEmpty()
    }

    @Test
    fun `the layers exist and contain code`() {
        listOf("domain", "application", "adapters").forEach {
            (File(root, it).walkTopDown().count { f -> f.extension == "kt" } > 0) shouldBe true
        }
    }
}
