// SPDX-License-Identifier: AGPL-3.0-only
package app.shootbox.adapters.outbound.persistence

import org.jetbrains.exposed.v1.core.Table

// These mirror db/migration. Flyway owns the schema, Exposed only reads and writes it.

object Organizations : Table("organizations") {
    val id = varchar("id", 36)
    val name = varchar("name", 200)
    val createdAt = long("created_at")
    override val primaryKey = PrimaryKey(id)
}

object Users : Table("users") {
    val id = varchar("id", 36)
    val orgId = varchar("org_id", 36)
    val email = varchar("email", 254)
    val displayName = varchar("display_name", 100)
    val passwordHash = varchar("password_hash", 255).nullable()
    val role = varchar("role", 20)
    val locale = varchar("locale", 10)
    val disabled = bool("disabled")
    val createdAt = long("created_at")
    val scoped = bool("shoot_scoped")
    override val primaryKey = PrimaryKey(id)
}

object Sessions : Table("sessions") {
    val tokenHash = varchar("token_hash", 64)
    val userId = varchar("user_id", 36)
    val createdAt = long("created_at")
    val expiresAt = long("expires_at")
    override val primaryKey = PrimaryKey(tokenHash)
}

object Shoots : Table("shoots") {
    val id = varchar("id", 36)
    val orgId = varchar("org_id", 36)
    val name = varchar("name", 200)
    val clientName = varchar("client_name", 200).nullable()
    val mode = varchar("mode", 20)
    val status = varchar("status", 20)
    val coverAssetId = varchar("cover_asset_id", 36).nullable()
    val tools = text("tools")
    val tags = text("tags")
    val createdAt = long("created_at")
    val updatedAt = long("updated_at")
    override val primaryKey = PrimaryKey(id)
}

object Assets : Table("assets") {
    val id = varchar("id", 36)
    val shootId = varchar("shoot_id", 36)
    val kind = varchar("kind", 10)
    val filename = varchar("filename", 255)
    val state = varchar("state", 20)
    val mimeType = varchar("mime_type", 100).nullable()
    val size = long("size").nullable()
    val width = integer("width").nullable()
    val height = integer("height").nullable()
    val durationMs = long("duration_ms").nullable()
    val colorProfile = varchar("color_profile", 200).nullable()
    val capturedAt = long("captured_at").nullable()
    val currentRevision = integer("current_revision")
    val originalKey = varchar("original_key", 255).nullable()
    val sha256 = varchar("sha256", 64).nullable()
    val createdBy = varchar("created_by", 100).nullable()
    val createdAt = long("created_at")
    val earlierVersionsVisible = bool("earlier_versions_visible").default(true)
    val caption = varchar("caption", 1000).nullable()
    val tags = text("tags").default("[]")
    override val primaryKey = PrimaryKey(id)
}

object Uploads : Table("uploads") {
    val id = varchar("id", 36)
    val assetId = varchar("asset_id", 36)
    val shootId = varchar("shoot_id", 36)
    val size = long("size")
    val partSize = long("part_size")
    val expectedSha256 = varchar("expected_sha256", 64).nullable()
    val state = varchar("state", 20)
    val createdAt = long("created_at")
    val completedAt = long("completed_at").nullable()
    val revision = integer("revision")
    override val primaryKey = PrimaryKey(id)
}

object UploadParts : Table("upload_parts") {
    val uploadId = varchar("upload_id", 36)
    val partNumber = integer("part_number")
    val size = long("size")
    val sha256 = varchar("sha256", 64)
    override val primaryKey = PrimaryKey(uploadId, partNumber)
}

object ReviewStates : Table("review_states") {
    val assetId = varchar("asset_id", 36)
    val actorId = varchar("actor_id", 36)
    val stars = integer("stars")

    /** A bit for each color, see [LabelBits]. */
    val labels = integer("labels")
    val flag = varchar("flag", 10).nullable()
    val liked = bool("liked")
    val version = long("version")
    val updatedAt = long("updated_at")
    val updatedBy = varchar("updated_by", 100)
    override val primaryKey = PrimaryKey(assetId, actorId)
}

object ReviewSummaries : Table("review_summary") {
    val assetId = varchar("asset_id", 36)
    val stars = integer("stars")
    val ratedBy = integer("rated_by")
    val starsSum = integer("stars_sum")
    val averageX100 = integer("average_x100")

    /** A bit for each color, see [LabelBits]. */
    val labels = integer("labels")
    val flag = varchar("flag", 10).nullable()
    val likes = integer("likes")
    val updatedAt = long("updated_at")
    val updatedBy = varchar("updated_by", 100)
    override val primaryKey = PrimaryKey(assetId)
}

