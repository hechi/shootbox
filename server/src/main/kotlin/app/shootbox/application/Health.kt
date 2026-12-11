// SPDX-License-Identifier: AGPL-3.0-only
package app.shootbox.application

enum class Status { UP, DOWN }

/** Port: something that can tell whether a dependency works. */
interface HealthProbe {
    val name: String

    fun check(): Status
}

data class HealthReport(
    val status: Status,
    val checks: Map<String, Status>,
)

/** Use case: report liveness (no probes) or readiness (all probes). */
class CheckHealth(
    private val probes: List<HealthProbe>,
) {
    fun live(): HealthReport = HealthReport(Status.UP, emptyMap())

    fun ready(): HealthReport {
        val checks = probes.associate { it.name to runCatching { it.check() }.getOrDefault(Status.DOWN) }
        val overall = if (checks.values.all { it == Status.UP }) Status.UP else Status.DOWN
        return HealthReport(overall, checks)
    }
}
