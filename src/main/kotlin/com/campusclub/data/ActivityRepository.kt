package com.campusclub.data

import com.campusclub.activities.*
import java.sql.Connection
import java.sql.PreparedStatement
import java.sql.ResultSet
import java.time.Clock
import java.time.Instant

class ActivityRepository(private val database: Database, private val clock: Clock = Clock.systemUTC()) {
    fun create(userId: Long, request: CreateActivityRequest): ActivityWorkspace = database.transaction { connection ->
        connection.requireRole(userId, request.clubId, "ORGANISER")
        val details = request.details.validated()
        connection.prepareStatement("INSERT INTO activities (club_id, created_by) VALUES (?, ?)").use {
            it.setLong(1, request.clubId); it.setLong(2, userId); it.executeUpdate()
        }
        val id = connection.lastId()
        connection.insertDraft(id, 1, userId, details)
        connection.workspace(id)
    }

    fun managed(userId: Long): List<ActivityWorkspace> = database.read { connection ->
        connection.requireActiveUser(userId)
        val ids = connection.prepareStatement(
            """SELECT a.id FROM activities a JOIN clubs c ON c.id = a.club_id
                JOIN club_roles r ON r.club_id = a.club_id
                WHERE r.user_id = ? AND r.role = 'ORGANISER' AND c.status = 'ACTIVE' ORDER BY a.id DESC""",
        ).use {
            it.setLong(1, userId)
            it.executeQuery().use { rows -> buildList { while (rows.next()) add(rows.getLong("id")) } }
        }
        ids.map { connection.workspace(it) }
    }

    fun workspace(userId: Long, id: Long): ActivityWorkspace = database.read { connection ->
        val activity = connection.activity(id)
        connection.requireRole(userId, activity.clubId, "ORGANISER")
        connection.workspace(id)
    }

    fun updateDraft(userId: Long, id: Long, request: UpdateDraftRequest): ActivityWorkspace = database.transaction { connection ->
        val activity = connection.activity(id)
        connection.requireRole(userId, activity.clubId, "ORGANISER")
        connection.requireDraft(id, request.versionId, request.revision)
        val details = request.details.validated()
        connection.prepareStatement(
            """UPDATE activity_versions SET title=?, description=?, location=?, requirements=?, capacity=?,
                registration_opens_at=?, registration_closes_at=?, starts_at=?, ends_at=?, revision=revision+1 WHERE id=?""",
        ).use {
            it.bindDetails(1, details); it.setLong(10, request.versionId); it.executeUpdate()
        }
        connection.workspace(id)
    }

    fun submit(userId: Long, id: Long, request: SubmitActivityRequest): ActivityWorkspace = database.transaction { connection ->
        val activity = connection.activity(id)
        connection.requireRole(userId, activity.clubId, "ORGANISER")
        val version = connection.requireDraft(id, request.versionId, request.revision)
        requireUsableDates(version.details)
        connection.prepareStatement("UPDATE activity_versions SET review_status='PENDING_REVIEW', revision=revision+1, submitted_at=? WHERE id=?").use {
            it.setString(1, clock.instant().toString()); it.setLong(2, version.id); it.executeUpdate()
        }
        connection.workspace(id)
    }

    fun revise(userId: Long, id: Long): ActivityWorkspace = database.transaction { connection ->
        val activity = connection.activity(id)
        connection.requireRole(userId, activity.clubId, "ORGANISER")
        val previous = connection.versions(id).first()
        if (previous.status != ReviewStatus.CHANGES_REQUESTED || activity.publishedVersionId != null) {
            throw ActivityException(ActivityFailure.CONFLICT, "Only an activity returned for changes can be revised in this milestone.")
        }
        // Copy into a new draft instead of changing the teacher's reviewed snapshot.
        connection.insertDraft(id, previous.versionNumber + 1, userId, previous.details)
        connection.workspace(id)
    }

    fun pending(userId: Long): List<PendingReview> = database.read { connection ->
        connection.requireActiveUser(userId)
        connection.prepareStatement(
            """$VERSION_QUERY JOIN club_roles r ON r.club_id=a.club_id
                WHERE r.user_id=? AND r.role='REVIEWER' AND c.status='ACTIVE'
                AND v.review_status='PENDING_REVIEW' ORDER BY v.id""",
        ).use {
            it.setLong(1, userId)
            it.executeQuery().use { rows -> buildList {
                while (rows.next()) add(PendingReview(rows.getLong("activity_id"), rows.getLong("club_id"), rows.getString("club_name"), rows.version()))
            } }
        }
    }