object AuditLogs : Table("audit_log") {
    val id = varchar("id", 36)
    val orgId = varchar("org_id", 36)
    val shootId = varchar("shoot_id", 36).nullable()
    val actor = varchar("actor", 100)
    val action = varchar("action", 60)
    val data = text("data")
    val at = long("at")
    val actorId = varchar("actor_id", 36).nullable()
    val actorKind = varchar("actor_kind", 10).nullable()
    val assetId = varchar("asset_id", 36).nullable()
    override val primaryKey = PrimaryKey(id)
}

object Collections : Table("collections") {
    val id = varchar("id", 36)
    val orgId = varchar("org_id", 36)
    val name = varchar("name", 100)
    val nameKey = varchar("name_key", 100)
    val createdBy = varchar("created_by", 36)
    val createdAt = long("created_at")
    val updatedAt = long("updated_at")
    override val primaryKey = PrimaryKey(id)
}

object CollectionItems : Table("collection_items") {
    val collectionId = varchar("collection_id", 36)
    val assetId = varchar("asset_id", 36)
    val addedAt = long("added_at")
    override val primaryKey = PrimaryKey(collectionId, assetId)
}

object InboxDone : Table("inbox_done") {
    val entryId = varchar("entry_id", 36)
    val orgId = varchar("org_id", 36)
    val doneBy = varchar("done_by", 36)
    val doneAt = long("done_at")
    override val primaryKey = PrimaryKey(entryId)
}

object ActivityReads : Table("activity_reads") {
    val readerId = varchar("reader_id", 36)
    val readAt = long("read_at")
    override val primaryKey = PrimaryKey(readerId)
}

object ApiKeys : Table("api_keys") {
    val id = varchar("id", 36)
    val userId = varchar("user_id", 36)
    val name = varchar("name", 100)
    val prefix = varchar("prefix", 16)
    val keyHash = varchar("key_hash", 64)
    val scopes = varchar("scopes", 100)
    val shootIds = text("shoot_ids")
    val createdAt = long("created_at")
    val lastUsedAt = long("last_used_at").nullable()
    val revokedAt = long("revoked_at").nullable()
    override val primaryKey = PrimaryKey(id)
}

object Renditions : Table("renditions") {
    val assetId = varchar("asset_id", 36)
    val revision = integer("revision")
    val kind = varchar("kind", 30)
    val storageKey = varchar("storage_key", 255)
    val width = integer("width")
    val height = integer("height")
    val mimeType = varchar("mime_type", 100)
    val size = long("size")
    val colorProfile = varchar("color_profile", 200).nullable()
    val createdAt = long("created_at")
    override val primaryKey = PrimaryKey(assetId, revision, kind)
}

object Jobs : Table("jobs") {
    val revision = integer("revision")
    val id = varchar("id", 36)
    val type = varchar("type", 30)
    val assetId = varchar("asset_id", 36)
    val state = varchar("state", 20)
    val attempts = integer("attempts")
    val lastError = varchar("last_error", 500).nullable()
    val runAfter = long("run_after")
    val createdAt = long("created_at")
    val updatedAt = long("updated_at")
    override val primaryKey = PrimaryKey(id)
}

object ShareLinks : Table("share_links") {
    val id = varchar("id", 36)
    val shootId = varchar("shoot_id", 36)
    val token = varchar("token", 64)
    val role = varchar("role", 20)
    val permissions = text("permissions")
    val passwordHash = varchar("password_hash", 255).nullable()
    val watermark = bool("watermark")
    val useBranding = bool("use_branding")
    val guestsMayRegister = bool("guests_may_register")
    val notify = bool("notify")
    val expiresAt = long("expires_at").nullable()
    val revokedAt = long("revoked_at").nullable()
    val createdAt = long("created_at")
    val createdBy = varchar("created_by", 36)
    val label = varchar("label", 80)
    val mode = varchar("mode", 20)
    override val primaryKey = PrimaryKey(id)
}

object ShareSessions : Table("share_sessions") {
    val id = varchar("id", 36)
    val shareId = varchar("share_id", 36)
    val tokenHash = varchar("token_hash", 64)
    val displayName = varchar("display_name", 80)
    val createdAt = long("created_at")
    val expiresAt = long("expires_at")
    val userId = varchar("user_id", 36).nullable()
    override val primaryKey = PrimaryKey(id)
}

object Comments : Table("comments") {
    val id = varchar("id", 36)
    val assetId = varchar("asset_id", 36)
    val revision = integer("revision")
    val authorKind = varchar("author_kind", 10)
    val authorId = varchar("author_id", 36)
    val authorName = varchar("author_name", 100)
    val authorIsClient = bool("author_is_client")
    val body = text("body")
    val startMs = long("start_ms").nullable()
    val endMs = long("end_ms").nullable()
    val resolved = bool("resolved")
    val createdAt = long("created_at")
    val editedAt = long("edited_at").nullable()
    val resolvedInRevision = integer("resolved_in_revision").nullable()
    override val primaryKey = PrimaryKey(id)
}

