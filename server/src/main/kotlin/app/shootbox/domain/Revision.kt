// SPDX-License-Identifier: AGPL-3.0-only
package app.shootbox.domain

import java.time.Instant

enum class RevisionState { UPLOADING, PROCESSING, READY, FAILED }

/**
 * One version of an asset's file. Revision 1 is the original and is never changed. A later revision is a new file
 * with a note about what changed. The asset shows its newest finished revision.
 */
data class Revision(
    val assetId: AssetId,
    val number: Int,
    val label: String?,
    val note: String?,
    val filename: String,
    val state: RevisionState,
    val approved: Boolean,
    val approvedAt: Instant?,
    val approvedBy: String?,
    val createdBy: String,
    val createdAt: Instant,
    val visibleToClient: Boolean,
    val notifyClient: Boolean,
    /** Comments this revision answers. They are marked resolved once the revision is ready. */
    val resolvesCommentIds: List<String>,
    val originalKey: String?,
    val mimeType: String?,
    val size: Long?,
    val sha256: String?,
    val width: Int?,
    val height: Int?,
    val durationMs: Long?,
    val colorProfile: String?,
    /** Who approved it: a user id or a guest session id. */
    val approvedById: String? = null,
)

/** The asset as it looks with [r] as its current file. */
fun Asset.atRevision(r: Revision): Asset =
    copy(
        currentRevision = r.number,
        originalKey = r.originalKey,
        mimeType = r.mimeType ?: mimeType,
        size = r.size ?: size,
        sha256 = r.sha256,
        width = r.width,
        height = r.height,
        durationMs = r.durationMs,
        colorProfile = r.colorProfile,
    )

object RevisionRules {
    const val MAX_LABEL = 100
    const val MAX_NOTE = 1000
    const val MAX_REVISIONS = 50
    const val MAX_RESOLVES = 200

    fun cleanLabel(raw: String?): Pair<String?, FieldError?> = clean(raw, MAX_LABEL, "label")

    fun cleanNote(raw: String?): Pair<String?, FieldError?> = clean(raw, MAX_NOTE, "note")

    private fun clean(
        raw: String?,
        max: Int,
        field: String,
    ): Pair<String?, FieldError?> {
        val text = raw?.trim().orEmpty()
        return when {
            text.isEmpty() -> null to null
            text.length > max -> null to FieldError(field, "revision.$field.too_long")
            else -> text to null
        }
    }
}