    fun decide(userId: Long, versionId: Long, request: ReviewRequest): ActivityVersion = database.transaction { connection ->
        val found = connection.prepareStatement("SELECT activity_id FROM activity_versions WHERE id=?").use {
            it.setLong(1, versionId)
            it.executeQuery().use { rows -> if (rows.next()) rows.getLong(1) else null }
        } ?: throw ActivityException(ActivityFailure.NOT_FOUND, "Activity version not found.")
        val activity = connection.activity(found)
        connection.requireRole(userId, activity.clubId, "REVIEWER")
        val version = connection.versions(found).first { it.id == versionId }
        if (version.status != ReviewStatus.PENDING_REVIEW) {
            throw ActivityException(ActivityFailure.CONFLICT, "This version is no longer awaiting review. Refresh the list.")
        }
        val comment = request.comment.trim()
        if (request.comment.length > 2000 || (request.decision != ReviewOutcome.APPROVE && comment.isEmpty())) {
            throw ActivityException(ActivityFailure.INVALID_INPUT, "Give a reason when requesting changes or rejecting (at most 2000 characters).")
        }
        if (request.decision == ReviewOutcome.APPROVE) requireUsableDates(version.details)
        val status = when (request.decision) {
            ReviewOutcome.APPROVE -> ReviewStatus.APPROVED
            ReviewOutcome.REQUEST_CHANGES -> ReviewStatus.CHANGES_REQUESTED
            ReviewOutcome.REJECT -> ReviewStatus.REJECTED
        }
        // The write transaction serializes reviewers; one version can have only one decision.
        connection.prepareStatement("INSERT INTO review_decisions (version_id, reviewer_id, decision, comment, reviewed_at) VALUES (?, ?, ?, ?, ?)").use {
            it.setLong(1, versionId); it.setLong(2, userId); it.setString(3, request.decision.name)
            it.setString(4, comment); it.setString(5, clock.instant().toString()); it.executeUpdate()
        }
        connection.prepareStatement("UPDATE activity_versions SET review_status=?, revision=revision+1 WHERE id=?").use {
            it.setString(1, status.name); it.setLong(2, versionId); it.executeUpdate()
        }
        if (status == ReviewStatus.APPROVED) {
            connection.prepareStatement("UPDATE activities SET published_version_id=? WHERE id=?").use {
                it.setLong(1, versionId); it.setLong(2, found); it.executeUpdate()
            }
        }
        connection.versions(found).first { it.id == versionId }
    }

    fun published(): List<PublishedActivity> = database.read { connection ->
        connection.createStatement().use { statement ->
            statement.executeQuery("$PUBLISHED_QUERY ORDER BY a.id").use { rows -> buildList {
                while (rows.next()) add(rows.published())
            } }
        }.sortedBy { Instant.parse(it.details.startsAt) }
    }

    fun published(id: Long): PublishedActivity = database.read { connection ->
        connection.prepareStatement("$PUBLISHED_QUERY AND a.id=?").use {
            it.setLong(1, id)
            it.executeQuery().use { rows ->
                if (rows.next()) rows.published() else throw ActivityException(ActivityFailure.NOT_FOUND, "Published activity not found.")
            }
        }
    }

    private fun requireUsableDates(details: ActivityDetails) {
        details.validated()
        if (!Instant.parse(details.registrationClosesAt).isAfter(clock.instant())) {
            throw ActivityException(ActivityFailure.CONFLICT, "Registration has already closed. Update the dates before submission or request changes before approval.")
        }
    }

    private fun Connection.requireDraft(id: Long, versionId: Long, revision: Int): ActivityVersion {
        val version = versions(id).first()
        if (version.status != ReviewStatus.DRAFT || version.id != versionId || version.revision != revision) {
            throw ActivityException(ActivityFailure.CONFLICT, "This draft changed or was submitted. Reopen it before continuing.")
        }
        return version
    }

    private fun Connection.requireActiveUser(userId: Long) {
        val active = prepareStatement("SELECT id FROM app_users WHERE id=? AND status='ACTIVE'").use {
            it.setLong(1, userId); it.executeQuery().use { rows -> rows.next() }
        }
        if (!active) throw ActivityException(ActivityFailure.UNAUTHENTICATED, "Account is no longer active. Sign in again.")
    }