object Annotations : Table("annotations") {
    val id = varchar("id", 36)
    val assetId = varchar("asset_id", 36)
    val revision = integer("revision")
    val authorKind = varchar("author_kind", 10)
    val authorId = varchar("author_id", 36)
    val authorName = varchar("author_name", 100)
    val authorIsClient = bool("author_is_client")
    val shapeType = varchar("shape_type", 10)
    val color = varchar("color", 7).nullable()
    val points = text("points")
    val note = varchar("note", 1000).nullable()
    val startMs = long("start_ms").nullable()
    val endMs = long("end_ms").nullable()
    val createdAt = long("created_at")
    override val primaryKey = PrimaryKey(id)
}

object Revisions : Table("revisions") {
    val assetId = varchar("asset_id", 36)
    val revision = integer("revision")
    val label = varchar("label", 100).nullable()
    val note = varchar("note", 1000).nullable()
    val filename = varchar("filename", 255)
    val state = varchar("state", 20)
    val approved = bool("approved")
    val approvedAt = long("approved_at").nullable()
    val approvedBy = varchar("approved_by", 100).nullable()
    val approvedById = varchar("approved_by_id", 36).nullable()
    val createdBy = varchar("created_by", 100)
    val createdAt = long("created_at")
    val visibleToClient = bool("visible_to_client")
    val notifyClient = bool("notify_client")
    val resolves = text("resolves")
    val originalKey = varchar("original_key", 255).nullable()
    val mimeType = varchar("mime_type", 100).nullable()
    val size = long("size").nullable()
    val sha256 = varchar("sha256", 64).nullable()
    val width = integer("width").nullable()
    val height = integer("height").nullable()
    val durationMs = long("duration_ms").nullable()
    val colorProfile = varchar("color_profile", 200).nullable()
    override val primaryKey = PrimaryKey(assetId, revision)
}

object OrgBranding : Table("org_branding") {
    val orgId = varchar("org_id", 36)
    val theme = varchar("theme", 20)
    val accentColor = varchar("accent_color", 7).nullable()
    val studioName = varchar("studio_name", 80).nullable()
    val proofingBrightness = integer("proofing_brightness")
    val showColorProfile = bool("show_color_profile")
    val softProof = bool("soft_proof")
    val clientsSetTheme = bool("clients_set_theme")
    val updatedAt = long("updated_at")
    override val primaryKey = PrimaryKey(orgId)
}

object ShootLooks : Table("shoot_looks") {
    val shootId = varchar("shoot_id", 36)
    val galleryTitle = varchar("gallery_title", 200).nullable()
    val studioName = varchar("studio_name", 80).nullable()
    val theme = varchar("theme", 20).nullable()
    val accentColor = varchar("accent_color", 7).nullable()
    val proofingBrightness = integer("proofing_brightness").nullable()
    val showColorProfile = bool("show_color_profile").nullable()
    val updatedAt = long("updated_at")
    override val primaryKey = PrimaryKey(shootId)
}

object UserAppearances : Table("user_appearance") {
    val userId = varchar("user_id", 36)
    val theme = varchar("theme", 20)
    val accentColor = varchar("accent_color", 7).nullable()
    val updatedAt = long("updated_at")
    override val primaryKey = PrimaryKey(userId)
}

object ShootMembers : Table("shoot_members") {
    val shootId = varchar("shoot_id", 36)
    val userId = varchar("user_id", 36)
    val role = varchar("role", 20)
    val addedBy = varchar("added_by", 100)
    val createdAt = long("created_at")
    override val primaryKey = PrimaryKey(shootId, userId)
}

object Invitations : Table("invitations") {
    val id = varchar("id", 36)
    val orgId = varchar("org_id", 36)
    val shootId = varchar("shoot_id", 36)
    val email = varchar("email", 254)
    val role = varchar("role", 20)
    val tokenHash = varchar("token_hash", 64)
    val invitedBy = varchar("invited_by", 100)
    val invitedById = varchar("invited_by_id", 36)
    val message = text("message").nullable()
    val claimSessionId = varchar("claim_session_id", 36).nullable()
    val createdAt = long("created_at")
    val expiresAt = long("expires_at")
    val acceptedAt = long("accepted_at").nullable()
    val revokedAt = long("revoked_at").nullable()
    override val primaryKey = PrimaryKey(id)
}

object TeamInvitations : Table("team_invitations") {
    val id = varchar("id", 36)
    val orgId = varchar("org_id", 36)
    val email = varchar("email", 254)
    val role = varchar("role", 20)
    val tokenHash = varchar("token_hash", 64)
    val invitedBy = varchar("invited_by", 100)
    val invitedById = varchar("invited_by_id", 36)
    val createdAt = long("created_at")
    val expiresAt = long("expires_at")
    val acceptedAt = long("accepted_at").nullable()
    val revokedAt = long("revoked_at").nullable()
    override val primaryKey = PrimaryKey(id)
}
