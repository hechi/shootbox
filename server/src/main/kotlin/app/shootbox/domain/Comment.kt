// SPDX-License-Identifier: AGPL-3.0-only
package app.shootbox.domain

import java.time.Instant

/** Who wrote something. A user is a signed-in team member. A guest is a person with a share link. */
enum class AuthorKind { USER, GUEST }

data class Author(
    val kind: AuthorKind,
    /** User id, or guest session id. */
    val id: String,
    /** The name as it was when the text was written. */
    val name: String,
    val isClient: Boolean,
)

/** A point or range on a clip's timeline, in milliseconds. */
data class Timecode(
    val startMs: Long,
    val endMs: Long? = null,
)

data class Comment(
    val id: String,
    val assetId: AssetId,
    val revision: Int,
    val author: Author,
    val body: String,
    val timecode: Timecode?,
    val resolved: Boolean,
    val createdAt: Instant,
    val editedAt: Instant? = null,
    /** Set when a new revision answered this comment. Resolving by hand leaves it empty. */
    val resolvedInRevision: Int? = null,
)

enum class ShapeType { RECT, ELLIPSE, FREEHAND, ARROW, PIN }

/** A point as fractions of the image width and height, each from 0 to 1. */
data class Point(
    val x: Double,
    val y: Double,
)

data class Shape(
    val type: ShapeType,
    val points: List<Point>,
    val color: String? = null,
)

data class Annotation(
    val id: String,
    val assetId: AssetId,
    val revision: Int,
    val author: Author,
    val shape: Shape,
    val note: String?,
    val timecode: Timecode?,
    val createdAt: Instant,
)

/** Rules for the text and geometry people send. They return errors instead of throwing, so a request can report all. */
object CommentRules {
    const val MAX_BODY = 4000
    const val MAX_NOTE = 1000
    const val MAX_FREEHAND_POINTS = 2000
    const val MAX_COMMENTS_PER_ASSET = 500
    const val MAX_ANNOTATIONS_PER_ASSET = 200
    private val color = Regex("^#[0-9a-fA-F]{6}$")

    fun cleanBody(
        raw: String?,
        field: String = "body",
    ): Pair<String?, FieldError?> {
        val text = raw?.trim().orEmpty()
        return when {
            text.isEmpty() -> null to FieldError(field, "comment.body.required")
            text.length > MAX_BODY -> null to FieldError(field, "comment.body.too_long")
            else -> text to null
        }
    }

    fun cleanNote(raw: String?): Pair<String?, FieldError?> {
        val text = raw?.trim().orEmpty()
        return when {
            text.isEmpty() -> null to null
            text.length > MAX_NOTE -> null to FieldError("note", "annotation.note.too_long")
            else -> text to null
        }
    }

    /** A timecode only makes sense on a clip, starts at 0 or later, ends after it starts, and lies inside the clip. */
    fun checkTimecode(
        t: Timecode,
        asset: Asset,
    ): FieldError? =
        when {
            asset.kind != AssetKind.VIDEO -> FieldError("timecode", "timecode.not_video")
            t.startMs < 0 || (t.endMs != null && t.endMs < t.startMs) -> FieldError("timecode", "timecode.invalid")
            asset.durationMs != null && t.startMs > asset.durationMs -> FieldError("timecode", "timecode.out_of_range")
            else -> null
        }

    fun checkShape(shape: Shape): List<FieldError> =
        buildList {
            val n = shape.points.size
            val countOk =
                when (shape.type) {
                    ShapeType.PIN -> n == 1
                    ShapeType.RECT, ShapeType.ELLIPSE, ShapeType.ARROW -> n == 2
                    ShapeType.FREEHAND -> n in 2..MAX_FREEHAND_POINTS
                }
            if (!countOk) add(FieldError("shape.points", "annotation.points.count"))
            val inside = shape.points.all { it.x.isFinite() && it.y.isFinite() && it.x in 0.0..1.0 && it.y in 0.0..1.0 }
            if (!inside) add(FieldError("shape.points", "annotation.points.range"))
            if (shape.color != null &&
                !color.matches(shape.color)
            ) {
                add(FieldError("shape.color", "annotation.color.invalid"))
            }
        }
}
