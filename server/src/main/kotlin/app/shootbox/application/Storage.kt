// SPDX-License-Identifier: AGPL-3.0-only
package app.shootbox.application

import app.shootbox.domain.OrgId
import app.shootbox.domain.Policy

interface StorageUsageRepository {
    /** Bytes of all originals (every revision) and renditions of the organization's files. */
    fun usedBytes(orgId: OrgId): Long
}

data class StorageUsage(
    val usedBytes: Long,
    /** The most the organization may use, or null if the server sets no limit. */
    val quotaBytes: Long?,
)

class StorageUsageService(
    private val usage: StorageUsageRepository,
    private val quotaBytes: Long?,
) {
    fun get(p: Principal): StorageUsage {
        if (!Policy.canViewShoots(p.user.role) || p.user.scoped) forbidden()
        return StorageUsage(usage.usedBytes(p.user.orgId), quotaBytes)
    }
}