    private fun Connection.requireRole(userId: Long, clubId: Long, role: String) {
        requireActiveUser(userId)
        val status = prepareStatement("SELECT status FROM clubs WHERE id=?").use {
            it.setLong(1, clubId); it.executeQuery().use { rows -> if (rows.next()) rows.getString(1) else null }
        } ?: throw ActivityException(ActivityFailure.NOT_FOUND, "Club not found.")
        if (status != "ACTIVE") throw ActivityException(ActivityFailure.FORBIDDEN, "Club is inactive.")
        val allowed = prepareStatement("SELECT 1 FROM club_roles WHERE user_id=? AND club_id=? AND role=?").use {
            it.setLong(1, userId); it.setLong(2, clubId); it.setString(3, role)
            it.executeQuery().use { rows -> rows.next() }
        }
        if (!allowed) throw ActivityException(ActivityFailure.FORBIDDEN, "This action requires ${role.lowercase()} access to this club.")
    }

    private data class ActivityRecord(val id: Long, val clubId: Long, val clubName: String, val publishedVersionId: Long?)
    private fun Connection.activity(id: Long): ActivityRecord = prepareStatement(
        "SELECT a.*, c.name AS club_name FROM activities a JOIN clubs c ON c.id=a.club_id WHERE a.id=?",
    ).use {
        it.setLong(1, id)
        it.executeQuery().use { rows ->
            if (!rows.next()) throw ActivityException(ActivityFailure.NOT_FOUND, "Activity not found.")
            val published = rows.getLong("published_version_id").let { value -> if (rows.wasNull()) null else value }
            ActivityRecord(id, rows.getLong("club_id"), rows.getString("club_name"), published)
        }
    }

    private fun Connection.workspace(id: Long): ActivityWorkspace {
        val record = activity(id)
        return ActivityWorkspace(id, record.clubId, record.clubName, versions(id))
    }

    private fun Connection.versions(id: Long): List<ActivityVersion> = prepareStatement("$VERSION_QUERY WHERE a.id=? ORDER BY v.version_no DESC").use {
        it.setLong(1, id)
        it.executeQuery().use { rows -> buildList { while (rows.next()) add(rows.version()) } }
    }

    private fun Connection.insertDraft(activityId: Long, number: Int, author: Long, details: ActivityDetails) {
        prepareStatement(
            """INSERT INTO activity_versions (title, description, location, requirements, capacity,
                registration_opens_at, registration_closes_at, starts_at, ends_at,
                activity_id, version_no, created_by, created_at, review_status)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 'DRAFT')""",
        ).use {
            it.bindDetails(1, details); it.setLong(10, activityId); it.setInt(11, number)
            it.setLong(12, author); it.setString(13, clock.instant().toString()); it.executeUpdate()
        }
    }

    private fun PreparedStatement.bindDetails(start: Int, details: ActivityDetails) {
        setString(start, details.title); setString(start+1, details.description); setString(start+2, details.location)
        setString(start+3, details.requirements); setInt(start+4, details.capacity)
        setString(start+5, details.registrationOpensAt); setString(start+6, details.registrationClosesAt)
        setString(start+7, details.startsAt); setString(start+8, details.endsAt)
    }
    private fun Connection.lastId(): Long = createStatement().use {
        it.executeQuery("SELECT last_insert_rowid()").use { rows -> rows.next(); rows.getLong(1) }
    }
    private fun ResultSet.details() = ActivityDetails(
        title=getString("title"), description=getString("description"), location=getString("location"),
        requirements=getString("requirements"), capacity=getInt("capacity"),
        registrationOpensAt=getString("registration_opens_at"), registrationClosesAt=getString("registration_closes_at"),
        startsAt=getString("starts_at"), endsAt=getString("ends_at"),
    )
    private fun ResultSet.version(): ActivityVersion {
        val outcome = getString("decision")
        val review = outcome?.let { ReviewDecision(getLong("reviewer_id"), ReviewOutcome.valueOf(it), getString("comment"), getString("reviewed_at")) }
        return ActivityVersion(getLong("id"), getInt("version_no"), getInt("revision"), ReviewStatus.valueOf(getString("review_status")),
            details(), getLong("created_by"), getString("created_at"), getString("submitted_at"), review)
    }
    private fun ResultSet.published() = PublishedActivity(getLong("activity_id"), getLong("club_id"), getString("club_name"), getLong("id"), details())

    private companion object {
        const val VERSION_QUERY = """SELECT v.*, a.club_id, c.name AS club_name, d.reviewer_id, d.decision, d.comment, d.reviewed_at
            FROM activity_versions v JOIN activities a ON a.id=v.activity_id JOIN clubs c ON c.id=a.club_id
            LEFT JOIN review_decisions d ON d.version_id=v.id"""
        const val PUBLISHED_QUERY = """SELECT v.*, a.club_id, c.name AS club_name FROM activities a
            JOIN activity_versions v ON v.id=a.published_version_id AND v.activity_id=a.id
            JOIN clubs c ON c.id=a.club_id WHERE v.review_status='APPROVED' AND c.status='ACTIVE'"""
    }
}
